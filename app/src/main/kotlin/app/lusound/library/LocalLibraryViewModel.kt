package app.lusound.library

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import app.lusound.LuSoundApplication
import app.lusound.core.model.InstalledPluginRecord
import app.lusound.core.model.PlayHistoryEntry
import app.lusound.core.model.PlaybackCacheConfig
import app.lusound.core.model.Playlist
import app.lusound.core.model.SonoraThemeId
import app.lusound.core.model.Track
import app.lusound.core.model.WatchedFolder
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LocalLibraryViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as LuSoundApplication
    private val store = app.store
    private val stateStore = FolderStateStore(folderStateFile(application))

    private val folderOutcomeRevision = MutableStateFlow(0)
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _scanProgress = MutableStateFlow<SafScanProgress?>(null)
    val scanProgress: StateFlow<SafScanProgress?> = _scanProgress.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    val allTracks: StateFlow<List<Track>> = store.observeTracks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val visibleTracks: StateFlow<List<Track>> = allTracks.map { tracks ->
        val hidden = shadowedTrackIds(tracks)
        if (hidden.isEmpty()) tracks else tracks.filterNot { it.id in hidden }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val playlists: StateFlow<List<Playlist>> = store.observePlaylists()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val watchedFolders: StateFlow<List<WatchedFolder>> = store.observeWatchedFolders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val managedFolders: StateFlow<List<ManagedFolder>> = combine(
        allTracks,
        watchedFolders,
        folderOutcomeRevision,
    ) { tracks, folders, _ ->
        val granted = grantedTreeUris(app) + folders.map { it.treeUri }
        buildManagedFolders(
            grantedTreeUris = granted,
            storedTracks = tracks,
            outcomes = stateStore.readAll(),
            displayPathOf = ::treeDisplayPath,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val playHistory: StateFlow<List<PlayHistoryEntry>> = store.observePlayHistory()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val plugins: StateFlow<List<InstalledPluginRecord>> = store.observePlugins()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val themeId: StateFlow<SonoraThemeId> = store.observeTheme()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), SonoraThemeId.SYSTEM)

    val cacheConfig: StateFlow<PlaybackCacheConfig> = store.observePlaybackCacheConfig()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), PlaybackCacheConfig())

    fun scanMediaStore() {
        viewModelScope.launch {
            if (_scanning.value) return@launch
            _scanning.value = true
            try {
                val snapshot = scanMediaStore(app, store.getAllTracks())
                reconcileMediaStore(app, store, snapshot)
            } catch (error: IOException) {
                _error.value = error.message ?: "系统媒体库扫描失败"
            } catch (error: SecurityException) {
                _error.value = "缺少音频读取权限：${error.message}"
            } finally {
                _scanning.value = false
            }
        }
    }

    fun addWatchedFolder(treeUri: Uri) {
        viewModelScope.launch {
            runCatching {
                app.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val uriStr = treeUri.toString()
            val displayName = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrDefault(uriStr)
            store.upsertWatchedFolder(
                WatchedFolder(
                    id = UUID.nameUUIDFromBytes(uriStr.toByteArray(Charsets.UTF_8)).toString(),
                    treeUri = uriStr,
                    displayName = displayName,
                ),
            )
            scheduleFolderSync(app)
            rescanFolderInternal(treeUri)
        }
    }

    fun rescanFolder(treeUri: String) {
        viewModelScope.launch {
            rescanFolderInternal(treeUri.toUri())
        }
    }

    fun rescanAllFolders() {
        viewModelScope.launch {
            val trees = (grantedTreeUris(app) + watchedFolders.value.map { it.treeUri }).distinct().sorted()
            for (tree in trees) {
                rescanFolderInternal(tree.toUri())
            }
        }
    }

    fun refreshAuthorizedFoldersIfDue(nowMs: Long = System.currentTimeMillis()) {
        viewModelScope.launch {
            if (_scanning.value) return@launch
            val trees = (grantedTreeUris(app) + watchedFolders.value.map { it.treeUri }).distinct()
            val due = foldersDueForAutoRescan(trees, stateStore.readAll(), nowMs)
            for (tree in due) {
                rescanFolderInternal(tree.toUri())
            }
        }
    }

    fun removeWatchedFolder(treeUri: String) {
        viewModelScope.launch {
            runCatching {
                app.contentResolver.releasePersistableUriPermission(
                    treeUri.toUri(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            store.db.withTransaction {
                val existing = store.getAllTracks()
                val removedIds = staleSafTreeTracks(existing, treeUri, emptySet())
                store.deleteTracks(removedIds)
                store.deleteWatchedFolder(treeUri)
            }
            stateStore.remove(treeUri)
            folderOutcomeRevision.value++
        }
    }

    private suspend fun rescanFolderInternal(treeUri: Uri) {
        if (_scanning.value) return
        _scanning.value = true
        try {
            syncSafTree(
                context = app,
                store = store,
                artworkCache = app.artworkCache,
                stateStore = stateStore,
                tree = treeUri,
                onProgress = { _scanProgress.value = it },
            )
            folderOutcomeRevision.value++
        } catch (error: IOException) {
            folderOutcomeRevision.value++
            _error.value = error.message ?: "扫描文件夹失败"
        } catch (error: SecurityException) {
            folderOutcomeRevision.value++
            _error.value = "文件夹授权已失效，请重新选择目录"
        } catch (error: IllegalArgumentException) {
            folderOutcomeRevision.value++
            _error.value = error.message ?: "无效的目录地址"
        } finally {
            _scanProgress.value = null
            _scanning.value = false
        }
    }

    fun toggleFavorite(track: Track) {
        viewModelScope.launch {
            store.setFavorite(track.id, !track.isFavorite)
        }
    }

    fun recordPlay(track: Track) {
        viewModelScope.launch {
            store.recordPlayHistory(track)
        }
    }

    fun createPlaylist(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            store.savePlaylist(Playlist(name = clean))
        }
    }

    fun deletePlaylist(playlistId: String) {
        viewModelScope.launch {
            store.deletePlaylist(playlistId)
        }
    }

    suspend fun searchLocal(query: String): List<Track> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val hidden = shadowedTrackIds(allTracks.value)
        val direct = store.searchTracks(trimmed).filterNot { it.id in hidden }
        val canonicalQuery = canonicalText(trimmed)
        if (canonicalQuery.isEmpty()) return direct

        val directIds = direct.map { it.id }.toSet()
        val extraMatches = visibleTracks.value.filter { track ->
            track.id !in directIds && (
                canonicalText(track.title).contains(canonicalQuery) ||
                    canonicalText(track.artist).contains(canonicalQuery) ||
                    canonicalText(track.album).contains(canonicalQuery) ||
                    canonicalText(track.genre).contains(canonicalQuery)
                )
        }
        return direct + extraMatches
    }

    fun setTheme(themeId: SonoraThemeId) {
        viewModelScope.launch { store.setTheme(themeId) }
    }

    fun setCacheEnabled(enabled: Boolean) {
        viewModelScope.launch {
            store.setPlaybackCacheConfig(cacheConfig.value.copy(enabled = enabled))
        }
    }

    fun clearError() {
        _error.value = null
    }

    fun reportError(message: String) {
        _error.value = message
    }
}

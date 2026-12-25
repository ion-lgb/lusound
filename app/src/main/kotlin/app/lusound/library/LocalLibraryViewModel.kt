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
import app.lusound.core.model.AudioQuality
import app.lusound.core.model.EqualizerPreset
import app.lusound.core.model.EqualizerState
import app.lusound.core.model.InstalledPluginRecord
import app.lusound.core.model.LyricDocument
import app.lusound.core.model.PlayHistoryEntry
import app.lusound.core.model.PlaybackCacheConfig
import app.lusound.core.model.Playlist
import app.lusound.core.model.PluginDiagnosticLog
import app.lusound.core.model.PluginException
import app.lusound.core.model.PluginRemoteUpdateOutcome
import app.lusound.core.model.PluginUpdateAlert
import app.lusound.core.model.QualityPreference
import app.lusound.core.model.RemotePlaylist
import app.lusound.core.model.RemotePlaylistDetail
import app.lusound.core.model.ResolvedAudioStream
import app.lusound.core.model.SearchResultPage
import app.lusound.core.model.SonoraThemeId
import app.lusound.core.model.Track
import app.lusound.core.model.WatchedFolder
import app.lusound.playback.PlaybackRestoration
import app.lusound.playback.PlaybackRestorationSnapshot
import app.lusound.plugins.ImageUrlNormalizer
import app.lusound.plugins.LxPlatformInfo
import app.lusound.plugins.LxPlaylistTags
import app.lusound.plugins.fetchPlaylistDetail
import app.lusound.plugins.fetchPlaylists
import app.lusound.plugins.resolveAndFetchPlaylist
import java.io.IOException
import java.util.Collections
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

data class AggregatedSearchResult(
    val localTracks: List<Track>,
    val remotePages: List<SearchResultPage>,
)

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class LocalLibraryViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as LuSoundApplication
    private val store = app.store
    private val pluginManager = app.pluginManager
    private val catalogProvider = app.catalogProvider
    private val playbackHub = app.playbackHub
    private val stateStore = FolderStateStore(folderStateFile(application))

    private var discoverJob: Job? = null
    private var detailJob: Job? = null

    private val folderOutcomeRevision = MutableStateFlow(0)
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private val _scanProgress = MutableStateFlow<SafScanProgress?>(null)
    val scanProgress: StateFlow<SafScanProgress?> = _scanProgress.asStateFlow()

    private val _pluginBusy = MutableStateFlow(false)
    val pluginBusy: StateFlow<Boolean> = _pluginBusy.asStateFlow()

    private val _pendingWebUpdateUrl = MutableStateFlow<String?>(null)
    val pendingWebUpdateUrl: StateFlow<String?> = _pendingWebUpdateUrl.asStateFlow()

    private val _discoverPlatform = MutableStateFlow(LxPlatformInfo.searchablePlatformKeys.first())
    val discoverPlatform: StateFlow<String> = _discoverPlatform.asStateFlow()

    private val _discoverTagValue = MutableStateFlow(
        LxPlaylistTags.forPlatform(LxPlatformInfo.searchablePlatformKeys.first()).firstOrNull()?.value.orEmpty(),
    )
    val discoverTagValue: StateFlow<String> = _discoverTagValue.asStateFlow()

    private val _discoverPlaylists = MutableStateFlow<List<RemotePlaylist>>(emptyList())
    val discoverPlaylists: StateFlow<List<RemotePlaylist>> = _discoverPlaylists.asStateFlow()

    private val _discoverLoading = MutableStateFlow(false)
    val discoverLoading: StateFlow<Boolean> = _discoverLoading.asStateFlow()

    private val _discoverPage = MutableStateFlow(1)
    private val _discoverHasMore = MutableStateFlow(false)
    val discoverHasMore: StateFlow<Boolean> = _discoverHasMore.asStateFlow()

    private val _selectedRemotePlaylist = MutableStateFlow<RemotePlaylistDetail?>(null)
    val selectedRemotePlaylist: StateFlow<RemotePlaylistDetail?> = _selectedRemotePlaylist.asStateFlow()

    private val _remotePlaylistLoading = MutableStateFlow(false)
    val remotePlaylistLoading: StateFlow<Boolean> = _remotePlaylistLoading.asStateFlow()

    private val _playlistSyncBusy = MutableStateFlow(false)
    val playlistSyncBusy: StateFlow<Boolean> = _playlistSyncBusy.asStateFlow()

    private val _resolvedCoverUrls = MutableStateFlow<Map<String, String>>(emptyMap())
    val resolvedCoverUrls: StateFlow<Map<String, String>> = _resolvedCoverUrls.asStateFlow()
    private val coverRequestsInFlight = Collections.synchronizedSet(mutableSetOf<String>())
    private val coverSemaphore = Semaphore(4)

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    val updateAlerts: StateFlow<Map<String, PluginUpdateAlert>> = pluginManager.updateAlerts

    val allTracks: StateFlow<List<Track>> = store.observeTracks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val visibleTracks: StateFlow<List<Track>> = allTracks.map { tracks ->
        val local = tracks.filterNot { it.isRemote }
        val hidden = shadowedTrackIds(local)
        if (hidden.isEmpty()) local else local.filterNot { it.id in hidden }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val favoriteTracks: StateFlow<List<Track>> = allTracks.map { tracks ->
        val hidden = shadowedTrackIds(tracks.filterNot { it.isRemote })
        tracks.filter { it.isFavorite && it.id !in hidden }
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

    val qualityPreference: StateFlow<QualityPreference> = store.observeQualityPreference()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), QualityPreference())

    val equalizerState: StateFlow<EqualizerState> = store.observeEqualizerState()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), EqualizerState())

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    val spectrumBands: StateFlow<List<Float>> = playbackHub.spectrumBands

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    val resolvedStreams: StateFlow<Map<String, ResolvedAudioStream>> = playbackHub.resolvedStreams

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun clearResolvedStream(trackId: String?) {
        playbackHub.clearResolvedStream(trackId)
    }

    private val _cacheUsageBytes = MutableStateFlow(0L)
    val cacheUsageBytes: StateFlow<Long> = _cacheUsageBytes.asStateFlow()

    init {
        refreshCacheUsage()
    }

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
        if (track.isRemote) {
            viewModelScope.launch {
                kotlinx.coroutines.delay(2_000L)
                refreshCacheUsage()
            }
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
        val localAll = allTracks.value.filterNot { it.isRemote }
        val hidden = shadowedTrackIds(localAll)
        val direct = store.searchTracks(trimmed).filter { !it.isRemote && it.id !in hidden }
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

    suspend fun searchAggregated(
        query: String,
        platforms: List<String> = LxPlatformInfo.searchablePlatformKeys,
    ): AggregatedSearchResult = coroutineScope {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@coroutineScope AggregatedSearchResult(emptyList(), emptyList())

        val localDeferred = async { searchLocal(trimmed) }
        val catalogPluginsDeferred = async {
            runCatching { pluginManager.searchCatalogPlugins(trimmed) }.getOrDefault(emptyList())
        }
        val publicPlatformsDeferred = async {
            catalogProvider.search(trimmed, platforms = platforms)
        }

        val activeCapabilities = plugins.value
            .filter { it.isEnabled }
            .flatMap { it.capabilities }
            .associateBy { it.sourceKey.lowercase(Locale.US) }

        val combinedPages = (catalogPluginsDeferred.await() + publicPlatformsDeferred.await()).map { page ->
            page.copy(
                tracks = page.tracks.map { track ->
                    if (track.availableQualities.isNotEmpty()) {
                        track
                    } else {
                        val cap = activeCapabilities[track.sourceKey.lowercase(Locale.US)]
                        if (cap != null && cap.qualities.isNotEmpty()) {
                            track.copy(availableQualities = cap.qualities)
                        } else {
                            track
                        }
                    }
                },
            )
        }

        AggregatedSearchResult(
            localTracks = localDeferred.await(),
            remotePages = combinedPages,
        )
    }

    fun observePlaylistTracks(playlistId: String): Flow<List<Track>> =
        store.observePlaylistTracks(playlistId)

    fun selectDiscoverPlatform(platform: String) {
        val clean = platform.lowercase(Locale.US)
        if (_discoverPlatform.value == clean && _discoverPlaylists.value.isNotEmpty()) return
        _discoverPlatform.value = clean
        _discoverTagValue.value = LxPlaylistTags.forPlatform(clean).firstOrNull()?.value.orEmpty()
        loadDiscoverPlaylists()
    }

    fun selectDiscoverTag(tagValue: String) {
        if (_discoverTagValue.value == tagValue && _discoverPlaylists.value.isNotEmpty()) return
        _discoverTagValue.value = tagValue
        loadDiscoverPlaylists()
    }

    fun loadDiscoverPlaylists() {
        discoverJob?.cancel()
        val platform = _discoverPlatform.value
        val tagValue = _discoverTagValue.value.ifEmpty { null }
        discoverJob = viewModelScope.launch {
            _discoverLoading.value = true
            try {
                val page = catalogProvider.fetchPlaylists(platform, tagValue, page = 1, limit = 24)
                _discoverPlaylists.value = page.playlists
                _discoverPage.value = 1
                _discoverHasMore.value = page.hasMore
            } finally {
                _discoverLoading.value = false
            }
        }
    }

    fun loadMoreDiscoverPlaylists() {
        if (_discoverLoading.value || !_discoverHasMore.value) return
        val platform = _discoverPlatform.value
        val tagValue = _discoverTagValue.value.ifEmpty { null }
        val nextPage = _discoverPage.value + 1
        discoverJob = viewModelScope.launch {
            _discoverLoading.value = true
            try {
                val page = catalogProvider.fetchPlaylists(platform, tagValue, page = nextPage, limit = 24)
                val seen = _discoverPlaylists.value.map { it.id }.toSet()
                _discoverPlaylists.value = _discoverPlaylists.value + page.playlists.filterNot { it.id in seen }
                _discoverPage.value = nextPage
                _discoverHasMore.value = page.hasMore
            } finally {
                _discoverLoading.value = false
            }
        }
    }

    fun openRemotePlaylist(playlist: RemotePlaylist) {
        detailJob?.cancel()
        _selectedRemotePlaylist.value = RemotePlaylistDetail(playlist, emptyList())
        detailJob = viewModelScope.launch {
            _remotePlaylistLoading.value = true
            try {
                val detail = catalogProvider.fetchPlaylistDetail(playlist)
                _selectedRemotePlaylist.value = detail
            } finally {
                _remotePlaylistLoading.value = false
            }
        }
    }

    fun closeRemotePlaylist() {
        detailJob?.cancel()
        _remotePlaylistLoading.value = false
        _selectedRemotePlaylist.value = null
    }

    fun importRemotePlaylist(detail: RemotePlaylistDetail, autoSync: Boolean = true, onImported: (Playlist) -> Unit = {}) {
        viewModelScope.launch {
            if (_playlistSyncBusy.value) return@launch
            _playlistSyncBusy.value = true
            try {
                val saved = store.importOrUpdateRemotePlaylist(detail, shareUrl = null, autoSync = autoSync)
                onImported(saved)
            } catch (error: IOException) {
                _error.value = error.message ?: "导入远端歌单失败"
            } finally {
                _playlistSyncBusy.value = false
            }
        }
    }

    fun importPlaylistFromShareInput(
        input: String,
        preferredPlatform: String? = null,
        autoSync: Boolean = true,
        onImported: (Playlist) -> Unit = {},
    ) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            if (_playlistSyncBusy.value) return@launch
            _playlistSyncBusy.value = true
            try {
                val resolved = catalogProvider.resolveAndFetchPlaylist(trimmed, preferredPlatform)
                if (resolved == null) {
                    _error.value = "未能从链接或编号识别有效歌单，请检查输入格式。"
                } else {
                    val (detail, shareUrl) = resolved
                    val saved = store.importOrUpdateRemotePlaylist(detail, shareUrl = shareUrl, autoSync = autoSync)
                    _selectedRemotePlaylist.value = detail
                    onImported(saved)
                }
            } catch (error: IOException) {
                _error.value = error.message ?: "导入歌单失败"
            } finally {
                _playlistSyncBusy.value = false
            }
        }
    }

    fun syncRemotePlaylist(playlist: Playlist) {
        val sourceKey = playlist.remoteSourceKey ?: return
        val remoteId = playlist.remotePlaylistId ?: return
        viewModelScope.launch {
            if (_playlistSyncBusy.value) return@launch
            _playlistSyncBusy.value = true
            try {
                val detail = catalogProvider.fetchPlaylistDetail(
                    RemotePlaylist(
                        remoteId = remoteId,
                        sourceKey = sourceKey,
                        title = playlist.name,
                        descriptionText = playlist.descriptionText,
                        coverUrl = playlist.artworkUrl,
                    ),
                )
                if (detail.tracks.isEmpty()) {
                    _error.value = "同步失败或远端歌单暂无曲目，已保留本地缓存曲目。"
                } else {
                    store.importOrUpdateRemotePlaylist(
                        detail = detail,
                        shareUrl = playlist.remoteShareUrl,
                        autoSync = playlist.autoSync,
                    )
                }
            } catch (error: IOException) {
                _error.value = error.message ?: "同步远端歌单失败"
            } finally {
                _playlistSyncBusy.value = false
            }
        }
    }

    fun syncAllAutoSyncPlaylists() {
        viewModelScope.launch {
            if (_playlistSyncBusy.value) return@launch
            _playlistSyncBusy.value = true
            try {
                val targets = store.getAutoSyncPlaylists()
                for (playlist in targets) {
                    val sourceKey = playlist.remoteSourceKey ?: continue
                    val remoteId = playlist.remotePlaylistId ?: continue
                    val detail = catalogProvider.fetchPlaylistDetail(
                        RemotePlaylist(remoteId = remoteId, sourceKey = sourceKey, title = playlist.name),
                    )
                    if (detail.tracks.isNotEmpty()) {
                        store.importOrUpdateRemotePlaylist(
                            detail = detail,
                            shareUrl = playlist.remoteShareUrl,
                            autoSync = true,
                        )
                    }
                }
            } finally {
                _playlistSyncBusy.value = false
            }
        }
    }

    fun setTheme(themeId: SonoraThemeId) {
        viewModelScope.launch { store.setTheme(themeId) }
    }

    fun setCacheEnabled(enabled: Boolean) {
        viewModelScope.launch {
            store.setPlaybackCacheConfig(cacheConfig.value.copy(enabled = enabled))
        }
    }

    fun setPreferredQuality(quality: AudioQuality) {
        viewModelScope.launch {
            store.setQualityPreference(qualityPreference.value.copy(preferredQuality = quality))
        }
    }

    fun setAllowQualityFallback(allow: Boolean) {
        viewModelScope.launch {
            store.setQualityPreference(qualityPreference.value.copy(allowAutomaticFallback = allow))
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun setEqualizerEnabled(enabled: Boolean) {
        val next = equalizerState.value.copy(enabled = enabled)
        playbackHub.applyEqualizerState(next)
        viewModelScope.launch { store.setEqualizerState(next) }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun applyEqualizerPreset(preset: EqualizerPreset) {
        val next = equalizerState.value.copy(
            presetId = preset.id,
            bandGainsDb = preset.gainsDb,
        )
        playbackHub.applyEqualizerState(next)
        viewModelScope.launch { store.setEqualizerState(next) }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun setEqualizerBandGain(bandIndex: Int, gainDb: Float) {
        val current = equalizerState.value
        val gains = current.bandGainsDb.toMutableList()
        if (bandIndex !in gains.indices) return
        gains[bandIndex] = gainDb.coerceIn(-12f, 12f)
        val next = current.copy(
            presetId = "custom",
            bandGainsDb = gains,
        )
        playbackHub.applyEqualizerState(next)
        viewModelScope.launch { store.setEqualizerState(next) }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun setEqualizerPreamp(preampDb: Float) {
        val next = equalizerState.value.copy(preampDb = preampDb.coerceIn(-12f, 12f))
        playbackHub.applyEqualizerState(next)
        viewModelScope.launch { store.setEqualizerState(next) }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun refreshCacheUsage() {
        viewModelScope.launch {
            _cacheUsageBytes.value = playbackHub.cacheManager.currentUsageBytes()
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun clearPlaybackCache() {
        viewModelScope.launch {
            _cacheUsageBytes.value = playbackHub.cacheManager.clearCache()
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun prepareQueueForPlayback(tracks: Collection<Track>) {
        playbackHub.registerTracks(tracks)
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    suspend fun loadRestoredQueue(): Pair<PlaybackRestorationSnapshot, List<Track>>? {
        val snapshot = PlaybackRestoration.load(store) ?: return null
        val tracks = PlaybackRestoration.resolveTracks(store, snapshot, qualityPreference.value)
        if (tracks.isEmpty()) return null
        playbackHub.registerTracks(tracks)
        return snapshot to tracks
    }

    fun saveRestorationSnapshot(snapshot: PlaybackRestorationSnapshot) {
        viewModelScope.launch {
            PlaybackRestoration.save(store, snapshot)
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun switchTrackQuality(
        track: Track,
        targetQuality: AudioQuality,
        currentPositionMs: Long,
        wasPlaying: Boolean,
        onApply: suspend (ResolvedAudioStream, Long, Boolean) -> Unit,
    ) {
        viewModelScope.launch {
            try {
                playbackHub.qualitySwitchCoordinator.switchQuality(
                    track = track,
                    targetQuality = targetQuality,
                    allowFallback = qualityPreference.value.allowAutomaticFallback,
                    currentPositionMs = currentPositionMs,
                    wasPlaying = wasPlaying,
                    onApply = onApply,
                )
            } catch (error: PluginException) {
                _error.value = error.message ?: "音质切换失败"
            } catch (error: IOException) {
                _error.value = error.message ?: "音质切换网络异常"
            }
        }
    }

    fun importPluginFromUri(uri: Uri) {
        runPluginAction("导入本地插件失败") {
            pluginManager.installPluginFromUri(app, uri)
        }
    }

    fun importPluginFromUrl(url: String) {
        val clean = url.trim()
        if (clean.isEmpty()) return
        runPluginAction("从链接导入插件失败") {
            when (val outcome = pluginManager.installPluginFromUrl(clean)) {
                is PluginRemoteUpdateOutcome.WebPageRequired -> {
                    _pendingWebUpdateUrl.value = outcome.url
                }
                is PluginRemoteUpdateOutcome.UpdatedInPlace -> Unit
            }
        }
    }

    fun installSamplePlugins() {
        runPluginAction("导入示例插件失败") {
            pluginManager.installBundledSamplePlugins(app)
        }
    }

    fun setPluginEnabled(pluginId: String, enabled: Boolean) {
        runPluginAction("切换插件状态失败") {
            pluginManager.setEnabled(pluginId, enabled)
        }
    }

    fun setPrimaryPlugin(pluginId: String) {
        runPluginAction("切换主音源失败") {
            pluginManager.setPrimaryStreamSource(pluginId)
        }
    }

    fun removePlugin(pluginId: String) {
        runPluginAction("卸载插件失败") {
            pluginManager.removePlugin(pluginId)
        }
    }

    fun updatePluginInPlace(pluginId: String, url: String) {
        val clean = url.trim()
        if (clean.isEmpty()) return
        runPluginAction("更新插件失败") {
            when (val outcome = pluginManager.updatePluginInPlace(pluginId, clean)) {
                is PluginRemoteUpdateOutcome.WebPageRequired -> {
                    _pendingWebUpdateUrl.value = outcome.url
                }
                is PluginRemoteUpdateOutcome.UpdatedInPlace -> Unit
            }
        }
    }

    fun dismissUpdateAlert(pluginId: String) {
        pluginManager.dismissUpdateAlert(pluginId)
    }

    fun dismissPendingWebUpdate() {
        _pendingWebUpdateUrl.value = null
    }

    suspend fun loadPluginLogs(pluginId: String): List<PluginDiagnosticLog> =
        pluginManager.logsForPlugin(pluginId)

    suspend fun searchCatalogPlugins(query: String, page: Int = 1, limit: Int = 25): List<SearchResultPage> =
        pluginManager.searchCatalogPlugins(query, page, limit)

    suspend fun loadLyrics(track: Track): LyricDocument =
        app.lyricsCoordinator.loadLyrics(track)

    fun findTrackById(trackId: String): Track? =
        playbackHub.lookupTrackSync(trackId) ?: allTracks.value.firstOrNull { it.id == trackId }

    fun effectiveArtworkUrl(track: Track): String? =
        track.artworkPath ?: ImageUrlNormalizer.normalizeImageUrl(track.artworkUrl) ?: _resolvedCoverUrls.value[track.id]

    fun ensureTrackCover(track: Track) {
        if (!track.isRemote || !track.artworkPath.isNullOrBlank() || !track.artworkUrl.isNullOrBlank()) return
        if (_resolvedCoverUrls.value.containsKey(track.id)) return
        if (!coverRequestsInFlight.add(track.id)) return
        viewModelScope.launch {
            try {
                val fetched = coverSemaphore.withPermit {
                    catalogProvider.fetchCoverUrl(track)
                }
                val normalized = ImageUrlNormalizer.normalizeImageUrl(fetched)
                if (normalized != null) {
                    _resolvedCoverUrls.update { current ->
                        if (current[track.id] == normalized) current else current + (track.id to normalized)
                    }
                    playbackHub.registerTracks(listOf(track.copy(artworkUrl = normalized)))
                }
            } catch (_: Exception) {
                // Best-effort cover lookup; will be retried on subsequent views if still absent.
            } finally {
                coverRequestsInFlight.remove(track.id)
            }
        }
    }

    private fun runPluginAction(fallbackMessage: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            if (_pluginBusy.value) return@launch
            _pluginBusy.value = true
            try {
                block()
            } catch (error: PluginException) {
                _error.value = error.message ?: fallbackMessage
            } catch (error: IOException) {
                _error.value = error.message ?: fallbackMessage
            } catch (error: SecurityException) {
                _error.value = error.message ?: "无权限读取所选插件文件"
            } catch (error: IllegalArgumentException) {
                _error.value = error.message ?: fallbackMessage
            } finally {
                _pluginBusy.value = false
            }
        }
    }

    fun clearError() {
        _error.value = null
    }

    fun reportError(message: String) {
        _error.value = message
    }
}

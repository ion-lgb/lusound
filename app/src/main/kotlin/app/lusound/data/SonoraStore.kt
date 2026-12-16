package app.lusound.data

import androidx.room.withTransaction
import app.lusound.core.model.EqualizerState
import app.lusound.core.model.InstalledPluginRecord
import app.lusound.core.model.PlayHistoryEntry
import app.lusound.core.model.PlaybackCacheConfig
import app.lusound.core.model.Playlist
import app.lusound.core.model.QualityPreference
import app.lusound.core.model.RemotePlaylistDetail
import app.lusound.core.model.SonoraThemeId
import app.lusound.core.model.Track
import app.lusound.core.model.WatchedFolder
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString

/** High-level repository wrapping [SonoraDatabase] DAOs and transactional invariants. */
class SonoraStore(val db: SonoraDatabase) {
    fun observeTracks(): Flow<List<Track>> =
        db.tracks().observeAll().map { list -> list.map { it.toDomain() } }

    suspend fun getAllTracks(): List<Track> =
        db.tracks().getAll().map { it.toDomain() }

    suspend fun upsertTracks(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        tracks.chunked(500).forEach { chunk ->
            db.tracks().upsertAll(chunk.map { it.toEntity() })
        }
    }

    suspend fun deleteTracks(trackIds: List<String>) {
        if (trackIds.isEmpty()) return
        trackIds.chunked(500).forEach { chunk ->
            db.tracks().deleteByIds(chunk)
        }
    }

    suspend fun setFavorite(trackId: String, favorite: Boolean) {
        db.tracks().setFavorite(trackId, favorite)
    }

    suspend fun searchTracks(query: String, limit: Int = 200): List<Track> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val ftsTokens = buildFtsPrefixQuery(trimmed)
        val results = if (ftsTokens != null) {
            runCatching { db.tracks().searchFts(ftsTokens, limit) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        return if (results.isNotEmpty()) {
            results.map { it.toDomain() }
        } else {
            db.tracks().searchLike(trimmed, limit).map { it.toDomain() }
        }
    }

    fun observePlaylists(): Flow<List<Playlist>> =
        db.playlists().observeAllWithCounts().map { rows -> rows.map { it.toDomain() } }

    suspend fun savePlaylist(playlist: Playlist) {
        db.playlists().upsert(playlist.toEntity())
    }

    suspend fun replacePlaylistTracks(playlist: Playlist, tracks: List<Track>, nowMs: Long = System.currentTimeMillis()) {
        db.withTransaction {
            tracks.chunked(500).forEach { chunk ->
                db.tracks().upsertAll(chunk.map { it.toEntity() })
            }
            db.playlists().upsert(playlist.copy(updatedAtMs = nowMs).toEntity())
            db.playlists().clearItems(playlist.id)
            val items = tracks.mapIndexed { index, track ->
                PlaylistItemEntity(
                    itemId = UUID.randomUUID().toString(),
                    playlistId = playlist.id,
                    trackId = track.id,
                    sortOrder = index,
                    addedAtMs = nowMs,
                )
            }
            items.chunked(500).forEach { chunk ->
                db.playlists().insertItems(chunk)
            }
        }
    }

    suspend fun reorderPlaylistItems(playlistId: String, from: Int, to: Int) {
        db.withTransaction {
            val current = db.playlists().getItems(playlistId).toMutableList()
            if (from !in current.indices || to !in current.indices) return@withTransaction
            val moved = current.removeAt(from)
            current.add(to, moved)
            val renumbered = current.mapIndexed { index, item -> item.copy(sortOrder = index) }
            db.playlists().clearItems(playlistId)
            db.playlists().insertItems(renumbered)
        }
    }

    suspend fun deletePlaylist(playlistId: String) {
        db.playlists().deleteById(playlistId)
    }

    fun observePlaylistTracks(playlistId: String): Flow<List<Track>> =
        combine(
            db.playlists().observeItems(playlistId),
            db.tracks().observeAll(),
        ) { items, allTracks ->
            val byId = allTracks.associateBy({ it.id }, { it.toDomain() })
            items.mapNotNull { item -> byId[item.trackId] }
        }

    suspend fun getPlaylistTracks(playlistId: String): List<Track> {
        val items = db.playlists().getItems(playlistId)
        if (items.isEmpty()) return emptyList()
        val ids = items.map { it.trackId }.distinct()
        val loaded = ids.chunked(500).flatMap { chunk -> db.tracks().getByIds(chunk) }
            .associateBy({ it.id }, { it.toDomain() })
        return items.mapNotNull { item -> loaded[item.trackId] }
    }

    suspend fun importOrUpdateRemotePlaylist(
        detail: RemotePlaylistDetail,
        shareUrl: String?,
        autoSync: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Playlist = db.withTransaction {
        val existing = db.playlists().findByRemote(detail.playlist.sourceKey, detail.playlist.remoteId)
        val playlistId = existing?.id ?: UUID.randomUUID().toString()
        val playlist = Playlist(
            id = playlistId,
            name = detail.playlist.title.ifEmpty { existing?.name ?: "未命名歌单" },
            descriptionText = detail.playlist.descriptionText.ifEmpty { existing?.descriptionText.orEmpty() },
            artworkPath = existing?.artworkPath,
            artworkUrl = detail.playlist.coverUrl ?: existing?.artworkUrl,
            isSystem = existing?.isSystem ?: false,
            createdAtMs = existing?.createdAtMs ?: nowMs,
            updatedAtMs = nowMs,
            trackCount = detail.tracks.size,
            remoteSourceKey = detail.playlist.sourceKey,
            remotePlaylistId = detail.playlist.remoteId,
            remoteShareUrl = shareUrl ?: existing?.remoteShareUrl,
            autoSync = autoSync,
            lastSyncedAtMs = nowMs,
        )

        val existingFavIds = detail.tracks
            .map { it.id }
            .distinct()
            .chunked(500)
            .flatMap { chunk -> db.tracks().getByIds(chunk) }
            .filter { it.isFavorite }
            .map { it.id }
            .toSet()

        val preservedTracks = detail.tracks.map { track ->
            if (track.id in existingFavIds && !track.isFavorite) {
                track.copy(isFavorite = true)
            } else {
                track
            }
        }
        replacePlaylistTracks(playlist, preservedTracks, nowMs)
        playlist
    }

    suspend fun getAutoSyncPlaylists(): List<Playlist> =
        observePlaylists().first().filter { it.isRemoteSynced && it.autoSync }

    fun observeWatchedFolders(): Flow<List<WatchedFolder>> =
        db.watchedFolders().observeAll().map { list -> list.map { it.toDomain() } }

    suspend fun getWatchedFolders(): List<WatchedFolder> =
        db.watchedFolders().getAll().map { it.toDomain() }

    suspend fun upsertWatchedFolder(folder: WatchedFolder) {
        db.watchedFolders().upsert(folder.toEntity())
    }

    suspend fun upsertWatchedFolders(folders: List<WatchedFolder>) {
        if (folders.isEmpty()) return
        db.watchedFolders().upsertAll(folders.map { it.toEntity() })
    }

    suspend fun deleteWatchedFolder(treeUri: String) {
        db.watchedFolders().deleteByTreeUri(treeUri)
    }

    fun observePlugins(): Flow<List<InstalledPluginRecord>> =
        db.plugins().observeAll().map { list -> list.map { it.toDomain() } }

    suspend fun savePlugin(record: InstalledPluginRecord) {
        db.plugins().upsert(record.toEntity())
    }

    suspend fun setPluginEnabled(pluginId: String, enabled: Boolean) {
        db.plugins().setEnabled(pluginId, enabled)
    }

    suspend fun setPrimaryStreamSource(pluginId: String) {
        db.plugins().setPrimaryStreamSource(pluginId)
    }

    suspend fun deletePlugin(pluginId: String) {
        db.plugins().deleteById(pluginId)
    }

    fun observePlayHistory(limit: Int = 200): Flow<List<PlayHistoryEntry>> =
        combine(
            db.playHistory().observeRecent(limit),
            db.tracks().observeAll(),
        ) { history, tracks ->
            val byId = tracks.associateBy({ it.id }, { it.toDomain() })
            history.map { it.toDomain(track = byId[it.trackId]) }
        }

    suspend fun recordPlayHistory(track: Track, playedAtMs: Long = System.currentTimeMillis()) {
        db.withTransaction {
            db.tracks().upsertAll(listOf(track.toEntity()))
            db.playHistory().insert(
                PlayHistoryEntity(
                    id = UUID.randomUUID().toString(),
                    trackId = track.id,
                    playedAtMs = playedAtMs,
                ),
            )
            db.playHistory().trimToLimit(MAX_HISTORY_ENTRIES)
        }
    }

    suspend fun clearPlayHistory() {
        db.playHistory().clearAll()
    }

    fun observeTheme(): Flow<SonoraThemeId> =
        db.settings().observeValue(KEY_THEME_ID).map { SonoraThemeId.fromRawValue(it) }

    suspend fun setTheme(themeId: SonoraThemeId) {
        db.settings().upsert(AppSettingEntity(KEY_THEME_ID, themeId.rawValue))
    }

    fun observeQualityPreference(): Flow<QualityPreference> =
        db.settings().observeValue(KEY_QUALITY_PREF).map { raw ->
            raw?.let { runCatching { SonoraJson.decodeFromString<QualityPreference>(it) }.getOrNull() }
                ?: QualityPreference()
        }

    suspend fun setQualityPreference(preference: QualityPreference) {
        db.settings().upsert(AppSettingEntity(KEY_QUALITY_PREF, SonoraJson.encodeToString(preference)))
    }

    fun observeEqualizerState(): Flow<EqualizerState> =
        db.settings().observeValue(KEY_EQUALIZER_STATE).map { raw ->
            raw?.let { runCatching { SonoraJson.decodeFromString<EqualizerState>(it) }.getOrNull() }
                ?: EqualizerState()
        }

    suspend fun setEqualizerState(state: EqualizerState) {
        db.settings().upsert(AppSettingEntity(KEY_EQUALIZER_STATE, SonoraJson.encodeToString(state)))
    }

    fun observePlaybackCacheConfig(): Flow<PlaybackCacheConfig> =
        db.settings().observeValue(KEY_PLAYBACK_CACHE_CONFIG).map { raw ->
            raw?.let { runCatching { SonoraJson.decodeFromString<PlaybackCacheConfig>(it) }.getOrNull() }
                ?: PlaybackCacheConfig()
        }

    suspend fun setPlaybackCacheConfig(config: PlaybackCacheConfig) {
        db.settings().upsert(AppSettingEntity(KEY_PLAYBACK_CACHE_CONFIG, SonoraJson.encodeToString(config)))
    }

    suspend fun getSetting(key: String): String? = db.settings().getValue(key)

    suspend fun setSetting(key: String, value: String) {
        db.settings().upsert(AppSettingEntity(key, value))
    }

    companion object {
        const val MAX_HISTORY_ENTRIES: Int = 500
        const val KEY_THEME_ID: String = "theme_id"
        const val KEY_QUALITY_PREF: String = "quality_preference"
        const val KEY_EQUALIZER_STATE: String = "equalizer_state"
        const val KEY_PLAYBACK_CACHE_CONFIG: String = "playback_cache_config"
        const val KEY_LEGACY_UPGRADE_COMPLETED: String = "legacy_upgrade_v1_completed"

        internal fun buildFtsPrefixQuery(rawQuery: String): String? {
            val tokens = rawQuery.trim()
                .split(Regex("\\s+"))
                .map { token -> token.replace(Regex("[\"*():^]"), "").trim() }
                .filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return null
            return tokens.joinToString(" ") { "$it*" }
        }
    }
}

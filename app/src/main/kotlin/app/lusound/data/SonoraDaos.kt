package app.lusound.data

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

data class PlaylistCountRow(
    @Embedded val playlist: PlaylistEntity,
    val trackCount: Int,
)

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks ORDER BY date_added DESC")
    fun observeAll(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks ORDER BY date_added DESC")
    suspend fun getAll(): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<TrackEntity>

    @Upsert
    suspend fun upsertAll(tracks: List<TrackEntity>)

    @Query("DELETE FROM tracks WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("UPDATE tracks SET is_favorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: String, favorite: Boolean)

    @Query(
        """
        SELECT tracks.* FROM tracks
        JOIN tracks_fts ON tracks.rowid = tracks_fts.rowid
        WHERE tracks_fts MATCH :ftsQuery
        ORDER BY tracks.date_added DESC
        LIMIT :limit
        """,
    )
    suspend fun searchFts(ftsQuery: String, limit: Int = 200): List<TrackEntity>

    @Query(
        """
        SELECT * FROM tracks
        WHERE title LIKE '%' || :likeQuery || '%'
           OR artist LIKE '%' || :likeQuery || '%'
           OR album LIKE '%' || :likeQuery || '%'
           OR genre LIKE '%' || :likeQuery || '%'
        ORDER BY date_added DESC
        LIMIT :limit
        """,
    )
    suspend fun searchLike(likeQuery: String, limit: Int = 200): List<TrackEntity>
}

@Dao
interface PlaylistDao {
    @Query(
        """
        SELECT playlists.*, COUNT(playlist_items.item_id) AS trackCount
        FROM playlists
        LEFT JOIN playlist_items ON playlist_items.playlist_id = playlists.id
        GROUP BY playlists.id
        ORDER BY playlists.updated_at DESC
        """,
    )
    fun observeAllWithCounts(): Flow<List<PlaylistCountRow>>

    @Query("SELECT * FROM playlists WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): PlaylistEntity?

    @Query(
        """
        SELECT * FROM playlists
        WHERE remote_source_key = :sourceKey AND remote_playlist_id = :remoteId
        LIMIT 1
        """,
    )
    suspend fun findByRemote(sourceKey: String, remoteId: String): PlaylistEntity?

    @Upsert
    suspend fun upsert(playlist: PlaylistEntity)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT * FROM playlist_items WHERE playlist_id = :playlistId ORDER BY sort_order ASC")
    fun observeItems(playlistId: String): Flow<List<PlaylistItemEntity>>

    @Query("SELECT * FROM playlist_items WHERE playlist_id = :playlistId ORDER BY sort_order ASC")
    suspend fun getItems(playlistId: String): List<PlaylistItemEntity>

    @Query("DELETE FROM playlist_items WHERE playlist_id = :playlistId")
    suspend fun clearItems(playlistId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItems(items: List<PlaylistItemEntity>)

    @Query("DELETE FROM playlist_items WHERE item_id = :itemId")
    suspend fun deleteItem(itemId: String)

    @Query("UPDATE playlist_items SET track_id = :keeperTrackId WHERE track_id = :hiddenTrackId")
    suspend fun retargetTrackReferences(hiddenTrackId: String, keeperTrackId: String)
}

@Dao
interface WatchedFolderDao {
    @Query("SELECT * FROM watched_folders ORDER BY display_name COLLATE NOCASE ASC")
    fun observeAll(): Flow<List<WatchedFolderEntity>>

    @Query("SELECT * FROM watched_folders ORDER BY display_name COLLATE NOCASE ASC")
    suspend fun getAll(): List<WatchedFolderEntity>

    @Query("SELECT * FROM watched_folders WHERE tree_uri = :treeUri LIMIT 1")
    suspend fun getByTreeUri(treeUri: String): WatchedFolderEntity?

    @Upsert
    suspend fun upsert(folder: WatchedFolderEntity)

    @Upsert
    suspend fun upsertAll(folders: List<WatchedFolderEntity>)

    @Query("DELETE FROM watched_folders WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM watched_folders WHERE tree_uri = :treeUri")
    suspend fun deleteByTreeUri(treeUri: String)

    @Query("UPDATE watched_folders SET last_scanned_at = :scannedAtMs, track_count = :trackCount WHERE tree_uri = :treeUri")
    suspend fun updateScanStats(treeUri: String, scannedAtMs: Long, trackCount: Int)
}

@Dao
interface PluginDao {
    @Query("SELECT * FROM installed_plugins ORDER BY installed_at DESC")
    fun observeAll(): Flow<List<InstalledPluginEntity>>

    @Query("SELECT * FROM installed_plugins ORDER BY installed_at DESC")
    suspend fun getAll(): List<InstalledPluginEntity>

    @Query("SELECT * FROM installed_plugins WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): InstalledPluginEntity?

    @Upsert
    suspend fun upsert(plugin: InstalledPluginEntity)

    @Query("DELETE FROM installed_plugins WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("UPDATE installed_plugins SET is_enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("UPDATE installed_plugins SET is_primary_stream_source = CASE WHEN id = :id THEN 1 ELSE 0 END")
    suspend fun setPrimaryStreamSource(id: String)

    @Query("UPDATE installed_plugins SET last_error = :error WHERE id = :id")
    suspend fun setLastError(id: String, error: String?)
}

@Dao
interface PlayHistoryDao {
    @Query("SELECT * FROM play_history ORDER BY played_at DESC LIMIT :limit")
    fun observeRecent(limit: Int = 200): Flow<List<PlayHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: PlayHistoryEntity)

    @Query("DELETE FROM play_history")
    suspend fun clearAll()

    @Query(
        """
        DELETE FROM play_history
        WHERE id NOT IN (SELECT id FROM play_history ORDER BY played_at DESC LIMIT :keepLimit)
        """,
    )
    suspend fun trimToLimit(keepLimit: Int)
}

@Dao
interface SettingsDao {
    @Query("SELECT value FROM app_settings WHERE `key` = :key LIMIT 1")
    fun observeValue(key: String): Flow<String?>

    @Query("SELECT value FROM app_settings WHERE `key` = :key LIMIT 1")
    suspend fun getValue(key: String): String?

    @Upsert
    suspend fun upsert(setting: AppSettingEntity)

    @Query("DELETE FROM app_settings WHERE `key` = :key")
    suspend fun deleteKey(key: String)
}

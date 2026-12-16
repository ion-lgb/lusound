package app.lusound.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "tracks",
    indices = [
        Index(value = ["file_uri"]),
        Index(value = ["cue_file_uri"]),
        Index(value = ["album", "album_artist"]),
        Index(value = ["artist"]),
        Index(value = ["date_added"]),
        Index(value = ["is_favorite"]),
        Index(value = ["identity_key"]),
        Index(value = ["origin_kind", "origin_ref"]),
    ],
)
data class TrackEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "artist")
    val artist: String,
    @ColumnInfo(name = "album")
    val album: String,
    @ColumnInfo(name = "album_artist")
    val albumArtist: String,
    @ColumnInfo(name = "genre")
    val genre: String,
    @ColumnInfo(name = "year")
    val year: Int?,
    @ColumnInfo(name = "track_number")
    val trackNumber: Int?,
    @ColumnInfo(name = "disc_number")
    val discNumber: Int?,
    @ColumnInfo(name = "duration", defaultValue = "0.0")
    val durationSec: Double,
    @ColumnInfo(name = "source_kind")
    val sourceKind: String,
    @ColumnInfo(name = "source_key")
    val sourceKey: String,
    @ColumnInfo(name = "remote_id")
    val remoteId: String?,
    @ColumnInfo(name = "file_uri")
    val fileUri: String?,
    @ColumnInfo(name = "cue_file_uri")
    val cueFileUri: String?,
    @ColumnInfo(name = "cue_start_time")
    val cueStartTimeSec: Double?,
    @ColumnInfo(name = "cue_end_time")
    val cueEndTimeSec: Double?,
    @ColumnInfo(name = "file_modified_at")
    val fileModifiedAtMs: Long?,
    @ColumnInfo(name = "file_size")
    val fileSize: Long?,
    @ColumnInfo(name = "artwork_path")
    val artworkPath: String?,
    @ColumnInfo(name = "artwork_url")
    val artworkUrl: String?,
    @ColumnInfo(name = "embedded_lyrics")
    val embeddedLyrics: String?,
    @ColumnInfo(name = "codec")
    val codec: String?,
    @ColumnInfo(name = "sample_rate")
    val sampleRate: Int?,
    @ColumnInfo(name = "bit_depth")
    val bitDepth: Int?,
    @ColumnInfo(name = "bitrate_kbps")
    val bitrateKbps: Int?,
    @ColumnInfo(name = "available_qualities", defaultValue = "'[]'")
    val availableQualitiesJson: String,
    @ColumnInfo(name = "date_added")
    val dateAddedMs: Long,
    @ColumnInfo(name = "is_favorite", defaultValue = "0")
    val isFavorite: Boolean,
    @ColumnInfo(name = "extra_metadata", defaultValue = "'{}'")
    val extraMetadataJson: String,
    @ColumnInfo(name = "origin_kind")
    val originKind: String?,
    @ColumnInfo(name = "origin_ref")
    val originRef: String?,
    @ColumnInfo(name = "identity_key")
    val identityKey: String?,
)

@Entity(tableName = "tracks_fts")
@Fts4(contentEntity = TrackEntity::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
data class TrackFtsEntity(
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "artist")
    val artist: String,
    @ColumnInfo(name = "album")
    val album: String,
    @ColumnInfo(name = "genre")
    val genre: String,
)

@Entity(
    tableName = "playlists",
    indices = [
        Index(value = ["remote_source_key", "remote_playlist_id"]),
    ],
)
data class PlaylistEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "description_text", defaultValue = "''")
    val descriptionText: String,
    @ColumnInfo(name = "artwork_path")
    val artworkPath: String?,
    @ColumnInfo(name = "artwork_url")
    val artworkUrl: String?,
    @ColumnInfo(name = "is_system", defaultValue = "0")
    val isSystem: Boolean,
    @ColumnInfo(name = "created_at")
    val createdAtMs: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAtMs: Long,
    @ColumnInfo(name = "remote_source_key")
    val remoteSourceKey: String?,
    @ColumnInfo(name = "remote_playlist_id")
    val remotePlaylistId: String?,
    @ColumnInfo(name = "remote_share_url")
    val remoteShareUrl: String?,
    @ColumnInfo(name = "auto_sync", defaultValue = "0")
    val autoSync: Boolean,
    @ColumnInfo(name = "last_synced_at")
    val lastSyncedAtMs: Long?,
)

@Entity(
    tableName = "playlist_items",
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlist_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["track_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["playlist_id", "sort_order"]),
        Index(value = ["track_id"]),
    ],
)
data class PlaylistItemEntity(
    @PrimaryKey
    @ColumnInfo(name = "item_id")
    val itemId: String,
    @ColumnInfo(name = "playlist_id")
    val playlistId: String,
    @ColumnInfo(name = "track_id")
    val trackId: String,
    @ColumnInfo(name = "sort_order")
    val sortOrder: Int,
    @ColumnInfo(name = "added_at")
    val addedAtMs: Long,
)

@Entity(
    tableName = "watched_folders",
    indices = [
        Index(value = ["tree_uri"], unique = true),
    ],
)
data class WatchedFolderEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "tree_uri")
    val treeUri: String,
    @ColumnInfo(name = "display_name")
    val displayName: String,
    @ColumnInfo(name = "last_scanned_at")
    val lastScannedAtMs: Long?,
    @ColumnInfo(name = "track_count", defaultValue = "0")
    val trackCount: Int,
)

@Entity(tableName = "installed_plugins")
data class InstalledPluginEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "kind")
    val kind: String,
    @ColumnInfo(name = "metadata_json")
    val metadataJson: String,
    @ColumnInfo(name = "file_path")
    val filePath: String,
    @ColumnInfo(name = "is_enabled", defaultValue = "1")
    val isEnabled: Boolean,
    @ColumnInfo(name = "is_primary_stream_source", defaultValue = "0")
    val isPrimaryStreamSource: Boolean,
    @ColumnInfo(name = "capabilities_json", defaultValue = "'[]'")
    val capabilitiesJson: String,
    @ColumnInfo(name = "installed_at")
    val installedAtMs: Long,
    @ColumnInfo(name = "last_error")
    val lastError: String?,
)

@Entity(
    tableName = "play_history",
    foreignKeys = [
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["track_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["played_at"]),
        Index(value = ["track_id"]),
    ],
)
data class PlayHistoryEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "track_id")
    val trackId: String,
    @ColumnInfo(name = "played_at")
    val playedAtMs: Long,
)

@Entity(tableName = "app_settings")
data class AppSettingEntity(
    @PrimaryKey
    @ColumnInfo(name = "key")
    val key: String,
    @ColumnInfo(name = "value")
    val value: String,
)

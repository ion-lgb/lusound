package app.lusound.core.model

import java.util.Locale
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
data class Playlist(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val descriptionText: String = "",
    val artworkPath: String? = null,
    val artworkUrl: String? = null,
    val isSystem: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = createdAtMs,
    val trackCount: Int = 0,
    val remoteSourceKey: String? = null,
    val remotePlaylistId: String? = null,
    val remoteShareUrl: String? = null,
    val autoSync: Boolean = false,
    val lastSyncedAtMs: Long? = null,
) {
    val isRemoteSynced: Boolean
        get() = !remoteSourceKey.isNullOrEmpty() && !remotePlaylistId.isNullOrEmpty()
}

@Serializable
data class WatchedFolder(
    val id: String = UUID.randomUUID().toString(),
    val treeUri: String,
    val displayName: String,
    val lastScannedAtMs: Long? = null,
    val trackCount: Int = 0,
)

@Serializable
enum class RepeatMode(val rawValue: String) {
    OFF("off"),
    ALL("all"),
    ONE("one");

    val next: RepeatMode
        get() = when (this) {
            OFF -> ALL
            ALL -> ONE
            ONE -> OFF
        }
}

@Serializable
enum class PlaybackState(val rawValue: String) {
    STOPPED("stopped"),
    LOADING("loading"),
    PLAYING("playing"),
    PAUSED("paused"),
    ERROR("error"),
}

@Serializable
enum class SonoraThemeId(val rawValue: String, val displayName: String, val subtitle: String) {
    SYSTEM("system", "跟随系统", "自动适配系统深浅外观"),
    LIGHT("light", "浅色", "始终使用浅色外观"),
    DARK("dark", "深色", "始终使用深色外观");

    companion object {
        fun fromRawValue(raw: String?): SonoraThemeId = when (raw) {
            "light", "porcelain_daylight" -> LIGHT
            "dark", "obsidian_studio", "dynamic_album_aura" -> DARK
            else -> SYSTEM
        }
    }
}

@Serializable
data class QualityPreference(
    val preferredQuality: AudioQuality = AudioQuality.LOSSLESS_FLAC,
    val allowAutomaticFallback: Boolean = true,
)

@Serializable
data class PlaybackCacheConfig(
    val enabled: Boolean = true,
    val maxSizeMb: Int = DEFAULT_MAX_SIZE_MB,
) {
    companion object {
        const val DEFAULT_MAX_SIZE_MB: Int = 256
    }
}

@Serializable
data class PlayHistoryEntry(
    val id: String = UUID.randomUUID().toString(),
    val trackId: String,
    val playedAtMs: Long = System.currentTimeMillis(),
    val track: Track? = null,
)

@Serializable
data class PlaylistTagOption(
    val id: String,
    val name: String,
    val value: String,
)

@Serializable
data class RemotePlaylist(
    val remoteId: String,
    val sourceKey: String,
    val title: String,
    val creator: String = "",
    val descriptionText: String = "",
    val coverUrl: String? = null,
    val playCountText: String = "",
    val trackCount: Int? = null,
    val id: String = "rpl:$sourceKey:$remoteId",
) {
    companion object {
        fun formatPlayCount(count: Long): String {
            if (count <= 0L) return ""
            if (count >= 100_000_000L) {
                return String.format(Locale.US, "%.1f亿", count / 100_000_000.0)
            }
            if (count >= 10_000L) {
                return String.format(Locale.US, "%.1f万", count / 10_000.0)
            }
            return count.toString()
        }
    }
}

@Serializable
data class RemotePlaylistPage(
    val playlists: List<RemotePlaylist>,
    val page: Int,
    val hasMore: Boolean,
    val sourceKey: String,
)

@Serializable
data class RemotePlaylistDetail(
    val playlist: RemotePlaylist,
    val tracks: List<Track>,
)

@Serializable
enum class EqualizerPreset(val id: String, val displayName: String, val gainsDb: List<Float>) {
    FLAT("flat", "平坦", listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
    POP("pop", "流行", listOf(-1.5f, 1.5f, 3.5f, 4f, 2f, -1f, -1.5f, 1f, 2.5f, 3f)),
    ROCK("rock", "摇滚", listOf(4.5f, 3.5f, 1.5f, -1f, -2f, 0.5f, 2.5f, 4f, 4.5f, 4f)),
    JAZZ("jazz", "爵士", listOf(3f, 2f, 1f, 2f, -1.5f, -1.5f, 0f, 1.5f, 3f, 3.5f)),
    CLASSICAL("classical", "古典", listOf(3.5f, 2.5f, 1.5f, 0f, -1f, 0f, 1.5f, 2.5f, 3f, 3.5f)),
    VOCAL("vocal", "人声", listOf(-2f, -1.5f, 0.5f, 3f, 4.5f, 4f, 2.5f, 1f, -0.5f, -1.5f)),
    BASS_BOOST("bass_boost", "低音增强", listOf(6f, 5f, 3.5f, 1.5f, 0f, 0f, 0f, 0f, 0f, 0f));

    companion object {
        val BAND_FREQUENCIES_HZ: List<Int> = listOf(32, 64, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    }
}

@Serializable
data class EqualizerState(
    val enabled: Boolean = false,
    val preampDb: Float = 0f,
    val presetId: String = EqualizerPreset.FLAT.id,
    val bandGainsDb: List<Float> = EqualizerPreset.FLAT.gainsDb,
)

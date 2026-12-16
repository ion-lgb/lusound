package app.lusound.playback

import app.lusound.core.model.QualityPreference
import app.lusound.core.model.RepeatMode
import app.lusound.core.model.Track
import app.lusound.data.SonoraStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class PlaybackRestorationSnapshot(
    val queueTrackIds: List<String> = emptyList(),
    val currentIndex: Int = 0,
    val positionMs: Long = 0L,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val shuffleEnabled: Boolean = false,
)

/**
 * Persists only logical track IDs, queue index, playback position, and repeat/shuffle state —
 * never resolved HTTP stream URLs.
 */
object PlaybackRestoration {
    const val SETTING_KEY: String = "playback_restoration_v1"
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(snapshot: PlaybackRestorationSnapshot): String =
        json.encodeToString(snapshot)

    fun decode(raw: String?): PlaybackRestorationSnapshot? {
        if (raw.isNullOrBlank()) return null
        return try {
            val parsed = json.decodeFromString<PlaybackRestorationSnapshot>(raw)
            if (parsed.queueTrackIds.isEmpty()) null else parsed
        } catch (_: SerializationException) {
            null
        }
    }

    suspend fun save(store: SonoraStore, snapshot: PlaybackRestorationSnapshot) {
        if (snapshot.queueTrackIds.isEmpty()) return
        store.setSetting(SETTING_KEY, encode(snapshot))
    }

    suspend fun load(store: SonoraStore): PlaybackRestorationSnapshot? =
        decode(store.getSetting(SETTING_KEY))

    suspend fun resolveTracks(
        store: SonoraStore,
        snapshot: PlaybackRestorationSnapshot,
        qualityPreference: QualityPreference = QualityPreference(),
    ): List<Track> {
        val uniqueIds = snapshot.queueTrackIds.distinct()
        if (uniqueIds.isEmpty()) return emptyList()
        val allById = uniqueIds.chunked(500)
            .flatMap { store.db.tracks().getByIds(it) }
        if (allById.isEmpty()) return emptyList()
        val allDomain = store.getAllTracks().associateBy { it.id }
        return snapshot.queueTrackIds.mapNotNull { id -> allDomain[id] }
    }
}

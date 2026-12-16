package app.lusound.core.contract

import app.lusound.core.model.AudioQuality
import app.lusound.core.model.ResolvedAudioStream
import app.lusound.core.model.Track

/** Contract for resolving playable stream descriptors for remote plugin tracks. */
interface AudioStreamResolver {
    val id: String
    val supportedSources: Map<String, List<AudioQuality>>

    fun canResolve(track: Track): Boolean
    fun availableQualities(forTrack: Track): List<AudioQuality>
    suspend fun resolveStream(
        forTrack: Track,
        preferredQuality: AudioQuality,
        allowFallback: Boolean,
    ): ResolvedAudioStream
}

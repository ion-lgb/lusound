package app.lusound.playback

import app.lusound.core.model.AudioQuality
import app.lusound.core.model.QualityPreference
import app.lusound.core.model.ResolvedAudioStream
import app.lusound.core.model.Track

/**
 * Coordinates live quality switching at the current playback position:
 * resolves and validates the requested quality stream *before* touching the active player, so a
 * failed switch leaves current audio playing uninterrupted.
 */
class QualitySwitchCoordinator(
    private val ephemeralStreams: EphemeralStreamMemoryCache,
    private val resolveStream: suspend (Track, QualityPreference) -> ResolvedAudioStream,
) {
    suspend fun switchQuality(
        track: Track,
        targetQuality: AudioQuality,
        allowFallback: Boolean,
        currentPositionMs: Long,
        wasPlaying: Boolean,
        onApply: suspend (ResolvedAudioStream, Long, Boolean) -> Unit,
    ): ResolvedAudioStream {
        val preference = QualityPreference(
            preferredQuality = targetQuality,
            allowAutomaticFallback = allowFallback,
        )
        val resolved = resolveStream(track, preference)
        ephemeralStreams.put(track.id, targetQuality, resolved)
        val safePositionMs = currentPositionMs.coerceAtLeast(0L)
        onApply(resolved, safePositionMs, wasPlaying)
        return resolved
    }
}

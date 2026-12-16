package app.lusound.core

import app.lusound.core.model.AudioFormatInfo
import app.lusound.core.model.AudioQuality
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioQualityTest {
    @Test
    fun lxKeyAliasesMapToExpectedTiers() {
        assertEquals(AudioQuality.STANDARD_128, AudioQuality.fromLxKey("sq"))
        assertEquals(AudioQuality.HIGH_320, AudioQuality.fromLxKey("HQ"))
        assertEquals(AudioQuality.LOSSLESS_FLAC, AudioQuality.fromLxKey("lossless"))
        assertEquals(AudioQuality.HI_RES_24BIT, AudioQuality.fromLxKey("flac_24bit"))
        assertEquals(AudioQuality.MASTER, AudioQuality.fromLxKey("jymaster"))
        assertEquals(AudioQuality.DSD, AudioQuality.fromLxKey("dsf"))
        assertNull(AudioQuality.fromLxKey("unknown"))
        assertEquals("flac24bit", AudioQuality.ORIGINAL.lxKey)
    }

    @Test
    fun fallbackSequenceMatchesUpstreamRules() {
        assertEquals(
            listOf(AudioQuality.HI_RES_24BIT, AudioQuality.LOSSLESS_FLAC, AudioQuality.STANDARD_128),
            AudioQuality.fallbackSequence(
                preferred = AudioQuality.HI_RES_24BIT,
                available = listOf(AudioQuality.STANDARD_128, AudioQuality.LOSSLESS_FLAC, AudioQuality.HI_RES_24BIT, AudioQuality.MASTER),
                allowFallback = true,
            ),
        )

        // When preferred and all lower tiers are absent, falls back upward to closest higher tier.
        assertEquals(
            listOf(AudioQuality.LOSSLESS_FLAC, AudioQuality.MASTER),
            AudioQuality.fallbackSequence(
                preferred = AudioQuality.STANDARD_128,
                available = listOf(AudioQuality.MASTER, AudioQuality.LOSSLESS_FLAC),
                allowFallback = true,
            ),
        )

        // Without fallback, returns empty when preferred is unavailable.
        assertEquals(
            emptyList<AudioQuality>(),
            AudioQuality.fallbackSequence(
                preferred = AudioQuality.MASTER,
                available = listOf(AudioQuality.HIGH_320, AudioQuality.LOSSLESS_FLAC),
                allowFallback = false,
            ),
        )
    }

    @Test
    fun audioFormatInfoAndTrackFormattingMatchUpstream() {
        val hiRes = AudioFormatInfo(codec = "flac", sampleRate = 96_000, bitDepth = 24, isLossless = true, isHiRes = true)
        assertEquals("96 kHz", hiRes.formattedSampleRate)
        assertEquals("Hi-Res Lossless", hiRes.formattedBadge)
        assertEquals("FLAC · 24-bit/96 kHz", hiRes.detailedLabel)

        val dsd = AudioFormatInfo(codec = "dsf", sampleRate = 5_644_800, bitDepth = 1, isLossless = true, isHiRes = true, isDSD = true)
        assertEquals("DSD128", dsd.formattedBadge)

        val track = Track(
            title = "Remote Song",
            sourceKind = TrackSourceKind.REMOTE_PLUGIN,
            sourceKey = "wy",
            availableQualities = listOf(AudioQuality.HIGH_320, AudioQuality.LOSSLESS_FLAC),
            durationSec = 245.9,
        )
        assertTrue(track.isRemote)
        assertFalse(AudioQuality.HIGH_320.isLossless)
        assertEquals("Lossless", track.primaryQualityBadge)
        assertEquals("4:05", track.displayDuration)
        assertEquals("1:01:05", Track.formatTime(3665.2))
    }
}

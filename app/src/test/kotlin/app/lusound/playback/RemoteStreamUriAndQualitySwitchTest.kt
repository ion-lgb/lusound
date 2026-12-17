package app.lusound.playback

import app.lusound.core.model.AudioQuality
import app.lusound.core.model.PluginException
import app.lusound.core.model.QualityPreference
import app.lusound.core.model.RepeatMode
import app.lusound.core.model.ResolvedAudioStream
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RemoteStreamUriAndQualitySwitchTest {
    @Test
    fun roundTripsRemoteStreamUriAndDerivesStableLogicalCacheKeys() {
        val track = Track(
            id = "remote:wy:12345",
            title = "Test Track",
            sourceKind = TrackSourceKind.REMOTE_PLUGIN,
            sourceKey = "wy",
            remoteId = "12345",
        )
        val pref = QualityPreference(preferredQuality = AudioQuality.HI_RES_24BIT, allowAutomaticFallback = false)
        val encoded = RemoteStreamUri.encode(track, pref)
        assertTrue(RemoteStreamUri.isRemoteStreamUri(encoded))

        val decoded = RemoteStreamUri.decode(encoded)
        assertNotNull(decoded)
        assertEquals("remote:wy:12345", decoded!!.trackId)
        assertEquals("wy", decoded.sourceKey)
        assertEquals("12345", decoded.remoteId)
        assertEquals(AudioQuality.HI_RES_24BIT, decoded.preferredQuality)
        assertFalse(decoded.allowFallback)
        assertEquals("sonora:wy:12345:flac24bit", decoded.logicalCacheKey)
        assertNotEquals(
            RemoteStreamUri.logicalCacheKey("wy", "12345", AudioQuality.LOSSLESS_FLAC),
            decoded.logicalCacheKey,
        )
        assertNull(RemoteStreamUri.decode("https://example.com/song.mp3"))
    }

    @Test
    fun qualitySwitchPreservesPositionAndLeavesActivePlaybackUntouchedOnFailure() = runBlocking {
        val track = Track(
            id = "remote:kw:888",
            title = "Switchable",
            sourceKind = TrackSourceKind.REMOTE_PLUGIN,
            sourceKey = "kw",
            remoteId = "888",
        )
        var nowMs = 1_000L
        val memoryCache = EphemeralStreamMemoryCache(ttlMs = 30_000L, clockMs = { nowMs })

        // 1. Failing resolver must not invoke onApply
        val failingCoordinator = QualitySwitchCoordinator(memoryCache) { _, pref ->
            throw PluginException.UnsupportedQuality(pref.preferredQuality, listOf(AudioQuality.HIGH_320))
        }
        var applied = false
        try {
            failingCoordinator.switchQuality(
                track = track,
                targetQuality = AudioQuality.MASTER,
                allowFallback = false,
                currentPositionMs = 45_120L,
                wasPlaying = true,
            ) { _, _, _ -> applied = true }
            fail("Expected UnsupportedQuality")
        } catch (_: PluginException.UnsupportedQuality) {
            assertFalse(applied)
        }

        // 2. Successful switch stores ephemeral stream and preserves position & play state
        val okStream = ResolvedAudioStream(
            url = "https://cdn.example.com/audio/888.flac?token=temp",
            headers = mapOf("Referer" to "https://kuwo.cn/"),
            quality = AudioQuality.LOSSLESS_FLAC,
            sourcePluginId = "plugin-1",
        )
        val okCoordinator = QualitySwitchCoordinator(memoryCache) { _, _ -> okStream }
        var capturedPos = -1L
        var capturedPlaying = false
        val returned = okCoordinator.switchQuality(
            track = track,
            targetQuality = AudioQuality.LOSSLESS_FLAC,
            allowFallback = true,
            currentPositionMs = 45_120L,
            wasPlaying = true,
        ) { _, pos, playing ->
            capturedPos = pos
            capturedPlaying = playing
        }
        assertEquals(okStream, returned)
        assertEquals(45_120L, capturedPos)
        assertTrue(capturedPlaying)
        assertEquals(okStream, memoryCache.consume(track.id, AudioQuality.LOSSLESS_FLAC))
        assertNull(memoryCache.consume(track.id, AudioQuality.LOSSLESS_FLAC))

        // 3. Expired cache entries are dropped
        memoryCache.put(track.id, AudioQuality.HIGH_320, okStream)
        nowMs += 40_000L
        assertNull(memoryCache.consume(track.id, AudioQuality.HIGH_320))
    }

    @Test
    fun restorationSnapshotEncodesOnlyLogicalIdsNeverStreamUrls() {
        val snapshot = PlaybackRestorationSnapshot(
            queueTrackIds = listOf("local:1", "remote:wy:2"),
            currentIndex = 1,
            positionMs = 67_500L,
            repeatMode = RepeatMode.ALL,
            shuffleEnabled = true,
        )
        val jsonText = PlaybackRestoration.encode(snapshot)
        assertFalse(jsonText.contains("http://"))
        assertFalse(jsonText.contains("https://"))
        assertEquals(snapshot, PlaybackRestoration.decode(jsonText))
        assertNull(PlaybackRestoration.decode("{\"queueTrackIds\":[]}"))
    }

    @Test
    fun streamOpenFailureClearsResolvedStateAndNeverFiresResolvedCallback() {
        val track = Track(
            id = "remote:tx:123",
            title = "Faded",
            sourceKind = TrackSourceKind.REMOTE_PLUGIN,
            sourceKey = "tx",
            remoteId = "123",
            availableQualities = listOf(AudioQuality.LOSSLESS_FLAC, AudioQuality.HIGH_320),
        )
        val lossless = ResolvedAudioStream(
            url = "http://sjy6.stream.qqmusic.qq.com/faded.flac",
            quality = AudioQuality.LOSSLESS_FLAC,
            sourcePluginId = "plugin-1",
        )
        var openCalls = 0
        var resolvedCallbackCount = 0
        val failedIds = mutableListOf<String>()

        try {
            openResolvedStreamWithFallback(
                track = track,
                allowFallback = false,
                initialStream = lossless,
                resolveQuality = { error("Fallback disabled, should not resolve another tier") },
                tryOpenUpstream = {
                    openCalls += 1
                    throw IOException("unexpected end of stream")
                },
                onStreamResolved = { _, _ -> resolvedCallbackCount += 1 },
                onStreamFailed = { failedIds += it },
            )
            fail("Expected IOException")
        } catch (_: IOException) {
            assertEquals(2, openCalls)
            assertEquals(0, resolvedCallbackCount)
            assertEquals(listOf("remote:tx:123"), failedIds)
        }
    }

    @Test
    fun streamOpenFailureFallsBackToLowerQualityAndReportsActualOpenedTier() {
        val track = Track(
            id = "remote:tx:456",
            title = "Faded",
            sourceKind = TrackSourceKind.REMOTE_PLUGIN,
            sourceKey = "tx",
            remoteId = "456",
            availableQualities = listOf(AudioQuality.LOSSLESS_FLAC, AudioQuality.HIGH_320, AudioQuality.STANDARD_128),
        )
        val lossless = ResolvedAudioStream(
            url = "http://sjy6.stream.qqmusic.qq.com/faded.flac",
            quality = AudioQuality.LOSSLESS_FLAC,
            sourcePluginId = "plugin-1",
        )
        val high320 = ResolvedAudioStream(
            url = "http://sjy6.stream.qqmusic.qq.com/faded.mp3",
            quality = AudioQuality.HIGH_320,
            sourcePluginId = "plugin-1",
        )
        val resolvedRecords = mutableListOf<Pair<String, ResolvedAudioStream>>()
        val failedIds = mutableListOf<String>()

        val result = openResolvedStreamWithFallback(
            track = track,
            allowFallback = true,
            initialStream = lossless,
            resolveQuality = { quality ->
                if (quality == AudioQuality.HIGH_320) high320 else error("Unexpected tier $quality")
            },
            tryOpenUpstream = { stream ->
                if (stream.quality == AudioQuality.LOSSLESS_FLAC) {
                    throw IOException("unexpected end of stream")
                }
                1024L
            },
            onStreamResolved = { id, stream -> resolvedRecords += id to stream },
            onStreamFailed = { failedIds += it },
        )

        assertEquals(1024L, result)
        assertEquals(listOf("remote:tx:456" to high320), resolvedRecords)
        assertTrue(failedIds.isEmpty())
    }
}

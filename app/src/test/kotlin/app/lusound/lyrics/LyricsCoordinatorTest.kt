package app.lusound.lyrics

import app.lusound.core.model.LyricPayload
import app.lusound.core.model.Track
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsCoordinatorTest {
    private val sampleTrack = Track(
        id = "t1",
        title = "晴天",
        artist = "周杰伦",
        embeddedLyrics = "[00:01.00]内嵌歌词",
    )

    @Test
    fun embeddedLyricsTakeHighestPriority() = runBlocking {
        val coordinator = LyricsCoordinator(
            sidecarLrcReader = { LyricPayload("[00:01.00]旁置歌词", sourceLabel = "本地 LRC") },
            platformLyricFetcher = { LyricPayload("[00:01.00]平台歌词", sourceLabel = "平台") },
            crossSourceLyricFetcher = { LyricPayload("[00:01.00]跨源歌词", sourceLabel = "跨源") },
        )

        val doc = coordinator.loadLyrics(sampleTrack)
        assertEquals("内嵌歌词", doc.sourceLabel)
        assertEquals("内嵌歌词", doc.lines.single().text)
    }

    @Test
    fun fallsThroughSidecarPlatformAndCrossSourceInOrder() = runBlocking {
        val noEmbedded = sampleTrack.copy(embeddedLyrics = null)

        val withSidecar = LyricsCoordinator(
            sidecarLrcReader = { LyricPayload("[00:01.00]旁置歌词", sourceLabel = "本地 LRC") },
            platformLyricFetcher = { LyricPayload("[00:01.00]平台歌词", sourceLabel = "平台") },
        ).loadLyrics(noEmbedded)
        assertEquals("本地 LRC", withSidecar.sourceLabel)

        val withPlatform = LyricsCoordinator(
            platformLyricFetcher = { LyricPayload("[00:01.00]平台歌词", sourceLabel = "网易云") },
            crossSourceLyricFetcher = { LyricPayload("[00:01.00]跨源歌词", sourceLabel = "QQ音乐") },
        ).loadLyrics(noEmbedded)
        assertEquals("网易云", withPlatform.sourceLabel)

        val withCrossSource = LyricsCoordinator(
            crossSourceLyricFetcher = { LyricPayload("[00:01.00]跨源歌词", sourceLabel = "QQ音乐") },
        ).loadLyrics(noEmbedded)
        assertEquals("QQ音乐", withCrossSource.sourceLabel)

        val empty = LyricsCoordinator().loadLyrics(noEmbedded)
        assertTrue(empty.isEmpty)
    }
}

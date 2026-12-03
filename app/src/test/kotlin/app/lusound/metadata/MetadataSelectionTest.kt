package app.lusound.metadata

import app.lusound.library.Track
import app.lusound.library.TrackSource
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MetadataSelectionTest {
    private fun track(
        title: String = "晴天",
        artist: String = "周杰伦",
        album: String = "叶惠美",
        durationMs: Long = 269_000L,
    ) = Track(
        uri = "content://media/external/audio/media/1",
        title = title,
        artist = artist,
        album = album,
        folder = "Music",
        durationMs = durationMs,
        artworkUri = null,
        container = "flac",
        sourceKind = TrackSource.MEDIASTORE,
        sourceRef = null,
    )

    @Test
    fun lyricOffsetClampsAppliesAndFormats() {
        assertEquals(MAX_LYRICS_OFFSET_MS, clampLyricsOffset(99_000L))
        assertEquals(-MAX_LYRICS_OFFSET_MS, clampLyricsOffset(-99_000L))
        assertEquals(1_500L, clampLyricsOffset(1_500L))

        val lines = listOf(LyricLine(1_000L, "第一行"), LyricLine(5_000L, "第二行"))
        assertEquals(lines, applyLyricOffset(lines, 0L))
        assertEquals(listOf(LyricLine(2_500L, "第一行"), LyricLine(6_500L, "第二行")), applyLyricOffset(lines, 1_500L))
        assertEquals(listOf(LyricLine(0L, "第一行"), LyricLine(3_000L, "第二行")), applyLyricOffset(lines, -2_000L))

        assertEquals("0.0s", formatLyricsOffset(0L))
        assertEquals("+0.5s", formatLyricsOffset(500L))
        assertEquals("-1.5s", formatLyricsOffset(-1_500L))
    }

    @Test
    fun rankLyricsCandidatesPrefersExactArtistTitleAndSyncedClosestDuration() {
        val current = track()
        val wrongArtist = LrcRecord(1, "晴天", "翻唱", "翻唱集", 269.0, false, null, "[00:01.00]翻唱")
        val plain = LrcRecord(2, "晴天", "周杰伦", "叶惠美", 269.0, false, "纯文本歌词", null)
        val syncedFar = LrcRecord(3, "晴天", "周杰伦", "叶惠美", 290.0, false, null, "[00:01.00]远时长")
        val syncedBest = LrcRecord(4, "晴天", "周杰伦", "叶惠美", 269.2, false, null, "[00:01.00]最佳")
        val unusable = LrcRecord(5, "晴天", "周杰伦", "叶惠美", 269.0, false, "暂无歌词", null)

        val ranked = rankLyricsCandidates(
            listOf(wrongArtist, plain, syncedFar, syncedBest, unusable, syncedBest),
            current,
            decode = { it },
        )

        assertEquals(listOf(4L, 3L, 2L, 1L), ranked.map { it.id })
        assertTrue(ranked.first().synced)
        assertFalse(ranked[2].synced)
        assertEquals("https://lrclib.net/api/get/4", ranked.first().sourceUrl)
    }

    @Test
    fun clientSearchesLyricsAndCoversAndEnforcesCoverAllowlist() = runBlocking {
        val server = MockWebServer()
        val releaseId = "12345678-1234-1234-1234-1234567890ab"
        val evilReleaseId = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/search?q=") -> MockResponse().setBody(
                        """[{"id":7,"trackName":"晴天","artistName":"周杰伦","albumName":"叶惠美","duration":269.0,"instrumental":false,"plainLyrics":"纯文本","syncedLyrics":"[00:01.00]故事的小黄花"}]""",
                    )
                    path.startsWith("/ws/2/release/") -> MockResponse().setBody(
                        """{"releases":[
                            {"id":"$evilReleaseId","title":"Bad Host","artist-credit":[{"name":"Evil"}]},
                            {"id":"$releaseId","title":"叶惠美","artist-credit":[{"name":"周杰伦"}]}
                        ]}""",
                    )
                    path == "/release/$evilReleaseId" -> MockResponse().setBody(
                        """{"images":[{"front":true,"thumbnails":{"500":"https://evil.example.com/bad.jpg"}}]}""",
                    )
                    path == "/release/$releaseId" -> MockResponse().setBody(
                        """{"images":[{"front":true,"thumbnails":{"500":"${server.url("/img/cover.png")}"}}]}""",
                    )
                    path == "/img/cover.png" -> MockResponse()
                        .setHeader("Content-Type", "image/png")
                        .setBody(Buffer().write(pngBytes))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString()
            val strictClient = MetadataClient(base, base, base, rateLimitEnabled = false, decodeLyric = { it })
            val lyrics = strictClient.searchLyricsCandidates("晴天 周杰伦", track())
            assertEquals(1, lyrics.size)
            assertEquals(7L, lyrics.single().id)
            assertTrue(lyrics.single().synced)

            // Default allowlist rejects non-archive HTTP/evil hosts during both search and download.
            assertTrue(strictClient.searchCoverCandidates("叶惠美", track()).isEmpty())
            try {
                strictClient.downloadCover(
                    CoverCandidate(releaseId, "叶惠美", "周杰伦", "https://evil.example.com/bad.jpg", "https://musicbrainz.org/release/$releaseId/cover-art"),
                )
                fail("Expected untrusted cover host to be rejected")
            } catch (expected: IOException) {
                assertTrue(expected.message.orEmpty().contains("不属于受支持的"))
            }

            // Allowing the local MockWebServer host exercises JSON decoding and image byte fetching.
            val localHostClient = MetadataClient(base, base, base, rateLimitEnabled = false, decodeLyric = { it }) { it.host == server.hostName }
            val covers = localHostClient.searchCoverCandidates("叶惠美", track())
            assertEquals(1, covers.size)
            assertEquals(releaseId, covers.single().releaseId)
            val downloaded = localHostClient.downloadCover(covers.single())
            assertTrue(downloaded.bytes.contentEquals(pngBytes))
        } finally {
            server.shutdown()
        }
    }
}

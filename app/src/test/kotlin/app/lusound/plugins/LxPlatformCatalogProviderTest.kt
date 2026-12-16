package app.lusound.plugins

import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import java.util.Base64
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun mockEndpoints(server: MockWebServer): LxCatalogEndpoints = LxCatalogEndpoints(
    wySearch = server.url("/wy/search").toString(),
    wyLyricPrimary = server.url("/wy/lyric?id=%s").toString(),
    wyLyricFallback = server.url("/wy/lyric2?id=%s").toString(),
    kwSearch = server.url("/kw/search").toString(),
    kwCover = server.url("/kw/cover?rid=%s").toString(),
    kwLyric = server.url("/kw/lyric?musicId=%s").toString(),
    kgSearch = server.url("/kg/search").toString(),
    kgCover = server.url("/kg/cover?hash=%s").toString(),
    kgLyricSearch = server.url("/kg/lyric/search").toString(),
    kgLyricDownload = server.url("/kg/lyric/download").toString(),
    mgSearch = server.url("/mg/search").toString(),
    txSearch = server.url("/tx/search").toString(),
    txMusicu = server.url("/tx/musicu").toString(),
    txLyric = server.url("/tx/lyric?songmid=%s").toString(),
)

class LxPlatformCatalogProviderTest {
    @Test
    fun searchesAllFivePlatformsInOrderAndDegradesGracefullyWhenOneFails() = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    return when {
                        path.startsWith("/wy/search") -> MockResponse().setBody(
                            """{"result":{"songCount":1,"songs":[{"id":101,"name":"Starlight &amp; Echo","dt":215000,"ar":[{"name":"Artist W"}],"al":{"name":"WY Album","picUrl":"http://p1.music.126.net/a.jpg"}}]}}""",
                        )
                        path.startsWith("/kw/search") -> MockResponse().setBody(
                            """{"TOTAL":"1","abslist":[{"MUSICRID":"MUSIC_202","SONGNAME":"Starlight KW","ARTIST":"A&B","ALBUM":"KW Album","DURATION":"180","web_albumpic_short":"120/kw_cover.jpg"}]}""",
                        )
                        // Kugou fails 500 -> graceful degradation
                        path.startsWith("/kg/search") -> MockResponse().setResponseCode(500)
                        path.startsWith("/mg/search") -> MockResponse().setBody(
                            """{"songResultData":{"totalCount":"1","result":[{"id":"mg303","name":"Starlight MG","singers":[{"name":"MG Singer"}],"albums":[{"name":"MG Album"}],"imgItems":[{"img":"http://img.migu.cn/m.jpg"}],"lyricUrl":"http://lrc.migu.cn/303.lrc"}]}}""",
                        )
                        path.startsWith("/tx/search") -> MockResponse().setBody(
                            """{"data":{"song":{"itemlist":[{"mid":"txmid404","id":"404","name":"Starlight TX","singer":"TX Singer"}]}}}""",
                        )
                        path.startsWith("/tx/musicu") -> MockResponse().setBody(
                            """{"songinfo":{"data":{"track_info":{"interval":240,"album":{"name":"Enriched QQ Album","mid":"albmid404"}}}}}""",
                        )
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            server.start()

            val provider = LxPlatformCatalogProvider(OkHttpClient(), mockEndpoints(server))
            val pages = provider.search("Starlight", platforms = listOf("wy", "kw", "kg", "tx", "mg"))

            assertEquals(listOf("网易云音乐", "酷我音乐", "QQ 音乐", "咪咕音乐"), pages.map { it.sourceName })

            val wy = pages[0].tracks.single()
            assertEquals("Starlight & Echo", wy.title)
            assertEquals(215.0, wy.durationSec, 0.01)
            assertEquals("https://p1.music.126.net/a.jpg?param=400y400", wy.artworkUrl)
            assertEquals(TrackSourceKind.REMOTE_PLUGIN, wy.sourceKind)
            assertNull(wy.fileUri)

            val kw = pages[1].tracks.single()
            assertEquals("202", kw.remoteId)
            assertEquals("A / B", kw.artist)
            assertEquals("https://img2.kuwo.cn/star/albumcover/500/kw_cover.jpg", kw.artworkUrl)

            val tx = pages[2].tracks.single()
            assertEquals("Enriched QQ Album", tx.album)
            assertEquals(240.0, tx.durationSec, 0.01)
            assertEquals("https://y.gtimg.cn/music/photo_new/T002R500x500M000albmid404.jpg", tx.artworkUrl)

            val mg = pages[3].tracks.single()
            assertEquals("https://lrc.migu.cn/303.lrc", mg.extraMetadata["lyricUrl"])
            assertNull(mg.fileUri)
        }
    }

    @Test
    fun fetchesLyricsPerPlatformAndStripsKugouBomAndFallsBackWithOpenCc() = runBlocking {
        MockWebServer().use { server ->
            val kugouB64 = Base64.getEncoder().encodeToString("\uFEFF[00:01.00]酷狗测试歌词".toByteArray(Charsets.UTF_8))
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    val url = request.requestUrl!!
                    return when {
                        path.startsWith("/kg/lyric/search") -> MockResponse().setBody(
                            """{"candidates":[{"id":"cand1","accesskey":"key1"}]}""",
                        )
                        path.startsWith("/kg/lyric/download") -> MockResponse().setBody(
                            """{"content":"$kugouB64"}""",
                        )
                        // NetEase track has no primary lyric -> triggers OpenCC cross-platform fallback
                        path.startsWith("/wy/lyric") -> MockResponse().setBody("""{"lrc":{"lyric":""}}""")
                        path.startsWith("/kw/search") -> {
                            val kwQuery = url.queryParameter("all").orEmpty()
                            if (kwQuery == "红豆") {
                                MockResponse().setBody(
                                    """{"TOTAL":"1","abslist":[{"MUSICRID":"MUSIC_777","SONGNAME":"红豆","ARTIST":"王菲","ALBUM":"唱游","DURATION":"250"}]}""",
                                )
                            } else {
                                MockResponse().setBody("""{"TOTAL":"0","abslist":[]}""")
                            }
                        }
                        path.startsWith("/kw/lyric") -> MockResponse().setBody(
                            """{"data":{"lrclist":[{"time":"12.34","lineLyric":"还没好好的感受"}]}}""",
                        )
                        path.startsWith("/kw/cover") -> MockResponse().setBody("http://img1.kwcdn.kuwo.cn/star/cover.jpg")
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            server.start()

            val provider = LxPlatformCatalogProvider(OkHttpClient(), mockEndpoints(server))

            // 1. Kugou Base64 + BOM strip
            val kgTrack = Track(
                id = "remote:kg:abc",
                title = "KG",
                artist = "A",
                sourceKind = TrackSourceKind.REMOTE_PLUGIN,
                sourceKey = "kg",
                remoteId = "abc",
            )
            val kgLyric = provider.fetchLyric(kgTrack)
            assertNotNull(kgLyric)
            assertEquals("[00:01.00]酷狗测试歌词", kgLyric!!.lrc)
            assertFalse(kgLyric.lrc.startsWith("\uFEFF"))

            // 2. OpenCC Traditional ("紅豆 (Live)") -> Simplified ("红豆") Kuwo fallback
            val tradTrack = Track(
                id = "remote:wy:999",
                title = "紅豆 (Live)",
                artist = "王菲",
                sourceKind = TrackSourceKind.REMOTE_PLUGIN,
                sourceKey = "wy",
                remoteId = "999",
            )
            val fallback = provider.fetchLyric(tradTrack)
            assertNotNull(fallback)
            assertEquals("酷我歌词匹配", fallback!!.sourceLabel)
            assertTrue(fallback.lrc.contains("[00:12.34]还没好好的感受"))

            // 3. Kuwo TLS host normalization
            val kwTrack = Track(
                id = "remote:kw:777",
                title = "红豆",
                artist = "王菲",
                sourceKind = TrackSourceKind.REMOTE_PLUGIN,
                sourceKey = "kw",
                remoteId = "777",
            )
            assertEquals("https://img2.kuwo.cn/star/cover.jpg", provider.fetchCoverUrl(kwTrack))
        }
    }
}

package app.lusound.plugins

import app.lusound.core.model.RemotePlaylist
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun mockPlaylistEndpoints(server: MockWebServer): LxCatalogEndpoints = LxCatalogEndpoints(
    wyPlaylists = server.url("/wy/playlists").toString(),
    wyPlaylistDetail = server.url("/wy/playlist/detail?id=%s&n=%d").toString(),
    wySongDetail = server.url("/wy/song/detail").toString(),
    kwPlaylists = server.url("/kw/playlists").toString(),
    kwPlaylistDetail = server.url("/kw/playlist/detail").toString(),
    kgPlaylists = server.url("/kg/playlists").toString(),
    kgPlaylistDetail = server.url("/kg/playlist/detail").toString(),
    kgPlaylistInfo = server.url("/kg/playlist/info?specialid=%s").toString(),
    mgPlaylists = server.url("/mg/playlists").toString(),
    mgPlaylistSongs = server.url("/mg/playlist/songs").toString(),
    mgPlaylistDetail = server.url("/mg/playlist/info?musicListId=%s").toString(),
    txMusicu = server.url("/tx/musicu").toString(),
    txPlaylistDetailPrimary = server.url("/tx/playlist/primary?disstid=%s").toString(),
)

class LxPlaylistCatalogExtensionTest {
    @Test
    fun parsesCanonicalLinksShareTextShorthandAndNumericIds() {
        val wy = LxPlaylistShareLinkParser.parsePlaylistLinkSync(
            "分享歌单《深夜》https://music.163.com/#/playlist?id=2468135790 （来自网易云音乐）",
        )
        assertEquals(ShareLinkResolution("wy", "2468135790", "https://music.163.com/#/playlist?id=2468135790"), wy)

        val tx = LxPlaylistShareLinkParser.parsePlaylistLinkSync("https://y.qq.com/n/ryqq/playlist/8899776655")
        assertEquals("tx", tx?.sourceKey)
        assertEquals("8899776655", tx?.remoteId)

        val kw = LxPlaylistShareLinkParser.parsePlaylistLinkSync("https://www.kuwo.cn/playlist_detail/314159265")
        assertEquals("kw", kw?.sourceKey)
        assertEquals("314159265", kw?.remoteId)

        val kg = LxPlaylistShareLinkParser.parsePlaylistLinkSync("https://www.kugou.com/yy/special/single/5566778.html")
        assertEquals("kg", kg?.sourceKey)
        assertEquals("5566778", kg?.remoteId)

        val mg = LxPlaylistShareLinkParser.parsePlaylistLinkSync("https://music.migu.cn/v3/music/playlist/90908080")
        assertEquals("mg", mg?.sourceKey)
        assertEquals("90908080", mg?.remoteId)

        val shorthand = LxPlaylistShareLinkParser.parsePlaylistLinkSync("KG：77665544")
        assertEquals(ShareLinkResolution("kg", "77665544", null), shorthand)

        val idWithPref = LxPlaylistShareLinkParser.parsePlaylistLinkSync("1234567", preferredPlatform = "tx")
        assertEquals(ShareLinkResolution("tx", "1234567", null), idWithPref)
        assertNull(LxPlaylistShareLinkParser.parsePlaylistLinkSync("1234567", preferredPlatform = null))
    }

    @Test
    fun resolvesShortLinkRedirectsAndHtmlBodyFallback() = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    return when {
                        path == "/short-wy" -> MockResponse()
                            .setResponseCode(302)
                            .addHeader("Location", "/music.163.com/playlist?id=55443322")
                        path.startsWith("/music.163.com/playlist") -> MockResponse().setBody("<html></html>")
                        path == "/short-tx-html" -> MockResponse().setBody(
                            """<html><script>window.__INIT__={"disstid":"77889900"}</script>https://y.qq.com/</html>""",
                        )
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            server.start()

            val provider = LxPlatformCatalogProvider(OkHttpClient(), mockPlaylistEndpoints(server))
            val resolvedWy = provider.resolveShareLink(server.url("/short-wy").toString())
            assertNotNull(resolvedWy)
            assertEquals("wy", resolvedWy!!.sourceKey)
            assertEquals("55443322", resolvedWy.remoteId)

            val resolvedTx = provider.resolveShareLink(server.url("/short-tx-html").toString())
            assertNotNull(resolvedTx)
            assertEquals("tx", resolvedTx!!.sourceKey)
            assertEquals("77889900", resolvedTx.remoteId)
        }
    }

    @Test
    fun fetchesPlaylistSquareAndDetailsAcrossPlatformsIncludingBatchedAndFallbackPaths() = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    return when {
                        path.startsWith("/wy/playlists") -> MockResponse().setBody(
                            """{"more":true,"playlists":[{"id":1001,"name":"Daily Glass","creator":{"nickname":"Editorial"},"coverImgUrl":"http://p1.music.126.net/p.jpg","playCount":1250000,"trackCount":2}]}""",
                        )
                        // trackIds has 2 ids while inline tracks only has 1 -> triggers /wy/song/detail batch
                        path.startsWith("/wy/playlist/detail") -> MockResponse().setBody(
                            """{"playlist":{"name":"Daily Glass","creator":{"nickname":"Editorial"},"trackCount":2,"trackIds":[{"id":11},{"id":22}],"tracks":[{"id":11,"name":"Only Inline","ar":[{"name":"A"}],"al":{"name":"Al"},"dt":100000}]}}""",
                        )
                        path.startsWith("/wy/song/detail") -> MockResponse().setBody(
                            """{"songs":[{"id":11,"name":"Track 11","ar":[{"name":"A"}],"al":{"name":"Al"},"dt":180000},{"id":22,"name":"Track 22","ar":[{"name":"B"}],"al":{"name":"Al2"},"dt":200000}]}""",
                        )
                        // QQ primary empty -> triggers aiDissInfo fallback
                        path.startsWith("/tx/playlist/primary") -> MockResponse().setBody("""{"cdlist":[]}""")
                        path.startsWith("/tx/musicu") -> {
                            val body = request.body.readUtf8()
                            if ("PlayListPlazaServer" in body) {
                                MockResponse().setBody(
                                    """{"playlist":{"data":{"total":1,"v_playlist":[{"tid":"8801","title":"QQ Plaza","creator_info":{"nick":"QQ"},"cover_url_big":"http://q.img/1.jpg","access_num":54000,"song_ids":[1,2]}]}}}""",
                                )
                            } else {
                                MockResponse().setBody(
                                    """{"req_0":{"data":{"total_song_num":1,"dirinfo":{"title":"QQ AI Playlist","creator":{"nick":"QQ Bot"},"picurl":"http://q.img/ai.jpg"},"songlist":[{"mid":"m01","id":91,"name":"QQ Song","singer":[{"name":"S"}],"album":{"name":"Q Album","mid":"qa1"},"interval":210}]}}}""",
                                )
                            }
                        }
                        path.startsWith("/kw/playlists") -> MockResponse().setBody(
                            """{"data":{"total":1,"data":[{"id":3001,"name":"Kuwo Hot","uname":"KW","img":"http://kw/1.jpg","listencnt":9800,"total":1}]}}""",
                        )
                        path.startsWith("/kw/playlist/detail") -> MockResponse().setBody(
                            """{"title":"Kuwo Hot","total":1,"musiclist":[{"id":"MUSIC_31","name":"KW Track","artist":"K&W","album":"KW","duration":"195"}]}""",
                        )
                        path.startsWith("/kg/playlists") -> MockResponse().setBody(
                            """{"data":{"total":1,"info":[{"specialid":4001,"specialname":"Kugou Hot","username":"KG","imgurl":"http://kg/{size}/p.jpg","playcount":120000000,"songcount":1}]}}""",
                        )
                        path.startsWith("/kg/playlist/detail") -> MockResponse().setBody(
                            """{"data":{"total":1,"info":[{"hash":"h1","filename":"ArtistKG - SongKG","remark":"KG Album","duration":170}]}}""",
                        )
                        path.startsWith("/mg/playlists") -> MockResponse().setBody(
                            """{"data":{"nextPageUrl":"/next","contentItemList":[{"itemList":[{"actionUrl":"migu://playlist?id=5001","title":"Migu Mix","subTitle":"Migu","imageUrl":"http://mg/1.jpg","barList":[{"title":"50万"}]}]}]}}""",
                        )
                        path.startsWith("/mg/playlist/songs") -> MockResponse().setBody(
                            """{"totalCount":"1","list":[{"songId":"mg1","songName":"Migu Song","singer":"MG","album":"M Album"}]}""",
                        )
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            server.start()

            val provider = LxPlatformCatalogProvider(OkHttpClient(), mockPlaylistEndpoints(server))

            // Verify playlist square across all 5 platforms
            val wySquare = provider.fetchPlaylists("wy")
            assertTrue(wySquare.hasMore)
            assertEquals("125.0万", wySquare.playlists.single().playCountText)
            assertEquals("5.4万", provider.fetchPlaylists("tx").playlists.single().playCountText)
            assertEquals("1.2亿", provider.fetchPlaylists("kg").playlists.single().playCountText)
            assertEquals("Kuwo Hot", provider.fetchPlaylists("kw").playlists.single().title)
            assertEquals("Migu Mix", provider.fetchPlaylists("mg").playlists.single().title)

            // NetEase batched tracks
            val wyDetail = provider.fetchPlaylistDetail(RemotePlaylist("1001", "wy", ""))
            assertEquals(listOf("Track 11", "Track 22"), wyDetail.tracks.map { it.title })

            // QQ aiDissInfo fallback
            val txDetail = provider.fetchPlaylistDetail(RemotePlaylist("8801", "tx", ""))
            assertEquals("QQ AI Playlist", txDetail.playlist.title)
            assertEquals("QQ Song", txDetail.tracks.single().title)

            // Kuwo, Kugou, Migu details
            assertEquals("KW Track", provider.fetchPlaylistDetail(RemotePlaylist("3001", "kw", "")).tracks.single().title)
            val kgTrack = provider.fetchPlaylistDetail(RemotePlaylist("4001", "kg", "")).tracks.single()
            assertEquals("ArtistKG", kgTrack.artist)
            assertEquals("SongKG", kgTrack.title)
            assertEquals("Migu Song", provider.fetchPlaylistDetail(RemotePlaylist("5001", "mg", "")).tracks.single().title)
        }
    }
}

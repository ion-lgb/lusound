package app.lusound.plugins

import app.lusound.core.model.AudioQuality
import app.lusound.core.model.PluginException
import app.lusound.core.model.PluginUpdateAlert
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private fun loadSampleScript(fileName: String): String {
    val candidates = listOf(
        File("src/main/assets/sample_plugins/$fileName"),
        File("app/src/main/assets/sample_plugins/$fileName"),
    )
    val file = candidates.firstOrNull { it.exists() }
        ?: error("Sample plugin script not found: $fileName")
    return file.readText(Charsets.UTF_8)
}

class LxCustomSourceRuntimeTest {
    @Test
    fun loadsSampleScriptAndExtractsCapabilitiesAndLyrics() = runBlocking {
        val script = loadSampleScript("demo-lx-source.js")
        val runtime = LxCustomSourceRuntime(
            id = "demo-lx",
            rawScript = script,
            baseHttpClient = OkHttpClient(),
        )
        try {
            val caps = runtime.load()
            assertEquals("Sonora 示例自定义音源 (LX v2 规范模板)", runtime.metadata.name)
            assertEquals(1, caps.size)
            assertEquals("demo", caps[0].sourceKey)
            assertEquals("开放演示源", caps[0].displayName)
            assertTrue(caps[0].qualities.contains(AudioQuality.HI_RES_24BIT))

            val track = Track(
                id = "t1",
                title = "Ocean Waves",
                artist = "Sonora",
                sourceKind = TrackSourceKind.REMOTE_PLUGIN,
                sourceKey = "demo",
                remoteId = "song-001",
            )
            val lyric = runtime.fetchLyric(track)
            assertNotNull(lyric)
            assertTrue(lyric!!.lrc.contains("Sonora 示例自定义音源歌词"))
            assertTrue(lyric.tlyric.orEmpty().contains("Sonora Demo Custom Source Lyric"))
        } finally {
            runtime.close()
        }
    }

    @Test
    fun executesLxRequestWithMockServerAndRejectsStubUrlWithFallback() = runBlocking {
        MockWebServer().use { server ->
            // First attempt (flac) returns an unplayable root-only URL; second attempt (320k) succeeds
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"streamUrl":"https://stub.invalid/"}"""),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"streamUrl":"https://cdn.example.com/audio/song.mp3?token=secret"}"""),
            )
            server.start()
            val apiUrl = server.url("/resolve").toString()

            val script = """
                /**
                 * @name Mock Source
                 * @version 1.0.0
                 */
                const { EVENT_NAMES, request, on, send } = globalThis.lx;
                on(EVENT_NAMES.request, ({ action, info }) => new Promise((resolve, reject) => {
                  if (action !== 'musicUrl') return reject(new Error('unsupported'));
                  request('$apiUrl', { method: 'GET', headers: { 'X-Test': info.type } }, (err, resp) => {
                    if (err) return reject(err);
                    const url = resp.body?.streamUrl;
                    console.log('resolved url:', url);
                    resolve(url);
                  });
                }));
                send(EVENT_NAMES.inited, {
                  sources: {
                    kw: { name: 'MockKW', qualitys: ['128k', '320k', 'flac'] }
                  }
                });
            """.trimIndent()

            val runtime = LxCustomSourceRuntime("mock-lx", script)
            try {
                runtime.load()
                val track = Track(
                    id = "t2",
                    title = "Song",
                    artist = "Artist",
                    sourceKind = TrackSourceKind.REMOTE_PLUGIN,
                    sourceKey = "kw",
                    remoteId = "kw-42",
                )
                val resolved = runtime.resolveStream(track, AudioQuality.LOSSLESS_FLAC, allowFallback = true)
                assertEquals("https://cdn.example.com/audio/song.mp3?token=secret", resolved.url)
                assertEquals(AudioQuality.HIGH_320, resolved.quality)

                val firstReq = server.takeRequest(2, TimeUnit.SECONDS)!!
                val secondReq = server.takeRequest(2, TimeUnit.SECONDS)!!
                assertEquals("flac", firstReq.getHeader("X-Test"))
                assertEquals("320k", secondReq.getHeader("X-Test"))

                // Sensitive query values in diagnostic logs should be redacted
                assertTrue(runtime.logs.any { it.message.contains("REDACTED") && !it.message.contains("token=secret") })
            } finally {
                runtime.close()
            }
        }
    }

    @Test
    fun capturesUpdateAlertAndHandlesExtremeTimersSafely() = runBlocking {
        val script = """
            /**
             * @name Timer & Alert Source
             */
            const { EVENT_NAMES, send } = globalThis.lx;
            setTimeout(() => {}, 1e30);
            setTimeout(() => {}, NaN);
            setTimeout(() => {}, Infinity);
            send(EVENT_NAMES.updateAlert, { log: 'v2.0 available', updateUrl: 'https://example.com/v2.js' });
            send(EVENT_NAMES.inited, {
              sources: { wy: { qualitys: ['128k'] } }
            });
        """.trimIndent()

        var receivedAlert: PluginUpdateAlert? = null
        val runtime = LxCustomSourceRuntime("alert-lx", script)
        runtime.setOnUpdateAlert { receivedAlert = it }
        try {
            val caps = runtime.load()
            assertEquals(1, caps.size)
            assertNotNull(receivedAlert)
            val alert = requireNotNull(receivedAlert)
            assertEquals("v2.0 available", alert.log)
            assertEquals("https://example.com/v2.js", alert.updateUrl)
        } finally {
            runtime.close()
        }
    }

    @Test
    fun rejectsPlayableCheckForRootOrEmptyUrlsAndRedactsTokens() {
        assertFalse(LxCustomSourceRuntime.isPlayableStreamUrl(""))
        assertFalse(LxCustomSourceRuntime.isPlayableStreamUrl("https://example.com"))
        assertFalse(LxCustomSourceRuntime.isPlayableStreamUrl("https://example.com/"))
        assertTrue(LxCustomSourceRuntime.isPlayableStreamUrl("https://example.com/stream.flac"))
        assertTrue(LxCustomSourceRuntime.isPlayableStreamUrl("https://example.com/?id=123"))

        val redacted = LxCustomSourceRuntime.redactSensitiveQuery("https://cdn.test/song?id=1&token=abc&sign=xyz")
        assertFalse(redacted.contains("abc"))
        assertFalse(redacted.contains("xyz"))
        assertTrue(redacted.contains("REDACTED"))

        val redactedExtended = LxCustomSourceRuntime.redactSensitiveQuery(
            "https://example.invalid/stream?key=abc&vkey=def&mask=ghi&id=42",
        )
        assertFalse(redactedExtended.contains("abc"))
        assertFalse(redactedExtended.contains("def"))
        assertFalse(redactedExtended.contains("ghi"))
        assertTrue(redactedExtended.contains("id=42"))
        assertTrue(redactedExtended.contains("REDACTED"))
    }

    @Test
    fun throwsClearErrorWhenNoFallbackAndStreamIsUnplayable() = runBlocking {
        val script = """
            const { EVENT_NAMES, on, send } = globalThis.lx;
            on(EVENT_NAMES.request, () => Promise.resolve('https://stub.invalid/'));
            send(EVENT_NAMES.inited, { sources: { kw: { qualitys: ['320k'] } } });
        """.trimIndent()
        val runtime = LxCustomSourceRuntime("stub-only", script)
        try {
            runtime.load()
            val track = Track(
                id = "t3",
                title = "T",
                artist = "A",
                sourceKind = TrackSourceKind.REMOTE_PLUGIN,
                sourceKey = "kw",
                remoteId = "1",
            )
            try {
                runtime.resolveStream(track, AudioQuality.HIGH_320, allowFallback = false)
                fail("Expected InvalidStreamUrl")
            } catch (_: PluginException.InvalidStreamUrl) {
                // Expected
            }
        } finally {
            runtime.close()
        }
    }
}

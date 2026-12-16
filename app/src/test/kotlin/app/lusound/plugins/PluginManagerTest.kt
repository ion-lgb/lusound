package app.lusound.plugins

import app.lusound.core.model.InstalledPluginRecord
import app.lusound.core.model.PluginException
import app.lusound.core.model.PluginKind
import app.lusound.core.model.PluginRemoteUpdateOutcome
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import java.io.File
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private class InMemoryPluginPersistence : PluginPersistence {
    private val store = linkedMapOf<String, InstalledPluginRecord>()
    override suspend fun getAll(): List<InstalledPluginRecord> = store.values.toList()
    override suspend fun save(record: InstalledPluginRecord) {
        store[record.id] = record
    }
    override suspend fun delete(pluginId: String) {
        store.remove(pluginId)
    }
}

class PluginManagerTest {
    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private val validLxV1 = """
        /**
         * @name Test LX
         * @version 1.0.0
         */
        const { EVENT_NAMES, on, send } = globalThis.lx;
        on(EVENT_NAMES.request, () => Promise.resolve('https://cdn.example.com/v1.mp3'));
        send(EVENT_NAMES.inited, { sources: { kw: { qualitys: ['320k'] } } });
    """.trimIndent()

    private val validLxV2 = """
        /**
         * @name Test LX
         * @version 2.0.0
         */
        const { EVENT_NAMES, on, send } = globalThis.lx;
        on(EVENT_NAMES.request, () => Promise.resolve('https://cdn.example.com/v2.flac'));
        send(EVENT_NAMES.inited, { sources: { kw: { qualitys: ['320k', 'flac'] } } });
    """.trimIndent()

    @Test
    fun installTogglePrimaryPromotionAndRemoveLifecycle() = runBlocking {
        val dir = tempFolder.newFolder("plugins")
        val manager = PluginManager(InMemoryPluginPersistence(), dir, OkHttpClient())
        try {
            val first = manager.installPlugin(validLxV1, "first.js")
            assertEquals(PluginKind.LX_CUSTOM_SOURCE, first.kind)
            assertTrue(first.isPrimaryStreamSource)
            assertTrue(File(first.filePath).exists())

            val second = manager.installPlugin(validLxV2, "second.js")
            assertFalse(second.isPrimaryStreamSource)

            manager.setPrimaryStreamSource(second.id)
            var current = manager.allRecords().associateBy { it.id }
            assertFalse(current[first.id]!!.isPrimaryStreamSource)
            assertTrue(current[second.id]!!.isPrimaryStreamSource)

            manager.setEnabled(first.id, false)
            assertFalse(manager.allRecords().first { it.id == first.id }.isEnabled)

            manager.setEnabled(first.id, true)
            manager.removePlugin(second.id)
            current = manager.allRecords().associateBy { it.id }
            assertFalse(File(second.filePath).exists())
            assertTrue(current[first.id]!!.isPrimaryStreamSource)
        } finally {
            manager.closeAll()
        }
    }

    @Test
    fun urlImportHandlesScriptVsHtmlAndUpdateRollsBackOnBrokenCandidate() = runBlocking {
        val dir = tempFolder.newFolder("plugins-url")
        val manager = PluginManager(InMemoryPluginPersistence(), dir, OkHttpClient())
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "text/html; charset=utf-8")
                    .setBody("<html><body>Download via browser</body></html>"),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "application/javascript")
                    .setBody("const notValid = {"),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "application/javascript")
                    .setBody(validLxV2),
            )
            server.start()

            try {
                val installed = manager.installPlugin(validLxV1, "target.js")

                val htmlOutcome = manager.installPluginFromUrl(server.url("/release.html").toString())
                assertTrue(htmlOutcome is PluginRemoteUpdateOutcome.WebPageRequired)

                try {
                    manager.updatePluginInPlace(installed.id, server.url("/broken.js").toString())
                    fail("Expected PluginException for broken update script")
                } catch (_: PluginException.InvalidScript) {
                    // Existing version & disk file must stay intact
                    val preserved = manager.allRecords().first { it.id == installed.id }
                    assertEquals("1.0.0", preserved.metadata.version)
                    assertEquals(validLxV1, File(preserved.filePath).readText(Charsets.UTF_8))
                }

                val updated = manager.updatePluginInPlace(installed.id, server.url("/v2.js").toString())
                assertTrue(updated is PluginRemoteUpdateOutcome.UpdatedInPlace)
                val record = (updated as PluginRemoteUpdateOutcome.UpdatedInPlace).record
                assertEquals("2.0.0", record.metadata.version)
                assertEquals(validLxV2, File(record.filePath).readText(Charsets.UTF_8))
            } finally {
                manager.closeAll()
            }
        }
    }

    @Test
    fun catalogPluginLyricsOnlyServeMatchingSourceKey() = runBlocking {
        val dir = tempFolder.newFolder("plugins-lyrics-scope")
        val demoCatalogScript = """
            /**
             * @name Demo Catalog
             * @sourceKey demo
             */
            globalThis.sonoraPlugin = {
              id: 'demo-cat',
              name: 'Demo Catalog',
              sourceKey: 'demo',
              async search() { return { tracks: [], total: 0, hasMore: false }; },
              async getLyric(track) { return { lrc: '[00:00.00]Demo Only ' + track.title }; }
            };
        """.trimIndent()

        val manager = PluginManager(InMemoryPluginPersistence(), dir, OkHttpClient())
        try {
            manager.installPlugin(demoCatalogScript, "demo-catalog.js")
            val demoTrack = Track(
                id = "remote:demo:1",
                title = "Test",
                artist = "Artist",
                sourceKind = TrackSourceKind.REMOTE_PLUGIN,
                sourceKey = "demo",
                remoteId = "1",
            )
            val wyTrack = demoTrack.copy(id = "remote:wy:1", sourceKey = "wy")

            assertNotNull(manager.fetchLyricFromPlugins(demoTrack))
            assertNull(manager.fetchLyricFromPlugins(wyTrack))
        } finally {
            manager.closeAll()
        }
    }
}

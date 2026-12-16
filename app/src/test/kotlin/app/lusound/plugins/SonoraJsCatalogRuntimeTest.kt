package app.lusound.plugins

import app.lusound.core.model.AudioQuality
import app.lusound.core.model.CatalogCapability
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun loadCatalogSample(): String {
    val candidates = listOf(
        File("src/main/assets/sample_plugins/demo-catalog-plugin.js"),
        File("app/src/main/assets/sample_plugins/demo-catalog-plugin.js"),
    )
    val file = candidates.firstOrNull { it.exists() }
        ?: error("Sample catalog script not found")
    return file.readText(Charsets.UTF_8)
}

class SonoraJsCatalogRuntimeTest {
    @Test
    fun searchesAndFetchesLyricsUsingBundledSamplePlugin() = runBlocking {
        val runtime = SonoraJsCatalogRuntime("demo-cat", loadCatalogSample())
        try {
            runtime.load()
            assertEquals("开放演示目录", runtime.displayName)
            assertTrue(runtime.capabilities.contains(CatalogCapability.SEARCH))
            assertTrue(runtime.capabilities.contains(CatalogCapability.LYRICS))

            val page = runtime.search("Starlight", page = 1, limit = 10)
            assertEquals(2, page.tracks.size)
            assertEquals("Starlight (Hi-Res 演示曲目)", page.tracks[0].title)
            assertEquals("demo", page.tracks[0].sourceKey)
            assertTrue(page.tracks[0].availableQualities.contains(AudioQuality.HI_RES_24BIT))

            val lyric = runtime.fetchLyric(page.tracks[0])
            assertNotNull(lyric)
            assertTrue(lyric!!.lrc.contains("Starlight"))
        } finally {
            runtime.close()
        }
    }

    @Test
    fun fetchesPlaylistDetailsFromCatalogPlugin() = runBlocking {
        val script = """
            /**
             * @name Playlist Catalog
             */
            globalThis.sonoraPlugin = {
              id: 'pl-cat',
              name: 'Playlist Catalog',
              sourceKey: 'custom',
              async search(q) { return { tracks: [], total: 0, hasMore: false }; },
              async getPlaylist(id) {
                return {
                  id,
                  name: 'Curated Mix',
                  description: 'Test Desc',
                  tracks: [{ id: 's1', title: 'Track One', artist: 'Artist A', duration: 200, qualities: ['320k'] }]
                };
              }
            };
        """.trimIndent()

        val runtime = SonoraJsCatalogRuntime("pl-cat", script)
        try {
            runtime.load()
            assertTrue(runtime.capabilities.contains(CatalogCapability.PLAYLISTS))
            val detail = runtime.fetchPlaylist("mix-42")
            assertEquals("Curated Mix", detail.name)
            assertEquals(1, detail.tracks.size)
            assertEquals("Track One", detail.tracks[0].title)
        } finally {
            runtime.close()
        }
    }
}

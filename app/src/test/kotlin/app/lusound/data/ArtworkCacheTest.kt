package app.lusound.data

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtworkCacheTest {
    @Test
    fun storesDeduplicatedBytesBySha256AndDetectsFormat() = runBlocking {
        val dir = createTempDirectory("sonora-art-cache").toFile()
        try {
            val cache = ArtworkCache(dir)
            val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
            val webpBytes = byteArrayOf(0x52, 0x49, 0x46, 0x46, 1, 2, 3, 4)

            val path1 = cache.store(pngBytes)
            val path2 = cache.store(pngBytes)
            assertEquals(path1, path2)
            assertTrue(path1.endsWith(".png"))
            assertTrue(File(path1).isFile)

            val webpPath = cache.store(webpBytes)
            assertTrue(webpPath.endsWith(".webp"))

            cache.clearCache()
            assertFalse(File(path1).exists())
            assertFalse(File(webpPath).exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun fetchAndCacheDownloadsOnceAndHitsDiskCacheAfterwards() = runBlocking {
        val dir = createTempDirectory("sonora-art-fetch").toFile()
        val server = MockWebServer()
        try {
            val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 9, 8, 7, 6)
            server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(pngBytes)))
            server.start()

            val cache = ArtworkCache(dir)
            val client = OkHttpClient()
            val url = server.url("/cover.png").toString()

            val cachedPath = cache.fetchAndCache(url, client)
            assertNotNull(cachedPath)
            assertTrue(requireNotNull(cachedPath).endsWith(".png"))
            assertEquals(1, server.requestCount)

            // Second call must hit disk cache without hitting MockWebServer again.
            val hitPath = cache.fetchAndCache(url, client)
            assertEquals(cachedPath, hitPath)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
            dir.deleteRecursively()
        }
    }
}

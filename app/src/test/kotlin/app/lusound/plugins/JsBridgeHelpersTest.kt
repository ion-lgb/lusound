package app.lusound.plugins

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.KeyPairGenerator
import java.util.Base64
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class JsBridgeHelpersTest {
    @Test
    fun md5MatchesRfcVector() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", JsBridgeHelpers.md5Hex("abc"))
    }

    @Test
    fun aes128And256RoundTripAcrossCbcEcbAndCtr() {
        val plaintext = "Sonora-LuSound-AES-Payload".toByteArray(Charsets.UTF_8)
        val key128 = ByteArray(16) { (it + 1).toByte() }
        val key256 = ByteArray(32) { (it + 3).toByte() }
        val iv = ByteArray(16) { (it + 9).toByte() }

        for (mode in listOf("aes-128-cbc", "aes-128-ecb", "aes-128-ctr")) {
            val enc = JsBridgeHelpers.aesEncrypt(plaintext, mode, key128, iv)
            assertNotNull("encrypt failed for $mode", enc)
            val dec = JsBridgeHelpers.aesDecrypt(enc!!, mode, key128, iv)
            assertArrayEquals("round-trip mismatch for $mode", plaintext, dec)
        }

        val enc256 = JsBridgeHelpers.aesEncrypt(plaintext, "aes-256-cbc", key256, iv)
        assertNotNull(enc256)
        assertArrayEquals(plaintext, JsBridgeHelpers.aesDecrypt(enc256!!, "aes-256-cbc", key256, iv))
    }

    @Test
    fun aesRejectsInvalidKeyOrIvLengthGracefully() {
        val data = "hello".toByteArray()
        val shortKey = ByteArray(8)
        val goodKey128 = ByteArray(16) { 1 }
        val shortIv = ByteArray(4)

        assertNull(JsBridgeHelpers.aesEncrypt(data, "aes-128-cbc", shortKey, ByteArray(16)))
        assertNull(JsBridgeHelpers.aesEncrypt(data, "aes-256-cbc", goodKey128, ByteArray(16)))
        assertNull(JsBridgeHelpers.aesEncrypt(data, "aes-128-cbc", goodKey128, shortIv))
    }

    @Test
    fun rsaEncryptAcceptsPemPublicKey() {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }
        val pair = kpg.generateKeyPair()
        val pem = buildString {
            appendLine("-----BEGIN PUBLIC KEY-----")
            appendLine(Base64.getEncoder().encodeToString(pair.public.encoded))
            appendLine("-----END PUBLIC KEY-----")
        }

        val encrypted = JsBridgeHelpers.rsaEncrypt("sonora-rsa".toByteArray(), pem)
        assertNotNull(encrypted)
        assertEquals(128, encrypted!!.size)
    }

    @Test
    fun zlibSupportsDeflateInflateAndGzipWithLimit() {
        val sample = "LuSound Sonora QuickJS zlib test payload!".repeat(8).toByteArray(Charsets.UTF_8)
        val compressed = JsBridgeHelpers.zlibDeflate(sample)!!
        assertArrayEquals(sample, JsBridgeHelpers.zlibInflate(compressed))

        val gzipOut = ByteArrayOutputStream()
        GZIPOutputStream(gzipOut).use { it.write(sample) }
        assertArrayEquals(sample, JsBridgeHelpers.zlibInflate(gzipOut.toByteArray()))

        // Decompression bomb guard
        assertNull(JsBridgeHelpers.zlibInflate(compressed, maxDecompressedBytes = 32))
    }

    @Test
    fun networkClientBlocksNonHttpSchemesAndRedirects() = runBlocking {
        val network = JsNetworkClient(OkHttpClient(), maxResponseBytes = 1024)
        try {
            network.execute("r1", HttpBridgeRequest(url = "file:///etc/passwd"))
            fail("Expected IOException for file:// scheme")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("http", ignoreCase = true))
        }

        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .addHeader("Location", "file:///etc/passwd"),
            )
            server.start()
            try {
                network.execute("r2", HttpBridgeRequest(url = server.url("/redirect").toString()))
                fail("Expected IOException when redirecting to file://")
            } catch (_: IOException) {
                // Blocked by redirect scheme guard
            }
        }
    }

    @Test
    fun networkClientEnforcesResponseSizeCap() = runBlocking {
        val network = JsNetworkClient(OkHttpClient(), maxResponseBytes = 64)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(200).setBody("A".repeat(256)))
            server.start()
            try {
                network.execute("r3", HttpBridgeRequest(url = server.url("/big").toString()))
                fail("Expected IOException for oversized response")
            } catch (expected: IOException) {
                assertTrue(expected.message.orEmpty().contains("exceeded", ignoreCase = true))
            }
        }
    }
}

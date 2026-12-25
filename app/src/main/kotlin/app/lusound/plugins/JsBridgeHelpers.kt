package app.lusound.plugins

import android.annotation.SuppressLint
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

object JsBridgeHelpers {
    const val DEFAULT_MAX_DECOMPRESSED_BYTES: Int = 32 * 1024 * 1024
    private const val MAX_RANDOM_BYTES: Int = 65_536
    private val secureRandom = SecureRandom()

    fun md5Hex(input: String): String = md5Hex(input.toByteArray(Charsets.UTF_8))

    fun md5Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("MD5").digest(bytes)
        return bytesToHex(digest)
    }

    fun randomBytes(size: Int): ByteArray {
        val count = size.coerceIn(0, MAX_RANDOM_BYTES)
        return ByteArray(count).also { if (count > 0) secureRandom.nextBytes(it) }
    }

    fun aesEncrypt(data: ByteArray, mode: String, key: ByteArray, iv: ByteArray): ByteArray? =
        performAes(Cipher.ENCRYPT_MODE, data, mode, key, iv)

    fun aesDecrypt(data: ByteArray, mode: String, key: ByteArray, iv: ByteArray): ByteArray? =
        performAes(Cipher.DECRYPT_MODE, data, mode, key, iv)

    // ECB/NoPadding modes are mandated by third-party LX Music v2 source scripts for API parameter
    // signing; this is never used to encrypt user credentials or local data.
    @SuppressLint("GetInstance")
    private fun performAes(
        opMode: Int,
        data: ByteArray,
        mode: String,
        key: ByteArray,
        iv: ByteArray,
    ): ByteArray? {
        val normalized = mode.trim().lowercase(Locale.US)
        val expectedKeyLen = when {
            "256" in normalized -> 32
            "192" in normalized -> 24
            else -> 16
        }
        if (key.size != expectedKeyLen) return null

        val isEcb = "ecb" in normalized
        val isCtr = "ctr" in normalized
        if (!isEcb && iv.size != 16) return null

        val padding = if ("nopadding" in normalized || isCtr) "NoPadding" else "PKCS5Padding"
        val blockMode = when {
            isEcb -> "ECB"
            isCtr -> "CTR"
            else -> "CBC"
        }

        return try {
            val cipher = Cipher.getInstance("AES/$blockMode/$padding")
            val secretKey = SecretKeySpec(key, "AES")
            if (isEcb) {
                cipher.init(opMode, secretKey)
            } else {
                cipher.init(opMode, secretKey, IvParameterSpec(iv))
            }
            cipher.doFinal(data)
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun rsaEncrypt(data: ByteArray, pemPublicKey: String): ByteArray? {
        val cleaned = pemPublicKey
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split('\n')
            .filter { !it.trim().startsWith("-----") }
            .joinToString("")
            .trim()
        if (cleaned.isEmpty()) return null

        return try {
            val der = Base64.getMimeDecoder().decode(cleaned)
            val keySpec = X509EncodedKeySpec(der)
            val publicKey = KeyFactory.getInstance("RSA").generatePublic(keySpec)
            val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
            cipher.init(Cipher.ENCRYPT_MODE, publicKey)
            cipher.doFinal(data)
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun zlibDeflate(data: ByteArray): ByteArray? {
        if (data.isEmpty()) return ByteArray(0)
        val deflater = Deflater()
        return try {
            deflater.setInput(data)
            deflater.finish()
            val out = ByteArrayOutputStream(data.size)
            val buf = ByteArray(16_384)
            while (!deflater.finished()) {
                val count = deflater.deflate(buf)
                if (count == 0 && deflater.needsInput()) break
                out.write(buf, 0, count)
            }
            out.toByteArray()
        } catch (_: IllegalArgumentException) {
            null
        } finally {
            deflater.end()
        }
    }

    fun zlibInflate(data: ByteArray, maxDecompressedBytes: Int = DEFAULT_MAX_DECOMPRESSED_BYTES): ByteArray? {
        if (data.isEmpty()) return ByteArray(0)
        // GZIP magic header 0x1f 0x8b
        if (data.size >= 2 && data[0] == 0x1F.toByte() && data[1] == 0x8B.toByte()) {
            inflateGzip(data, maxDecompressedBytes)?.let { return it }
        }
        // Standard zlib stream, then raw deflate fallback
        return inflateWithNoWrap(data, nowrap = false, maxDecompressedBytes = maxDecompressedBytes)
            ?: inflateWithNoWrap(data, nowrap = true, maxDecompressedBytes = maxDecompressedBytes)
    }

    private fun inflateWithNoWrap(
        data: ByteArray,
        nowrap: Boolean,
        maxDecompressedBytes: Int,
    ): ByteArray? {
        val inflater = Inflater(nowrap)
        return try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16_384)
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                    continue
                }
                if (out.size() + count > maxDecompressedBytes) return null
                out.write(buf, 0, count)
            }
            if (!inflater.finished()) null else out.toByteArray()
        } catch (_: DataFormatException) {
            null
        } finally {
            inflater.end()
        }
    }

    private fun inflateGzip(data: ByteArray, maxDecompressedBytes: Int): ByteArray? = try {
        GZIPInputStream(ByteArrayInputStream(data)).use { gzip ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16_384)
            while (true) {
                val read = gzip.read(buf)
                if (read < 0) break
                if (out.size() + read > maxDecompressedBytes) return null
                out.write(buf, 0, read)
            }
            out.toByteArray()
        }
    } catch (_: IOException) {
        null
    }

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        val out = ByteArrayOutputStream(clean.length / 2)
        var i = 0
        while (i + 1 < clean.length) {
            val byteVal = clean.substring(i, i + 2).toIntOrNull(16)
            if (byteVal != null) out.write(byteVal)
            i += 2
        }
        return out.toByteArray()
    }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    fun encodeBase64(bytes: ByteArray): String =
        Base64.getEncoder().encodeToString(bytes)

    fun decodeBase64(input: String): ByteArray {
        val cleaned = input.replace(Regex("\\s+"), "")
        return try {
            Base64.getDecoder().decode(cleaned)
        } catch (_: IllegalArgumentException) {
            ByteArray(0)
        }
    }
}

data class HttpBridgeRequest(
    val url: String,
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val form: Map<String, String>? = null,
    val bodyText: String? = null,
    val bodyBytes: ByteArray? = null,
    val timeoutMs: Long? = null,
)

data class HttpBridgeResponse(
    val statusCode: Int,
    val statusMessage: String,
    val headers: Map<String, String>,
    val bodyString: String,
    val finalUrl: String,
)

/**
 * Sandboxed OkHttp executor for JS plugin `request(...)` calls:
 * - Allows only `http` / `https` URLs (including redirect targets)
 * - Caps concurrent in-flight calls and response payload size (32 MB)
 * - Clamps request timeout to 1s..15s
 */
class JsNetworkClient(
    baseClient: OkHttpClient = OkHttpClient(),
    maxConcurrentRequests: Int = 16,
    private val maxResponseBytes: Int = JsBridgeHelpers.DEFAULT_MAX_DECOMPRESSED_BYTES,
) {
    private val concurrencyLimit = Semaphore(maxConcurrentRequests)
    private val inFlight = ConcurrentHashMap<String, Call>()

    private val client: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            val scheme = request.url.scheme.lowercase(Locale.US)
            if (scheme != "http" && scheme != "https") {
                throw IOException("Unsupported redirect scheme: $scheme")
            }
            chain.proceed(request)
        }
        .build()

    suspend fun execute(reqId: String, spec: HttpBridgeRequest): HttpBridgeResponse = withContext(Dispatchers.IO) {
        val parsed = spec.url.trim().toHttpUrlOrNull()
        if (parsed == null || (parsed.scheme != "http" && parsed.scheme != "https")) {
            throw IOException("Unsupported or invalid URL (only http/https allowed): ${spec.url}")
        }

        val timeoutSec = ((spec.timeoutMs ?: 8_000L) / 1000L).coerceIn(1L, 15L)
        val reqBuilder = Request.Builder().url(parsed)
        spec.headers.forEach { (k, v) -> reqBuilder.header(k, v) }

        val method = spec.method.trim().uppercase(Locale.US).ifEmpty { "GET" }
        val requestBody = when {
            spec.form != null -> {
                val formBuilder = FormBody.Builder(Charsets.UTF_8)
                spec.form.forEach { (k, v) -> formBuilder.add(k, v) }
                formBuilder.build()
            }
            spec.bodyBytes != null -> spec.bodyBytes.toRequestBody(
                spec.headers.entries.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                    ?.value?.toMediaType(),
            )
            spec.bodyText != null -> {
                val contentType = spec.headers.entries
                    .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                    ?.value
                    ?: if (spec.bodyText.trimStart().let { it.startsWith("{") || it.startsWith("[") }) {
                        "application/json; charset=utf-8"
                    } else {
                        "text/plain; charset=utf-8"
                    }
                spec.bodyText.toRequestBody(contentType.toMediaType())
            }
            method == "POST" || method == "PUT" || method == "PATCH" ->
                ByteArray(0).toRequestBody(null)
            else -> null
        }

        reqBuilder.method(method, requestBody)
        val callClient = if (timeoutSec == 8L) {
            client
        } else {
            client.newBuilder()
                .callTimeout((timeoutSec + 2L).coerceAtMost(16L), TimeUnit.SECONDS)
                .readTimeout(timeoutSec, TimeUnit.SECONDS)
                .build()
        }

        concurrencyLimit.withPermit {
            val call = callClient.newCall(reqBuilder.build())
            inFlight[reqId] = call
            try {
                call.execute().use { response ->
                    if (response.code in 300..399) {
                        val location = response.header("Location")?.trim()
                        if (!location.isNullOrEmpty() && !location.startsWith("/") && !location.startsWith("?")) {
                            val scheme = location.substringBefore(':', "").lowercase(Locale.US)
                            if (scheme.isNotEmpty() && scheme != "http" && scheme != "https" &&
                                scheme.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }
                            ) {
                                throw IOException("Unsupported redirect scheme: $scheme")
                            }
                        }
                    }
                    val contentLength = response.body.contentLength()
                    if (contentLength > maxResponseBytes) {
                        throw IOException("Response body exceeded maximum allowed size (${maxResponseBytes / (1024 * 1024)} MB)")
                    }
                    val bytes = readBoundedBytes(response.body.byteStream(), maxResponseBytes)
                    val lowerHeaders = buildMap {
                        for (i in 0 until response.headers.size) {
                            put(response.headers.name(i).lowercase(Locale.US), response.headers.value(i))
                        }
                    }
                    HttpBridgeResponse(
                        statusCode = response.code,
                        statusMessage = response.message,
                        headers = lowerHeaders,
                        bodyString = String(bytes, Charsets.UTF_8),
                        finalUrl = response.request.url.toString(),
                    )
                }
            } finally {
                inFlight.remove(reqId, call)
            }
        }
    }

    fun cancel(reqId: String) {
        inFlight.remove(reqId)?.cancel()
    }

    fun cancelAll() {
        val calls = inFlight.values.toList()
        inFlight.clear()
        calls.forEach { it.cancel() }
    }

    private fun readBoundedBytes(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IOException("Response body exceeded maximum allowed size (${maxBytes / (1024 * 1024)} MB)")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }
}

package app.lusound.plugins

import app.lusound.core.contract.AudioStreamResolver
import app.lusound.core.model.AudioQuality
import app.lusound.core.model.LyricPayload
import app.lusound.core.model.PluginDiagnosticLog
import app.lusound.core.model.PluginException
import app.lusound.core.model.PluginMetadata
import app.lusound.core.model.PluginUpdateAlert
import app.lusound.core.model.ResolvedAudioStream
import app.lusound.core.model.SourcePlatformCapability
import app.lusound.core.model.Track
import com.dokar.quickjs.binding.function
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/**
 * Single-threaded QuickJS runtime executing an LX Music v2 custom source script.
 * Ported 1:1 from upstream SonoraPlugins `LXCustomSourceRuntime`.
 */
class LxCustomSourceRuntime(
    override val id: String,
    val rawScript: String,
    fallbackName: String = "LX 自定义音源",
    baseHttpClient: OkHttpClient = OkHttpClient(),
) : AudioStreamResolver, AutoCloseable {

    val metadata: PluginMetadata = SourceMetadataParser.parseMetadata(rawScript, fallbackName)

    private val json = Json { ignoreUnknownKeys = true }
    private val networkClient = JsNetworkClient(baseHttpClient)
    private val sandbox = JsSandboxHost("lx-$id", networkClient, ::appendLog)

    @Volatile
    private var _capabilities: List<SourcePlatformCapability> = emptyList()

    @Volatile
    private var _supportedSources: Map<String, List<AudioQuality>> = emptyMap()

    @Volatile
    private var _updateAlert: PluginUpdateAlert? = null

    @Volatile
    private var onUpdateAlert: ((PluginUpdateAlert) -> Unit)? = null

    private val _logs = CopyOnWriteArrayList<PluginDiagnosticLog>()
    private val initedDeferred = CompletableDeferred<List<SourcePlatformCapability>>()
    private val pendingRequests = ConcurrentHashMap<String, CompletableDeferred<String>>()

    val capabilities: List<SourcePlatformCapability>
        get() = _capabilities

    override val supportedSources: Map<String, List<AudioQuality>>
        get() = _supportedSources

    val logs: List<PluginDiagnosticLog>
        get() = _logs.toList()

    val updateAlert: PluginUpdateAlert?
        get() = _updateAlert

    fun setOnUpdateAlert(handler: ((PluginUpdateAlert) -> Unit)?) {
        onUpdateAlert = handler
    }

    suspend fun load(timeoutMs: Long = 5_000L): List<SourcePlatformCapability> {
        sandbox.initialize { qjs ->
            qjs.function("__sonoraLxSend") { args ->
                val eventName = args.getOrNull(0)?.toString().orEmpty()
                val dataJson = args.getOrNull(1)?.toString() ?: "{}"
                handleLxSend(eventName, dataJson)
            }

            qjs.function("__sonoraFinishInvoke") { args ->
                val reqId = args.getOrNull(0)?.toString().orEmpty()
                val errMsg = args.getOrNull(1)?.toString()?.takeIf { it.isNotEmpty() }
                val resultJson = args.getOrNull(2)?.toString() ?: "null"
                val deferred = pendingRequests.remove(reqId) ?: return@function
                if (errMsg != null) {
                    deferred.completeExceptionally(PluginException.ScriptExecutionFailed(errMsg))
                } else {
                    deferred.complete(resultJson)
                }
            }
        }

        val infoJson = json.encodeToString(
            buildJsonObject {
                put("name", metadata.name)
                put("description", metadata.description)
                put("version", metadata.version)
                put("author", metadata.author)
                put("homepage", metadata.homepage)
                put("rawScript", rawScript)
            },
        )

        val setupScript = """
        (function() {
            globalThis.__sonoraLXHandlers = {};
            const infoObj = $infoJson;
            globalThis.lx = {
                EVENT_NAMES: {
                    inited: 'inited',
                    request: 'request',
                    updateAlert: 'updateAlert'
                },
                env: 'desktop',
                version: '2.0.0',
                currentScriptInfo: infoObj,
                utils: globalThis.__sonoraUtils,
                request: globalThis.__sonoraRequest,
                on: function(eventName, handler) {
                    globalThis.__sonoraLXHandlers[String(eventName)] = handler;
                },
                send: function(eventName, data) {
                    __sonoraLxSend(String(eventName), JSON.stringify(data === undefined ? null : data));
                    return Promise.resolve();
                }
            };

            globalThis.__sonoraInvokeLXRequest = function(reqId, payload) {
                const handler = globalThis.__sonoraLXHandlers['request'];
                if (typeof handler !== 'function') {
                    __sonoraFinishInvoke(reqId, 'No request handler registered in LX script', null);
                    return;
                }
                const finishOk = (res) => {
                    try {
                        __sonoraFinishInvoke(reqId, null, JSON.stringify(res === undefined ? null : res));
                    } catch (e) {
                        __sonoraFinishInvoke(reqId, String(e && e.message ? e.message : e), null);
                    }
                };
                const finishErr = (err) => {
                    __sonoraFinishInvoke(reqId, String(err && err.message ? err.message : err), null);
                };
                try {
                    if (handler.length >= 2) {
                        let settled = false;
                        const ret = handler(payload, function(err, res) {
                            if (settled) return;
                            settled = true;
                            if (err) finishErr(err);
                            else finishOk(res);
                        });
                        if (ret && typeof ret.then === 'function') {
                            ret.then(
                                res => { if (!settled) { settled = true; finishOk(res); } },
                                err => { if (!settled) { settled = true; finishErr(err); } }
                            );
                        }
                    } else {
                        const ret = handler(payload);
                        if (ret && typeof ret.then === 'function') {
                            ret.then(finishOk, finishErr);
                        } else {
                            finishOk(ret);
                        }
                    }
                } catch (e) {
                    finishErr(e);
                }
            };
        })();
        """.trimIndent()

        sandbox.evaluate(setupScript)

        try {
            sandbox.evaluate(rawScript)
        } catch (error: Throwable) {
            val msg = error.message ?: "Script syntax/runtime error"
            appendLog(PluginDiagnosticLog.Level.ERROR, msg)
            val ex = PluginException.InvalidScript(msg)
            initedDeferred.completeExceptionally(ex)
            throw ex
        }

        return try {
            withTimeout(timeoutMs) {
                initedDeferred.await()
            }
        } catch (_: TimeoutCancellationException) {
            throw PluginException.InitializationTimeout(metadata.name)
        }
    }

    override fun canResolve(track: Track): Boolean =
        track.isRemote && _supportedSources.containsKey(track.sourceKey)

    override fun availableQualities(forTrack: Track): List<AudioQuality> {
        val sourceQualities = _supportedSources[forTrack.sourceKey].orEmpty()
        if (sourceQualities.isEmpty()) return emptyList()
        if (forTrack.availableQualities.isEmpty()) return sourceQualities
        val trackSet = forTrack.availableQualities.toSet()
        val intersected = sourceQualities.filter { it in trackSet }
        return intersected.ifEmpty { sourceQualities }
    }

    override suspend fun resolveStream(
        forTrack: Track,
        preferredQuality: AudioQuality,
        allowFallback: Boolean,
    ): ResolvedAudioStream {
        val sourceQualities = _supportedSources[forTrack.sourceKey]
        if (sourceQualities.isNullOrEmpty()) {
            throw PluginException.UnsupportedSource(forTrack.sourceKey)
        }

        val avail = availableQualities(forTrack)
        val attempts = AudioQuality.fallbackSequence(preferredQuality, avail, allowFallback).take(4)
        if (attempts.isEmpty()) {
            throw PluginException.UnsupportedQuality(preferredQuality, avail)
        }

        val deadlineNs = System.nanoTime() + 14_000L * 1_000_000L
        var lastError: Throwable = PluginException.UnsupportedQuality(preferredQuality, avail)
        for ((index, quality) in attempts.withIndex()) {
            val remainingMs = (deadlineNs - System.nanoTime()) / 1_000_000L
            if (index > 0 && remainingMs < 1_000L) {
                appendLog(PluginDiagnosticLog.Level.WARNING, "解析总耗时达到上限，停止继续降级 [${forTrack.title}]")
                break
            }
            val perCallTimeoutMs = if (index == 0) 8_000L else remainingMs.coerceIn(1_500L, 6_000L)
            try {
                val resultJson = invokeRequest(
                    source = forTrack.sourceKey,
                    action = "musicUrl",
                    track = forTrack,
                    quality = quality,
                    timeoutMs = perCallTimeoutMs,
                )
                val resolved = parseStreamResult(resultJson, quality)
                if (resolved != null) {
                    appendLog(PluginDiagnosticLog.Level.INFO, "解析成功 [${forTrack.title}] 音质: ${quality.shortBadge}")
                    return resolved
                }
                lastError = PluginException.InvalidStreamUrl(resultJson.take(120).ifBlank { quality.shortBadge })
                appendLog(PluginDiagnosticLog.Level.WARNING, "音质 ${quality.shortBadge} 返回空或无效播放地址，继续尝试下一档")
            } catch (error: Throwable) {
                lastError = error
                appendLog(PluginDiagnosticLog.Level.WARNING, "音质 ${quality.shortBadge} 解析失败: ${error.message}")
            }
        }
        throw lastError
    }

    suspend fun fetchLyric(forTrack: Track): LyricPayload? {
        val supportsLyric = _capabilities.firstOrNull { it.sourceKey == forTrack.sourceKey }
            ?.actions?.contains("lyric") == true
        if (!supportsLyric) return null

        val resultJson = invokeRequest(
            source = forTrack.sourceKey,
            action = "lyric",
            track = forTrack,
            quality = AudioQuality.STANDARD_128,
        )
        val element = runCatching { json.parseToJsonElement(resultJson) }.getOrNull() ?: return null
        return when (element) {
            is JsonObject -> {
                val lrc = (element["lyric"] as? JsonPrimitive)?.content
                    ?: (element["lrc"] as? JsonPrimitive)?.content
                    ?: ""
                if (lrc.isEmpty()) return null
                LyricPayload(
                    lrc = lrc,
                    tlyric = (element["tlyric"] as? JsonPrimitive)?.content,
                    rlyric = (element["rlyric"] as? JsonPrimitive)?.content,
                    sourceLabel = metadata.name,
                )
            }
            is JsonPrimitive -> {
                val str = if (element.isString) element.content else ""
                if (str.isNotEmpty()) LyricPayload(lrc = str, sourceLabel = metadata.name) else null
            }
            else -> null
        }
    }

    private suspend fun invokeRequest(
        source: String,
        action: String,
        track: Track,
        quality: AudioQuality,
        timeoutMs: Long = if (action == "musicUrl") 8_000L else 12_000L,
    ): String {
        val reqId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<String>()
        pendingRequests[reqId] = deferred

        val songId = track.remoteId ?: track.id
        val musicInfoJson = buildJsonObject {
            put("name", track.title)
            put("singer", track.artist)
            put("albumName", track.album)
            put("interval", track.displayDuration)
            put("source", source)
            put(
                "meta",
                buildJsonObject {
                    put("songId", songId)
                    put("albumName", track.album)
                },
            )
            when (source.lowercase(Locale.US)) {
                "kg" -> {
                    put("hash", track.extraMetadata["hash"] ?: songId)
                    put("id", songId)
                }
                "tx", "kw" -> {
                    put("songmid", track.extraMetadata["songmid"] ?: songId)
                    put("id", track.extraMetadata["numericId"] ?: songId)
                }
                "mg" -> {
                    val mgId = track.extraMetadata["id"] ?: songId
                    put("songmid", mgId)
                    put("id", mgId)
                    track.extraMetadata["copyrightId"]?.let { put("copyrightId", it) }
                    track.extraMetadata["contentId"]?.let { put("contentId", it) }
                }
                else -> {
                    put("id", songId)
                    put("songmid", songId)
                }
            }
            val reserved = setOf("name", "singer", "albumName", "interval", "source", "meta", "hash", "id", "songmid", "copyrightId", "contentId")
            track.extraMetadata.forEach { (k, v) ->
                if (k !in reserved) put(k, v)
            }
        }

        val payloadJson = json.encodeToString(
            buildJsonObject {
                put("source", source)
                put("action", action)
                put(
                    "info",
                    buildJsonObject {
                        put("type", quality.lxKey)
                        put("musicInfo", musicInfoJson)
                    },
                )
            },
        )

        sandbox.evaluate("globalThis.__sonoraInvokeLXRequest(${JsonPrimitive(reqId)}, $payloadJson);")

        return try {
            withTimeout(timeoutMs) {
                deferred.await()
            }
        } catch (_: TimeoutCancellationException) {
            pendingRequests.remove(reqId)
            throw PluginException.ScriptExecutionFailed("请求超时 (${quality.shortBadge})")
        }
    }

    private fun handleLxSend(eventName: String, dataJson: String) {
        when (eventName) {
            "inited" -> {
                val parsedCaps = parseInitedSources(dataJson)
                _capabilities = parsedCaps
                _supportedSources = parsedCaps.associate { it.sourceKey to it.qualities }
                val summary = parsedCaps.joinToString(", ") { it.sourceKey }
                appendLog(PluginDiagnosticLog.Level.INFO, "初始化成功，支持平台：$summary")
                initedDeferred.complete(parsedCaps)
            }
            "updateAlert" -> handleUpdateAlert(dataJson)
        }
    }

    private fun handleUpdateAlert(dataJson: String) {
        val obj = runCatching { json.parseToJsonElement(dataJson) as? JsonObject }.getOrNull() ?: return
        val logText = (obj["log"] as? JsonPrimitive)?.content?.trim().orEmpty()
        val rawUrl = (
            (obj["updateUrl"] as? JsonPrimitive)?.content
                ?: (obj["updateURL"] as? JsonPrimitive)?.content
                ?: (obj["url"] as? JsonPrimitive)?.content
            )?.trim()?.takeIf { it.isNotEmpty() }

        if (logText.isEmpty() && rawUrl == null) return
        val displayLog = logText.ifEmpty { "发现新版本音源脚本" }
        val alert = PluginUpdateAlert(
            pluginId = id,
            log = displayLog,
            updateUrl = rawUrl,
        )
        _updateAlert = alert
        if (rawUrl != null) {
            appendLog(PluginDiagnosticLog.Level.INFO, "源更新提示：$displayLog（更新地址：${redactSensitiveQuery(rawUrl)}）")
        } else {
            appendLog(PluginDiagnosticLog.Level.INFO, "源更新提示：$displayLog")
        }
        onUpdateAlert?.invoke(alert)
    }

    private fun parseStreamResult(resultJson: String, quality: AudioQuality): ResolvedAudioStream? {
        val el = runCatching { json.parseToJsonElement(resultJson) }.getOrNull() ?: return null
        if (el is JsonPrimitive && el.isString) {
            val url = el.content.trim()
            return if (isPlayableStreamUrl(url)) {
                ResolvedAudioStream(url = url, quality = quality, sourcePluginId = id)
            } else {
                null
            }
        }
        if (el is JsonObject) {
            val url = (el["url"] as? JsonPrimitive)?.content?.trim().orEmpty()
            if (!isPlayableStreamUrl(url)) return null
            val headers = (el["headers"] as? JsonObject)?.entries?.mapNotNull { (k, v) ->
                (v as? JsonPrimitive)?.content?.let { k to it }
            }?.toMap().orEmpty()
            val actualQuality = (el["type"] as? JsonPrimitive)?.content?.let(AudioQuality::fromLxKey) ?: quality
            return ResolvedAudioStream(
                url = url,
                headers = headers,
                quality = actualQuality,
                sourcePluginId = id,
            )
        }
        return null
    }

    private fun appendLog(level: PluginDiagnosticLog.Level, message: String) {
        val sanitized = Regex("https?://[^\\s\"'<>]+").replace(message) { match ->
            redactSensitiveQuery(match.value)
        }
        _logs.add(PluginDiagnosticLog(pluginId = id, level = level, message = sanitized))
        while (_logs.size > 200) {
            _logs.removeAt(0)
        }
    }

    override fun close() {
        val pending = pendingRequests.values.toList()
        pendingRequests.clear()
        val err = PluginException.ScriptExecutionFailed("插件运行时已释放")
        pending.forEach { it.completeExceptionally(err) }
        initedDeferred.completeExceptionally(err)
        sandbox.close()
    }

    companion object {
        fun isPlayableStreamUrl(rawUrl: String): Boolean {
            val trimmed = rawUrl.trim()
            if (trimmed.startsWith("file://")) {
                return trimmed.removePrefix("file://").isNotEmpty()
            }
            val parsed = trimmed.toHttpUrlOrNull() ?: return false
            val path = parsed.encodedPath
            val hasMeaningfulPath = path.isNotEmpty() && path != "/"
            val hasQuery = !parsed.encodedQuery.isNullOrEmpty()
            return hasMeaningfulPath || hasQuery
        }

        fun parseInitedSources(dataJson: String): List<SourcePlatformCapability> {
            val root = runCatching { Json.parseToJsonElement(dataJson) as? JsonObject }.getOrNull() ?: return emptyList()
            val sources = root["sources"] as? JsonObject ?: return emptyList()

            val result = mutableListOf<SourcePlatformCapability>()
            for ((sourceKey, rawVal) in sources) {
                val srcObj = rawVal as? JsonObject ?: continue
                val name = (srcObj["name"] as? JsonPrimitive)?.content ?: sourceKey.uppercase(Locale.US)
                val type = (srcObj["type"] as? JsonPrimitive)?.content ?: "music"
                val actions = (srcObj["actions"] as? JsonArray)?.mapNotNull {
                    (it as? JsonPrimitive)?.content
                } ?: listOf("musicUrl")

                val qArray = (srcObj["qualitys"] as? JsonArray) ?: (srcObj["qualities"] as? JsonArray)
                val parsedQualities = if (qArray != null) {
                    qArray.mapNotNull { (it as? JsonPrimitive)?.content?.let(AudioQuality::fromLxKey) }
                } else {
                    srcObj.keys.mapNotNull(AudioQuality::fromLxKey).sortedBy { it.rank }
                }.distinct()

                val friendlyName = if (name.equals(sourceKey, ignoreCase = true)) {
                    LxPlatformInfo.displayName(sourceKey)
                } else {
                    name
                }

                result.add(
                    SourcePlatformCapability(
                        sourceKey = sourceKey,
                        displayName = friendlyName,
                        type = type,
                        actions = actions,
                        qualities = parsedQualities,
                    ),
                )
            }
            return result.sortedBy { it.sourceKey }
        }

        fun redactSensitiveQuery(rawUrl: String): String {
            val parsed = rawUrl.toHttpUrlOrNull() ?: return rawUrl
            if (parsed.querySize == 0) return rawUrl
            val sensitive = setOf("key", "apikey", "api_key", "token", "secret", "password", "pwd", "auth", "sign", "vkey", "mask")
            val builder = parsed.newBuilder()
            for (i in 0 until parsed.querySize) {
                val name = parsed.queryParameterName(i)
                if (name.lowercase(Locale.US) in sensitive) {
                    builder.setQueryParameter(name, "REDACTED")
                }
            }
            return builder.build().toString()
        }
    }
}

package app.lusound.plugins

import app.lusound.core.contract.MusicCatalogProvider
import app.lusound.core.model.AudioQuality
import app.lusound.core.model.CatalogCapability
import app.lusound.core.model.LyricPayload
import app.lusound.core.model.PlaylistDetail
import app.lusound.core.model.PluginDiagnosticLog
import app.lusound.core.model.PluginException
import app.lusound.core.model.PluginMetadata
import app.lusound.core.model.SearchResultPage
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import com.dokar.quickjs.binding.function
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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * Single-threaded QuickJS runtime for open Sonora Catalog plugins (`globalThis.sonoraPlugin`).
 * Ported 1:1 from upstream SonoraPlugins `SonoraJSCatalogRuntime`.
 */
class SonoraJsCatalogRuntime(
    override val id: String,
    val rawScript: String,
    fallbackName: String = "目录源插件",
    baseHttpClient: OkHttpClient = OkHttpClient(),
) : MusicCatalogProvider, AutoCloseable {

    val metadata: PluginMetadata = SourceMetadataParser.parseMetadata(rawScript, fallbackName)

    private val json = Json { ignoreUnknownKeys = true }
    private val networkClient = JsNetworkClient(baseHttpClient)
    private val sandbox = JsSandboxHost("catalog-$id", networkClient, ::appendLog)

    @Volatile
    private var _displayName: String = metadata.name

    @Volatile
    private var _defaultSourceKey: String = metadata.sourceKey ?: "custom"

    @Volatile
    private var _capabilities: Set<CatalogCapability> = setOf(CatalogCapability.SEARCH)

    private val _logs = CopyOnWriteArrayList<PluginDiagnosticLog>()
    private val pendingCalls = ConcurrentHashMap<String, CompletableDeferred<String>>()

    override val displayName: String
        get() = _displayName

    override val capabilities: Set<CatalogCapability>
        get() = _capabilities

    val sourceKey: String
        get() = _defaultSourceKey

    val logs: List<PluginDiagnosticLog>
        get() = _logs.toList()

    suspend fun load() {
        sandbox.initialize { qjs ->
            qjs.function("__sonoraFinishCatalog") { args ->
                val reqId = args.getOrNull(0)?.toString().orEmpty()
                val errMsg = args.getOrNull(1)?.toString()?.takeIf { it.isNotEmpty() }
                val resultJson = args.getOrNull(2)?.toString() ?: "null"
                val deferred = pendingCalls.remove(reqId) ?: return@function
                if (errMsg != null) {
                    deferred.completeExceptionally(PluginException.ScriptExecutionFailed(errMsg))
                } else {
                    deferred.complete(resultJson)
                }
            }
        }

        val setupScript = """
        (function() {
            globalThis.sonora = {
                utils: globalThis.__sonoraUtils,
                request: globalThis.__sonoraRequest
            };
            globalThis.__sonoraCallCatalog = function(reqId, methodName, args) {
                const plugin = globalThis.sonoraPlugin;
                if (!plugin || typeof plugin[methodName] !== 'function') {
                    __sonoraFinishCatalog(reqId, 'Method not implemented: ' + methodName, null);
                    return;
                }
                const finishOk = (res) => {
                    try {
                        __sonoraFinishCatalog(reqId, null, JSON.stringify(res === undefined ? null : res));
                    } catch (e) {
                        __sonoraFinishCatalog(reqId, String(e && e.message ? e.message : e), null);
                    }
                };
                const finishErr = (err) => {
                    __sonoraFinishCatalog(reqId, String(err && err.message ? err.message : err), null);
                };
                try {
                    const ret = plugin[methodName].apply(plugin, args || []);
                    if (ret && typeof ret.then === 'function') {
                        ret.then(finishOk, finishErr);
                    } else {
                        finishOk(ret);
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
            throw PluginException.InvalidScript(error.message ?: "Script error")
        }

        val probeJson = sandbox.evaluateString(
            """
            (function() {
                const p = globalThis.sonoraPlugin;
                if (!p || typeof p !== 'object') return JSON.stringify({ missing: true });
                return JSON.stringify({
                    missing: false,
                    name: typeof p.name === 'string' ? p.name : null,
                    sourceKey: typeof p.sourceKey === 'string' ? p.sourceKey : null,
                    hasSearch: typeof p.search === 'function',
                    hasPlaylist: typeof p.getPlaylist === 'function',
                    hasLyric: typeof p.getLyric === 'function'
                });
            })();
            """.trimIndent(),
        )

        val info = runCatching { json.parseToJsonElement(probeJson) as? JsonObject }.getOrNull()
        if (info == null || info["missing"]?.jsonPrimitive?.booleanOrNull != false) {
            throw PluginException.InvalidScript("未找到 globalThis.sonoraPlugin 导出对象")
        }
        (info["name"] as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() }?.let { _displayName = it }
        (info["sourceKey"] as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() }?.let { _defaultSourceKey = it }

        _capabilities = buildSet {
            if (info["hasSearch"]?.jsonPrimitive?.booleanOrNull == true) add(CatalogCapability.SEARCH)
            if (info["hasPlaylist"]?.jsonPrimitive?.booleanOrNull == true) add(CatalogCapability.PLAYLISTS)
            if (info["hasLyric"]?.jsonPrimitive?.booleanOrNull == true) add(CatalogCapability.LYRICS)
        }
    }

    override suspend fun search(query: String, page: Int, limit: Int): SearchResultPage {
        val argsJson = json.encodeToString(
            buildJsonArray {
                add(JsonPrimitive(query))
                add(JsonPrimitive(page))
                add(JsonPrimitive(limit))
            },
        )
        val resultJson = callMethod("search", argsJson)
        val el = runCatching { json.parseToJsonElement(resultJson) }.getOrNull()
        val items = when (el) {
            is JsonObject -> (el["tracks"] as? JsonArray).orEmpty()
            is JsonArray -> el
            else -> emptyList()
        }
        val tracks = items.mapNotNull { item ->
            (item as? JsonObject)?.let { decodeTrack(it, _defaultSourceKey) }
        }
        val total = (el as? JsonObject)?.get("total")?.let { (it as? JsonPrimitive)?.intOrNull } ?: tracks.size
        val hasMore = (el as? JsonObject)?.get("hasMore")?.let { (it as? JsonPrimitive)?.booleanOrNull } ?: false
        return SearchResultPage(
            tracks = tracks,
            page = page,
            totalCount = total,
            hasMore = hasMore,
            sourceName = displayName,
        )
    }

    override suspend fun fetchPlaylist(id: String): PlaylistDetail {
        val argsJson = json.encodeToString(buildJsonArray { add(JsonPrimitive(id)) })
        val resultJson = callMethod("getPlaylist", argsJson)
        val dict = runCatching { json.parseToJsonElement(resultJson) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
        val items = (dict["tracks"] as? JsonArray).orEmpty()
        val tracks = items.mapNotNull { item ->
            (item as? JsonObject)?.let { decodeTrack(it, _defaultSourceKey) }
        }
        return PlaylistDetail(
            id = (dict["id"] as? JsonPrimitive)?.content ?: id,
            name = (dict["name"] as? JsonPrimitive)?.content ?: "歌单",
            descriptionText = (dict["description"] as? JsonPrimitive)?.content.orEmpty(),
            artworkUrl = (dict["artworkURL"] as? JsonPrimitive)?.content,
            tracks = tracks,
            sourceName = displayName,
        )
    }

    override suspend fun fetchLyric(forTrack: Track): LyricPayload? {
        if (CatalogCapability.LYRICS !in _capabilities) return null
        val trackObj = buildJsonObject {
            put("id", forTrack.remoteId ?: forTrack.id)
            put("title", forTrack.title)
            put("artist", forTrack.artist)
            put("album", forTrack.album)
            put("sourceKey", forTrack.sourceKey)
        }
        val argsJson = json.encodeToString(buildJsonArray { add(trackObj) })
        val resultJson = callMethod("getLyric", argsJson)
        val el = runCatching { json.parseToJsonElement(resultJson) }.getOrNull() ?: return null
        return when (el) {
            is JsonObject -> {
                val lrc = (el["lrc"] as? JsonPrimitive)?.content
                    ?: (el["lyric"] as? JsonPrimitive)?.content
                    ?: ""
                if (lrc.isEmpty()) return null
                LyricPayload(
                    lrc = lrc,
                    tlyric = (el["tlyric"] as? JsonPrimitive)?.content,
                    rlyric = (el["rlyric"] as? JsonPrimitive)?.content,
                    sourceLabel = displayName,
                )
            }
            is JsonPrimitive -> {
                val str = if (el.isString) el.content else ""
                if (str.isNotEmpty()) LyricPayload(lrc = str, sourceLabel = displayName) else null
            }
            else -> null
        }
    }

    private suspend fun callMethod(methodName: String, argsJson: String, timeoutMs: Long = 15_000L): String {
        val reqId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<String>()
        pendingCalls[reqId] = deferred

        sandbox.evaluate(
            "globalThis.__sonoraCallCatalog(${JsonPrimitive(reqId)}, ${JsonPrimitive(methodName)}, $argsJson);",
        )

        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } catch (_: TimeoutCancellationException) {
            pendingCalls.remove(reqId)
            throw PluginException.ScriptExecutionFailed("目录插件调用超时：$methodName")
        }
    }

    private fun decodeTrack(obj: JsonObject, defaultSourceKey: String): Track? {
        val title = (obj["title"] as? JsonPrimitive)?.content
            ?: (obj["name"] as? JsonPrimitive)?.content
            ?: return null
        if (title.isEmpty()) return null
        val remoteId = (obj["remoteId"] as? JsonPrimitive)?.content
            ?: (obj["id"] as? JsonPrimitive)?.content
            ?: UUID.randomUUID().toString()
        val sourceKey = (obj["sourceKey"] as? JsonPrimitive)?.content ?: defaultSourceKey
        val artist = (obj["artist"] as? JsonPrimitive)?.content
            ?: (obj["singer"] as? JsonPrimitive)?.content
            ?: "未知艺人"
        val album = (obj["album"] as? JsonPrimitive)?.content
            ?: (obj["albumName"] as? JsonPrimitive)?.content
            ?: "未知专辑"
        val duration = (obj["duration"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
        val artworkUrl = (obj["artworkURL"] as? JsonPrimitive)?.content
            ?: (obj["pic"] as? JsonPrimitive)?.content
        val qualityStrings = ((obj["qualities"] as? JsonArray) ?: (obj["availableQualities"] as? JsonArray))
            ?.mapNotNull { (it as? JsonPrimitive)?.content }
            .orEmpty()
        val qualities = qualityStrings.mapNotNull(AudioQuality::fromLxKey)
        val extra = (obj["extra"] as? JsonObject)?.entries?.mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.content?.let { k to it }
        }?.toMap().orEmpty()

        return Track(
            id = "remote:$sourceKey:$remoteId",
            title = title,
            artist = artist,
            album = album,
            durationSec = duration,
            sourceKind = TrackSourceKind.REMOTE_PLUGIN,
            sourceKey = sourceKey,
            remoteId = remoteId,
            artworkUrl = artworkUrl,
            availableQualities = qualities,
            extraMetadata = extra,
        )
    }

    private fun appendLog(level: PluginDiagnosticLog.Level, message: String) {
        _logs.add(PluginDiagnosticLog(pluginId = id, level = level, message = message))
        while (_logs.size > 200) {
            _logs.removeAt(0)
        }
    }

    override fun close() {
        val err = PluginException.ScriptExecutionFailed("目录插件已释放")
        pendingCalls.values.forEach { it.completeExceptionally(err) }
        pendingCalls.clear()
        sandbox.close()
    }
}

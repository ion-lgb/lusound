package app.lusound.plugins

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.lusound.core.model.InstalledPluginRecord
import app.lusound.core.model.LyricPayload
import app.lusound.core.model.PluginDiagnosticLog
import app.lusound.core.model.PluginException
import app.lusound.core.model.PluginKind
import app.lusound.core.model.PluginRemoteUpdateOutcome
import app.lusound.core.model.PluginUpdateAlert
import app.lusound.core.model.QualityPreference
import app.lusound.core.model.ResolvedAudioStream
import app.lusound.core.model.SearchResultPage
import app.lusound.core.model.Track
import app.lusound.data.SonoraStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

private const val MAX_PLUGIN_SCRIPT_BYTES: Int = 2 * 1024 * 1024
private val persistenceJson = Json { ignoreUnknownKeys = true }

interface PluginPersistence {
    suspend fun getAll(): List<InstalledPluginRecord>
    suspend fun save(record: InstalledPluginRecord)
    suspend fun delete(pluginId: String)
}

class SonoraStorePluginPersistence(private val store: SonoraStore) : PluginPersistence {
    override suspend fun getAll(): List<InstalledPluginRecord> =
        store.db.plugins().getAll().map { record ->
            with(store) {
                InstalledPluginRecord(
                    id = record.id,
                    kind = PluginKind.fromRawValue(record.kind),
                    metadata = runCatching {
                        persistenceJson.decodeFromString(
                            app.lusound.core.model.PluginMetadata.serializer(),
                            record.metadataJson,
                        )
                    }.getOrDefault(app.lusound.core.model.PluginMetadata()),
                    filePath = record.filePath,
                    isEnabled = record.isEnabled,
                    isPrimaryStreamSource = record.isPrimaryStreamSource,
                    capabilities = runCatching {
                        persistenceJson.decodeFromString<List<app.lusound.core.model.SourcePlatformCapability>>(
                            record.capabilitiesJson,
                        )
                    }.getOrDefault(emptyList()),
                    installedAtMs = record.installedAtMs,
                    lastError = record.lastError,
                )
            }
        }

    override suspend fun save(record: InstalledPluginRecord) {
        store.savePlugin(record)
    }

    override suspend fun delete(pluginId: String) {
        store.deletePlugin(pluginId)
    }
}

/**
 * Manages QuickJS plugin lifecycles (LX custom sources & Sonora JS catalog plugins), local/URL
 * imports, atomic in-place updates, diagnostic logs, and update alerts.
 */
class PluginManager(
    private val persistence: PluginPersistence,
    val pluginsDirectory: File,
    private val httpClient: OkHttpClient = OkHttpClient(),
) {
    constructor(
        store: SonoraStore,
        pluginsDirectory: File,
        httpClient: OkHttpClient = OkHttpClient(),
    ) : this(SonoraStorePluginPersistence(store), pluginsDirectory, httpClient)

    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    private val records = mutableListOf<InstalledPluginRecord>()
    private val lxRuntimes = mutableMapOf<String, LxCustomSourceRuntime>()
    private val catalogRuntimes = mutableMapOf<String, SonoraJsCatalogRuntime>()

    private val _updateAlerts = MutableStateFlow<Map<String, PluginUpdateAlert>>(emptyMap())
    val updateAlerts: StateFlow<Map<String, PluginUpdateAlert>> = _updateAlerts.asStateFlow()

    init {
        if (!pluginsDirectory.exists()) {
            pluginsDirectory.mkdirs()
        }
    }

    suspend fun loadAll(): List<InstalledPluginRecord> = mutex.withLock {
        closeAllRuntimesLocked()
        records.clear()
        records.addAll(persistence.getAll())
        for (i in records.indices) {
            if (records[i].isEnabled) {
                activateRuntimeLocked(i)
                runCatching { persistence.save(records[i]) }
            }
        }
        records.toList()
    }

    suspend fun allRecords(): List<InstalledPluginRecord> = mutex.withLock { records.toList() }

    suspend fun installPlugin(scriptContent: String, fileName: String): InstalledPluginRecord = mutex.withLock {
        val pluginId = UUID.randomUUID().toString()
        val safeName = sanitizeFileName(fileName)
        if (!pluginsDirectory.exists()) pluginsDirectory.mkdirs()
        val destFile = File(pluginsDirectory, "${pluginId}_$safeName")
        writeAtomically(destFile, scriptContent.toByteArray(Charsets.UTF_8))

        val kind = SourceMetadataParser.detectKind(scriptContent)
        val hasPrimary = records.any { it.isPrimaryStreamSource && it.kind == PluginKind.LX_CUSTOM_SOURCE }
        var record = InstalledPluginRecord(
            id = pluginId,
            kind = kind,
            metadata = SourceMetadataParser.parseMetadata(scriptContent, safeName),
            filePath = destFile.absolutePath,
            isEnabled = true,
            isPrimaryStreamSource = (kind == PluginKind.LX_CUSTOM_SOURCE && !hasPrimary),
            installedAtMs = System.currentTimeMillis(),
        )
        records.add(0, record)
        activateRuntimeLocked(0)
        record = records[0]
        persistence.save(record)
        record
    }

    suspend fun installPluginFromUri(context: Context, uri: Uri): InstalledPluginRecord {
        val displayName = resolveDisplayName(context, uri)
        val bytes = withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                readBoundedBytes(stream, MAX_PLUGIN_SCRIPT_BYTES)
            } ?: throw PluginException.InvalidScript("无法读取所选脚本文件")
        }
        val script = bytes.toString(Charsets.UTF_8)
        return installPlugin(script, displayName)
    }

    suspend fun installPluginFromUrl(url: String): PluginRemoteUpdateOutcome {
        return when (val fetched = fetchRemoteScriptPayload(url)) {
            is RemoteScriptFetchResult.WebPage -> PluginRemoteUpdateOutcome.WebPageRequired(fetched.finalUrl)
            is RemoteScriptFetchResult.Script -> {
                val record = installPlugin(fetched.content, fetched.suggestedFileName)
                PluginRemoteUpdateOutcome.UpdatedInPlace(record)
            }
        }
    }

    suspend fun updatePluginInPlace(pluginId: String, url: String): PluginRemoteUpdateOutcome {
        val targetRecord = mutex.withLock {
            records.firstOrNull { it.id == pluginId }
        } ?: throw PluginException.RemoteUpdateFailed("未找到需要更新的插件记录")

        val fetched = fetchRemoteScriptPayload(url)
        if (fetched is RemoteScriptFetchResult.WebPage) {
            return PluginRemoteUpdateOutcome.WebPageRequired(fetched.finalUrl)
        }
        val scriptContent = (fetched as RemoteScriptFetchResult.Script).content
        val newKind = SourceMetadataParser.detectKind(scriptContent)
        val fallbackName = targetRecord.metadata.name

        // Validate candidate in an isolated runtime BEFORE touching disk or replacing active runtime.
        return when (newKind) {
            PluginKind.LX_CUSTOM_SOURCE -> {
                val candidate = LxCustomSourceRuntime(
                    id = pluginId,
                    rawScript = scriptContent,
                    fallbackName = fallbackName,
                    baseHttpClient = httpClient,
                )
                try {
                    val caps = candidate.load(timeoutMs = 8_000L)
                    mutex.withLock {
                        val idx = records.indexOfFirst { it.id == pluginId }
                        if (idx < 0) {
                            candidate.close()
                            throw PluginException.RemoteUpdateFailed("插件已被移除")
                        }
                        writeAtomically(File(records[idx].filePath), scriptContent.toByteArray(Charsets.UTF_8))
                        lxRuntimes.remove(pluginId)?.close()
                        catalogRuntimes.remove(pluginId)?.close()
                        attachAlertForwarder(candidate)
                        lxRuntimes[pluginId] = candidate
                        val updated = records[idx].copy(
                            kind = PluginKind.LX_CUSTOM_SOURCE,
                            metadata = candidate.metadata,
                            capabilities = caps,
                            lastError = null,
                        )
                        records[idx] = updated
                        _updateAlerts.value = _updateAlerts.value - pluginId
                        persistence.save(updated)
                        PluginRemoteUpdateOutcome.UpdatedInPlace(updated)
                    }
                } catch (error: Throwable) {
                    candidate.close()
                    if (error is PluginException) throw error
                    throw PluginException.RemoteUpdateFailed(error.message ?: "更新校验失败", error)
                }
            }
            PluginKind.SONORA_CATALOG -> {
                val candidate = SonoraJsCatalogRuntime(
                    id = pluginId,
                    rawScript = scriptContent,
                    fallbackName = fallbackName,
                    baseHttpClient = httpClient,
                )
                try {
                    candidate.load()
                    mutex.withLock {
                        val idx = records.indexOfFirst { it.id == pluginId }
                        if (idx < 0) {
                            candidate.close()
                            throw PluginException.RemoteUpdateFailed("插件已被移除")
                        }
                        writeAtomically(File(records[idx].filePath), scriptContent.toByteArray(Charsets.UTF_8))
                        lxRuntimes.remove(pluginId)?.close()
                        catalogRuntimes.remove(pluginId)?.close()
                        catalogRuntimes[pluginId] = candidate
                        val updated = records[idx].copy(
                            kind = PluginKind.SONORA_CATALOG,
                            metadata = candidate.metadata,
                            capabilities = emptyList(),
                            lastError = null,
                        )
                        records[idx] = updated
                        _updateAlerts.value = _updateAlerts.value - pluginId
                        persistence.save(updated)
                        PluginRemoteUpdateOutcome.UpdatedInPlace(updated)
                    }
                } catch (error: Throwable) {
                    candidate.close()
                    if (error is PluginException) throw error
                    throw PluginException.RemoteUpdateFailed(error.message ?: "更新校验失败", error)
                }
            }
        }
    }

    suspend fun installBundledSamplePlugins(context: Context): List<InstalledPluginRecord> {
        val sampleNames = listOf("demo-lx-source.js", "demo-catalog-plugin.js")
        val existing = allRecords()
        val installed = mutableListOf<InstalledPluginRecord>()
        for (fileName in sampleNames) {
            val script = withContext(Dispatchers.IO) {
                context.assets.open("sample_plugins/$fileName").bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
            val meta = SourceMetadataParser.parseMetadata(script, fileName)
            val alreadyExists = existing.any {
                it.metadata.name == meta.name && it.metadata.version == meta.version
            }
            if (!alreadyExists) {
                installed += installPlugin(script, fileName)
            }
        }
        return installed
    }

    suspend fun setEnabled(pluginId: String, enabled: Boolean) = mutex.withLock {
        val idx = records.indexOfFirst { it.id == pluginId }
        if (idx < 0) return@withLock
        var updated = records[idx].copy(isEnabled = enabled)
        records[idx] = updated
        if (enabled) {
            activateRuntimeLocked(idx)
            updated = records[idx]
        } else {
            lxRuntimes.remove(pluginId)?.close()
            catalogRuntimes.remove(pluginId)?.close()
            _updateAlerts.value = _updateAlerts.value - pluginId
        }
        persistence.save(updated)
    }

    suspend fun setPrimaryStreamSource(pluginId: String) = mutex.withLock {
        for (i in records.indices) {
            if (records[i].kind == PluginKind.LX_CUSTOM_SOURCE) {
                val updated = records[i].copy(isPrimaryStreamSource = records[i].id == pluginId)
                records[i] = updated
                persistence.save(updated)
            }
        }
    }

    suspend fun removePlugin(pluginId: String) = mutex.withLock {
        val idx = records.indexOfFirst { it.id == pluginId }
        if (idx < 0) return@withLock
        val removed = records.removeAt(idx)
        lxRuntimes.remove(pluginId)?.close()
        catalogRuntimes.remove(pluginId)?.close()
        _updateAlerts.value = _updateAlerts.value - pluginId
        runCatching { File(removed.filePath).delete() }
        persistence.delete(pluginId)

        if (removed.isPrimaryStreamSource) {
            val nextIdx = records.indexOfFirst { it.kind == PluginKind.LX_CUSTOM_SOURCE && it.isEnabled }
            if (nextIdx >= 0) {
                val promoted = records[nextIdx].copy(isPrimaryStreamSource = true)
                records[nextIdx] = promoted
                persistence.save(promoted)
            }
        }
    }

    fun dismissUpdateAlert(pluginId: String) {
        _updateAlerts.value = _updateAlerts.value - pluginId
    }

    suspend fun resolveStream(
        track: Track,
        preference: QualityPreference = QualityPreference(),
        allowFallback: Boolean = preference.allowAutomaticFallback,
    ): ResolvedAudioStream {
        val resolvers = mutex.withLock {
            val ordered = mutableListOf<LxCustomSourceRuntime>()
            val primary = records.firstOrNull {
                it.isEnabled && it.isPrimaryStreamSource && lxRuntimes[it.id] != null
            }?.let { lxRuntimes[it.id] }
            if (primary != null && primary.canResolve(track)) {
                ordered += primary
            }
            for (rec in records) {
                if (!rec.isEnabled) continue
                val rt = lxRuntimes[rec.id] ?: continue
                if (rt !== primary && rt.canResolve(track)) {
                    ordered += rt
                }
            }
            ordered.toList()
        }
        if (resolvers.isEmpty()) {
            throw PluginException.NoActiveStreamSource()
        }

        var lastError: Throwable = PluginException.NoActiveStreamSource()
        for (resolver in resolvers) {
            try {
                return resolver.resolveStream(track, preference.preferredQuality, allowFallback)
            } catch (error: Throwable) {
                lastError = error
            }
        }
        throw lastError
    }

    suspend fun searchCatalogPlugins(query: String, page: Int = 1, limit: Int = 25): List<SearchResultPage> {
        val providers = mutex.withLock {
            records.filter { it.isEnabled }.mapNotNull { catalogRuntimes[it.id] }
        }
        return providers.mapNotNull { provider ->
            runCatching { provider.search(query, page, limit) }.getOrNull()
        }
    }

    suspend fun fetchLyricFromPlugins(track: Track): LyricPayload? {
        val (resolvers, catalogs) = mutex.withLock {
            val lx = records.filter { it.isEnabled }.mapNotNull { lxRuntimes[it.id] }
            val cat = records.filter { it.isEnabled }.mapNotNull { catalogRuntimes[it.id] }
            lx to cat
        }
        for (lx in resolvers) {
            if (lx.canResolve(track)) {
                val lyric = runCatching { lx.fetchLyric(track) }.getOrNull()
                if (lyric != null) return lyric
            }
        }
        for (cat in catalogs) {
            if (!cat.sourceKey.equals(track.sourceKey, ignoreCase = true)) continue
            val lyric = runCatching { cat.fetchLyric(track) }.getOrNull()
            if (lyric != null) return lyric
        }
        return null
    }

    suspend fun logsForPlugin(pluginId: String): List<PluginDiagnosticLog> = mutex.withLock {
        lxRuntimes[pluginId]?.logs ?: catalogRuntimes[pluginId]?.logs ?: emptyList()
    }

    suspend fun closeAll() = mutex.withLock {
        closeAllRuntimesLocked()
    }

    private suspend fun activateRuntimeLocked(idx: Int) {
        val record = records[idx]
        val script = runCatching { File(record.filePath).readText(Charsets.UTF_8) }.getOrNull()
        if (script == null) {
            records[idx] = record.copy(lastError = "无法读取脚本文件")
            return
        }

        try {
            when (record.kind) {
                PluginKind.LX_CUSTOM_SOURCE -> {
                    lxRuntimes.remove(record.id)?.close()
                    val runtime = LxCustomSourceRuntime(
                        id = record.id,
                        rawScript = script,
                        fallbackName = record.metadata.name,
                        baseHttpClient = httpClient,
                    )
                    attachAlertForwarder(runtime)
                    val caps = runtime.load()
                    lxRuntimes[record.id] = runtime
                    records[idx] = record.copy(
                        capabilities = caps,
                        metadata = runtime.metadata,
                        lastError = null,
                    )
                    runtime.updateAlert?.let { alert ->
                        _updateAlerts.value = _updateAlerts.value + (record.id to alert)
                    }
                }
                PluginKind.SONORA_CATALOG -> {
                    catalogRuntimes.remove(record.id)?.close()
                    val runtime = SonoraJsCatalogRuntime(
                        id = record.id,
                        rawScript = script,
                        fallbackName = record.metadata.name,
                        baseHttpClient = httpClient,
                    )
                    runtime.load()
                    catalogRuntimes[record.id] = runtime
                    records[idx] = record.copy(
                        metadata = runtime.metadata,
                        lastError = null,
                    )
                }
            }
        } catch (error: Throwable) {
            records[idx] = record.copy(lastError = error.message ?: "加载失败")
        }
    }

    private fun attachAlertForwarder(runtime: LxCustomSourceRuntime) {
        runtime.setOnUpdateAlert { alert ->
            if (lxRuntimes[alert.pluginId] === runtime) {
                _updateAlerts.value = _updateAlerts.value + (alert.pluginId to alert)
            }
        }
    }

    private fun closeAllRuntimesLocked() {
        lxRuntimes.values.forEach { it.close() }
        lxRuntimes.clear()
        catalogRuntimes.values.forEach { it.close() }
        catalogRuntimes.clear()
    }

    private sealed interface RemoteScriptFetchResult {
        data class Script(val content: String, val suggestedFileName: String) : RemoteScriptFetchResult
        data class WebPage(val finalUrl: String) : RemoteScriptFetchResult
    }

    private suspend fun fetchRemoteScriptPayload(url: String, depth: Int = 0): RemoteScriptFetchResult =
        withContext(Dispatchers.IO) {
            if (depth > 2) throw PluginException.RemoteUpdateFailed("远程重定向层级过多")
            val parsed = url.trim().toHttpUrlOrNull()
                ?: throw PluginException.RemoteUpdateFailed("仅支持 http/https 更新链接")
            if (parsed.scheme != "http" && parsed.scheme != "https") {
                throw PluginException.RemoteUpdateFailed("仅支持 http/https 更新链接")
            }

            val req = Request.Builder()
                .url(parsed)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
                )
                .header("Accept", "*/*")
                .build()

            val fetchClient = httpClient.newBuilder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build()

            fetchClient.newCall(req).execute().use { response ->
                val finalUrl = response.request.url.toString()
                if (!response.isSuccessful) {
                    throw PluginException.RemoteUpdateFailed("服务器返回 HTTP ${response.code}")
                }
                val bytes = readBoundedBytes(response.body.byteStream(), MAX_PLUGIN_SCRIPT_BYTES)
                val rawText = bytes.toString(Charsets.UTF_8)
                val trimmed = rawText.trim()
                if (trimmed.isEmpty()) {
                    throw PluginException.RemoteUpdateFailed("远程返回内容为空")
                }

                val mime = response.header("Content-Type")?.lowercase(Locale.US).orEmpty()
                val lowerPrefix = trimmed.take(256).lowercase(Locale.US)
                val looksLikeHtml = lowerPrefix.startsWith("<!doctype html") ||
                    lowerPrefix.startsWith("<html") ||
                    lowerPrefix.startsWith("<head") ||
                    lowerPrefix.startsWith("<body") ||
                    ("text/html" in mime && !looksLikeSourceScript(trimmed))
                if (looksLikeHtml) {
                    return@withContext RemoteScriptFetchResult.WebPage(finalUrl)
                }

                if (trimmed.startsWith("{")) {
                    val obj = runCatching { json.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
                    if (obj != null) {
                        val embedded = (obj["script"] as? JsonPrimitive)?.content
                            ?: (obj["data"] as? JsonPrimitive)?.content
                        if (embedded != null && looksLikeSourceScript(embedded)) {
                            return@withContext RemoteScriptFetchResult.Script(
                                content = embedded,
                                suggestedFileName = suggestedFileName(finalUrl),
                            )
                        }
                        val nestedUrl = (obj["downloadUrl"] as? JsonPrimitive)?.content
                            ?: (obj["updateUrl"] as? JsonPrimitive)?.content
                            ?: (obj["url"] as? JsonPrimitive)?.content
                            ?: ((obj["data"] as? JsonObject)?.get("updateUrl") as? JsonPrimitive)?.content
                            ?: ((obj["data"] as? JsonObject)?.get("url") as? JsonPrimitive)?.content
                        if (!nestedUrl.isNullOrBlank()) {
                            return@withContext fetchRemoteScriptPayload(nestedUrl, depth + 1)
                        }
                        val msg = (obj["msg"] as? JsonPrimitive)?.content
                            ?: (obj["message"] as? JsonPrimitive)?.content
                        if (!msg.isNullOrBlank()) {
                            throw PluginException.RemoteUpdateFailed(msg)
                        }
                        throw PluginException.RemoteUpdateFailed("远程接口返回了 JSON 数据而非可执行的 .js 音源脚本")
                    }
                }

                val looksLikeJsMimeOrPath = "javascript" in mime ||
                    parsed.encodedPath.lowercase(Locale.US).endsWith(".js")
                if (!looksLikeSourceScript(trimmed) && !looksLikeJsMimeOrPath) {
                    return@withContext RemoteScriptFetchResult.WebPage(finalUrl)
                }

                RemoteScriptFetchResult.Script(
                    content = rawText,
                    suggestedFileName = suggestedFileName(finalUrl),
                )
            }
        }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
            }
        }.getOrNull()
        val raw = queried ?: uri.lastPathSegment ?: "custom-source.js"
        return sanitizeFileName(raw)
    }

    private fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifBlank { "custom-source.js" }
        return if (base.lowercase(Locale.US).endsWith(".js")) base else "$base.js"
    }

    private fun writeAtomically(destination: File, bytes: ByteArray) {
        val tmp = File(destination.parentFile ?: pluginsDirectory, "${destination.name}.tmp")
        try {
            tmp.writeBytes(bytes)
            try {
                Files.move(tmp.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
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
                throw PluginException.InvalidScript("脚本大小超过 ${maxBytes / (1024 * 1024)} MB 限制")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        private val SCRIPT_MARKERS = listOf(
            "globalThis.lx",
            "EVENT_NAMES",
            "globalThis.sonoraPlugin",
            "lx.send",
            "lx.on",
            "@name",
            "module.exports",
        )

        fun looksLikeSourceScript(text: String): Boolean =
            SCRIPT_MARKERS.any { text.contains(it) }

        fun suggestedFileName(rawUrl: String): String {
            val last = rawUrl.toHttpUrlOrNull()?.pathSegments?.lastOrNull().orEmpty()
            return if (last.isNotEmpty()) {
                if (last.lowercase(Locale.US).endsWith(".js")) last else "$last.js"
            } else {
                "remote-source.js"
            }
        }
    }
}

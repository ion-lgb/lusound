package app.lusound.core.model

import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class PluginKind(val rawValue: String) {
    @SerialName("lx_custom_source")
    LX_CUSTOM_SOURCE("lx_custom_source"),

    @SerialName("sonora_catalog")
    SONORA_CATALOG("sonora_catalog");

    companion object {
        fun fromRawValue(raw: String): PluginKind =
            entries.firstOrNull { it.rawValue == raw } ?: LX_CUSTOM_SOURCE
    }
}

@Serializable
data class PluginMetadata(
    val name: String = "未命名插件",
    val description: String = "",
    val version: String = "1.0.0",
    val author: String = "",
    val homepage: String = "",
    val sourceKey: String? = null,
)

@Serializable
data class SourcePlatformCapability(
    val sourceKey: String,
    val displayName: String,
    val type: String = "music",
    val actions: List<String> = listOf("musicUrl"),
    val qualities: List<AudioQuality> = emptyList(),
) {
    val id: String
        get() = sourceKey
}

@Serializable
data class InstalledPluginRecord(
    val id: String = UUID.randomUUID().toString(),
    val kind: PluginKind,
    val metadata: PluginMetadata,
    val filePath: String,
    val isEnabled: Boolean = true,
    val isPrimaryStreamSource: Boolean = false,
    val capabilities: List<SourcePlatformCapability> = emptyList(),
    val installedAtMs: Long = System.currentTimeMillis(),
    val lastError: String? = null,
)

@Serializable
data class PluginUpdateAlert(
    val pluginId: String,
    val log: String,
    val updateUrl: String? = null,
    val receivedAtMs: Long = System.currentTimeMillis(),
) {
    val id: String
        get() = pluginId
}

sealed interface PluginRemoteUpdateOutcome {
    data class UpdatedInPlace(val record: InstalledPluginRecord) : PluginRemoteUpdateOutcome
    data class WebPageRequired(val url: String) : PluginRemoteUpdateOutcome
}

@Serializable
data class PluginDiagnosticLog(
    val id: String = UUID.randomUUID().toString(),
    val pluginId: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val level: Level,
    val message: String,
) {
    @Serializable
    enum class Level(val rawValue: String) {
        @SerialName("info")
        INFO("info"),

        @SerialName("warning")
        WARNING("warning"),

        @SerialName("error")
        ERROR("error"),
    }
}

enum class CatalogCapability {
    SEARCH,
    PLAYLISTS,
    LYRICS,
    ARTWORK,
}

@Serializable
data class SearchResultPage(
    val tracks: List<Track>,
    val page: Int,
    val totalCount: Int,
    val hasMore: Boolean,
    val sourceName: String,
)

@Serializable
data class PlaylistDetail(
    val id: String,
    val name: String,
    val descriptionText: String = "",
    val artworkUrl: String? = null,
    val tracks: List<Track>,
    val sourceName: String,
)

sealed class PluginException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class InvalidScript(reason: String) : PluginException("插件脚本无效：$reason")
    class InitializationTimeout(name: String) : PluginException("插件初始化超时：$name")
    class UnsupportedSource(key: String) : PluginException("当前激活的音源插件不支持平台：$key")
    class UnsupportedQuality(
        val requested: AudioQuality,
        val available: List<AudioQuality>,
    ) : PluginException(
        "该音源不支持音质 ${requested.displayName}（可用：${available.joinToString(", ") { it.shortBadge }.ifEmpty { "无" }}）",
    )
    class ScriptExecutionFailed(reason: String, cause: Throwable? = null) : PluginException("插件执行失败：$reason", cause)
    class InvalidStreamUrl(url: String) : PluginException("插件返回了无效音频地址：$url")
    class NoActiveStreamSource : PluginException("未启用任何可用于解析在线歌曲的音源插件，请在插件中心导入并启用 LX 自定义源脚本。")
    class RemoteUpdateFailed(reason: String, cause: Throwable? = null) : PluginException("远程更新音源失败：$reason", cause)
}

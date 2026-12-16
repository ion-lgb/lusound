package app.lusound.plugins

import app.lusound.core.model.PluginKind
import app.lusound.core.model.PluginMetadata

/**
 * Parses `@name`, `@description`, `@version`, `@author`, `@homepage`, and `@sourceKey` from the
 * leading header lines of a plugin script. Ported 1:1 from upstream `SourceMetadataParser`.
 */
object SourceMetadataParser {
    private val TAGS = listOf("name", "description", "version", "author", "homepage", "sourceKey")

    fun parseMetadata(script: String, fallbackName: String = "自定义插件"): PluginMetadata {
        var name = fallbackName
        var description = ""
        var version = "1.0.0"
        var author = ""
        var homepage = ""
        var sourceKey: String? = null

        val lines = script
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split('\n')
            .take(80)

        for (rawLine in lines) {
            val line = rawLine.trim()
            for (tag in TAGS) {
                val marker = "@$tag"
                val idx = line.indexOf(marker)
                if (idx < 0) continue
                val after = line.substring(idx + marker.length)
                    .trimStart { it.isWhitespace() || it == ':' }
                    .replace("*/", "")
                    .trim()
                if (after.isEmpty()) continue
                when (tag) {
                    "name" -> name = after
                    "description" -> description = after
                    "version" -> version = after
                    "author" -> author = after
                    "homepage" -> homepage = after
                    "sourceKey" -> sourceKey = after
                }
            }
        }

        return PluginMetadata(
            name = name,
            description = description,
            version = version,
            author = author,
            homepage = homepage,
            sourceKey = sourceKey,
        )
    }

    fun detectKind(script: String): PluginKind =
        if (script.contains("sonoraPlugin")) PluginKind.SONORA_CATALOG else PluginKind.LX_CUSTOM_SOURCE
}

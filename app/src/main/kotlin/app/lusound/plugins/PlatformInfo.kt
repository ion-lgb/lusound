package app.lusound.plugins

import java.util.Locale

object LxPlatformInfo {
    val searchablePlatformKeys: List<String> = listOf("wy", "tx", "kw", "kg", "mg")

    fun displayName(sourceKey: String): String = when (sourceKey.lowercase(Locale.US)) {
        "wy" -> "网易云音乐"
        "tx" -> "QQ 音乐"
        "kw" -> "酷我音乐"
        "kg" -> "酷狗音乐"
        "mg" -> "咪咕音乐"
        "qs" -> "汽水音乐"
        "local" -> "本地"
        else -> sourceKey.uppercase(Locale.US)
    }
}

package app.lusound.library

import app.lusound.core.model.LocalOriginKind
import app.lusound.core.model.Track
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class MusicSourcePreset(
    val id: String,
    val appName: String,
    val relativePath: String,
    val initialDocumentId: String,
    val supportSummary: String,
)

val KNOWN_MUSIC_SOURCES: List<MusicSourcePreset> = listOf(
    MusicSourcePreset(
        id = "netease",
        appName = "网易云音乐",
        relativePath = "netease/cloudmusic/Music",
        initialDocumentId = "primary:netease/cloudmusic/Music",
        supportSummary = "支持标准音频与 CUE/旁置歌词扫描；若客户端保存在 Android/data 私有目录，受系统限制需先导出到公开目录",
    ),
    MusicSourcePreset(
        id = "qqmusic",
        appName = "QQ 音乐",
        relativePath = "qqmusic/song",
        initialDocumentId = "primary:qqmusic/song",
        supportSummary = "支持标准音频与 CUE/旁置歌词扫描；QMC 加密格式暂不支持，扫描后如实统计",
    ),
    MusicSourcePreset(
        id = "kugou",
        appName = "酷狗音乐",
        relativePath = "kgmusic/download",
        initialDocumentId = "primary:kgmusic/download",
        supportSummary = "支持标准音频与 CUE/旁置歌词扫描；KGM/KGMA 加密格式暂不支持，扫描后如实统计",
    ),
    MusicSourcePreset(
        id = "system_music",
        appName = "系统音乐目录",
        relativePath = "Music",
        initialDocumentId = "primary:Music",
        supportSummary = "支持标准音频、无损分轨 CUE 与同目录旁置 .lrc 歌词扫描",
    ),
)

data class DiscoveredSource(
    val preset: MusicSourcePreset,
    val detectedOnDevice: Boolean,
    val alreadyAuthorized: Boolean,
)

enum class FolderHealth {
    ACTIVE,
    PERMISSION_EXPIRED,
    SCAN_FAILED,
}

@Serializable
data class FolderScanOutcome(
    val lastScannedAtMs: Long? = null,
    val unsupportedCount: Int = 0,
    val unsupportedSample: List<String> = emptyList(),
    val lastError: String? = null,
)

data class ManagedFolder(
    val treeUri: String,
    val displayPath: String,
    val health: FolderHealth,
    val trackCount: Int,
    val unsupportedCount: Int,
    val unsupportedSample: List<String>,
    val lastScannedAtMs: Long?,
    val lastError: String?,
)

const val FOREGROUND_FOLDER_RESCAN_INTERVAL_MS: Long = 5 * 60 * 1000L

/**
 * Returns whether an authorised tree document id covers [targetDocumentId] (exact or ancestor directory).
 */
fun isTreeCoveringDocumentId(authorizedTreeId: String, targetDocumentId: String): Boolean {
    val auth = authorizedTreeId.trim().trimEnd('/')
    val target = targetDocumentId.trim().trimEnd('/')
    if (auth.isEmpty() || target.isEmpty()) return false
    val authColon = auth.indexOf(':')
    val targetColon = target.indexOf(':')
    if (authColon >= 0 && targetColon >= 0) {
        val authVol = auth.substring(0, authColon)
        val targetVol = target.substring(0, targetColon)
        if (!authVol.equals(targetVol, ignoreCase = true)) return false
        val authPath = auth.substring(authColon + 1).trim('/')
        val targetPath = target.substring(targetColon + 1).trim('/')
        if (authPath.isEmpty()) return true
        return targetPath.equals(authPath, ignoreCase = true) ||
            targetPath.startsWith("$authPath/", ignoreCase = true)
    }
    return target.equals(auth, ignoreCase = true) ||
        target.startsWith("$auth/", ignoreCase = true)
}

/**
 * Ranks public shared-storage source hints: detected-and-not-authorized first, then other presets,
 * then already-authorized presets, preserving preset order within each group.
 */
fun discoverAccessibleSourceHints(
    existingRelativePaths: Set<String>,
    authorizedTreeDocumentIds: Set<String>,
    presets: List<MusicSourcePreset> = KNOWN_MUSIC_SOURCES,
): List<DiscoveredSource> {
    val normalizedExisting = existingRelativePaths.map { it.trim().trim('/').lowercase() }.toSet()
    return presets.mapIndexed { index, preset ->
        val detected = preset.relativePath.trim().trim('/').lowercase() in normalizedExisting
        val authorized = authorizedTreeDocumentIds.any { treeId ->
            isTreeCoveringDocumentId(treeId, preset.initialDocumentId)
        }
        index to DiscoveredSource(preset, detectedOnDevice = detected, alreadyAuthorized = authorized)
    }.sortedWith(
        compareBy<Pair<Int, DiscoveredSource>>(
            { (_, item) ->
                when {
                    item.detectedOnDevice && !item.alreadyAuthorized -> 0
                    !item.alreadyAuthorized -> 1
                    else -> 2
                }
            },
            { (index, _) -> index },
        ),
    ).map { it.second }
}

/**
 * Thread-safe atomic JSON persistence for per-folder scan outcomes and errors.
 */
class FolderStateStore(private val file: File) {
    private val ioLock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun readAll(): Map<String, FolderScanOutcome> = synchronized(ioLock) {
        if (!file.isFile) return@synchronized emptyMap()
        try {
            json.decodeFromString<Map<String, FolderScanOutcome>>(file.readText(Charsets.UTF_8))
        } catch (_: IOException) {
            emptyMap()
        } catch (_: SerializationException) {
            emptyMap()
        } catch (_: IllegalArgumentException) {
            emptyMap()
        }
    }

    fun record(treeUri: String, outcome: FolderScanOutcome) {
        synchronized(ioLock) {
            val updated = readAll().toMutableMap()
            updated[treeUri] = outcome
            writeMap(updated)
        }
    }

    fun remove(treeUri: String) {
        synchronized(ioLock) {
            val current = readAll()
            if (treeUri !in current) return@synchronized
            val updated = current.toMutableMap()
            updated.remove(treeUri)
            writeMap(updated)
        }
    }

    fun clear() {
        synchronized(ioLock) {
            if (file.exists()) file.delete()
        }
    }

    private fun writeMap(map: Map<String, FolderScanOutcome>) {
        val parent = file.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
            throw IOException("无法创建目录扫描状态目录：$parent")
        }
        val tmp = File(parent ?: File("."), "${file.name}.tmp")
        try {
            tmp.writeText(json.encodeToString(map), Charsets.UTF_8)
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}

fun buildManagedFolders(
    grantedTreeUris: Set<String>,
    storedTracks: List<Track>,
    outcomes: Map<String, FolderScanOutcome>,
    displayPathOf: (String) -> String,
): List<ManagedFolder> {
    val treeTracks = storedTracks
        .filter { it.originKind == LocalOriginKind.SAF && it.originRef != null }
        .groupBy { requireNotNull(it.originRef) }
    val allUris = (grantedTreeUris + treeTracks.keys).sorted()
    return allUris.map { treeUri ->
        val outcome = outcomes[treeUri]
        val health = when {
            treeUri !in grantedTreeUris -> FolderHealth.PERMISSION_EXPIRED
            outcome?.lastError != null -> FolderHealth.SCAN_FAILED
            else -> FolderHealth.ACTIVE
        }
        ManagedFolder(
            treeUri = treeUri,
            displayPath = displayPathOf(treeUri),
            health = health,
            trackCount = treeTracks[treeUri]?.size ?: 0,
            unsupportedCount = outcome?.unsupportedCount ?: 0,
            unsupportedSample = outcome?.unsupportedSample.orEmpty(),
            lastScannedAtMs = outcome?.lastScannedAtMs,
            lastError = outcome?.lastError,
        )
    }
}

fun foldersDueForAutoRescan(
    grantedTreeUris: Collection<String>,
    outcomes: Map<String, FolderScanOutcome>,
    nowMs: Long,
    minIntervalMs: Long = FOREGROUND_FOLDER_RESCAN_INTERVAL_MS,
): List<String> = grantedTreeUris.distinct().sorted().filter { uri ->
    val last = outcomes[uri]?.lastScannedAtMs
    last == null || nowMs - last >= minIntervalMs
}

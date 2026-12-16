package app.lusound.library

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.net.toUri
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.lusound.LuSoundApplication
import app.lusound.data.ArtworkCache
import app.lusound.data.SonoraStore
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val FOLDER_SYNC_WORK = "sonora-folder-sync"
private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

fun folderStateFile(context: Context): File = File(context.filesDir, "sonora-folder-scan-state.json")

fun grantedTreeUris(context: Context): Set<String> = context.contentResolver.persistedUriPermissions
    .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
    .map { it.uri.toString() }
    .toSet()

/** Checks only public shared-storage music directories; never probes `Android/data` or private folders. */
fun existingPublicMusicPaths(): Set<String> = try {
    @Suppress("DEPRECATION")
    val root = Environment.getExternalStorageDirectory() ?: return emptySet()
    KNOWN_MUSIC_SOURCES.map { it.relativePath }
        .filter { relative -> File(root, relative).isDirectory }
        .toSet()
} catch (_: SecurityException) {
    emptySet()
}

fun presetInitialUri(preset: MusicSourcePreset): Uri =
    DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, preset.initialDocumentId)

fun treeRecoveryInitialUri(treeUri: String): Uri? = try {
    val parsed = treeUri.toUri()
    val docId = DocumentsContract.getTreeDocumentId(parsed)
    DocumentsContract.buildDocumentUri(parsed.authority ?: EXTERNAL_STORAGE_AUTHORITY, docId)
} catch (_: RuntimeException) {
    null
}

fun treeDisplayPath(treeUri: String): String = try {
    DocumentsContract.getTreeDocumentId(treeUri.toUri())
} catch (_: RuntimeException) {
    treeUri
}

suspend fun syncSafTree(
    context: Context,
    store: SonoraStore,
    artworkCache: ArtworkCache,
    stateStore: FolderStateStore,
    tree: Uri,
    nowMs: Long = System.currentTimeMillis(),
    onProgress: ((SafScanProgress) -> Unit)? = null,
): SafTreeSnapshot {
    val key = tree.toString()
    return try {
        val existing = store.getAllTracks()
        val snapshot = scanSafTree(
            context = context,
            tree = tree,
            existingTracks = existing,
            artworkCache = artworkCache,
            onProgress = onProgress,
        )
        reconcileSafTree(store = store, snapshot = snapshot, scannedAtMs = nowMs)
        runCatching {
            stateStore.record(
                key,
                FolderScanOutcome(
                    lastScannedAtMs = nowMs,
                    unsupportedCount = snapshot.unsupportedFiles.size,
                    unsupportedSample = snapshot.unsupportedFiles.take(5).map { it.substringAfterLast('/') },
                    lastError = null,
                ),
            )
        }
        snapshot
    } catch (error: IOException) {
        recordScanFailure(stateStore, key, error.message)
        throw error
    } catch (error: SecurityException) {
        recordScanFailure(stateStore, key, error.message)
        throw error
    } catch (error: IllegalArgumentException) {
        recordScanFailure(stateStore, key, error.message)
        throw error
    }
}

private fun recordScanFailure(store: FolderStateStore, treeUri: String, message: String?) {
    runCatching {
        val prior = store.readAll()[treeUri]
        store.record(
            treeUri,
            FolderScanOutcome(
                lastScannedAtMs = prior?.lastScannedAtMs,
                unsupportedCount = prior?.unsupportedCount ?: 0,
                unsupportedSample = prior?.unsupportedSample.orEmpty(),
                lastError = message?.takeIf { it.isNotBlank() } ?: "目录扫描失败",
            ),
        )
    }
}

class FolderSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as LuSoundApplication
        val stateStore = FolderStateStore(folderStateFile(app))
        val trees = grantedTreeUris(app).sorted()
        var failed = false
        for (treeUri in trees) {
            try {
                syncSafTree(
                    context = app,
                    store = app.store,
                    artworkCache = app.artworkCache,
                    stateStore = stateStore,
                    tree = treeUri.toUri(),
                )
            } catch (error: IOException) {
                failed = true
                Log.w("LuSoundFolderSync", buildJsonObject { put("event", "folder_sync_failed"); put("reason", error.message) }.toString())
            } catch (error: SecurityException) {
                failed = true
                Log.w("LuSoundFolderSync", buildJsonObject { put("event", "folder_permission_lost"); put("reason", error.message) }.toString())
            } catch (error: IllegalArgumentException) {
                failed = true
                Log.w("LuSoundFolderSync", buildJsonObject { put("event", "folder_uri_invalid"); put("reason", error.message) }.toString())
            }
        }
        return if (failed) Result.failure() else Result.success()
    }
}

fun scheduleFolderSync(context: Context) {
    val request = PeriodicWorkRequestBuilder<FolderSyncWorker>(6, TimeUnit.HOURS).build()
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(FOLDER_SYNC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
}

fun cancelFolderSync(context: Context) {
    WorkManager.getInstance(context).cancelUniqueWork(FOLDER_SYNC_WORK)
}

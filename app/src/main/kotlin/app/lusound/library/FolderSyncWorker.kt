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
import app.lusound.metadata.scheduleMetadata
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val FOLDER_SYNC_WORK = "folder-sync"
private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

fun folderStateFile(context: Context): File = File(context.filesDir, "folder-scan-state.json")

fun grantedTreeUris(context: Context): Set<String> = context.contentResolver.persistedUriPermissions
    .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
    .map { it.uri.toString() }
    .toSet()

/**
 * Checks only public shared-storage music directories; never probes `Android/data` or private folders.
 */
fun existingPublicMusicPaths(): Set<String> {
    return try {
        @Suppress("DEPRECATION")
        val root = Environment.getExternalStorageDirectory() ?: return emptySet()
        KNOWN_MUSIC_SOURCES.map { it.relativePath }
            .filter { relative -> File(root, relative).isDirectory }
            .toSet()
    } catch (_: SecurityException) {
        emptySet()
    }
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

suspend fun syncDocumentTree(
    context: Context,
    database: LibraryDatabase,
    store: FolderStateStore,
    tree: Uri,
    nowMs: Long = System.currentTimeMillis(),
): DocumentTreeSnapshot {
    val key = tree.toString()
    return try {
        val snapshot = scanDocumentTree(context, tree)
        replaceDocumentTree(database, snapshot)
        runCatching {
            store.record(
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
        recordScanFailure(store, key, error.message)
        throw error
    } catch (error: SecurityException) {
        recordScanFailure(store, key, error.message)
        throw error
    } catch (error: IllegalArgumentException) {
        recordScanFailure(store, key, error.message)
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
        val store = FolderStateStore(folderStateFile(app))
        val trees = grantedTreeUris(app).sorted()
        var succeeded = false
        var failed = false
        for (treeUri in trees) {
            try {
                syncDocumentTree(app, app.database, store, treeUri.toUri())
                succeeded = true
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
        if (succeeded) scheduleMetadata(app)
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

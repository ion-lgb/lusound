package app.lusound.data

import android.content.Context
import android.provider.DocumentsContract
import androidx.core.net.toUri
import app.lusound.core.model.WatchedFolder
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val LEGACY_DATABASE_FILES = listOf(
    "lusound.db",
    "lusound.db-wal",
    "lusound.db-shm",
    "lusound.db-journal",
)

private val LEGACY_STATE_FILES = listOf(
    "playback-state.json",
    "folder-scan-state.json",
)

/**
 * Pure planner that computes new [WatchedFolder] entries to import from persisted Android SAF tree
 * permissions that are not yet tracked in `watched_folders`.
 */
fun planLegacySafImport(
    persistedTreeUris: Set<String>,
    existingTreeUris: Set<String>,
    displayNameOf: (String) -> String,
): List<WatchedFolder> = persistedTreeUris
    .asSequence()
    .filter { it.isNotBlank() && it !in existingTreeUris }
    .sorted()
    .map { uri ->
        WatchedFolder(
            id = UUID.nameUUIDFromBytes(uri.toByteArray(Charsets.UTF_8)).toString(),
            treeUri = uri,
            displayName = displayNameOf(uri).ifBlank { uri },
            lastScannedAtMs = null,
            trackCount = 0,
        )
    }
    .toList()

/**
 * Deletes legacy LuSound storage files (`lusound.db*`, `playback-state.json`, `folder-scan-state.json`)
 * when upgrading in-place under `app.lusound`. Returns the number of deleted files.
 */
fun deleteLegacyStorageFiles(databaseDir: File, filesDir: File): Int {
    var deleted = 0
    for (name in LEGACY_DATABASE_FILES) {
        val file = File(databaseDir, name)
        if (file.isFile && file.delete()) deleted++
    }
    for (name in LEGACY_STATE_FILES) {
        val file = File(filesDir, name)
        if (file.isFile && file.delete()) deleted++
    }
    return deleted
}

/**
 * Performs the one-time legacy cleanup & SAF permission auto-import on first launch after upgrading
 * from legacy LuSound to the Sonora-backed architecture.
 */
suspend fun runLegacyUpgradeIfNeeded(context: Context, store: SonoraStore) = withContext(Dispatchers.IO) {
    if (store.getSetting(SonoraStore.KEY_LEGACY_UPGRADE_COMPLETED) == "true") return@withContext

    val databaseDir = context.getDatabasePath(SONORA_DATABASE_NAME).parentFile ?: File(context.applicationInfo.dataDir, "databases")
    deleteLegacyStorageFiles(databaseDir = databaseDir, filesDir = context.filesDir)

    val persistedTrees = context.contentResolver.persistedUriPermissions
        .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
        .map { it.uri.toString() }
        .toSet()

    if (persistedTrees.isNotEmpty()) {
        val existingTrees = store.getWatchedFolders().map { it.treeUri }.toSet()
        val imported = planLegacySafImport(
            persistedTreeUris = persistedTrees,
            existingTreeUris = existingTrees,
            displayNameOf = { treeUri ->
                runCatching { DocumentsContract.getTreeDocumentId(treeUri.toUri()) }.getOrDefault(treeUri)
            },
        )
        store.upsertWatchedFolders(imported)
    }

    store.setSetting(SonoraStore.KEY_LEGACY_UPGRADE_COMPLETED, "true")
}

package app.lusound.library

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.room.withTransaction
import app.lusound.core.model.LocalOriginKind
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import app.lusound.core.model.WatchedFolder
import app.lusound.data.ArtworkCache
import app.lusound.data.SonoraStore
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val MAX_CUE_BYTES: Int = 2 * 1024 * 1024
private const val MAX_FOLDER_COVER_BYTES: Int = 16 * 1024 * 1024

data class SafScanProgress(
    val treeUri: String,
    val scannedCount: Int,
    val totalCount: Int,
    val currentFileName: String,
)

data class SafTreeSnapshot(
    val treeUri: String,
    val displayName: String,
    val tracks: List<Track>,
    val unsupportedFiles: List<String>,
)

private data class TreeDirectory(
    val id: String,
    val displayPath: String,
    val identityFolder: String,
)

private data class TreeDocument(
    val id: String,
    val name: String,
    val mime: String,
    val sizeBytes: Long?,
    val lastModifiedMs: Long?,
)

/**
 * Recursively scans an authorized SAF document tree, resolving CUE sheets first so whole-disc
 * images are split cleanly without creating duplicate standalone entries.
 * Incomplete provider results throw [IOException] rather than deleting existing library rows.
 */
suspend fun scanSafTree(
    context: Context,
    tree: Uri,
    existingTracks: List<Track>,
    artworkCache: ArtworkCache,
    onProgress: ((SafScanProgress) -> Unit)? = null,
): SafTreeSnapshot = withContext(Dispatchers.IO) {
    require(DocumentsContract.isTreeUri(tree)) { "请选择系统文件选择器中的目录" }
    val treeUriStr = tree.toString()
    val rootId = DocumentsContract.getTreeDocumentId(tree)
    val root = queryTreeDocuments(
        context,
        DocumentsContract.buildDocumentUriUsingTree(tree, rootId),
    ).singleOrNull() ?: throw IOException("授权目录不存在或无法读取：$tree")
    if (root.mime != DocumentsContract.Document.MIME_TYPE_DIR) {
        throw IOException("授权位置不是目录：$tree")
    }

    val rootIdentityFolder = rootId.substringAfter(':', root.name).trim('/')
    val pending = ArrayDeque<TreeDirectory>()
    pending.add(TreeDirectory(id = rootId, displayPath = root.name, identityFolder = rootIdentityFolder))

    val visited = mutableSetOf<String>()
    val existingById = existingTracks.associateBy { it.id }
    val discoveredTracks = mutableListOf<Track>()
    val unsupportedFiles = mutableListOf<String>()
    val claimedAudioUris = mutableSetOf<String>()
    var processedCount = 0

    while (pending.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        val directory = pending.removeFirst()
        if (!visited.add(directory.id)) {
            throw IOException("目录提供程序返回循环或重复目录：${directory.displayPath}")
        }
        val children = queryTreeDocuments(
            context,
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, directory.id),
        )
        if (children.map { it.id }.distinct().size != children.size) {
            throw IOException("目录提供程序返回重复文件：${directory.displayPath}")
        }

        val cueDocs = mutableListOf<TreeDocument>()
        val audioDocs = mutableListOf<TreeDocument>()
        val lrcDocsByLowerName = mutableMapOf<String, Uri>()
        val coverDocsByLowerName = mutableMapOf<String, TreeDocument>()
        val siblingAudioMap = mutableMapOf<String, String>()

        for (child in children) {
            currentCoroutineContext().ensureActive()
            if (child.mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                val childIdentity = if (directory.identityFolder.isEmpty()) {
                    child.name
                } else {
                    "${directory.identityFolder}/${child.name}"
                }
                pending.add(
                    TreeDirectory(
                        id = child.id,
                        displayPath = "${directory.displayPath}/${child.name}",
                        identityFolder = childIdentity,
                    ),
                )
                continue
            }

            val lowerName = child.name.lowercase(Locale.US)
            val extension = lowerName.substringAfterLast('.', "")
            val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, child.id)

            when {
                extension == "cue" -> cueDocs.add(child)
                extension == "lrc" -> lrcDocsByLowerName[lowerName] = docUri
                lowerName in FOLDER_COVER_CANDIDATES -> coverDocsByLowerName[lowerName] = child
                isEncryptedAudio(extension) -> unsupportedFiles.add("${directory.displayPath}/${child.name}")
                child.mime.startsWith("audio/") || extension in SUPPORTED_AUDIO_EXTENSIONS -> {
                    audioDocs.add(child)
                    siblingAudioMap[child.name] = docUri.toString()
                }
            }
        }

        val audioDocsByUri = audioDocs.associateBy { doc ->
            DocumentsContract.buildDocumentUriUsingTree(tree, doc.id).toString()
        }

        val folderCoverPath = resolveFolderCover(
            context = context,
            tree = tree,
            coverDocsByLowerName = coverDocsByLowerName,
            artworkCache = artworkCache,
        )

        // 1. CUE-first pass
        for (cueDoc in cueDocs) {
            currentCoroutineContext().ensureActive()
            processedCount++
            onProgress?.invoke(
                SafScanProgress(
                    treeUri = treeUriStr,
                    scannedCount = processedCount,
                    totalCount = processedCount + audioDocs.size,
                    currentFileName = cueDoc.name,
                ),
            )

            val cueUri = DocumentsContract.buildDocumentUriUsingTree(tree, cueDoc.id)
            val cueUriStr = cueUri.toString()
            val cueBytes = readSafBytes(context, cueUri, MAX_CUE_BYTES) ?: continue
            val parsed = CueSheetParser.parse(
                bytes = cueBytes,
                cueFileName = cueDoc.name,
                cueFileUri = cueUriStr,
                siblingFiles = siblingAudioMap,
            )
            val backingUriStr = parsed.audioFileUri ?: continue
            val backingDoc = audioDocsByUri[backingUriStr] ?: continue
            if (parsed.entries.isEmpty()) continue

            val probedBacking = probeAudioDocument(
                context = context,
                uri = backingUriStr.toUri(),
                displayName = backingDoc.name,
                folderName = directory.displayPath.substringAfterLast('/'),
                mimeType = backingDoc.mime,
                fileSize = backingDoc.sizeBytes,
                fileModifiedAtMs = backingDoc.lastModifiedMs,
                artworkCache = artworkCache,
            )
            claimedAudioUris.add(backingUriStr)

            val backingIdentity = fileIdentityKey(
                displayName = backingDoc.name,
                folder = directory.identityFolder,
                sizeBytes = backingDoc.sizeBytes ?: -1L,
                lastModifiedMs = backingDoc.lastModifiedMs ?: -1L,
            )
            val coverPath = probedBacking.artworkPath ?: folderCoverPath
            val qualities = inferAvailableQualities(
                codec = probedBacking.codec,
                sampleRate = probedBacking.sampleRate,
                bitDepth = probedBacking.bitDepth,
                bitrateKbps = probedBacking.bitrateKbps,
            )
            val cueStemLower = cueDoc.name.substringBeforeLast('.').lowercase(Locale.US)

            for (entry in parsed.entries) {
                val endSec = entry.endTimeSec
                    ?: probedBacking.durationSec.takeIf { it > entry.startTimeSec }
                    ?: entry.startTimeSec
                val trackDuration = max(0.0, endSec - entry.startTimeSec)
                val trackId = "cue:$cueUriStr#${entry.trackNumber}"
                val existing = existingById[trackId]

                val sidecarUri = findCueSidecarLrc(
                    title = entry.title,
                    performer = entry.performer,
                    cueStemLower = cueStemLower,
                    lrcDocsByLowerName = lrcDocsByLowerName,
                )
                val extra = buildMap {
                    sidecarUri?.let { put("sidecar_lrc_uri", it.toString()) }
                }

                discoveredTracks.add(
                    Track(
                        id = trackId,
                        title = entry.title,
                        artist = entry.performer,
                        album = parsed.albumTitle,
                        albumArtist = parsed.albumPerformer,
                        genre = parsed.genre.ifEmpty { probedBacking.genre },
                        year = parsed.year ?: probedBacking.year,
                        trackNumber = entry.trackNumber,
                        discNumber = probedBacking.discNumber,
                        durationSec = trackDuration,
                        sourceKind = TrackSourceKind.CUE,
                        sourceKey = "local",
                        fileUri = backingUriStr,
                        cueFileUri = cueUriStr,
                        cueStartTimeSec = entry.startTimeSec,
                        cueEndTimeSec = endSec,
                        fileModifiedAtMs = probedBacking.fileModifiedAtMs,
                        fileSize = probedBacking.fileSize,
                        artworkPath = coverPath,
                        embeddedLyrics = probedBacking.embeddedLyrics,
                        codec = probedBacking.codec,
                        sampleRate = probedBacking.sampleRate,
                        bitDepth = probedBacking.bitDepth,
                        bitrateKbps = probedBacking.bitrateKbps,
                        availableQualities = qualities,
                        dateAddedMs = existing?.dateAddedMs ?: System.currentTimeMillis(),
                        isFavorite = existing?.isFavorite ?: false,
                        extraMetadata = extra,
                        originKind = LocalOriginKind.SAF,
                        originRef = treeUriStr,
                        identityKey = backingIdentity,
                    ),
                )
            }
        }

        // 2. Standalone audio pass (skipping files already split by a valid CUE sheet)
        for (audioDoc in audioDocs) {
            currentCoroutineContext().ensureActive()
            val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, audioDoc.id)
            val docUriStr = docUri.toString()
            if (docUriStr in claimedAudioUris) continue

            processedCount++
            onProgress?.invoke(
                SafScanProgress(
                    treeUri = treeUriStr,
                    scannedCount = processedCount,
                    totalCount = processedCount,
                    currentFileName = audioDoc.name,
                ),
            )

            val trackId = "saf:$docUriStr"
            val existing = existingById[trackId]
            val modMs = audioDoc.lastModifiedMs
            val sizeBytes = audioDoc.sizeBytes
            val audioIdentity = fileIdentityKey(
                displayName = audioDoc.name,
                folder = directory.identityFolder,
                sizeBytes = sizeBytes ?: -1L,
                lastModifiedMs = modMs ?: -1L,
            )

            if (existing != null &&
                modMs != null &&
                existing.fileModifiedAtMs != null &&
                abs(existing.fileModifiedAtMs - modMs) < 1_000L &&
                existing.fileSize == sizeBytes
            ) {
                val sidecarUri = findAudioSidecarLrc(
                    audioName = audioDoc.name,
                    artist = existing.artist,
                    title = existing.title,
                    lrcDocsByLowerName = lrcDocsByLowerName,
                )
                val updatedExtra = existing.extraMetadata.toMutableMap().apply {
                    if (sidecarUri != null) put("sidecar_lrc_uri", sidecarUri.toString()) else remove("sidecar_lrc_uri")
                }
                discoveredTracks.add(
                    existing.copy(
                        artworkPath = existing.artworkPath ?: folderCoverPath,
                        identityKey = audioIdentity,
                        extraMetadata = updatedExtra,
                    ),
                )
                continue
            }

            val probed = probeAudioDocument(
                context = context,
                uri = docUri,
                displayName = audioDoc.name,
                folderName = directory.displayPath.substringAfterLast('/'),
                mimeType = audioDoc.mime,
                fileSize = sizeBytes,
                fileModifiedAtMs = modMs,
                artworkCache = artworkCache,
            )
            val sidecarUri = findAudioSidecarLrc(
                audioName = audioDoc.name,
                artist = probed.artist,
                title = probed.title,
                lrcDocsByLowerName = lrcDocsByLowerName,
            )
            val extra = buildMap {
                sidecarUri?.let { put("sidecar_lrc_uri", it.toString()) }
            }
            discoveredTracks.add(
                makeLocalTrack(
                    id = trackId,
                    probed = probed,
                    originKind = LocalOriginKind.SAF,
                    originRef = treeUriStr,
                    identityKey = audioIdentity,
                    folderCoverPath = folderCoverPath,
                    dateAddedMs = existing?.dateAddedMs ?: System.currentTimeMillis(),
                    isFavorite = existing?.isFavorite ?: false,
                    extraMetadata = extra,
                ),
            )
        }
    }

    if (discoveredTracks.map { it.id }.distinct().size != discoveredTracks.size) {
        throw IOException("目录提供程序在多个位置返回同一条目，请检查目录结构")
    }

    SafTreeSnapshot(
        treeUri = treeUriStr,
        displayName = rootId,
        tracks = discoveredTracks,
        unsupportedFiles = unsupportedFiles,
    )
}

/** Reconciles one completed SAF tree scan transactionally without touching other trees or MediaStore. */
suspend fun reconcileSafTree(
    store: SonoraStore,
    snapshot: SafTreeSnapshot,
    scannedAtMs: Long = System.currentTimeMillis(),
) {
    store.db.withTransaction {
        val existing = store.getAllTracks()
        val scannedIds = snapshot.tracks.map { it.id }.toSet()
        val staleIds = staleSafTreeTracks(existing, snapshot.treeUri, scannedIds)
        store.deleteTracks(staleIds)
        store.upsertTracks(snapshot.tracks)

        val currentFolder = store.db.watchedFolders().getByTreeUri(snapshot.treeUri)
        val updatedFolder = WatchedFolder(
            id = currentFolder?.id ?: UUID.nameUUIDFromBytes(snapshot.treeUri.toByteArray(Charsets.UTF_8)).toString(),
            treeUri = snapshot.treeUri,
            displayName = currentFolder?.displayName ?: snapshot.displayName,
            lastScannedAtMs = scannedAtMs,
            trackCount = snapshot.tracks.size,
        )
        store.upsertWatchedFolder(updatedFolder)
    }
}

private fun findCueSidecarLrc(
    title: String,
    performer: String,
    cueStemLower: String,
    lrcDocsByLowerName: Map<String, Uri>,
): Uri? {
    val candidates = listOf(
        "${title.lowercase(Locale.US)}.lrc",
        "${performer.lowercase(Locale.US)} - ${title.lowercase(Locale.US)}.lrc",
        "$cueStemLower.lrc",
    )
    return candidates.firstNotNullOfOrNull { lrcDocsByLowerName[it] }
}

private fun findAudioSidecarLrc(
    audioName: String,
    artist: String,
    title: String,
    lrcDocsByLowerName: Map<String, Uri>,
): Uri? {
    val stem = audioName.substringBeforeLast('.').lowercase(Locale.US)
    val candidates = listOf(
        "$stem.lrc",
        "${artist.lowercase(Locale.US)} - ${title.lowercase(Locale.US)}.lrc",
    )
    return candidates.firstNotNullOfOrNull { lrcDocsByLowerName[it] }
}

private suspend fun resolveFolderCover(
    context: Context,
    tree: Uri,
    coverDocsByLowerName: Map<String, TreeDocument>,
    artworkCache: ArtworkCache,
): String? {
    if (coverDocsByLowerName.isEmpty()) return null
    val doc = FOLDER_COVER_CANDIDATES.firstNotNullOfOrNull { coverDocsByLowerName[it] } ?: return null
    val coverUri = DocumentsContract.buildDocumentUriUsingTree(tree, doc.id)
    val bytes = readSafBytes(context, coverUri, MAX_FOLDER_COVER_BYTES) ?: return null
    if (bytes.isEmpty()) return null
    return runCatching { artworkCache.store(bytes) }.getOrNull()
}

private fun readSafBytes(context: Context, uri: Uri, maxBytes: Int): ByteArray? = try {
    context.contentResolver.openInputStream(uri)?.use { stream ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        out.toByteArray()
    }
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}

private fun queryTreeDocuments(context: Context, uri: Uri): List<TreeDocument> {
    val projection = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
    )
    val cursor = context.contentResolver.query(uri, projection, null, null, null)
        ?: throw IOException("目录提供程序未返回结果：$uri")
    return cursor.use { rows ->
        if (rows.extras.getBoolean(DocumentsContract.EXTRA_LOADING)) {
            throw IOException("目录仍在加载，请稍后重新扫描：$uri")
        }
        rows.extras.getString(DocumentsContract.EXTRA_ERROR)?.let { message ->
            throw IOException("目录读取失败：$uri，$message")
        }
        buildList {
            while (rows.moveToNext()) {
                if ((0..2).any { col -> rows.isNull(col) || rows.getString(col).isBlank() }) {
                    throw IOException("目录返回的文件信息不完整：$uri")
                }
                val size = if (!rows.isNull(3)) rows.getLong(3).takeIf { it > 0L } else null
                val mtime = if (!rows.isNull(4)) rows.getLong(4).takeIf { it > 0L } else null
                add(
                    TreeDocument(
                        id = rows.getString(0),
                        name = rows.getString(1),
                        mime = rows.getString(2),
                        sizeBytes = size,
                        lastModifiedMs = mtime,
                    ),
                )
            }
        }
    }
}

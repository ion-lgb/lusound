package app.lusound.library

import app.lusound.core.model.LocalOriginKind
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import java.security.MessageDigest

/**
 * Computes a conservative identity key from file name, directory, size and whole-second mtime.
 * Returns null if any required part is missing or invalid so incomplete rows are never grouped.
 */
fun fileIdentityKey(displayName: String, folder: String, sizeBytes: Long, lastModifiedMs: Long): String? {
    val name = displayName.trim()
    if (name.isEmpty() || sizeBytes <= 0 || lastModifiedMs <= 0) return null
    val directory = folder.trim().trim('/')
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(name.toByteArray(Charsets.UTF_8))
    digest.update(0)
    digest.update(directory.toByteArray(Charsets.UTF_8))
    digest.update(0)
    digest.update(sizeBytes.toString().toByteArray(Charsets.US_ASCII))
    digest.update(0)
    digest.update((lastModifiedMs / 1000).toString().toByteArray(Charsets.US_ASCII))
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/**
 * Picks the representative row among duplicate [TrackSourceKind.LOCAL] rows of the same file.
 * SAF authorised folders outrank MediaStore index rows; ties break deterministically on [Track.id].
 */
fun representativeTrack(duplicates: List<Track>): Track? = duplicates.minWithOrNull(
    compareBy({ originPriority(it.originKind) }, { it.id }),
)

private fun originPriority(originKind: LocalOriginKind?): Int = when (originKind) {
    LocalOriginKind.SAF -> 0
    LocalOriginKind.MEDIASTORE -> 1
    null -> 2
}

/**
 * Returns a map from hidden track id -> keeper track id:
 * 1. If a whole-disc file has been split into [TrackSourceKind.CUE] tracks sharing its `identityKey`,
 *    all unsplit [TrackSourceKind.LOCAL] rows with that `identityKey` are hidden in favour of the first CUE track.
 * 2. Otherwise, duplicate [TrackSourceKind.LOCAL] rows sharing an `identityKey` collapse to [representativeTrack].
 * CUE tracks never shadow each other.
 */
fun representativeById(tracks: List<Track>): Map<String, String> {
    val redirects = mutableMapOf<String, String>()
    val cueByIdentity = tracks
        .filter { it.sourceKind == TrackSourceKind.CUE && it.identityKey != null }
        .groupBy { requireNotNull(it.identityKey) }

    val localByIdentity = tracks
        .filter { it.sourceKind == TrackSourceKind.LOCAL && it.identityKey != null }
        .groupBy { requireNotNull(it.identityKey) }

    for ((identity, localGroup) in localByIdentity) {
        val cueTracks = cueByIdentity[identity]
        if (!cueTracks.isNullOrEmpty()) {
            val keeper = cueTracks.minWith(compareBy({ it.trackNumber ?: Int.MAX_VALUE }, { it.id }))
            localGroup.forEach { local -> redirects[local.id] = keeper.id }
        } else if (localGroup.size > 1) {
            val keeper = representativeTrack(localGroup) ?: continue
            localGroup.forEach { if (it.id != keeper.id) redirects[it.id] = keeper.id }
        }
    }
    return redirects
}

/** Track IDs hidden from library listings because another row represents the same file or split CUE disc. */
fun shadowedTrackIds(tracks: List<Track>): Set<String> = representativeById(tracks).keys

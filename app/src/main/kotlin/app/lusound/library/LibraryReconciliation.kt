package app.lusound.library

import app.lusound.core.model.LocalOriginKind
import app.lusound.core.model.Track

/**
 * Returns MediaStore track IDs that are no longer present in a completed scan while their storage
 * volume remains mounted. Tracks on unmounted volumes are never deleted.
 */
fun staleMediaStoreTracks(
    existing: List<Track>,
    scannedIds: Set<String>,
    volumeMounted: (Track) -> Boolean,
): List<String> = existing
    .filter { it.originKind == LocalOriginKind.MEDIASTORE && it.id !in scannedIds && volumeMounted(it) }
    .map { it.id }

/**
 * Returns SAF watched-folder track IDs belonging to [treeUri] that are gone after a completed
 * rescan of that tree. Tracks from other SAF trees or MediaStore are untouched.
 */
fun staleSafTreeTracks(
    existing: List<Track>,
    treeUri: String,
    scannedIds: Set<String>,
): List<String> = existing
    .filter { it.originKind == LocalOriginKind.SAF && it.originRef == treeUri && it.id !in scannedIds }
    .map { it.id }

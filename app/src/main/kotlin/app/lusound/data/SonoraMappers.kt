package app.lusound.data

import app.lusound.core.model.AudioQuality
import app.lusound.core.model.InstalledPluginRecord
import app.lusound.core.model.LocalOriginKind
import app.lusound.core.model.PlayHistoryEntry
import app.lusound.core.model.Playlist
import app.lusound.core.model.PluginKind
import app.lusound.core.model.PluginMetadata
import app.lusound.core.model.SourcePlatformCapability
import app.lusound.core.model.Track
import app.lusound.core.model.TrackSourceKind
import app.lusound.core.model.WatchedFolder
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal val SonoraJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

internal fun TrackEntity.toDomain(): Track = Track(
    id = id,
    title = title,
    artist = artist,
    album = album,
    albumArtist = albumArtist,
    genre = genre,
    year = year,
    trackNumber = trackNumber,
    discNumber = discNumber,
    durationSec = durationSec,
    sourceKind = TrackSourceKind.fromRawValue(sourceKind),
    sourceKey = sourceKey,
    remoteId = remoteId,
    fileUri = fileUri,
    cueFileUri = cueFileUri,
    cueStartTimeSec = cueStartTimeSec,
    cueEndTimeSec = cueEndTimeSec,
    fileModifiedAtMs = fileModifiedAtMs,
    fileSize = fileSize,
    artworkPath = artworkPath,
    artworkUrl = artworkUrl,
    embeddedLyrics = embeddedLyrics,
    codec = codec,
    sampleRate = sampleRate,
    bitDepth = bitDepth,
    bitrateKbps = bitrateKbps,
    availableQualities = runCatching {
        SonoraJson.decodeFromString<List<String>>(availableQualitiesJson)
            .mapNotNull(AudioQuality::fromRawValue)
    }.getOrDefault(emptyList()),
    dateAddedMs = dateAddedMs,
    isFavorite = isFavorite,
    extraMetadata = runCatching {
        SonoraJson.decodeFromString<Map<String, String>>(extraMetadataJson)
    }.getOrDefault(emptyMap()),
    originKind = LocalOriginKind.fromRawValue(originKind),
    originRef = originRef,
    identityKey = identityKey,
)

internal fun Track.toEntity(): TrackEntity = TrackEntity(
    id = id,
    title = title,
    artist = artist,
    album = album,
    albumArtist = albumArtist,
    genre = genre,
    year = year,
    trackNumber = trackNumber,
    discNumber = discNumber,
    durationSec = durationSec,
    sourceKind = sourceKind.rawValue,
    sourceKey = sourceKey,
    remoteId = remoteId,
    fileUri = fileUri,
    cueFileUri = cueFileUri,
    cueStartTimeSec = cueStartTimeSec,
    cueEndTimeSec = cueEndTimeSec,
    fileModifiedAtMs = fileModifiedAtMs,
    fileSize = fileSize,
    artworkPath = artworkPath,
    artworkUrl = artworkUrl,
    embeddedLyrics = embeddedLyrics,
    codec = codec,
    sampleRate = sampleRate,
    bitDepth = bitDepth,
    bitrateKbps = bitrateKbps,
    availableQualitiesJson = SonoraJson.encodeToString(availableQualities.map { it.rawValue }),
    dateAddedMs = dateAddedMs,
    isFavorite = isFavorite,
    extraMetadataJson = SonoraJson.encodeToString(extraMetadata),
    originKind = originKind?.rawValue,
    originRef = originRef,
    identityKey = identityKey,
)

internal fun PlaylistCountRow.toDomain(): Playlist = Playlist(
    id = playlist.id,
    name = playlist.name,
    descriptionText = playlist.descriptionText,
    artworkPath = playlist.artworkPath,
    artworkUrl = playlist.artworkUrl,
    isSystem = playlist.isSystem,
    createdAtMs = playlist.createdAtMs,
    updatedAtMs = playlist.updatedAtMs,
    trackCount = trackCount,
    remoteSourceKey = playlist.remoteSourceKey,
    remotePlaylistId = playlist.remotePlaylistId,
    remoteShareUrl = playlist.remoteShareUrl,
    autoSync = playlist.autoSync,
    lastSyncedAtMs = playlist.lastSyncedAtMs,
)

internal fun Playlist.toEntity(): PlaylistEntity = PlaylistEntity(
    id = id,
    name = name,
    descriptionText = descriptionText,
    artworkPath = artworkPath,
    artworkUrl = artworkUrl,
    isSystem = isSystem,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs,
    remoteSourceKey = remoteSourceKey,
    remotePlaylistId = remotePlaylistId,
    remoteShareUrl = remoteShareUrl,
    autoSync = autoSync,
    lastSyncedAtMs = lastSyncedAtMs,
)

internal fun WatchedFolderEntity.toDomain(): WatchedFolder = WatchedFolder(
    id = id,
    treeUri = treeUri,
    displayName = displayName,
    lastScannedAtMs = lastScannedAtMs,
    trackCount = trackCount,
)

internal fun WatchedFolder.toEntity(): WatchedFolderEntity = WatchedFolderEntity(
    id = id,
    treeUri = treeUri,
    displayName = displayName,
    lastScannedAtMs = lastScannedAtMs,
    trackCount = trackCount,
)

internal fun InstalledPluginEntity.toDomain(): InstalledPluginRecord = InstalledPluginRecord(
    id = id,
    kind = PluginKind.fromRawValue(kind),
    metadata = runCatching { SonoraJson.decodeFromString<PluginMetadata>(metadataJson) }
        .getOrDefault(PluginMetadata()),
    filePath = filePath,
    isEnabled = isEnabled,
    isPrimaryStreamSource = isPrimaryStreamSource,
    capabilities = runCatching {
        SonoraJson.decodeFromString<List<SourcePlatformCapability>>(capabilitiesJson)
    }.getOrDefault(emptyList()),
    installedAtMs = installedAtMs,
    lastError = lastError,
)

internal fun InstalledPluginRecord.toEntity(): InstalledPluginEntity = InstalledPluginEntity(
    id = id,
    kind = kind.rawValue,
    metadataJson = SonoraJson.encodeToString(metadata),
    filePath = filePath,
    isEnabled = isEnabled,
    isPrimaryStreamSource = isPrimaryStreamSource,
    capabilitiesJson = SonoraJson.encodeToString(capabilities),
    installedAtMs = installedAtMs,
    lastError = lastError,
)

internal fun PlayHistoryEntity.toDomain(track: Track? = null): PlayHistoryEntry = PlayHistoryEntry(
    id = id,
    trackId = trackId,
    playedAtMs = playedAtMs,
    track = track,
)

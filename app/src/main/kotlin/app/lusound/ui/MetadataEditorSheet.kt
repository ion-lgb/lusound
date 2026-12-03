package app.lusound.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lusound.library.Track
import app.lusound.metadata.*
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class MetadataEditorTab(val label: String) {
    LYRICS("歌词"),
    COVER("封面"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MetadataEditorSheet(
    track: Track,
    metadata: TrackMetadata?,
    searchLyrics: suspend (String, Track?) -> List<LyricsCandidate>,
    searchCovers: suspend (String, Track?) -> List<CoverCandidate>,
    onSelectLyrics: (LyricsCandidate) -> Unit,
    onSelectCover: (CoverCandidate) -> Unit,
    onImportLyrics: () -> Unit,
    onImportCover: () -> Unit,
    onResetManualLyrics: () -> Unit,
    onResetManualCover: () -> Unit,
    close: () -> Unit,
) {
    var tab by remember(track.uri) { mutableStateOf(MetadataEditorTab.LYRICS) }
    var lyricsQuery by remember(track.uri) { mutableStateOf(listOf(track.title, track.artist).filter { it.isNotBlank() }.joinToString(" ")) }
    var coverQuery by remember(track.uri) { mutableStateOf(listOf(track.album.ifBlank { track.title }, track.artist).filter { it.isNotBlank() }.joinToString(" ")) }
    var lyricsResults by remember(track.uri) { mutableStateOf<List<LyricsCandidate>>(emptyList()) }
    var coverResults by remember(track.uri) { mutableStateOf<List<CoverCandidate>>(emptyList()) }
    var lyricsSearched by remember(track.uri) { mutableStateOf(false) }
    var coverSearched by remember(track.uri) { mutableStateOf(false) }
    var loading by remember(track.uri) { mutableStateOf(false) }
    var searchError by remember(track.uri) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    MusicSheet(
        canDismiss = { true },
        onDismissRequest = close,
        title = { Text("手动选择歌词与封面") },
        text = {
            val complete = LocalMusicSheetComplete.current
            Column(
                Modifier.fillMaxWidth().heightIn(max = 480.dp).testTag("metadata_editor_sheet"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = tab == MetadataEditorTab.LYRICS,
                        onClick = { tab = MetadataEditorTab.LYRICS; searchError = null },
                        label = { Text(MetadataEditorTab.LYRICS.label) },
                        modifier = Modifier.testTag("metadata_tab_lyrics"),
                    )
                    FilterChip(
                        selected = tab == MetadataEditorTab.COVER,
                        onClick = { tab = MetadataEditorTab.COVER; searchError = null },
                        label = { Text(MetadataEditorTab.COVER.label) },
                        modifier = Modifier.testTag("metadata_tab_cover"),
                    )
                }

                if (tab == MetadataEditorTab.LYRICS) {
                    OutlinedTextField(
                        value = lyricsQuery,
                        onValueChange = { lyricsQuery = it },
                        modifier = Modifier.fillMaxWidth().testTag("metadata_lyrics_query"),
                        label = { Text("搜索歌词关键词") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        colors = musicFieldColors(),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilledTonalButton(
                            onClick = {
                                if (lyricsQuery.isBlank() || loading) return@FilledTonalButton
                                loading = true
                                searchError = null
                                scope.launch {
                                    try {
                                        lyricsResults = searchLyrics(lyricsQuery, track)
                                        lyricsSearched = true
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (error: IOException) {
                                        searchError = error.message ?: "搜索歌词候选失败"
                                    } finally {
                                        loading = false
                                    }
                                }
                            },
                            enabled = !loading && lyricsQuery.isNotBlank(),
                            modifier = Modifier.testTag("search_lyrics_candidates"),
                        ) { Text("搜索候选") }
                        OutlinedButton(
                            onClick = { complete { onImportLyrics(); close() } },
                            modifier = Modifier.testTag("import_manual_lyrics"),
                        ) { Text("导入本地 .lrc") }
                        if (metadata?.lyricsSource == MetadataSource.LYRICS_MANUAL) {
                            TextButton(
                                onClick = { complete { onResetManualLyrics(); close() } },
                                modifier = Modifier.testTag("reset_manual_lyrics"),
                            ) { Text("恢复自动歌词") }
                        }
                    }
                    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    searchError?.let {
                        Text(it, Modifier.testTag("metadata_search_error"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                        itemsIndexed(lyricsResults, key = { _, item -> item.id }) { index, candidate ->
                            val duration = if (candidate.durationMs > 0L) "${candidate.durationMs / 60000}:${(candidate.durationMs / 1000 % 60).toString().padStart(2, '0')}" else "未知时长"
                            val kind = when {
                                candidate.instrumental -> "纯音乐"
                                candidate.synced -> "逐行同步"
                                else -> "纯文本"
                            }
                            Column(
                                Modifier.fillMaxWidth()
                                    .clickable { complete { onSelectLyrics(candidate); close() } }
                                    .testTag("lyrics_candidate_$index")
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                            ) {
                                Text(candidate.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${candidate.artist.ifBlank { "未知艺术家" }} · ${candidate.album.ifBlank { "未知专辑" }} · $duration · $kind",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        }
                        if (lyricsSearched && lyricsResults.isEmpty() && !loading && searchError == null) {
                            item { Text("未找到可用歌词候选", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp)) }
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = coverQuery,
                        onValueChange = { coverQuery = it },
                        modifier = Modifier.fillMaxWidth().testTag("metadata_cover_query"),
                        label = { Text("搜索专辑 / 封面关键词") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        colors = musicFieldColors(),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilledTonalButton(
                            onClick = {
                                if (coverQuery.isBlank() || loading) return@FilledTonalButton
                                loading = true
                                searchError = null
                                scope.launch {
                                    try {
                                        coverResults = searchCovers(coverQuery, track)
                                        coverSearched = true
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (error: IOException) {
                                        searchError = error.message ?: "搜索封面候选失败"
                                    } finally {
                                        loading = false
                                    }
                                }
                            },
                            enabled = !loading && coverQuery.isNotBlank(),
                            modifier = Modifier.testTag("search_cover_candidates"),
                        ) { Text("搜索候选") }
                        OutlinedButton(
                            onClick = { complete { onImportCover(); close() } },
                            modifier = Modifier.testTag("import_manual_cover"),
                        ) { Text("选择本地图片") }
                        if (metadata?.coverSource == MetadataSource.COVER_MANUAL) {
                            TextButton(
                                onClick = { complete { onResetManualCover(); close() } },
                                modifier = Modifier.testTag("reset_manual_cover"),
                            ) { Text("恢复自动封面") }
                        }
                    }
                    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    searchError?.let {
                        Text(it, Modifier.testTag("metadata_search_error"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                        itemsIndexed(coverResults, key = { _, item -> item.releaseId }) { index, candidate ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable { complete { onSelectCover(candidate); close() } }
                                    .testTag("cover_candidate_$index")
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Artwork(candidate.thumbnailUrl, Modifier.size(48.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(candidate.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(candidate.artist.ifBlank { "未知艺术家" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        }
                        if (coverSearched && coverResults.isEmpty() && !loading && searchError == null) {
                            item { Text("未找到可用封面候选", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp)) }
                        }
                    }
                }
            }
        },
        dismissButton = {},
        confirmButton = {
            val complete = LocalMusicSheetComplete.current
            TextButton({ complete(close) }, Modifier.testTag("close_metadata_editor")) { Text("关闭") }
        },
    )
}

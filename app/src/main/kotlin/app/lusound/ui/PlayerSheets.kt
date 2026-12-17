package app.lusound.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import app.lusound.core.model.AudioQuality
import app.lusound.core.model.EqualizerPreset
import app.lusound.core.model.EqualizerState
import app.lusound.core.model.QualityPreference
import app.lusound.core.model.ResolvedAudioStream
import app.lusound.core.model.Track
import java.util.Locale

private val SWITCHABLE_QUALITIES = listOf(
    AudioQuality.STANDARD_128,
    AudioQuality.HIGH_320,
    AudioQuality.LOSSLESS_FLAC,
    AudioQuality.HI_RES_24BIT,
    AudioQuality.HI_RES,
    AudioQuality.ATMOS,
    AudioQuality.MASTER,
)

@Composable
fun QualitySwitchSheet(
    track: Track?,
    preference: QualityPreference,
    resolvedStream: ResolvedAudioStream?,
    onSelectQuality: (AudioQuality) -> Unit,
    onToggleFallback: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    MusicSheet(
        canDismiss = { true },
        onDismissRequest = onDismiss,
        title = { Text("音质") },
        text = {
            val complete = LocalMusicSheetComplete.current
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 580.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (track != null && !track.isRemote) {
                    val info = track.formatInfo
                    SettingsGroup {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text("本地原声", style = MaterialTheme.typography.titleMedium)
                            Text(
                                info.detailedLabel.ifEmpty { track.codec.orEmpty().uppercase(Locale.US).ifEmpty { "本地文件" } },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                } else {
                    if (resolvedStream != null) {
                        Text(
                            "当前音质：${resolvedStream.quality.displayName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("自动适配音质", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "不可用时自动切换其他档位",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        ConvxSettingsSwitch(
                            checked = preference.allowAutomaticFallback,
                            onCheckedChange = onToggleFallback,
                            modifier = Modifier.testTag("sheet_quality_fallback"),
                        )
                    }

                    val advertised = track?.availableQualities.orEmpty().toSet()
                    SettingsGroup {
                        SWITCHABLE_QUALITIES.forEachIndexed { idx, quality ->
                            val selected = (resolvedStream?.quality ?: preference.preferredQuality) == quality
                            val supported = advertised.isEmpty() || quality in advertised
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSelectQuality(quality)
                                        complete(onDismiss)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 9.dp)
                                    .testTag("sheet_quality_${quality.rawValue}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    quality.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!supported) {
                                    Text(
                                        "可能不支持",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = "当前选中",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            if (idx < SWITCHABLE_QUALITIES.lastIndex) ConvxSettingsDivider()
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            val complete = LocalMusicSheetComplete.current
            TextButton(onClick = { complete(onDismiss) }) { Text("关闭") }
        },
    )
}

@Composable
fun EqualizerSheet(
    state: EqualizerState,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectPreset: (EqualizerPreset) -> Unit,
    onChangeBand: (Int, Float) -> Unit,
    onChangePreamp: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    MusicSheet(
        canDismiss = { true },
        onDismissRequest = onDismiss,
        title = { Text("均衡器") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
                    .testTag("equalizer_sheet"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("开启均衡器", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    ConvxSettingsSwitch(
                        checked = state.enabled,
                        onCheckedChange = onToggleEnabled,
                        modifier = Modifier.testTag("sheet_eq_switch"),
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EqualizerPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = state.presetId == preset.id,
                            onClick = { onSelectPreset(preset) },
                            label = { Text(preset.displayName) },
                        )
                    }
                }

                Text(
                    "前级增益 ${String.format(Locale.US, "%+.1f dB", state.preampDb)}",
                    style = MaterialTheme.typography.bodySmall,
                )
                CompactEqSlider(
                    value = state.preampDb,
                    onValueChange = onChangePreamp,
                    enabled = state.enabled,
                )

                val labels = listOf("32", "64", "125", "250", "500", "1K", "2K", "4K", "8K", "16K")
                labels.forEachIndexed { idx, freq ->
                    val gain = state.bandGainsDb.getOrElse(idx) { 0f }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "$freq Hz",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.width(54.dp),
                        )
                        CompactEqSlider(
                            value = gain,
                            onValueChange = { onChangeBand(idx, it) },
                            enabled = state.enabled,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            String.format(Locale.US, "%+.1f", gain),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.width(42.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            val complete = LocalMusicSheetComplete.current
            TextButton(onClick = { complete(onDismiss) }) { Text("完成") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompactEqSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val thumbColor = if (enabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.4f)
    val trackBg = colors.surfaceContainerHighest
    val activeFill = if (enabled) colors.primary.copy(alpha = 0.85f) else colors.onSurfaceVariant.copy(alpha = 0.35f)
    Slider(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        valueRange = -12f..12f,
        modifier = modifier,
        thumb = {
            Box(
                Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(thumbColor),
            )
        },
        track = { state ->
            val norm = ((state.value + 12f) / 24f).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(trackBg),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(norm)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(activeFill),
                )
            }
        },
    )
}

private data class QueueRowEntry(
    val index: Int,
    val mediaId: String,
    val title: String,
    val artist: String,
    val artwork: String?,
)

@Composable
fun PlayerQueueSheet(
    controller: MediaController,
    onDismiss: () -> Unit,
) {
    fun snapshotQueue(): Triple<List<QueueRowEntry>, Int, Boolean> {
        val entries = (0 until controller.mediaItemCount).map { idx ->
            val item = controller.getMediaItemAt(idx)
            val meta = if (idx == controller.currentMediaItemIndex) controller.mediaMetadata else item.mediaMetadata
            QueueRowEntry(
                index = idx,
                mediaId = item.mediaId,
                title = meta.title?.toString().orEmpty().ifEmpty { "未命名曲目" },
                artist = meta.artist?.toString().orEmpty(),
                artwork = meta.artworkUri?.toString(),
            )
        }
        return Triple(entries, controller.currentMediaItemIndex, controller.isPlaying)
    }

    var state by remember(controller) { mutableStateOf(snapshotQueue()) }
    DisposableEffect(controller) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                state = snapshotQueue()
            }
        }
        controller.addListener(listener)
        onDispose { controller.removeListener(listener) }
    }

    val (entries, currentIndex, isPlaying) = state
    MusicSheet(
        canDismiss = { true },
        onDismissRequest = onDismiss,
        title = { Text("待播队列（${entries.size}）") },
        text = {
            val complete = LocalMusicSheetComplete.current
            if (entries.isEmpty()) {
                Text(
                    "当前播放队列为空",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .testTag("player_queue_sheet"),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(entries, key = { i, item -> "${item.mediaId}:$i" }) { idx, entry ->
                        val active = idx == currentIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                    else MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.65f),
                                )
                                .clickable {
                                    controller.seekToDefaultPosition(idx)
                                    controller.play()
                                    complete(onDismiss)
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Artwork(entry.artwork, Modifier.size(40.dp))
                                if (active) {
                                    Box(
                                        Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        PlayingBars(isPlaying, Modifier.size(24.dp))
                                    }
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    entry.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                )
                                if (entry.artist.isNotEmpty()) {
                                    Text(
                                        entry.artist,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (entries.size > 1) {
                                IconButton(
                                    onClick = { controller.removeMediaItem(idx) },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = "移出队列", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            val complete = LocalMusicSheetComplete.current
            Spacer(Modifier.width(0.dp))
            TextButton(onClick = { complete(onDismiss) }) { Text("关闭") }
        },
    )
}

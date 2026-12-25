package app.lusound.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.sin
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import app.lusound.core.model.AudioQuality
import app.lusound.core.model.EqualizerPreset
import app.lusound.core.model.EqualizerState
import app.lusound.core.model.LyricDocument
import app.lusound.core.model.LyricLine
import app.lusound.core.model.LyricWord
import app.lusound.core.model.QualityPreference
import app.lusound.core.model.ResolvedAudioStream
import app.lusound.core.model.Track
import java.util.Locale
import kotlin.math.max
import kotlinx.coroutines.delay

/** Computes [0f, 1f] progressive fill ratio for word-by-word karaoke coloring. */
fun wordFillFraction(word: LyricWord, timeSec: Double): Float {
    val span = word.endTimeSec - word.startTimeSec
    if (span <= 0.0) {
        return if (timeSec >= word.startTimeSec) 1f else 0f
    }
    return ((timeSec - word.startTimeSec) / span).toFloat().coerceIn(0f, 1f)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullPlayerScreen(
    controller: MediaController,
    currentTrack: Track?,
    resolvedArtworkUrl: String? = null,
    qualityPreference: QualityPreference,
    resolvedStream: ResolvedAudioStream?,
    equalizerState: EqualizerState,
    spectrumBands: List<Float>,
    onNeedCover: (Track) -> Unit = {},
    onCollapse: () -> Unit,
    onToggleFavorite: (Track) -> Unit,
    onLoadLyrics: suspend (Track) -> LyricDocument,
    onSelectQuality: (Track, AudioQuality, Long, Boolean) -> Unit,
    onToggleQualityFallback: (Boolean) -> Unit,
    onToggleEqualizer: (Boolean) -> Unit,
    onSelectEqualizerPreset: (EqualizerPreset) -> Unit,
    onChangeEqualizerBand: (Int, Float) -> Unit,
    onChangeEqualizerPreamp: (Float) -> Unit,
) {
    var mediaId by remember(controller) { mutableStateOf(controller.currentMediaItem?.mediaId) }
    var title by remember(controller) { mutableStateOf(controller.mediaMetadata.title?.toString().orEmpty()) }
    var artist by remember(controller) { mutableStateOf(controller.mediaMetadata.artist?.toString().orEmpty()) }
    var album by remember(controller) { mutableStateOf(controller.mediaMetadata.albumTitle?.toString().orEmpty()) }
    var artworkUri by remember(controller) { mutableStateOf(controller.mediaMetadata.artworkUri?.toString()) }
    var isPlaying by remember(controller) { mutableStateOf(controller.isPlaying) }
    var isBuffering by remember(controller) {
        mutableStateOf(controller.playbackState == Player.STATE_BUFFERING && controller.playWhenReady)
    }
    var hasPlaybackError by remember(controller) { mutableStateOf(controller.playerError != null) }
    var shuffleEnabled by remember(controller) { mutableStateOf(controller.shuffleModeEnabled) }
    var repeatMode by remember(controller) { mutableIntStateOf(controller.repeatMode) }
    var positionMs by remember(controller) { mutableLongStateOf(controller.currentPosition.coerceAtLeast(0L)) }
    var durationMs by remember(controller) { mutableLongStateOf(controller.duration.coerceAtLeast(0L)) }

    DisposableEffect(controller) {
        fun sync() {
            mediaId = controller.currentMediaItem?.mediaId
            val meta = controller.mediaMetadata
            title = meta.title?.toString().orEmpty().ifEmpty { currentTrack?.title.orEmpty() }
            artist = meta.artist?.toString().orEmpty().ifEmpty { currentTrack?.artist.orEmpty() }
            album = meta.albumTitle?.toString().orEmpty().ifEmpty { currentTrack?.album.orEmpty() }
            artworkUri = meta.artworkUri?.toString() ?: currentTrack?.artworkPath ?: currentTrack?.artworkUrl
            isPlaying = controller.isPlaying
            isBuffering = controller.playbackState == Player.STATE_BUFFERING && controller.playWhenReady
            hasPlaybackError = controller.playerError != null
            shuffleEnabled = controller.shuffleModeEnabled
            repeatMode = controller.repeatMode
            positionMs = controller.currentPosition.coerceAtLeast(0L)
            durationMs = controller.duration.coerceAtLeast(0L)
        }
        sync()
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                sync()
            }
        }
        controller.addListener(listener)
        onDispose { controller.removeListener(listener) }
    }

    var dragging by remember { mutableStateOf(false) }
    var dragPositionMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(controller, isPlaying) {
        while (true) {
            if (!dragging) {
                positionMs = controller.currentPosition.coerceAtLeast(0L)
                val dur = controller.duration
                if (dur > 0L) durationMs = dur
            }
            delay(if (isPlaying) 150L else 400L)
        }
    }

    var showLyrics by rememberSaveable { mutableStateOf(false) }
    var showSpectrum by rememberSaveable { mutableStateOf(true) }
    var showQualitySheet by remember { mutableStateOf(false) }
    var showEqSheet by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }

    var lyricDoc by remember { mutableStateOf(LyricDocument()) }
    var lyricLoading by remember { mutableStateOf(false) }

    LaunchedEffect(mediaId, currentTrack?.id) {
        val target = currentTrack
        if (target == null) {
            lyricDoc = LyricDocument()
            return@LaunchedEffect
        }
        lyricLoading = true
        lyricDoc = try {
            if (target.isRemote && isBuffering) {
                delay(250L)
            }
            onLoadLyrics(target)
        } finally {
            lyricLoading = false
        }
    }

    LaunchedEffect(currentTrack?.id, resolvedArtworkUrl) {
        if (currentTrack != null && artworkUri.isNullOrBlank() && resolvedArtworkUrl.isNullOrBlank()) {
            onNeedCover(currentTrack)
        }
    }

    val effectiveArtwork = artworkUri?.takeIf { it.isNotBlank() } ?: resolvedArtworkUrl
    val aura = rememberAlbumAura(effectiveArtwork)
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
            }
            .testTag("full_player_screen"),
    ) {
        AlbumAuraBackground(aura, Modifier.fillMaxSize())

        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Top Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(
                        onClick = onCollapse,
                        modifier = Modifier.testTag("player_collapse"),
                    ) {
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "收起播放器",
                            tint = Color.White,
                            modifier = Modifier.size(30.dp),
                        )
                    }

                    val qualityBadge = when {
                        resolvedStream != null -> resolvedStream.quality.shortBadge
                        currentTrack != null && currentTrack.isRemote -> {
                            currentTrack.availableQualities.maxByOrNull { it.rank }?.shortBadge
                                ?: qualityPreference.preferredQuality.shortBadge
                        }
                        currentTrack != null -> currentTrack.formatInfo.detailedLabel.ifEmpty { "本地音轨" }
                        else -> qualityPreference.preferredQuality.shortBadge
                    }
                    Text(
                        text = qualityBadge,
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable { showQualitySheet = true }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("player_quality_pill"),
                    )

                    val isFav = currentTrack?.isFavorite == true
                    IconButton(
                        onClick = { currentTrack?.let(onToggleFavorite) },
                        enabled = currentTrack != null,
                        modifier = Modifier.testTag("player_favorite"),
                    ) {
                        Icon(
                            if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = if (isFav) "取消喜欢" else "喜欢",
                            tint = if (isFav) Color(0xFFFF6B81) else Color.White.copy(alpha = 0.85f),
                        )
                    }
                }

                // Center Stage (Cover + Spectrum OR Immersive Lyrics)
                AnimatedContent(
                    targetState = showLyrics,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
                    label = "player_center_stage",
                ) { lyricsVisible ->
                    if (lyricsVisible) {
                        ImmersiveLyricsView(
                            doc = lyricDoc,
                            loading = lyricLoading,
                            currentTimeSec = (if (dragging) dragPositionMs else positionMs) / 1000.0,
                            onSeekToTimeSec = { sec ->
                                controller.seekTo((sec * 1000.0).toLong().coerceAtLeast(0L))
                            },
                        )
                    } else {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            PlayerCover(
                                uri = effectiveArtwork,
                                modifier = Modifier.size(268.dp),
                                radius = 22.dp,
                            )
                            Spacer(Modifier.height(22.dp))
                            Text(
                                text = title.ifEmpty { "未选择曲目" },
                                style = MaterialTheme.typography.headlineSmall,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(4.dp))
                            val subtitle = listOf(artist, album).filter { it.isNotBlank() }.joinToString(" · ")
                            if (subtitle.isNotEmpty()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.72f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                            }
                            if (showSpectrum) {
                                Spacer(Modifier.height(16.dp))
                                SpectrumVisualizerCanvas(
                                    bands = spectrumBands,
                                    playing = isPlaying,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .testTag("player_spectrum_canvas"),
                                )
                            }
                        }
                    }
                }

                // Scrubber + Transport + Volume + Utility Actions
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val effectiveDur = max(durationMs, ((currentTrack?.durationSec ?: 0.0) * 1000.0).toLong())
                    val shownPos = if (dragging) dragPositionMs else positionMs
                    val fraction = if (effectiveDur > 0L) {
                        (shownPos.toFloat() / effectiveDur.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val scrubberInteraction = remember { MutableInteractionSource() }
                    val scrubberDragged by scrubberInteraction.collectIsDraggedAsState()
                    val scrubberPressed by scrubberInteraction.collectIsPressedAsState()
                    val scrubberActive = scrubberDragged || scrubberPressed
                    val trackHeight by animateDpAsState(
                        if (scrubberActive) 10.dp else 6.dp,
                        spring(dampingRatio = 0.7f, stiffness = 600f),
                        label = "scrubberHeight",
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Slider(
                            value = fraction,
                            onValueChange = { value ->
                                if (effectiveDur > 0L) {
                                    dragging = true
                                    dragPositionMs = (value * effectiveDur).toLong()
                                }
                            },
                            onValueChangeFinished = {
                                if (dragging) {
                                    controller.seekTo(dragPositionMs)
                                    dragging = false
                                }
                            },
                            interactionSource = scrubberInteraction,
                            thumb = {},
                            track = { state ->
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(trackHeight)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.22f)),
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth(state.value.coerceIn(0f, 1f))
                                            .fillMaxHeight()
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = 0.90f)),
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(28.dp)
                                .testTag("player_scrubber"),
                        )

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                formatPlaybackMs(shownPos),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.75f),
                            )
                            Text(
                                formatPlaybackMs(effectiveDur),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.75f),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = { controller.shuffleModeEnabled = !shuffleEnabled },
                            modifier = Modifier.testTag("player_shuffle"),
                        ) {
                            Icon(
                                Icons.Rounded.Shuffle,
                                contentDescription = "随机播放",
                                tint = if (shuffleEnabled) Color.White else Color.White.copy(alpha = 0.5f),
                            )
                        }
                        IconButton(
                            onClick = { controller.seekToPreviousMediaItem() },
                            modifier = Modifier.testTag("player_prev"),
                        ) {
                            Icon(
                                Icons.Rounded.SkipPrevious,
                                contentDescription = "上一首",
                                tint = Color.White,
                                modifier = Modifier.size(34.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(Color.White)
                                .clickable {
                                    if (isPlaying) controller.pause() else controller.play()
                                }
                                .testTag("player_play_pause"),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isBuffering) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(28.dp),
                                    strokeWidth = 2.8.dp,
                                    color = aura.deep,
                                )
                            } else {
                                Icon(
                                    if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (isPlaying) "暂停" else "播放",
                                    tint = aura.deep,
                                    modifier = Modifier.size(34.dp),
                                )
                            }
                        }
                        IconButton(
                            onClick = { controller.seekToNextMediaItem() },
                            modifier = Modifier.testTag("player_next"),
                        ) {
                            Icon(
                                Icons.Rounded.SkipNext,
                                contentDescription = "下一首",
                                tint = Color.White,
                                modifier = Modifier.size(34.dp),
                            )
                        }
                        IconButton(
                            onClick = {
                                controller.repeatMode = when (repeatMode) {
                                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                    else -> Player.REPEAT_MODE_OFF
                                }
                            },
                            modifier = Modifier.testTag("player_repeat"),
                        ) {
                            Icon(
                                if (repeatMode == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                                contentDescription = "循环模式",
                                tint = if (repeatMode == Player.REPEAT_MODE_OFF) Color.White.copy(alpha = 0.5f) else Color.White,
                            )
                        }
                    }

                    PlayerVolume(Modifier.fillMaxWidth().padding(vertical = 4.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlayerUtilityButton(
                            icon = Icons.Rounded.HighQuality,
                            label = "音质",
                            active = showQualitySheet,
                            tag = "player_btn_quality",
                            onClick = { showQualitySheet = true },
                        )
                        PlayerUtilityButton(
                            icon = Icons.Rounded.Lyrics,
                            label = "歌词",
                            active = showLyrics,
                            tag = "player_btn_lyrics",
                            onClick = { showLyrics = !showLyrics },
                        )
                        PlayerUtilityButton(
                            icon = Icons.Rounded.GraphicEq,
                            label = "频谱",
                            active = showSpectrum && !showLyrics,
                            tag = "player_btn_spectrum",
                            onClick = {
                                if (showLyrics) showLyrics = false
                                showSpectrum = !showSpectrum
                            },
                        )
                        PlayerUtilityButton(
                            icon = Icons.Rounded.Equalizer,
                            label = "均衡器",
                            active = equalizerState.enabled,
                            tag = "player_btn_eq",
                            onClick = { showEqSheet = true },
                        )
                        PlayerUtilityButton(
                            icon = Icons.AutoMirrored.Rounded.QueueMusic,
                            label = "队列",
                            active = showQueueSheet,
                            tag = "player_btn_queue",
                            onClick = { showQueueSheet = true },
                        )
                    }
                }
            }
        }
    }

    if (showQualitySheet) {
        QualitySwitchSheet(
            track = currentTrack,
            preference = qualityPreference,
            resolvedStream = resolvedStream,
            onSelectQuality = { targetQuality ->
                if (currentTrack != null && currentTrack.isRemote) {
                    val shouldPlayAfter = isPlaying || hasPlaybackError || controller.playWhenReady
                    val targetPositionMs = if (hasPlaybackError) 0L else positionMs
                    onSelectQuality(currentTrack, targetQuality, targetPositionMs, shouldPlayAfter)
                }
            },
            onToggleFallback = onToggleQualityFallback,
            onDismiss = { showQualitySheet = false },
        )
    }

    if (showEqSheet) {
        EqualizerSheet(
            state = equalizerState,
            onToggleEnabled = onToggleEqualizer,
            onSelectPreset = onSelectEqualizerPreset,
            onChangeBand = onChangeEqualizerBand,
            onChangePreamp = onChangeEqualizerPreamp,
            onDismiss = { showEqSheet = false },
        )
    }

    if (showQueueSheet) {
        PlayerQueueSheet(
            controller = controller,
            onDismiss = { showQueueSheet = false },
        )
    }
}

@Composable
private fun PlayerUtilityButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val tint = if (active) Color.White else Color.White.copy(alpha = 0.56f)
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) Color.White.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint)
    }
}

@Composable
private fun SpectrumVisualizerCanvas(
    bands: List<Float>,
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    val barCount = 32
    val displayBands = remember { FloatArray(barCount) }
    val latestBands by rememberUpdatedState(bands)
    var frameTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(playing) {
        while (true) {
            withFrameNanos {
                var activeMotion = playing
                for (i in 0 until barCount) {
                    val target = if (playing) (latestBands.getOrNull(i) ?: 0f).coerceIn(0f, 1f) else 0f
                    val cur = displayBands[i]
                    val alpha = if (target > cur) 0.42f else 0.16f
                    val next = cur + (target - cur) * alpha
                    displayBands[i] = if (next < 0.004f && target == 0f) 0f else next
                    if (displayBands[i] > 0f) activeMotion = true
                }
                frameTick++
                if (!activeMotion) {
                    // Nothing left to animate while paused.
                }
            }
            if (!playing && displayBands.all { it == 0f }) break
        }
    }

    Canvas(modifier) {
        @Suppress("UNUSED_EXPRESSION")
        frameTick
        val count = barCount
        val minGap = 4.dp.toPx()
        val barWidth = minOf(3.dp.toPx(), ((size.width - minGap * (count - 1)) / count).coerceAtLeast(1.5f))
        val totalBarsWidth = barWidth * count
        val gap = ((size.width - totalBarsWidth) / (count - 1)).coerceAtLeast(minGap)
        val startX = ((size.width - (totalBarsWidth + gap * (count - 1))) / 2f).coerceAtLeast(0f)
        val radius = CornerRadius(barWidth / 2f, barWidth / 2f)
        val centerY = size.height / 2f
        val minH = 3.dp.toPx()

        for (i in 0 until count) {
            val t = i.toFloat() / (count - 1).coerceAtLeast(1)
            val envelope = 0.42f + 0.58f * sin(PI * t).toFloat()
            val rawMag = displayBands[i].coerceIn(0f, 1f)
            val mag = rawMag * envelope
            val h = (minH + (size.height - minH) * mag).coerceIn(minH, size.height)
            val x = startX + i * (barWidth + gap)
            val y = centerY - h / 2f

            if (rawMag <= 0.01f) {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.18f),
                    topLeft = Offset(x, centerY - minH / 2f),
                    size = Size(barWidth, minH),
                    cornerRadius = radius,
                )
            } else {
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.42f + rawMag * 0.45f),
                            Color.White.copy(alpha = 0.72f + rawMag * 0.28f),
                            Color.White.copy(alpha = 0.42f + rawMag * 0.45f),
                        ),
                        startY = y,
                        endY = y + h,
                    ),
                    topLeft = Offset(x, y),
                    size = Size(barWidth, h),
                    cornerRadius = radius,
                )
            }
        }
    }
}

@Composable
private fun ImmersiveLyricsView(
    doc: LyricDocument,
    loading: Boolean,
    currentTimeSec: Double,
    onSeekToTimeSec: (Double) -> Unit,
) {
    val listState = rememberLazyListState()
    val activeIdx = remember(doc, currentTimeSec) { doc.activeLineIndex(currentTimeSec) }

    LaunchedEffect(activeIdx) {
        if (activeIdx != null && activeIdx in doc.lines.indices) {
            listState.animateScrollToItem((activeIdx - 2).coerceAtLeast(0))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("immersive_lyrics_view"),
    ) {
        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("正在加载歌词...", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.7f))
            }
        } else if (doc.isEmpty) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("暂无歌词", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.7f), textAlign = TextAlign.Center)
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.08f to Color.Black,
                                0.90f to Color.Black,
                                1f to Color.Transparent,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    },
                contentPadding = PaddingValues(vertical = 48.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                itemsIndexed(doc.lines, key = { i, line -> "${line.id}:$i" }) { index, line ->
                    val isActive = index == activeIdx || (!doc.isSynced && index == 0)
                    ImmersiveLyricLineRow(
                        line = line,
                        isActive = isActive,
                        adjustedTimeSec = currentTimeSec,
                        onClick = { if (doc.isSynced) onSeekToTimeSec(line.startTimeSec) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ImmersiveLyricLineRow(
    line: LyricLine,
    isActive: Boolean,
    adjustedTimeSec: Double,
    onClick: () -> Unit,
) {
    val activeAlpha by animateFloatAsState(if (isActive) 1f else 0.45f, tween(240), label = "lyric_alpha")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (isActive && line.words.isNotEmpty()) {
            val annotated = buildAnnotatedString {
                for (word in line.words) {
                    val fill = wordFillFraction(word, adjustedTimeSec)
                    val color = lerp(Color.White.copy(alpha = 0.45f), Color.White, fill)
                    withStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold)) {
                        append(word.text)
                    }
                }
            }
            Text(
                text = annotated,
                fontSize = 22.sp,
                lineHeight = 30.sp,
            )
        } else {
            Text(
                text = line.text,
                color = Color.White.copy(alpha = activeAlpha),
                fontSize = if (isActive) 22.sp else 17.sp,
                lineHeight = if (isActive) 30.sp else 24.sp,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
            )
        }

        if (!line.translation.isNullOrBlank()) {
            Text(
                text = line.translation,
                color = Color.White.copy(alpha = activeAlpha * 0.8f),
                fontSize = if (isActive) 15.sp else 13.sp,
                lineHeight = 20.sp,
            )
        }

        if (!line.romaji.isNullOrBlank()) {
            Text(
                text = line.romaji,
                color = Color.White.copy(alpha = activeAlpha * 0.65f),
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
    }
}

private fun formatPlaybackMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", mins, secs)
}

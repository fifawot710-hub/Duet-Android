package app.duet.mobile.ui.player

import app.duet.mobile.ui.components.controlledSliderState
import androidx.compose.runtime.saveable.rememberSaveable
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.clock
import app.duet.mobile.downloads.DOWNLOAD_STATUS_DONE
import app.duet.mobile.downloads.DOWNLOAD_STATUS_DOWNLOADING
import app.duet.mobile.downloads.DOWNLOAD_STATUS_QUEUED
import app.duet.mobile.downloads.DownloadsSnapshot
import app.duet.mobile.playback.PlaybackCommands
import app.duet.mobile.ui.components.CoverArt
import app.duet.mobile.ui.library.shareTrack
import app.duet.mobile.ui.theme.gold
import app.duet.mobile.ui.theme.mint
import app.duet.mobile.ui.theme.panel
import app.duet.mobile.ui.theme.paper
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub

/**
 * Full-screen now-playing sheet with large cover art, playback controls, sleep timer,
 * and a right-side Queue panel opened on demand.
 */
@Composable
internal fun FullPlayer(
    state: PlayerUiState,
    player: MediaController?,
    connected: Set<Source>,
    offlineActive: Boolean,
    downloads: DownloadsSnapshot,
    isLiked: (Track) -> Boolean,
    likeBusy: Set<String>,
    onToggleLike: (Track) -> Unit,
    onDislike: (Track) -> Unit,
    onStartTrackWave: (Track) -> Unit,
    onDownloadTrack: (Track) -> Unit,
    onRemoveDownload: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onOpenArtist: (Track) -> Unit,
    onOpenAlbum: (Track) -> Unit,
    onSaveQueueAsPlaylist: (name: String, tracks: List<Track>) -> Unit,
    onClearQueue: () -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    swipeCoverNext: Boolean = false,
    swipeCoverPrev: Boolean = false,
    keepScreenOn: Boolean = false
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val window = LocalActivity.current?.window
    DisposableEffect(keepScreenOn, window) {
        if (keepScreenOn && window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            if (keepScreenOn && window != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    var queueOpen by rememberSaveable { mutableStateOf(false) }
    var lyricsOpen by rememberSaveable { mutableStateOf(false) }
    var sleepDialogOpen by rememberSaveable { mutableStateOf(false) }
    var dismissDrag by remember { mutableFloatStateOf(0f) }
    val dismissThresholdPx = with(LocalDensity.current) { 72.dp.toPx() }

    BackHandler {
        when {
            lyricsOpen -> lyricsOpen = false
            queueOpen -> queueOpen = false
            else -> onCollapse()
        }
    }

    if (sleepDialogOpen && player != null) {
        AlertDialog(
            onDismissRequest = { sleepDialogOpen = false },
            title = { Text("Таймер сна") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        "Выключить таймер" to PlaybackCommands.sleepBundle(minutes = 0, afterTrack = false),
                        "Через 15 минут" to PlaybackCommands.sleepBundle(minutes = 15),
                        "Через 30 минут" to PlaybackCommands.sleepBundle(minutes = 30),
                        "Через 60 минут" to PlaybackCommands.sleepBundle(minutes = 60),
                        "После текущего трека" to PlaybackCommands.sleepBundle(afterTrack = true)
                    ).forEach { (label, args) ->
                        TextButton(
                            onClick = {
                                sleepDialogOpen = false
                                player.sendCustomCommand(PlaybackCommands.SET_SLEEP_TIMER, args)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(label, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { sleepDialogOpen = false }) { Text("Закрыть") }
            }
        )
    }

    Box(modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = paper
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Top drag handle + header bar with swipe-down to collapse
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(onCollapse) {
                            detectVerticalDragGestures(
                                onDragStart = { dismissDrag = 0f },
                                onDragEnd = { dismissDrag = 0f },
                                onDragCancel = { dismissDrag = 0f }
                            ) { _, dragAmount ->
                                if (dragAmount > 0f) {
                                    dismissDrag += dragAmount
                                    if (dismissDrag >= dismissThresholdPx) {
                                        dismissDrag = 0f
                                        onCollapse()
                                    }
                                }
                            }
                        },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        Modifier
                            .padding(top = 2.dp, bottom = 6.dp)
                            .size(width = 38.dp, height = 4.dp)
                            .background(sub.copy(alpha = 0.45f), CircleShape)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onCollapse,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = PlayerIcons.ExpandMore,
                                contentDescription = "Свернуть плеер",
                                tint = Color(0xFFF6F4FC),
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = state.currentService?.label ?: "Дуэт",
                                color = Color(0xFFF6F4FC),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                            if (state.index in state.items.indices) {
                                Text(
                                    text = "${state.index + 1} из ${state.items.size}",
                                    color = sub,
                                    fontSize = 12.sp,
                                    maxLines = 1
                                )
                            }
                        }
                        IconButton(
                            onClick = { queueOpen = true },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = PlayerIcons.QueueMusic,
                                contentDescription = "Открыть очередь",
                                tint = Color(0xFFF6F4FC),
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceEvenly
                ) {
                    Spacer(Modifier.height(8.dp))

                    // Hero cover art with optional independent horizontal swipe gestures
                    val coverSwipeThresholdPx = with(LocalDensity.current) { 72.dp.toPx() }
                    val coverMaxShiftPx = with(LocalDensity.current) { 96.dp.toPx() }
                    var coverDragRaw by remember { mutableFloatStateOf(0f) }
                    var coverDragging by remember { mutableStateOf(false) }
                    val coverShift by animateFloatAsState(
                        targetValue = if (coverDragging) coverDragRaw else 0f,
                        label = "coverSwipeShift"
                    )
                    val coverSwipeModifier = if (swipeCoverNext || swipeCoverPrev) {
                        Modifier.pointerInput(swipeCoverNext, swipeCoverPrev, state.canNext, player) {
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    coverDragging = true
                                    coverDragRaw = 0f
                                },
                                onDragEnd = {
                                    val goNext = swipeCoverNext && state.canNext && coverDragRaw <= -coverSwipeThresholdPx
                                    val goPrev = swipeCoverPrev && coverDragRaw >= coverSwipeThresholdPx
                                    coverDragging = false
                                    coverDragRaw = 0f
                                    if (goNext) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        skipToNext(player)
                                    } else if (goPrev) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        skipToPrevious(player)
                                    }
                                },
                                onDragCancel = {
                                    coverDragging = false
                                    coverDragRaw = 0f
                                }
                            ) { change, dragAmount ->
                                val next = (coverDragRaw + dragAmount).coerceIn(
                                    if (swipeCoverNext && state.canNext) -coverMaxShiftPx else 0f,
                                    if (swipeCoverPrev) coverMaxShiftPx else 0f
                                )
                                if (next != 0f || coverDragRaw != 0f) {
                                    change.consume()
                                    coverDragRaw = next
                                }
                            }
                        }
                    } else Modifier

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(coverSwipeModifier),
                        contentAlignment = Alignment.Center
                    ) {
                        CoverArt(
                            coverUrl = state.currentCoverUrl,
                            source = state.currentService,
                            size = 0.dp,
                            cornerRadius = 24.dp,
                            showSourceBadge = true,
                            modifier = Modifier
                                .fillMaxWidth(0.86f)
                                .widthIn(max = 320.dp)
                                .aspectRatio(1f)
                                .graphicsLayer { translationX = coverShift }
                        )
                    }

                    Spacer(Modifier.height(16.dp))

                    if (state.buffering) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            color = sky
                        )
                    }
                    state.errorMessage?.let { err ->
                        Text(
                            text = err,
                            color = gold,
                            fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                        )
                    }

                    // Track title & tappable artist (opens artist across services)
                    val currentTrack = state.currentAsTrack()
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            text = state.currentTitle.ifBlank { "Без названия" },
                            color = Color(0xFFF6F4FC),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val artist = state.currentArtist
                        if (artist.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = artist,
                                color = sky,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (currentTrack != null) {
                                    Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { onOpenArtist(currentTrack) }
                                        .padding(vertical = 2.dp)
                                } else Modifier
                            )
                        }
                        state.rescuedFrom?.let { rescued ->
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Спасён автоподменой · играет из ${rescued.label}",
                                color = gold,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .background(gold.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    // Action row: Dislike/Like (online), Download, Add to playlist, Share/Album & Track Wave
                    if (currentTrack != null) {
                        val isOnlineConnected = currentTrack.source.isOnlineService && currentTrack.source in connected && !offlineActive
                        val dlStatus = downloads.byTrackKey[currentTrack.key]?.status
                        val isDownloaded = dlStatus == DOWNLOAD_STATUS_DONE
                        val isDownloading = dlStatus == DOWNLOAD_STATUS_DOWNLOADING || dlStatus == DOWNLOAD_STATUS_QUEUED
                        val liked = isOnlineConnected && isLiked(currentTrack)
                        val busy = currentTrack.key in likeBusy
                        var extraMenuOpen by remember(currentTrack.key) { mutableStateOf(false) }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Start
                        ) {
                            if (isOnlineConnected) {
                                IconButton(
                                    onClick = { onDislike(currentTrack) },
                                    modifier = Modifier
                                        .size(44.dp)
                                        .semantics { contentDescription = "Не нравится" }
                                ) {
                                    Icon(
                                        imageVector = PlayerIcons.HeartOff,
                                        contentDescription = null,
                                        tint = sub,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onToggleLike(currentTrack) },
                                    enabled = !busy,
                                    modifier = Modifier
                                        .size(44.dp)
                                        .semantics {
                                            contentDescription = if (liked) "Убрать из избранного" else "Добавить в избранное"
                                        }
                                ) {
                                    Icon(
                                        imageVector = if (liked) PlayerIcons.HeartFilled else PlayerIcons.HeartOutline,
                                        contentDescription = null,
                                        tint = if (liked) Color(0xFFFF5C8A) else Color(0xFFF6F4FC),
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                            IconButton(
                                onClick = { onAddToPlaylist(currentTrack) },
                                modifier = Modifier
                                    .size(44.dp)
                                    .semantics { contentDescription = "Добавить в плейлист" }
                            ) {
                                Icon(
                                    imageVector = PlayerIcons.PlaylistAdd,
                                    contentDescription = null,
                                    tint = Color(0xFFF6F4FC),
                                    modifier = Modifier.size(23.dp)
                                )
                            }
                            if (currentTrack.source.isOnlineService && (isDownloaded || isDownloading || isOnlineConnected)) {
                                IconButton(
                                    onClick = {
                                        if (isDownloaded || isDownloading) onRemoveDownload(currentTrack)
                                        else onDownloadTrack(currentTrack)
                                    },
                                    modifier = Modifier
                                        .size(44.dp)
                                        .semantics {
                                            contentDescription = if (isDownloaded) "Удалить из загрузок" else "Скачать оффлайн"
                                        }
                                ) {
                                    if (isDownloading) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(19.dp),
                                            strokeWidth = 2.dp,
                                            color = sky
                                        )
                                    } else {
                                        Icon(
                                            imageVector = if (isDownloaded) PlayerIcons.DownloadDone else PlayerIcons.Download,
                                            contentDescription = null,
                                            tint = if (isDownloaded) mint else Color(0xFFF6F4FC),
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            }
                            IconButton(
                                onClick = { context.shareTrack(currentTrack) },
                                modifier = Modifier
                                    .size(44.dp)
                                    .semantics { contentDescription = "Поделиться" }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = null,
                                    tint = sub,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            if (!offlineActive && (currentTrack.source in connected || (currentTrack.source == Source.LOCAL && connected.isNotEmpty()))) {
                                IconButton(
                                    onClick = { onStartTrackWave(currentTrack) },
                                    modifier = Modifier
                                        .size(44.dp)
                                        .semantics { contentDescription = "Волна по треку" }
                                ) {
                                    Icon(
                                        imageVector = PlayerIcons.Wave,
                                        contentDescription = null,
                                        tint = sky,
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                            }
                            Box {
                                IconButton(
                                    onClick = { extraMenuOpen = true },
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Icon(Icons.Default.MoreVert, "Ещё действия", tint = sub, modifier = Modifier.size(21.dp))
                                }
                                DropdownMenu(expanded = extraMenuOpen, onDismissRequest = { extraMenuOpen = false }) {
                                    if (currentTrack.artist.isNotBlank()) {
                                        DropdownMenuItem(
                                            text = { Text("Перейти к исполнителю") },
                                            onClick = { extraMenuOpen = false; onOpenArtist(currentTrack) }
                                        )
                                    }
                                    if (isOnlineConnected) {
                                        DropdownMenuItem(
                                            text = { Text("Открыть альбом") },
                                            onClick = { extraMenuOpen = false; onOpenAlbum(currentTrack) }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Поделиться") },
                                        onClick = { extraMenuOpen = false; context.shareTrack(currentTrack) }
                                    )
                                }
                            }
                        }
                        if (state.waveActive) {
                            val waveText = state.waveSeedLabel?.let { "Волна · $it" }
                                ?: "Моя волна · ${state.waveMode.label}"
                            Text(
                                text = waveText,
                                color = sky,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(4.dp))

                    // Seek slider & time labels (isolated recomposition scope)
                    FullPlayerSeekSection(
                        player = player,
                        playing = state.playing,
                        seekable = state.seekable,
                        seedPos = state.seedPos,
                        duration = state.duration,
                        trackIndex = state.index
                    )

                    Spacer(Modifier.height(8.dp))

                    // Main transport controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(
                                onClick = {
                                    player?.sendCustomCommand(PlaybackCommands.TOGGLE_SHUFFLE, Bundle.EMPTY)
                                },
                                modifier = Modifier.size(48.dp),
                                colors = IconButtonDefaults.iconButtonColors(
                                    containerColor = if (state.shuffleEnabled) sky.copy(alpha = 0.2f) else Color.Transparent
                                )
                            ) {
                                Icon(
                                    imageVector = PlayerIcons.Shuffle,
                                    contentDescription = if (state.shuffleEnabled) "Перемешивание включено" else "Перемешивание выключено",
                                    tint = if (state.shuffleEnabled) sky else sub,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Box(
                                Modifier
                                    .size(4.dp)
                                    .background(
                                        if (state.shuffleEnabled) sky else Color.Transparent,
                                        CircleShape
                                    )
                            )
                        }

                        IconButton(
                            onClick = { skipToPrevious(player) },
                            modifier = Modifier.size(52.dp)
                        ) {
                            Icon(
                                imageVector = PlayerIcons.SkipPrevious,
                                contentDescription = "Предыдущий трек",
                                tint = Color(0xFFF6F4FC),
                                modifier = Modifier.size(34.dp)
                            )
                        }

                        FilledIconButton(
                            onClick = { togglePlayPause(player) },
                            modifier = Modifier
                                .size(68.dp)
                                .semantics { contentDescription = if (state.playing) "Пауза" else "Играть" },
                            shape = CircleShape,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = sky,
                                contentColor = paper
                            )
                        ) {
                            Icon(
                                imageVector = if (state.playing) PlayerIcons.Pause else Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(36.dp)
                            )
                        }

                        IconButton(
                            onClick = { skipToNext(player) },
                            enabled = state.canNext,
                            modifier = Modifier.size(52.dp)
                        ) {
                            Icon(
                                imageVector = PlayerIcons.SkipNext,
                                contentDescription = "Следующий трек",
                                tint = if (state.canNext) Color(0xFFF6F4FC) else sub.copy(alpha = 0.4f),
                                modifier = Modifier.size(34.dp)
                            )
                        }

                        val repeatActive = state.repeatMode != Player.REPEAT_MODE_OFF
                        val repeatDesc = when (state.repeatMode) {
                            Player.REPEAT_MODE_ALL -> "Повтор очереди"
                            Player.REPEAT_MODE_ONE -> "Повтор одного трека"
                            else -> "Повтор выключен"
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(
                                onClick = { cycleRepeatMode(player) },
                                modifier = Modifier.size(48.dp),
                                colors = IconButtonDefaults.iconButtonColors(
                                    containerColor = if (repeatActive) sky.copy(alpha = 0.2f) else Color.Transparent
                                )
                            ) {
                                Icon(
                                    imageVector = if (state.repeatMode == Player.REPEAT_MODE_ONE) {
                                        PlayerIcons.RepeatOne
                                    } else {
                                        PlayerIcons.Repeat
                                    },
                                    contentDescription = repeatDesc,
                                    tint = if (repeatActive) sky else sub,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Box(
                                Modifier
                                    .size(4.dp)
                                    .background(
                                        if (repeatActive) sky else Color.Transparent,
                                        CircleShape
                                    )
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    // Bottom secondary row: Lyrics, Sleep Timer & Queue buttons
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { lyricsOpen = true },
                            enabled = state.currentAsTrack() != null,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = panel),
                            border = BorderStroke(1.dp, sub.copy(alpha = 0.3f))
                        ) {
                            Icon(
                                imageVector = PlayerIcons.Lyrics,
                                contentDescription = null,
                                tint = sky,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "Текст",
                                color = Color(0xFFF6F4FC),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 12.sp
                            )
                        }

                        val sleepActive = state.sleepAfterTrack || state.sleepRemainingMs > 0L
                        val sleepText = when {
                            state.sleepAfterTrack -> "После"
                            state.sleepRemainingMs > 0L -> clock(state.sleepRemainingMs)
                            else -> "Таймер"
                        }
                        OutlinedButton(
                            onClick = { sleepDialogOpen = true },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (sleepActive) sky.copy(alpha = 0.14f) else panel
                            ),
                            border = BorderStroke(1.dp, if (sleepActive) sky else sub.copy(alpha = 0.3f))
                        ) {
                            Icon(
                                imageVector = PlayerIcons.Timer,
                                contentDescription = null,
                                tint = if (sleepActive) sky else sub,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = sleepText,
                                color = if (sleepActive) sky else Color(0xFFF6F4FC),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 12.sp
                            )
                        }

                        OutlinedButton(
                            onClick = { queueOpen = true },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = panel),
                            border = BorderStroke(1.dp, sub.copy(alpha = 0.3f))
                        ) {
                            Icon(
                                imageVector = PlayerIcons.QueueMusic,
                                contentDescription = null,
                                tint = sky,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "Очередь · ${state.items.size}",
                                color = Color(0xFFF6F4FC),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }

        // Right-side Queue drawer sliding in horizontally from the right
        AnimatedVisibility(
            visible = queueOpen,
            enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(),
            exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            QueuePanel(
                state = state,
                player = player,
                onStartTrackWave = onStartTrackWave,
                onAddToPlaylist = onAddToPlaylist,
                onDownloadTrack = onDownloadTrack,
                onOpenArtist = onOpenArtist,
                onOpenAlbum = onOpenAlbum,
                onSaveQueueAsPlaylist = onSaveQueueAsPlaylist,
                onClearQueue = {
                    queueOpen = false
                    onClearQueue()
                },
                onClose = { queueOpen = false }
            )
        }

        // Full-screen synced Lyrics panel sliding up from the bottom
        AnimatedVisibility(
            visible = lyricsOpen,
            enter = slideInVertically(initialOffsetY = { it / 2 }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it / 2 }) + fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            LyricsPanel(
                state = state,
                player = player,
                onClose = { lyricsOpen = false }
            )
        }
    }
}

@Composable
private fun FullPlayerSeekSection(
    player: MediaController?,
    playing: Boolean,
    seekable: Boolean,
    seedPos: Long,
    duration: Long,
    trackIndex: Int
) {
    val livePos = rememberLivePositionMs(player, playing, seedPos, intervalMs = 500L)
    var dragPos by remember(trackIndex) { mutableStateOf<Float?>(null) }
    Column(Modifier.fillMaxWidth()) {
        val sliderMax = duration.coerceAtLeast(1L).toFloat()
        Slider(
            state = controlledSliderState(dragPos ?: livePos.toFloat(), 0f..sliderMax),
            onValueChange = { dragPos = it },
            onValueChangeFinished = {
                dragPos?.let { player?.seekTo(it.toLong()) }
                dragPos = null
            },
            enabled = duration > 0L && seekable
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(clock(dragPos?.toLong() ?: livePos), color = sub, fontSize = 13.sp)
            Text(clock(duration), color = sub, fontSize = 13.sp)
        }
    }
}

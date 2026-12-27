package app.duet.mobile.ui.player

import app.duet.mobile.settings.*
import app.duet.mobile.ui.settings.sampleType
import app.duet.mobile.ui.settings.sampleMarquee
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.res.stringResource
import app.duet.mobile.R
import app.duet.mobile.ui.theme.*
import app.duet.mobile.ui.components.controlledSliderState
import androidx.compose.runtime.saveable.rememberSaveable
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.material.icons.filled.Info
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.duet.mobile.ui.settings.EqualizerCard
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

    val layout = screens[ScreenOpt.LAYOUT]
    val transport = screens[ControlSet.TRANSPORT]
    val currentTrack = state.currentAsTrack()
    var queueOpen by rememberSaveable { mutableStateOf(false) }
    var lyricsOpen by rememberSaveable(layout) { mutableStateOf(layout == 5) }
    val double = screens[ScreenOpt.DOUBLE]
    val hold = screens[ScreenOpt.HOLD]
    fun gesture(action: Int) {
        when (action) {
            1 -> if (currentTrack != null && !offlineActive && currentTrack.source in connected &&
                currentTrack.key !in likeBusy && currentTrack.source.isOnlineService) onToggleLike(currentTrack)
            2 -> queueOpen = true
            3 -> lyricsOpen = true
        }
    }
    if (!lyricsOpen) SystemBarInk()
    var sleepDialogOpen by rememberSaveable { mutableStateOf(false) }
    var equalizer by rememberSaveable { mutableStateOf(false) }
    var details by remember(currentTrack?.key) { mutableStateOf(false) }
    ActionSheet(equalizer, { equalizer = false }) {
        val settings by AppSettingsStore.state.collectAsStateWithLifecycle()
        Column(Modifier.padding(16.dp)) { EqualizerCard(settings) }
    }
    if (details && currentTrack != null) {
        ActionSheet(true, { details = false }) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(currentTrack.title, style = MaterialTheme.typography.titleLarge)
                if (currentTrack.artist.isNotBlank()) Text(currentTrack.artist)
                Text(currentTrack.source.label + " · " + clock(state.duration.coerceAtLeast(0L)), color = sub)
            }
        }
    }
    val up = screens[ScreenOpt.HEADER_UP]
    val down = screens[ScreenOpt.HEADER_DOWN]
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
            Box(Modifier.fillMaxSize().background(paper).systemBarsPadding()) {
                PlayerBackdrop(state.currentCoverUrl)
            }
            val decorated = screens[ScreenOpt.BG] != 0 || layout == 2
            val plate = if (decorated) Modifier.background(panel,rounded).padding(8.dp) else Modifier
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
                        .then(plate).pointerInput(up, down, onCollapse) {
                            if (up == 0 && down == 0) return@pointerInput
                            detectVerticalDragGestures(
                                onDragStart = { dismissDrag = 0f },
                                onDragEnd = {
                                    val action = when {
                                        dismissDrag >= dismissThresholdPx -> down
                                        dismissDrag <= -dismissThresholdPx -> up
                                        else -> 0
                                    }
                                    dismissDrag = 0f
                                    when (action) {
                                        1 -> onCollapse()
                                        2 -> queueOpen = true
                                        3 -> lyricsOpen = true
                                    }
                                },
                                onDragCancel = { dismissDrag = 0f }
                            ) { _, amount -> dismissDrag += amount }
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
                                tint = ink,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = state.currentService?.label ?: "Дуэт",
                                color = ink,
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
                                tint = ink,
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
                    fun direction(value: Int, default: Boolean, action: Int) =
                        if (value == 0) { if (default) action else 1 } else value
                    val left = direction(screens[ScreenOpt.NEXT], swipeCoverNext, 3)
                    val right = direction(screens[ScreenOpt.BACK], swipeCoverPrev, 2)
                    val coverSwipeModifier = if (left > 1 || right > 1) {
                        Modifier.pointerInput(left, right, state.canNext, player) {
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    coverDragging = true
                                    coverDragRaw = 0f
                                },
                                onDragEnd = {
                                    val dir = when {
                                        coverDragRaw <= -coverSwipeThresholdPx -> left
                                        coverDragRaw >= coverSwipeThresholdPx -> right
                                        else -> 1
                                    }
                                    val goNext = dir == 3 && state.canNext
                                    val goPrev = dir == 2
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
                                    if (left == 2 || left == 3 && state.canNext) -coverMaxShiftPx else 0f,
                                    if (right == 2 || right == 3 && state.canNext) coverMaxShiftPx else 0f
                                )
                                if (next != 0f || coverDragRaw != 0f) {
                                    change.consume()
                                    coverDragRaw = next
                                }
                            }
                        }
                    } else Modifier

                    if (screens[ScreenOpt.COVER] == 1 && layout != 4) {
                        val tapGestures = if (double == 0 && hold == 0) Modifier else
                            Modifier.pointerInput(double,hold,currentTrack,offlineActive,connected,likeBusy) {
                                detectTapGestures(onDoubleTap = { gesture(double) }, onLongPress = { gesture(hold) })
                            }
                        Box(Modifier.fillMaxWidth().then(coverSwipeModifier).then(tapGestures),
                            contentAlignment = Alignment.Center) {
                            HeroCover(state, Modifier.graphicsLayer { translationX = coverShift })
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    Column(Modifier.fillMaxWidth().then(plate), horizontalAlignment = Alignment.CenterHorizontally) {
                    FreezePalette()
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
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            text = state.currentTitle.ifBlank { "Без названия" },
                            color = ink,
                            style = design.sampleType(design[Param.HEADING],Param.TITLEFONT,true),
                            modifier = Modifier.sampleMarquee(design),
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
                                style = design.sampleType(design[Param.ARTIST],Param.ARTISTFONT),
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
                        val labels = stringResource(R.string.sc_tools).split(',')
                        val order = screens[ControlSet.TOOLS]
                        val available = order.order.filter { id -> when(id) {
                            0,1 -> isOnlineConnected
                            3 -> currentTrack.source.isOnlineService && (isDownloaded || isDownloading || isOnlineConnected)
                            4 -> !offlineActive && (currentTrack.source in connected || (currentTrack.source == Source.LOCAL && connected.isNotEmpty()))
                            8 -> id in order.shown
                            else -> true
                        } }
                        fun runTool(id: Int) {
                            when(id) {
                                0 -> onDislike(currentTrack)
                                1 -> onToggleLike(currentTrack)
                                2 -> onAddToPlaylist(currentTrack)
                                3 -> if (isDownloaded || isDownloading) onRemoveDownload(currentTrack) else onDownloadTrack(currentTrack)
                                4 -> onStartTrackWave(currentTrack)
                                5 -> context.shareTrack(currentTrack)
                                6 -> equalizer = true
                                7 -> details = true
                                8 -> sleepDialogOpen = true
                            }
                        }
                        fun title(id: Int) = when {
                            id == 1 && liked -> "Убрать из избранного"
                            id == 3 && isDownloading -> "Отменить загрузку"
                            id == 3 && isDownloaded -> "Удалить из загрузок"
                            else -> labels[id]
                        }
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val limit = ((maxWidth.value - 48f) / 52f).toInt().coerceAtLeast(0)
                        val shown = if (layout == 4) emptyList() else available.filter { it in order.shown }.take(limit)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                shown.forEach { id ->
                                    val icon = when(id) {
                                        0 -> PlayerIcons.HeartOff
                                        1 -> if (liked) PlayerIcons.HeartFilled else PlayerIcons.HeartOutline
                                        2 -> PlayerIcons.PlaylistAdd
                                        3 -> if (isDownloaded) PlayerIcons.DownloadDone else PlayerIcons.Download
                                        4 -> PlayerIcons.Wave
                                        6 -> PlayerIcons.Tune
                                        7 -> Icons.Default.Info
                                        8 -> PlayerIcons.Timer
                                        else -> Icons.Default.Share
                                    }
                                    val tint = when {
                                        id == 1 && liked -> LocalPaint.current?.get(PaintRole.LIKE) ?: sky
                                        id == 3 && isDownloaded -> mint
                                        else -> ink
                                    }
                                    val style = screens[ScreenOpt.ACTIONS]
                                    IconButton(onClick = { runTool(id) }, enabled = !busy || id !in 0..1,
                                        modifier = Modifier.size(48.dp).background(if (style == 0) Color.Transparent else raised,
                                            if (style == 1) CircleShape else RoundedCornerShape(design.radius(Param.BUTTON).dp))) {
                                        if (id == 3 && isDownloading) CircularProgressIndicator(Modifier.size(24.dp)
                                            .semantics { contentDescription = title(id) },strokeWidth = 2.dp)
                                        else Icon(icon,title(id),Modifier.size(screens[ScreenOpt.BUTTON].dp),tint = tint)
                                    }
                                }
                            }
                            IconButton(onClick = { extraMenuOpen = true }) {
                                Icon(Icons.Default.MoreVert,stringResource(R.string.sc_more),tint = sub)
                            }
                        }
                        ActionSheet(expanded = extraMenuOpen, onDismissRequest = { extraMenuOpen = false }) {
                            val mainLabels = stringResource(R.string.sc_transport).split(',')
                            transport.order.filterNot { it in transport.shown }.forEach { id ->
                                DropdownMenuItem(text = { Text(mainLabels[id]) }, enabled = id != 3 || state.canNext,
                                    onClick = {
                                        extraMenuOpen = false
                                        when(id) {
                                            0 -> player?.sendCustomCommand(PlaybackCommands.TOGGLE_SHUFFLE, Bundle.EMPTY)
                                            1 -> skipToPrevious(player)
                                            3 -> skipToNext(player)
                                            4 -> cycleRepeatMode(player)
                                        }
                                    })
                            }
                            available.filterNot { it in shown }.forEach { id ->
                                DropdownMenuItem(text = { Text(title(id)) }, enabled = !busy || id !in 0..1,
                                    onClick = { extraMenuOpen = false; runTool(id) })
                            }
                            if (currentTrack.artist.isNotBlank()) DropdownMenuItem(text = { Text("Перейти к исполнителю") },
                                onClick = { extraMenuOpen = false; onOpenArtist(currentTrack) })
                            if (isOnlineConnected) DropdownMenuItem(text = { Text("Открыть альбом") },
                                onClick = { extraMenuOpen = false; onOpenAlbum(currentTrack) })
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
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val controlsWidth = maxOf(maxWidth, (transport.active.size * 52 + 16).dp)
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                    Row(
                        modifier = Modifier.width(controlsWidth),
                        horizontalArrangement = if (transport.active.size == 1) Arrangement.Center else Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        transport.active.forEach { id ->
                            when (id) {
                                0 -> {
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
                                }
                                1 -> {
                                    IconButton(
                                        onClick = { skipToPrevious(player) },
                                        modifier = Modifier.size(52.dp)
                                    ) {
                                        Icon(
                                            imageVector = PlayerIcons.SkipPrevious,
                                            contentDescription = "Предыдущий трек",
                                            tint = ink,
                                            modifier = Modifier.size(34.dp)
                                        )
                                    }
                                }
                                2 -> {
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
                                }
                                3 -> {
                                    IconButton(
                                        onClick = { skipToNext(player) },
                                        enabled = state.canNext,
                                        modifier = Modifier.size(52.dp)
                                    ) {
                                        Icon(
                                            imageVector = PlayerIcons.SkipNext,
                                            contentDescription = "Следующий трек",
                                            tint = if (state.canNext) ink else sub.copy(alpha = 0.4f),
                                            modifier = Modifier.size(34.dp)
                                        )
                                    }
                                }
                                4 -> {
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
                            }
                        }
                    }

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
                                color = ink,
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
                        if (currentTrack == null || 8 !in screens[ControlSet.TOOLS].shown) OutlinedButton(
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
                                color = if (sleepActive) sky else ink,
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
                                color = ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
        }

        // Right-side Queue drawer sliding in horizontally from the right
        AnimatedVisibility(
            visible = queueOpen,
            enter = design.panelEnter(horizontal = true),
            exit = design.panelExit(horizontal = true),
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
            enter = design.panelEnter(),
            exit = design.panelExit(),
            modifier = Modifier.fillMaxSize()
        ) {
            PlayerTheme(lyrics = true) { LyricsPanel(
                state = state,
                player = player,
                onClose = { lyricsOpen = false }
            ) }
        }
    }
}

@Composable
internal fun FullPlayerSeekSection(
    player: MediaController?,
    playing: Boolean,
    seekable: Boolean,
    seedPos: Long,
    duration: Long,
    trackIndex: Int, mini: Boolean = false
) {
    val livePos = rememberLivePositionMs(player, playing, seedPos, intervalMs = 500L)
    var dragPos by remember(trackIndex) { mutableStateOf<Float?>(null) }
    Column(Modifier.fillMaxWidth()) {
        val sliderMax = duration.coerceAtLeast(1L).toFloat()
        val position = dragPos ?: livePos.toFloat()
        val progress = controlledSliderState(position, 0f..sliderMax)
        val haptic = LocalHapticFeedback.current
        val feedback = design[Param.SEEK] == 1
        Slider(
            state = progress,
            thumb = {
                val diameter = screens[ScreenOpt.KNOB].dp
                val type = screens[ScreenOpt.KNOBTYPE]
                Box((if (type == 1) Modifier.size(5.dp,diameter*1.6f) else Modifier.size(diameter))
                    .background(sky,if (type == 0) CircleShape else RoundedCornerShape(2.dp)))
            },
            track = { TimelineTrack(position/sliderMax, (player?.bufferedPosition ?: 0L)/sliderMax, playing) },
            onValueChange = { dragPos = it },
            onValueChangeFinished = {
                dragPos?.let {
                    player?.seekTo(it.toLong())
                    if (feedback) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                }
                dragPos = null
            },
            enabled = duration > 0L && seekable
        )
        if (!mini) Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(clock(dragPos?.toLong() ?: livePos), color = sub, fontSize = 13.sp)
            Text(if (screens[ScreenOpt.LEFT] == 1) "−" + clock((duration-position.toLong()).coerceAtLeast(0L)) else clock(duration), color = sub, fontSize = 13.sp)
        }
    }
}

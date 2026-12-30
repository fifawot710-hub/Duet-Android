package app.duet.mobile.ui.player

import app.duet.mobile.appText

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

    val currentTrack = state.currentAsTrack()
    val studio = screens.studio
    val editing = LocalBoardEditor.current != null
    val free = studio.free && currentTrack != null
    val layout = if (free && screens[ScreenOpt.LAYOUT] != 3) 0 else screens[ScreenOpt.LAYOUT]
    val transport = screens[ControlSet.TRANSPORT]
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

    BackHandler(enabled = LocalDemoCover.current == null) {
        when {
            lyricsOpen -> lyricsOpen = false
            queueOpen -> queueOpen = false
            else -> onCollapse()
        }
    }

    if (sleepDialogOpen && player != null) {
        AlertDialog(
            onDismissRequest = { sleepDialogOpen = false },
            title = { Text(appText(R.string.msg_sleep_timer)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        appText(R.string.msg_turn_off_timer) to PlaybackCommands.sleepBundle(minutes = 0, afterTrack = false),
                        appText(R.string.msg_in_15_minutes) to PlaybackCommands.sleepBundle(minutes = 15),
                        appText(R.string.msg_in_30_minutes) to PlaybackCommands.sleepBundle(minutes = 30),
                        appText(R.string.msg_in_60_minutes) to PlaybackCommands.sleepBundle(minutes = 60),
                        appText(R.string.msg_after_this_track) to PlaybackCommands.sleepBundle(afterTrack = true)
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
                TextButton(onClick = { sleepDialogOpen = false }) { Text(appText(R.string.msg_close)) }
            }
        )
    }

    Box(modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalPlayerIcons provides studio.variants) {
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
                            .then(if (editing) Modifier else Modifier.safeDrawingPadding())
                            .padding(horizontal = if (free) 12.dp else 20.dp, vertical = if (editing) 0.dp else 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                    if (!editing) {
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
                                PlayerButton(
                                    onClick = onCollapse,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    MusicIcon(MusicSymbol.COLLAPSE, appText(R.string.msg_collapse_player))
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = state.currentService?.label ?: appText(R.string.app_name),
                                        color = ink,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1
                                    )
                                    if (state.index in state.items.indices) {
                                        Text(
                                            text = appText(R.string.msg_queue_position, state.index + 1, state.items.size),
                                            color = sub,
                                            fontSize = 12.sp,
                                            maxLines = 1
                                        )
                                    }
                                }
                                PlayerButton(
                                    onClick = { queueOpen = true },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    MusicIcon(MusicSymbol.QUEUE, appText(R.string.msg_open_queue))
                                }
                            }
                        }
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = if (free) Arrangement.Top else Arrangement.SpaceEvenly
                    ) {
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

                        @Composable fun ArtworkBlock() {
                            if (free || (screens[ScreenOpt.COVER] == 1 && layout != 4)) {
                                val tapGestures = if (double == 0 && hold == 0) Modifier else
                                    Modifier.pointerInput(double,hold,currentTrack,offlineActive,connected,likeBusy) {
                                        detectTapGestures(onDoubleTap = { gesture(double) }, onLongPress = { gesture(hold) })
                                    }
                                Box(Modifier.fillMaxWidth().then(coverSwipeModifier).then(tapGestures),
                                    contentAlignment = Alignment.Center) {
                                    HeroCover(state, Modifier.graphicsLayer { translationX = coverShift }, free)
                                }
                            }
                        }
                        @Composable fun SongBlock() {
                            // Track title & tappable artist (opens artist across services)
                            Column(Modifier.fillMaxWidth()) {
                                Text(
                                    text = state.currentTitle.ifBlank { appText(R.string.msg_untitled) },
                                    color = ink,
                                    style = design.sampleType(design[Param.HEADING],Param.TITLEFONT,true),
                                    modifier = Modifier.sampleMarquee(design),
                                    fontWeight = FontWeight.Bold,
                                    maxLines = if (free) 1 else 2,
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
                                if (!free) state.rescuedFrom?.let { rescued ->
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = appText(R.string.msg_automatic_fallback_playing_from, rescued.label),
                                        color = gold,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier
                                            .background(gold.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                        @Composable fun SeekBlock() {
                            // Seek slider & time labels (isolated recomposition scope)
                            FullPlayerSeekSection(
                                player = player,
                                playing = state.playing,
                                seekable = state.seekable,
                                seedPos = state.seedPos,
                                duration = state.duration,
                                trackIndex = state.index
                            )
                        }
                        @Composable fun TransportButton(id: Int, size: Int? = null) {
                            when (id) {
                                0 -> {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        PlayerButton(
                                            onClick = {
                                                player?.sendCustomCommand(PlaybackCommands.TOGGLE_SHUFFLE, Bundle.EMPTY)
                                            },
                                            modifier = Modifier.size((size ?: 48).dp),
                                            colors = IconButtonDefaults.iconButtonColors(
                                                containerColor = if (state.shuffleEnabled) sky.copy(alpha = 0.2f) else Color.Transparent
                                            )
                                        ) {
                                            MusicIcon(MusicSymbol.SHUFFLE,
                                                if (state.shuffleEnabled) appText(R.string.msg_shuffle_on) else appText(R.string.msg_shuffle_off),
                                                if (state.shuffleEnabled) sky else sub, state.shuffleEnabled)
                                        }
                                        if (size == null) Box(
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
                                    PlayerButton(
                                        onClick = { skipToPrevious(player) },
                                        modifier = Modifier.size((size ?: 52).dp)
                                    ) {
                                        MusicIcon(MusicSymbol.PREVIOUS, appText(R.string.msg_previous_track))
                                    }
                                }
                                2 -> {
                                    PlayerButton(
                                        onClick = { togglePlayPause(player) },
                                        modifier = Modifier
                                            .size((size ?: 68).dp)
                                            .semantics { contentDescription = if (state.showPause) appText(R.string.msg_pause) else appText(R.string.msg_play_135) },
                                        colors = IconButtonDefaults.filledIconButtonColors(
                                            containerColor = LocalDuetColors.current.accent,
                                            contentColor = LocalDuetColors.current.onAccent
                                        )
                                    ) {
                                        MusicIcon(if (state.showPause) MusicSymbol.PAUSE else MusicSymbol.PLAY, tint = LocalDuetColors.current.onAccent, active = true)
                                    }
                                }
                                3 -> {
                                    PlayerButton(
                                        onClick = { skipToNext(player) },
                                        enabled = state.canNext,
                                        modifier = Modifier.size((size ?: 52).dp)
                                    ) {
                                        MusicIcon(MusicSymbol.PLAY_NEXT, appText(R.string.msg_next_track), if (state.canNext) ink else sub.copy(alpha = .4f))
                                    }
                                }
                                4 -> {
                                    val repeatActive = state.repeatMode != Player.REPEAT_MODE_OFF
                                    val repeatDesc = when (state.repeatMode) {
                                        Player.REPEAT_MODE_ALL -> appText(R.string.msg_repeat_queue)
                                        Player.REPEAT_MODE_ONE -> appText(R.string.msg_repeat_track)
                                        else -> appText(R.string.msg_repeat_off)
                                    }
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        PlayerButton(
                                            onClick = { cycleRepeatMode(player) },
                                            modifier = Modifier.size((size ?: 48).dp),
                                            colors = IconButtonDefaults.iconButtonColors(
                                                containerColor = if (repeatActive) sky.copy(alpha = 0.2f) else Color.Transparent
                                            )
                                        ) {
                                            MusicIcon(if (state.repeatMode == Player.REPEAT_MODE_ONE) MusicSymbol.ONE else MusicSymbol.REPEAT,
                                                repeatDesc, if (repeatActive) sky else sub, repeatActive)
                                        }
                                        if (size == null) Box(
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
                        @Composable fun ControlsBlock() {
                            BoxWithConstraints(Modifier.fillMaxWidth()) {
                                val controlsWidth = maxOf(maxWidth, (transport.active.size * 52 + 16).dp)
                                Row(Modifier.horizontalScroll(rememberScrollState())) {
                                    Row(
                                        modifier = Modifier.width(controlsWidth),
                                        horizontalArrangement = if (transport.active.size == 1) Arrangement.Center else Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        transport.active.forEach { id -> TransportButton(id) }
                                    }
                                }
                            }
                        }

                        @Composable fun FooterBlock() {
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
                                    MusicIcon(MusicSymbol.LYRICS, tint = sky, size = 24)
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = appText(R.string.msg_lyrics),
                                        color = ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontSize = 12.sp
                                    )
                                }

                                val sleepActive = state.sleepAfterTrack || state.sleepRemainingMs > 0L
                                val sleepText = when {
                                    state.sleepAfterTrack -> appText(R.string.msg_after)
                                    state.sleepRemainingMs > 0L -> clock(state.sleepRemainingMs)
                                    else -> appText(R.string.msg_timer)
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
                                    MusicIcon(MusicSymbol.TIMER, tint = if (sleepActive) sky else sub, active = sleepActive, size = 24)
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
                                    MusicIcon(MusicSymbol.QUEUE, tint = sky, size = 24)
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = appText(R.string.msg_queue, state.items.size),
                                        color = ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                        @Composable fun ActionBlock() {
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
                                    8 -> free || id in order.shown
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
                                fun toolIcon(id: Int) = when (id) {
                                    0 -> MusicSymbol.DISLIKE
                                    1 -> MusicSymbol.LIKE
                                    2 -> MusicSymbol.PLAYLIST
                                    3 -> when {
                                        isDownloading -> MusicSymbol.DELETE
                                        isDownloaded -> MusicSymbol.DOWNLOADED
                                        else -> MusicSymbol.DOWNLOAD
                                    }
                                    4 -> MusicSymbol.WAVE
                                    5 -> MusicSymbol.SHARE
                                    6 -> MusicSymbol.EQUALIZER
                                    7 -> MusicSymbol.INFO
                                    8 -> MusicSymbol.TIMER
                                    else -> error("Unknown player tool")
                                }
                                fun title(id: Int) = when {
                                    id == 1 && liked -> appText(R.string.msg_remove_from_favorites)
                                    id == 3 && isDownloading -> appText(R.string.msg_cancel_download)
                                    id == 3 && isDownloaded -> appText(R.string.msg_remove_download)
                                    else -> labels[id]
                                }
                                @Composable fun ToolButton(id: Int, size: Int = 48) {
                                    val icon = toolIcon(id)
                                    val tint = when {
                                        id == 1 && liked -> LocalPaint.current?.get(PaintRole.LIKE) ?: sky
                                        id == 3 && isDownloaded -> mint
                                        else -> ink
                                    }
                                    val style = screens[ScreenOpt.ACTIONS]
                                    PlayerButton(onClick = { runTool(id) }, heart = id == 1, liked = liked, enabled = !busy || id !in 0..1,
                                        modifier = Modifier.size(size.dp).background(if (style == 0) Color.Transparent else raised,
                                            if (style == 1) CircleShape else RoundedCornerShape(design.radius(Param.BUTTON).dp))) {
                                        if (id == 3 && isDownloading) CircularProgressIndicator(Modifier.size(24.dp)
                                            .semantics { contentDescription = title(id) },strokeWidth = 2.dp)
                                        else MusicIcon(icon, title(id), tint,
                                            active = (id == 1 && liked) || (id == 3 && isDownloaded) || (id == 4 && state.waveActive),
                                            size = if (free) (size * .52f).toInt().coerceIn(24,44) else screens[ScreenOpt.BUTTON])
                                    }
                                }
                                @Composable fun MoreButton(size: Int = 48) {
                                    PlayerButton(onClick = { extraMenuOpen = true }, modifier = Modifier.size(size.dp)) {
                                        MusicIcon(MusicSymbol.MORE, stringResource(R.string.sc_more), sub)
                                    }
                                }
                                BoxWithConstraints(Modifier.fillMaxWidth()) {
                                    val limit = ((maxWidth.value - 48f) / 52f).toInt().coerceAtLeast(0)
                                    val shown = when {
                                        free -> studio.slots.keys.map { it.tool }.filter { it >= 0 }
                                        layout == 4 -> emptyList()
                                        else -> available.filter { it in order.shown }.take(limit)
                                    }
                                    if (free) {
                                        StudioBoard(studio) { part, size ->
                                            val enabled = part.tool < 0 || part.tool in available
                                            CompositionLocalProvider(LocalBoardIconSize provides (size * .52f).toInt().coerceIn(24,44)) {
                                                when {
                                                    part == Part.ART -> ArtworkBlock()
                                                    part == Part.TITLE -> SongBlock()
                                                    part == Part.SEEK -> SeekBlock()
                                                    part == Part.MORE -> MoreButton(size)
                                                    part.transport >= 0 -> TransportButton(part.transport,size)
                                                    part.tool >= 0 -> if (enabled) ToolButton(part.tool,size)
                                                    part == Part.QUEUE -> PlayerButton({ queueOpen = true }, Modifier.size(size.dp)) {
                                                        MusicIcon(MusicSymbol.QUEUE, stringResource(R.string.st_queue))
                                                    }
                                                    part == Part.LYRICS -> PlayerButton({ lyricsOpen = true }, Modifier.size(size.dp)) {
                                                        MusicIcon(MusicSymbol.LYRICS, stringResource(R.string.st_lyrics))
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                shown.forEach { id -> ToolButton(id) }
                                            }
                                            MoreButton()
                                        }
                                    }
                                    ActionSheet(expanded = extraMenuOpen, startExpanded = true, onDismissRequest = { extraMenuOpen = false }) {
                                        val mainLabels = stringResource(R.string.sc_transport).split(',')
                                        val visibleTransport = if (free) studio.slots.keys.map { it.transport } else transport.shown
                                        transport.order.filterNot { it in visibleTransport }.forEach { id ->
                                            val icon = when (id) {
                                                0 -> MusicSymbol.SHUFFLE
                                                1 -> MusicSymbol.PREVIOUS
                                                3 -> MusicSymbol.PLAY_NEXT
                                                else -> if (state.repeatMode == Player.REPEAT_MODE_ONE) MusicSymbol.ONE else MusicSymbol.REPEAT
                                            }
                                            TrackActionItem(icon, mainLabels[id], enabled = id != 3 || state.canNext,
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
                                            TrackActionItem(if (id == 3 && isDownloaded) MusicSymbol.DELETE else toolIcon(id), title(id), enabled = !busy || id !in 0..1,
                                                onClick = { extraMenuOpen = false; runTool(id) })
                                        }
                                        if (free && Part.LYRICS !in studio.slots)
                                            TrackActionItem(MusicSymbol.LYRICS, stringResource(R.string.st_lyrics)) {
                                                extraMenuOpen = false
                                                lyricsOpen = true
                                            }
                                        if (currentTrack.artist.isNotBlank()) TrackActionItem(MusicSymbol.ARTIST, appText(R.string.msg_go_to_artist),
                                            onClick = { extraMenuOpen = false; onOpenArtist(currentTrack) })
                                        if (isOnlineConnected) TrackActionItem(MusicSymbol.ALBUM, appText(R.string.msg_open_album),
                                            onClick = { extraMenuOpen = false; onOpenAlbum(currentTrack) })
                                    }
                                }
                                if (state.waveActive) {
                                    val waveText = state.waveSeedLabel?.let {
                                        val service = if (state.waveMode == app.duet.mobile.core.WaveMode.VK) "VK"
                                            else stringResource(R.string.stats_ya)
                                        stringResource(R.string.wave_from_track, service, it)
                                    }
                                        ?: appText(R.string.msg_wave_source, state.waveMode.label)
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
                        }
                        if (!editing && (state.buffering || state.errorMessage != null || free && state.rescuedFrom != null ||
                                screens[ScreenOpt.LOCK] == 1 && screens[ScreenOpt.DYNAMIC] != 0)) {
                            Column(Modifier.fillMaxWidth().then(plate),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                if (LocalDemoCover.current == null) FreezePalette()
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
                                if (free) state.rescuedFrom?.let { Text(appText(R.string.msg_fallback, it.label), color = gold) }
                            }
                        }
                        if (free) {
                            ActionBlock()
                        } else {
                            for (block in studio.blocks) key(block) {
                                if (block != Block.ART || screens[ScreenOpt.COVER] == 1 && layout != 4) {
                                    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).then(if (block == Block.ART) Modifier else plate),
                                        horizontalAlignment = Alignment.CenterHorizontally) {
                                        when (block) {
                                            Block.ART -> ArtworkBlock()
                                            Block.TITLE -> SongBlock()
                                            Block.TOOLS -> ActionBlock()
                                            Block.SEEK -> SeekBlock()
                                            Block.TRANSPORT -> ControlsBlock()
                                            Block.FOOTER -> FooterBlock()
                                        }
                                    }
                                }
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
        val diameter = screens[ScreenOpt.KNOB].dp
        val type = screens[ScreenOpt.KNOBTYPE]
        val thumbWidth = if (type == 1) 5.dp else diameter
        val thumbHeight = if (type == 1) diameter * 1.6f else diameter
        // Slider reserves half the thumb width at each end. Round caps need
        // half the stroke width, or the studio's clipped frame cuts them off.
        val inset = if (screens[ScreenOpt.CAP] == 0) {
            (screens[ScreenOpt.THICK].dp - thumbWidth).coerceAtLeast(0.dp) / 2
        } else 0.dp
        Slider(
            state = progress,
            modifier = Modifier.padding(horizontal = inset),
            thumb = {
                Box(Modifier.size(thumbWidth, thumbHeight)
                    .background(sky,if (type == 0) CircleShape else RoundedCornerShape(2.dp)))
            },
            track = { TimelineTrack(position/sliderMax, if (LocalDemoCover.current != null) .72f else (player?.bufferedPosition ?: 0L)/sliderMax, playing) },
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

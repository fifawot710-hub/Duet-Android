package app.duet.mobile.ui.player

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.settings.ScreenOpt
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.draw.blur
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import app.duet.mobile.settings.Param
import app.duet.mobile.ui.theme.*
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.session.MediaController
import app.duet.mobile.lyrics.LyricsRepository
import app.duet.mobile.lyrics.TrackLyrics
import app.duet.mobile.lyrics.activeLyricIndex
import app.duet.mobile.settings.AppSettingsStore
import app.duet.mobile.ui.theme.panel
import app.duet.mobile.ui.theme.paper
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Full-screen lyrics sheet shown over FullPlayer.
 * Supports synced LRC karaoke highlight, auto-scroll (yielding when user scrolls manually),
 * tap-to-seek on any timed line, and clean plain-text fallback.
 */
@Composable
internal fun LyricsPanel(
    state: PlayerUiState,
    player: MediaController?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val demo = app.duet.mobile.ui.theme.LocalDemoCover.current != null
    BackHandler(enabled = !demo, onBack = onClose)

    val track = state.currentAsTrack()
    SystemBarInk()
    val appSettings by AppSettingsStore.state.collectAsStateWithLifecycle()
    var reloadNonce by remember(track?.key) { mutableIntStateOf(0) }
    var sessionError by remember(track?.key, reloadNonce) { mutableStateOf(false) }
    var loading by remember(track?.key, reloadNonce) { mutableStateOf(track != null) }
    var lyrics by remember(track?.key, reloadNonce) { mutableStateOf<TrackLyrics?>(null) }
    val scope = rememberCoroutineScope()

    val view = LocalView.current
    DisposableEffect(view, appSettings.lyricsKeepScreenOn) {
        if (!demo && appSettings.lyricsKeepScreenOn) {
            val previous = view.keepScreenOn
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = previous }
        } else {
            onDispose {}
        }
    }

    val plainSample = app.duet.mobile.ui.theme.LocalDemoPlain.current
    LaunchedEffect(track?.key, reloadNonce, demo, plainSample) {
        if (demo) {
            val lines = listOf("01 · Aurora", "02 · Mira Vale", "03 · Northern Lights",
                "04 · Skyline", "05 · Nightfall", "06 · Dawn", "07 · Horizon")
            lyrics = TrackLyrics(lines.joinToString("\n"), if (plainSample) emptyList() else lines.mapIndexed { i, text ->
                app.duet.mobile.lyrics.LyricLine(i * 20000L, text)
            }, app.duet.mobile.lyrics.LyricsSource.LOCAL)
            loading = false
            return@LaunchedEffect
        }
        if (track == null) {
            loading = false
            lyrics = null
            return@LaunchedEffect
        }
        loading = true
        try {
            lyrics = LyricsRepository.default.load(track, force = reloadNonce > 0)
        } catch (_: app.duet.mobile.sources.SessionExpiredError) {
            sessionError = true
        } finally {
            loading = false
        }
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = paper
    ) {
        if (screens[ScreenOpt.ARTBG] == 1) {
            Box(Modifier.fillMaxSize()) {
                app.duet.mobile.ui.components.CoverArt(state.currentCoverUrl, null, 0.dp,
                    modifier = Modifier.fillMaxSize().blur(24.dp))
                Box(Modifier.fillMaxSize().background(paper.copy(alpha = .94f)))
            }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Close, appText(R.string.msg_close_lyrics), tint = ink)
                }
                Column(
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp)
                ) {
                    Text(
                        text = state.currentTitle.ifBlank { appText(R.string.msg_lyrics_149) },
                        color = ink,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = buildString {
                        if (state.currentArtist.isNotBlank()) append(state.currentArtist)
                        lyrics?.let { l ->
                            if (isNotEmpty()) append(" · ")
                            append(l.source.label)
                            if (l.synced) append(appText(R.string.msg_synced))
                        }
                    }
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            color = sub,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = { togglePlayPause(player) },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = if (state.showPause) PlayerIcons.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (state.showPause) appText(R.string.msg_pause) else appText(R.string.msg_play_135),
                        tint = sky,
                        modifier = Modifier.size(26.dp)
                    )
                }
                IconButton(
                    onClick = { reloadNonce++ },
                    enabled = !loading && track != null,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Default.Refresh, appText(R.string.msg_refresh_lyrics), tint = sub)
                }
            }

            Spacer(Modifier.height(6.dp))

            when {
                loading -> {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = sky)
                            Spacer(Modifier.height(12.dp))
                            Text(appText(R.string.msg_looking_for_lyrics), color = sub, fontSize = 14.sp)
                        }
                    }
                }

                lyrics == null -> {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(panel, RoundedCornerShape(20.dp))
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = PlayerIcons.Lyrics,
                                contentDescription = null,
                                tint = sub,
                                modifier = Modifier.size(36.dp)
                            )
                            Text(
                                text = if (sessionError) appText(R.string.msg_couldn_t_load_lyrics) else appText(R.string.msg_lyrics_not_found),
                                color = ink,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (sessionError) appText(R.string.msg_check_your_yandex_music_sign_in)
                                    else appText(R.string.msg_lyrics_aren_t_available_for_this),
                                color = sub,
                                fontSize = 13.sp
                            )
                            OutlinedButton(
                                onClick = { reloadNonce++ },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(appText(R.string.msg_try_again), color = sky)
                            }
                        }
                    }
                }

                lyrics?.synced == true -> {
                    val syncedLyrics = lyrics!!
                    SyncedLyricsBody(
                        lyrics = syncedLyrics,
                        player = player,
                        playing = state.playing,
                        seedPos = state.seedPos,
                        seekable = state.seekable,
                        autoScrollDelayMs = appSettings.lyricsAutoScroll.delayMs,
                        onSeek = { targetMs ->
                            scope.launch {
                                if (player?.isConnected == true && state.seekable) {
                                    player.seekTo(targetMs)
                                }
                            }
                        },
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                }

                else -> {
                    val plain = lyrics!!.text
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 12.dp)
                    ) {
                        Text(
                            text = appText(R.string.msg_line_sync_unavailable_showing_plain_lyrics),
                            color = sub,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(bottom = 12.dp)
                        )
                        Text(
                            text = plain,
                            fontWeight = FontWeight(screens[ScreenOpt.WEIGHT]),
                            color = ink,
                            fontSize = screens[ScreenOpt.TEXT].sp,
                            textAlign = lyricsAlign(),
                            lineHeight = (screens[ScreenOpt.TEXT] + screens[ScreenOpt.SPACE]).sp
                        )
                    }
                }
            }

            // Thin live progress bar at the bottom
            LyricsProgressFooter(
                player = player,
                playing = state.playing,
                seedPos = state.seedPos,
                duration = state.duration
            )
        }
    }
}

@Composable
private fun SyncedLyricsBody(
    lyrics: TrackLyrics,
    player: MediaController?,
    playing: Boolean,
    seedPos: Long,
    seekable: Boolean,
    autoScrollDelayMs: Long?,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val livePos = rememberLivePositionMs(player, playing, seedPos, intervalMs = 250L)
    val activeIdx = remember(lyrics.lines, livePos) { activeLyricIndex(lyrics.lines, livePos) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var isAutoScrolling by remember { mutableStateOf(false) }
    var userDetached by remember(lyrics) { mutableStateOf(false) }
    var lastUserScrollMs by remember(lyrics) { mutableLongStateOf(0L) }
    val latestActiveIdx by rememberUpdatedState(activeIdx)

    suspend fun scrollToActive(index: Int) {
        if (index < 0) return
        val target = (index - 2).coerceAtLeast(0)
        isAutoScrolling = true
        try {
            runCatching { listState.animateScrollToItem(target) }
        } finally {
            isAutoScrolling = false
        }
    }

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress && !isAutoScrolling) {
            userDetached = true
            lastUserScrollMs = System.currentTimeMillis()
        } else if (!listState.isScrollInProgress && !isAutoScrolling && userDetached) {
            // Start the return countdown from the moment the user stops scrolling.
            lastUserScrollMs = System.currentTimeMillis()
        }
    }

    // Auto-return after user scrolls away, using the configured delay (5s / 10s / 30s).
    LaunchedEffect(userDetached, lastUserScrollMs, autoScrollDelayMs) {
        val delayMs = autoScrollDelayMs ?: return@LaunchedEffect
        if (!userDetached || lastUserScrollMs == 0L) return@LaunchedEffect
        val elapsed = (System.currentTimeMillis() - lastUserScrollMs).coerceAtLeast(0L)
        val remaining = (delayMs - elapsed).coerceAtLeast(0L)
        if (remaining > 0L) delay(remaining)
        if (!listState.isScrollInProgress && userDetached) {
            userDetached = false
            scrollToActive(latestActiveIdx)
        }
    }

    // Follow active line automatically when auto-scroll is enabled and user hasn't scrolled away.
    LaunchedEffect(activeIdx, autoScrollDelayMs) {
        if (autoScrollDelayMs == null || activeIdx < 0 || userDetached) return@LaunchedEffect
        scrollToActive(activeIdx)
    }

    val activeVisible by remember(listState, activeIdx) {
        derivedStateOf {
            if (activeIdx < 0) true
            else listState.layoutInfo.visibleItemsInfo.any { it.index == activeIdx }
        }
    }
    val showJumpToActive = activeIdx >= 0 && (!activeVisible || (userDetached && autoScrollDelayMs != null))

    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 12.dp, bottom = 84.dp),
            verticalArrangement = Arrangement.spacedBy(screens[ScreenOpt.SPACE].dp)
        ) {
            itemsIndexed(lyrics.lines, key = { i, line -> "$i:${line.atMs}" }) { index, line ->
                val isActive = index == activeIdx && screens[ScreenOpt.FADE] == 1
                val isPast = activeIdx >= 0 && index < activeIdx
                val textColor = when {
                    isActive && screens[ScreenOpt.LIT] == 1 -> sky
                    isActive -> ink
                    isPast -> sub
                    else -> ink
                }
                val fade = screens[ScreenOpt.ANIM] == 1 && design[Param.ANIMATION] != 0 && design[Param.ECONOMY] == 0
                val fill by animateColorAsState(if (isActive) LocalDuetColors.current.selected else Color.Transparent,
                    tween(if (fade) 180 else 0), label = "lyric")
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(fill)
                        .then(
                            if (seekable) Modifier.clickable {
                                userDetached = false
                                lastUserScrollMs = 0L
                                onSeek(line.atMs)
                            } else Modifier
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = line.text,
                        color = textColor,
                        modifier = Modifier.fillMaxWidth().then(if (screens[ScreenOpt.FADE] == 1 && activeIdx >= 0 && !isActive && design[Param.ECONOMY] == 0)
                            Modifier.blur(screens[ScreenOpt.SOFT].dp) else Modifier),
                        textAlign = lyricsAlign(),
                        fontSize = (screens[ScreenOpt.TEXT] + if (isActive) 3 else 0).sp,
                        fontWeight = FontWeight(screens[ScreenOpt.WEIGHT] + if (isActive) 100 else 0),
                        lineHeight = (screens[ScreenOpt.TEXT] + 10).sp
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = showJumpToActive,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = 14.dp, end = 4.dp)
        ) {
            Surface(
                onClick = {
                    userDetached = false
                    lastUserScrollMs = 0L
                    scope.launch { scrollToActive(latestActiveIdx) }
                },
                shape = CircleShape,
                color = sky,
                contentColor = paper,
                shadowElevation = 6.dp
            ) {
                Text(
                    text = appText(R.string.msg_jump_to_current_line),
                    color = paper,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
        }
    }
}

@Composable
private fun LyricsProgressFooter(
    player: MediaController?,
    playing: Boolean,
    seedPos: Long,
    duration: Long
) {
    val livePos = rememberLivePositionMs(player, playing, seedPos, intervalMs = 500L)
    val frac = if (duration > 0L) (livePos.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .height(3.dp)
            .clip(CircleShape)
            .background(ink.copy(alpha = 0.1f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(frac)
                .background(sky, CircleShape)
        )
    }
}

@Composable private fun lyricsAlign() = when (screens[ScreenOpt.ALIGN]) {
    1 -> TextAlign.Center
    2 -> TextAlign.End
    else -> TextAlign.Start
}

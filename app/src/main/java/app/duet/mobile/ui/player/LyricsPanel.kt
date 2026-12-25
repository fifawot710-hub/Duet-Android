package app.duet.mobile.ui.player

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.session.MediaController
import app.duet.mobile.lyrics.LyricsRepository
import app.duet.mobile.lyrics.TrackLyrics
import app.duet.mobile.lyrics.activeLyricIndex
import app.duet.mobile.ui.theme.panel
import app.duet.mobile.ui.theme.paper
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub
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
    BackHandler(onBack = onClose)

    val track = state.currentAsTrack()
    var reloadNonce by remember { mutableIntStateOf(0) }
    var loading by remember(track?.key, reloadNonce) { mutableStateOf(track != null) }
    var lyrics by remember(track?.key, reloadNonce) { mutableStateOf<TrackLyrics?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(track?.key, reloadNonce) {
        if (track == null) {
            loading = false
            lyrics = null
            return@LaunchedEffect
        }
        loading = true
        lyrics = LyricsRepository.default.load(track, force = reloadNonce > 0)
        loading = false
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = paper
    ) {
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
                    Icon(Icons.Default.Close, "Закрыть текст", tint = Color(0xFFF6F4FC))
                }
                Column(
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp)
                ) {
                    Text(
                        text = state.currentTitle.ifBlank { "Текст песни" },
                        color = Color(0xFFF6F4FC),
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
                            if (l.synced) append(" · синхр.")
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
                        imageVector = if (state.playing) PlayerIcons.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (state.playing) "Пауза" else "Играть",
                        tint = sky,
                        modifier = Modifier.size(26.dp)
                    )
                }
                IconButton(
                    onClick = { reloadNonce++ },
                    enabled = !loading && track != null,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Default.Refresh, "Обновить текст", tint = sub)
                }
            }

            Spacer(Modifier.height(6.dp))

            when {
                loading -> {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = sky)
                            Spacer(Modifier.height(12.dp))
                            Text("Ищем текст песни…", color = sub, fontSize = 14.sp)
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
                                text = "Текст песни не найден",
                                color = Color(0xFFF6F4FC),
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Проверили Яндекс Музыку, VK и открытую базу LRCLIB.",
                                color = sub,
                                fontSize = 13.sp
                            )
                            OutlinedButton(
                                onClick = { reloadNonce++ },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Попробовать снова", color = sky)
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
                            text = "Синхронизация по строкам недоступна — показан обычный текст",
                            color = sub,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(bottom = 12.dp)
                        )
                        Text(
                            text = plain,
                            color = Color(0xFFEBE9F5),
                            fontSize = 16.sp,
                            lineHeight = 26.sp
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
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val livePos = rememberLivePositionMs(player, playing, seedPos, intervalMs = 250L)
    val activeIdx = remember(lyrics.lines, livePos) { activeLyricIndex(lyrics.lines, livePos) }
    val listState = rememberLazyListState()
    var lastUserScrollMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            lastUserScrollMs = System.currentTimeMillis()
        }
    }

    LaunchedEffect(activeIdx) {
        if (activeIdx < 0) return@LaunchedEffect
        val now = System.currentTimeMillis()
        if (now - lastUserScrollMs < 4_000L) return@LaunchedEffect
        val target = (activeIdx - 2).coerceAtLeast(0)
        runCatching { listState.animateScrollToItem(target) }
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(top = 12.dp, bottom = 72.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        itemsIndexed(lyrics.lines, key = { i, line -> "$i:${line.atMs}" }) { index, line ->
            val isActive = index == activeIdx
            val isPast = activeIdx >= 0 && index < activeIdx
            val textColor = when {
                isActive -> Color(0xFFF6F4FC)
                isPast -> sub.copy(alpha = 0.55f)
                else -> Color(0xFFC8C5D6)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isActive) sky.copy(alpha = 0.16f) else Color.Transparent)
                    .then(
                        if (seekable) Modifier.clickable {
                            lastUserScrollMs = 0L
                            onSeek(line.atMs)
                        } else Modifier
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = line.text,
                    color = textColor,
                    fontSize = if (isActive) 20.sp else 17.sp,
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                    lineHeight = if (isActive) 28.sp else 24.sp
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
            .background(Color.White.copy(alpha = 0.1f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(frac)
                .background(sky, CircleShape)
        )
    }
}

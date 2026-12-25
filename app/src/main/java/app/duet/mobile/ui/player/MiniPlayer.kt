package app.duet.mobile.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.session.MediaController
import app.duet.mobile.ui.components.CoverArt
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub

/**
 * Persistent compact player bar docked above bottom navigation whenever a queue exists.
 * Tapping track info or swiping up expands the full player; Play/Pause and Next act directly.
 */
@Composable
internal fun MiniPlayer(
    state: PlayerUiState,
    player: MediaController?,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier
) {
    val swipeThresholdPx = with(LocalDensity.current) { 36.dp.toPx() }
    var dragTotal by remember { mutableFloatStateOf(0f) }
    val shape = RoundedCornerShape(16.dp)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .pointerInput(onExpand) {
                detectVerticalDragGestures(
                    onDragStart = { dragTotal = 0f },
                    onDragEnd = { dragTotal = 0f },
                    onDragCancel = { dragTotal = 0f }
                ) { _, dragAmount ->
                    dragTotal += dragAmount
                    if (dragTotal <= -swipeThresholdPx) {
                        dragTotal = 0f
                        onExpand()
                    }
                }
            },
        shape = shape,
        color = Color(0xFF1F2130),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)),
        shadowElevation = 6.dp
    ) {
        Column(Modifier.clip(shape)) {
            MiniPlayerProgressBar(
                player = player,
                playing = state.playing,
                buffering = state.buffering,
                seedPos = state.seedPos,
                duration = state.duration
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(
                            role = Role.Button,
                            onClickLabel = "Открыть плеер",
                            onClick = onExpand
                        )
                        .padding(vertical = 2.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverArt(
                        coverUrl = state.currentCoverUrl,
                        source = state.currentService,
                        size = 44.dp,
                        cornerRadius = 10.dp,
                        showSourceBadge = true
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = state.currentTitle.ifBlank { "Без названия" },
                            color = Color(0xFFF6F4FC),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subtitle = state.currentArtist.ifBlank {
                            state.currentService?.label.orEmpty()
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
                }

                IconButton(
                    onClick = { togglePlayPause(player) },
                    modifier = Modifier
                        .size(48.dp)
                        .semantics { contentDescription = if (state.playing) "Пауза" else "Играть" }
                ) {
                    Icon(
                        imageVector = if (state.playing) PlayerIcons.Pause else Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = Color(0xFFF6F4FC),
                        modifier = Modifier.size(28.dp)
                    )
                }

                IconButton(
                    onClick = { skipToNext(player) },
                    enabled = state.canNext,
                    modifier = Modifier
                        .size(48.dp)
                        .semantics { contentDescription = "Следующий трек" }
                ) {
                    Icon(
                        imageVector = PlayerIcons.SkipNext,
                        contentDescription = null,
                        tint = if (state.canNext) Color(0xFFF6F4FC) else sub.copy(alpha = 0.4f),
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniPlayerProgressBar(
    player: MediaController?,
    playing: Boolean,
    buffering: Boolean,
    seedPos: Long,
    duration: Long
) {
    if (buffering) {
        LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth().height(2.5.dp),
            color = sky,
            trackColor = Color.White.copy(alpha = 0.08f)
        )
    } else {
        val pos = rememberLivePositionMs(player, playing, seedPos, intervalMs = 500L)
        val fraction = if (duration > 0L) (pos.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.5.dp)
                .background(Color.White.copy(alpha = 0.08f))
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction)
                    .background(sky)
            )
        }
    }
}

package app.duet.mobile.ui.player

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.settings.*
import app.duet.mobile.ui.settings.Symbol
import app.duet.mobile.ui.settings.sampleMarquee
import app.duet.mobile.ui.settings.sampleType
import app.duet.mobile.ui.theme.*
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
    val variant = screens[ScreenOpt.MINI]
    val swipe = screens[ScreenOpt.SWIPE] == 1
    val joined = variant == 3
    val shape = RoundedCornerShape(if (variant == 1 || joined) 0.dp else design.radius(Param.MINI).dp)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = if (variant == 1 || joined) 0.dp else 10.dp, vertical = if (variant == 2 || joined) 0.dp else 6.dp)
            .pointerInput(onExpand, swipe) {
                if (!swipe) return@pointerInput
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
        color = if (joined) LocalPaint.current?.get(PaintRole.NAV) ?: panel else raised,
        border = if (joined) null else BorderStroke(1.dp, ink.copy(alpha = 0.08f)),
        shadowElevation = if (joined) 0.dp else design[Param.SHADOW].dp
    ) {
        Column(Modifier.clip(shape)) {
            @Composable fun Progress() {
            if (screens[ScreenOpt.SEEK] == 2) FullPlayerSeekSection(player,state.playing,state.seekable,
                state.seedPos,state.duration,state.index,mini = true)
            else if (screens[ScreenOpt.SEEK] == 1) MiniPlayerProgressBar(
                player = player,
                playing = state.playing,
                buffering = state.buffering,
                seedPos = state.seedPos,
                duration = state.duration
            )

            }
            if (screens[ScreenOpt.BOTTOM] == 0) Progress()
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
                            onClickLabel = appText(R.string.msg_open_player),
                            onClick = onExpand
                        )
                        .padding(vertical = 2.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (screens[ScreenOpt.THUMB] == 1) CoverArt(
                        coverUrl = state.currentCoverUrl,
                        source = state.currentService,
                        size = if (variant == 2) 34.dp else 44.dp,
                        cornerRadius = design.radius(Param.COVER).dp,
                        showSourceBadge = true
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = state.currentTitle.ifBlank { appText(R.string.msg_untitled) },
                            color = ink,
                            style = design.sampleType(design[Param.TITLE],Param.TITLEFONT,true),
                            modifier = Modifier.sampleMarquee(design),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subtitle = state.currentArtist.ifBlank {
                            state.currentService?.label.orEmpty()
                        }
                        if (variant != 2 && screens[ScreenOpt.SUBTITLE] == 1 && subtitle.isNotEmpty()) {
                            Text(
                                text = subtitle,
                                color = sub,
                                style = design.sampleType(design[Param.ARTIST], Param.ARTISTFONT),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                screens[ControlSet.MINI].active.forEach { id ->
                    val enabled = id != 2 || state.canNext
                    val label = when(id) {
                        0 -> appText(R.string.msg_previous_track)
                        1 -> if (state.showPause) appText(R.string.msg_pause) else appText(R.string.msg_play_135)
                        else -> appText(R.string.msg_next_track)
                    }
                    val style = screens[ScreenOpt.MINISTYLE]
                    PlayerButton(onClick = {
                        when(id) {
                            0 -> skipToPrevious(player)
                            1 -> togglePlayPause(player)
                            else -> skipToNext(player)
                        }
                    }, enabled = enabled, modifier = Modifier.size(48.dp)
                        .background(if (style == 0) Color.Transparent else LocalDuetColors.current.selected,
                            RoundedCornerShape(if (style == 1) 24.dp else design.radius(Param.BUTTON).dp))
                        .semantics { contentDescription = label }) {
                        design.Symbol(when(id) { 0 -> 0xe045; 1 -> if (state.showPause) 0xe034 else 0xe037; else -> 0xe044 },
                            if (enabled) ink else sub.copy(alpha=.45f), id == 1)
                    }
                }
            }
            if (screens[ScreenOpt.BOTTOM] != 0) Progress()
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
            trackColor = ink.copy(alpha = 0.08f)
        )
    } else {
        val pos = rememberLivePositionMs(player, playing, seedPos, intervalMs = 500L)
        val fraction = if (duration > 0L) (pos.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.5.dp)
                .background(ink.copy(alpha = 0.08f))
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

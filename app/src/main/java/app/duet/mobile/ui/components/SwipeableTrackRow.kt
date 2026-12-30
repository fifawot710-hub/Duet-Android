package app.duet.mobile.ui.components

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.ui.theme.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.duet.mobile.ui.theme.mint
import app.duet.mobile.ui.theme.rounded
import app.duet.mobile.ui.theme.sky
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Optional horizontal swipe wrapper for track rows.
 * Zero gesture overhead when both directions are disabled (default).
 * - Swipe right -> "Играть следующим"
 * - Swipe left  -> "В конец очереди"
 */
@Composable
internal fun SwipeableTrackRow(
    eligible: Boolean,
    swipeRightEnabled: Boolean,
    swipeLeftEnabled: Boolean,
    onSwipeRight: () -> Unit,
    onSwipeLeft: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val right = screens[app.duet.mobile.settings.ScreenOpt.RIGHT]
    val left = screens[app.duet.mobile.settings.ScreenOpt.LEFTROW]
    val allowRight = eligible && (if (right == 0) swipeRightEnabled else right != 1)
    val allowLeft = eligible && (if (left == 0) swipeLeftEnabled else left != 1)
    if (!allowRight && !allowLeft) {
        content()
        return
    }

    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val thresholdPx = with(density) { 76.dp.toPx() }
    val maxOffsetPx = with(density) { 112.dp.toPx() }

    var rawOffset by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var armed by remember { mutableStateOf(false) }
    val displayOffset by animateFloatAsState(
        targetValue = if (dragging) rawOffset else 0f,
        label = "swipeRowOffset"
    )
    val latestRight by rememberUpdatedState(if (right == 3) onSwipeLeft else onSwipeRight)
    val latestLeft by rememberUpdatedState(if (left == 2) onSwipeRight else onSwipeLeft)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(rounded)
            .pointerInput(allowRight, allowLeft) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragging = true
                        rawOffset = 0f
                        armed = false
                    },
                    onDragEnd = {
                        val firedRight = allowRight && rawOffset >= thresholdPx
                        val firedLeft = allowLeft && rawOffset <= -thresholdPx
                        dragging = false
                        rawOffset = 0f
                        armed = false
                        if (firedRight) latestRight()
                        else if (firedLeft) latestLeft()
                    },
                    onDragCancel = {
                        dragging = false
                        rawOffset = 0f
                        armed = false
                    }
                ) { change, dragAmount ->
                    val next = (rawOffset + dragAmount).coerceIn(
                        if (allowLeft) -maxOffsetPx else 0f,
                        if (allowRight) maxOffsetPx else 0f
                    )
                    if (next != 0f || rawOffset != 0f) {
                        change.consume()
                        rawOffset = next
                        val nowArmed = abs(next) >= thresholdPx
                        if (nowArmed && !armed) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        armed = nowArmed
                    }
                }
            }
    ) {
        if (abs(displayOffset) > 4f) {
            val isRight = displayOffset > 0f
            val bgColor = if (isRight) sky.copy(alpha = if (armed) 0.28f else 0.14f)
            else mint.copy(alpha = if (armed) 0.28f else 0.14f)
            val textColor = if (isRight) sky else mint
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(bgColor)
                    .padding(horizontal = 16.dp),
                contentAlignment = if (isRight) Alignment.CenterStart else Alignment.CenterEnd
            ) {
                Text(
                    text = if (if (isRight) right != 3 else left == 2) appText(R.string.msg_play_next_496) else appText(R.string.msg_add_to_end),
                    color = textColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(displayOffset.roundToInt(), 0) }
        ) {
            content()
        }
    }
}

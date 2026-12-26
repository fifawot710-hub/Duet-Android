package app.duet.mobile.ui.components

import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

// The caller owns draft/commit semantics. Keep the gesture state stable while the value changes.
@Composable
internal fun controlledSliderState(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0
): SliderState {
    val state = remember(range, steps) { SliderState(value, steps, range) }
    state.value = value
    return state
}

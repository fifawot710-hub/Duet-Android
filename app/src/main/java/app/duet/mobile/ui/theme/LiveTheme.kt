package app.duet.mobile.ui.theme

import androidx.compose.foundation.layout.*
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.duet.mobile.core.CoverCache
import app.duet.mobile.settings.*
import app.duet.mobile.ui.settings.*
import kotlinx.coroutines.*
import androidx.core.graphics.get
import androidx.core.view.WindowCompat
import androidx.activity.compose.LocalActivity

// Non-null only inside the read-only appearance preview.
internal val LocalDemoPlain = compositionLocalOf { false }
internal val LocalDemoMoving = compositionLocalOf { true }
internal val LocalDemoCover = staticCompositionLocalOf<android.graphics.Bitmap?> { null }

@Composable
internal fun liveTypography(base: Typography): Typography {
    val d = design
    val title = d.sampleType(d[Param.TITLE], Param.TITLEFONT, true)
    val body = d.sampleType(16)
    val secondary = d.sampleType(14)
    val small = d.sampleType(12)
    return remember(title, body, secondary, small) {
        base.copy(titleMedium = title, bodyLarge = body, bodyMedium = secondary,
            bodySmall = small, labelLarge = secondary, labelMedium = small, labelSmall = small)
    }
}

@Composable
internal fun LiveTheme(ui: InterfaceSettings, cover: String?, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val key = cover.takeIf { ui.screens[ScreenOpt.DYNAMIC] != 0 && ui.screens.frozen == null }
    // A changed track starts uncolored, never reusing the previous bitmap while loading.
    val seed = key(key) {
        var rgb by remember { mutableStateOf<Int?>(null) }
        LaunchedEffect(key) {
            if (key.isNullOrBlank()) return@LaunchedEffect
            try {
                val bitmap = CoverCache.load(context,key) ?: return@LaunchedEffect
                rgb = withContext(Dispatchers.Default) {
                    var best = -1
                    var result: Int? = null
                    for (i in 1..9) for (j in 1..9) {
                        val color = bitmap[bitmap.width*i/10,bitmap.height*j/10]
                        if (android.graphics.Color.alpha(color) < 128) continue
                        val r = android.graphics.Color.red(color)
                        val g = android.graphics.Color.green(color)
                        val b = android.graphics.Color.blue(color)
                        val score = maxOf(r,g,b) - minOf(r,g,b)
                        if (score > best) { best = score; result = color and 0xffffff }
                    }
                    result
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { rgb = null }
        }
        rgb
    }
    CompositionLocalProvider(LocalScreens provides ui.screens, LocalSeed provides (ui.screens.frozen ?: seed)) {
        ScreenTheme(ui.design, ui.screens[ScreenOpt.DYNAMIC] == 2, content)
    }
}

@Composable
internal fun PlayerTheme(lyrics: Boolean = false, content: @Composable () -> Unit) {
    val mode = screens[if (lyrics) ScreenOpt.LYRICS else ScreenOpt.THEME]
    if (lyrics && mode == 0) {
        content()
        return
    }
    val parent = design
    val d = remember(mode,parent) { if (mode == 0) parent else parent.screenColors(Look.entries[mode-1]) }
    ScreenTheme(d, !lyrics && screens[ScreenOpt.DYNAMIC] != 0, content)
}

@Composable
private fun ScreenTheme(d: ThemeDraft, dynamic: Boolean, content: @Composable () -> Unit) {
    val night = d.isNight()
    val wallpaper = wallpaperSeed()
    val color = LocalSeed.current.takeIf { dynamic }
    val palette = remember(d, night, wallpaper, color) {
        val target = if (color == null) d else d.edit(Param.SEED,color).edit(Param.WALL,0)
        val candidate = target.palette(night,wallpaper)
        if (candidate.conflicts.isEmpty()) candidate else {
            // Prefer a valid manual palette over dropping its overrides for artwork.
            val manual = d.palette(night, wallpaper)
            if (manual.conflicts.isEmpty()) manual else {
                val repaired = manual.conflicts.fold(d) { draft, role -> draft.paint(night, role, null) }.palette(night, wallpaper)
                if (repaired.conflicts.isEmpty()) repaired else d.copy(light = emptyMap(), dark = emptyMap()).palette(night,wallpaper)
            }
        }
    }
    CompositionLocalProvider(LocalDesign provides d, LocalPaint provides palette) {
        DuetAppearance(d.preset, night, palette.colors) {
            CompositionLocalProvider(LocalContentColor provides palette.colors.text, content = content)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActionSheet(
    expanded: Boolean, onDismissRequest: () -> Unit,
    startExpanded: Boolean = false, content: @Composable ColumnScope.() -> Unit
) {
    if (!expanded) return
    ModalBottomSheet(onDismissRequest = onDismissRequest,
        sheetState = if (startExpanded) rememberBottomSheetState(
            SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)
        ) else rememberBottomSheetState(SheetValue.Hidden),
        containerColor = LocalPaint.current?.get(PaintRole.MENU) ?: panel, contentColor = ink) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp), content = content)
    }
}

@Composable
internal fun SystemBarInk() {
    if (LocalDemoCover.current != null) return
    val window = LocalActivity.current?.window ?: return
    val light = paper.luminance() > .4f
    // Exiting overlays can outlive the next screen's entry animation. Restoring
    // old flags on disposal would overwrite the new foreground screen's choice.
    LaunchedEffect(window, light) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.isAppearanceLightStatusBars = light
        bars.isAppearanceLightNavigationBars = light
    }
}

// Same motion controls as the editor preview. Only animate the overlay, not the player state.
internal fun ThemeDraft.panelEnter(horizontal: Boolean = false): EnterTransition {
    val ms = duration(if (horizontal) Param.TRANSITION else Param.EXPAND)
    if (ms == 0) return EnterTransition.None
    val spec = spring<androidx.compose.ui.unit.IntOffset>(
        dampingRatio = 1f - get(Param.BOUNCE) * .003f, stiffness = 160000f / ms)
    return fadeIn(tween(ms)) + if (horizontal) slideInHorizontally(spec) { it } else slideInVertically(spec) { it }
}

internal fun ThemeDraft.panelExit(horizontal: Boolean = false): ExitTransition {
    val ms = duration(if (horizontal) Param.TRANSITION else Param.EXPAND)
    if (ms == 0) return ExitTransition.None
    return fadeOut(tween(ms)) + if (horizontal) slideOutHorizontally(tween(ms)) { it }
        else slideOutVertically(tween(ms)) { it }
}

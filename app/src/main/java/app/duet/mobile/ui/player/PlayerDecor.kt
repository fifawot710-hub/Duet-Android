package app.duet.mobile.ui.player

import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import app.duet.mobile.ui.settings.duration
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.duet.mobile.R
import app.duet.mobile.core.CoverCache
import app.duet.mobile.settings.*
import app.duet.mobile.ui.components.CoverArt
import app.duet.mobile.ui.theme.*
import kotlin.math.*

@Composable
internal fun phase(enabled: Boolean, rate: Int): Float {
    if (!enabled || !LocalDemoMoving.current || rate <= 0 || design[Param.ANIMATION] == 0 || design[Param.ECONOMY] == 1 ||
        !android.animation.ValueAnimator.areAnimatorsEnabled()) return 0f
    return rememberInfiniteTransition(label = "decor").animateFloat(0f,1f,
        infiniteRepeatable(tween(60000 / rate, easing = LinearEasing)), label = "cycle").value
}

@Composable
internal fun PlayerBackdrop(cover: String?) {
    val mode = screens[ScreenOpt.BG]
    val context = LocalContext.current
    val reduced = design[Param.ECONOMY] == 1
    val accent = sky
    val base = paper
    val strength = screens[ScreenOpt.ALPHA] / 100f
    val dim = screens[ScreenOpt.DIM] / 100f
    val immersive = screens[ScreenOpt.LAYOUT] == 2
    val background = when (mode) {
        4 -> Color.Black
        5 -> Color(screens[ScreenOpt.BACKDROP] or 0xff000000.toInt())
        else -> base
    }
    Box(Modifier.fillMaxSize().background(background)) {
        if (mode == 1 || (immersive && mode == 0)) Box(Modifier.matchParentSize().background(
            Brush.verticalGradient(listOf(accent.copy(alpha = strength * .55f),base))))
        if (!reduced && (mode == 2 || mode == 3 || (immersive && mode == 0))) {
            key(cover) {
                val demo = LocalDemoCover.current
                val bitmap by produceState(demo, demo) {
                    if (demo == null) value = CoverCache.load(context,cover)
                }
                bitmap?.let {
                    val filter = ColorMatrix().apply { setToSaturation(screens[ScreenOpt.SAT] / 100f) }
                    Image(it.asImageBitmap(),null, Modifier.matchParentSize()
                        .then(if (mode == 3) Modifier.blur(screens[ScreenOpt.BLUR].dp) else Modifier),
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        colorFilter = ColorFilter.colorMatrix(filter), alpha = strength)
                }
            }
        }
        if (mode in 1..3 || (mode == 0 && immersive)) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = dim)))
    }
}

@Composable
internal fun HeroCover(state: PlayerUiState, modifier: Modifier, exact: Boolean = false) {
    val layout = screens[ScreenOpt.LAYOUT]
    val vinyl = layout == 3
    val radius = when {
        vinyl || screens[ScreenOpt.ROUND] == 2 -> 1000.dp
        screens[ScreenOpt.ROUND] == 1 -> 0.dp
        else -> design.radius(Param.COVER).dp
    }
    val shape = RoundedCornerShape(radius)
    val ratio = screens[ScreenOpt.SIZE] / 100f
    val size = if (exact) 1f else when(layout) { 1 -> ratio * .53f; 2 -> 1f; else -> ratio }
    val reduced = design[Param.ECONOMY] == 1
    val glow = if (reduced) 0f else screens[ScreenOpt.GLOW]/100f
    val shade = when(screens[ScreenOpt.GLOWCOLOR]) { 1 -> gold; 2 -> blue; 3 -> mint; else -> sky }
    Box(modifier.fillMaxWidth(size).aspectRatio(1f)
        .drawBehind {
            if (glow > 0) drawCircle(Brush.radialGradient(listOf(shade.copy(alpha = glow),Color.Transparent),
                radius = this.size.width * .72f),radius = this.size.width * .72f)
        }
        .shadow(if (reduced) 0.dp else screens[ScreenOpt.SHADOW].dp,shape)
        .clip(shape).background(if (vinyl) Color(0xff17171b) else panel), contentAlignment = Alignment.Center) {
        if (vinyl) Canvas(Modifier.matchParentSize()) {
            repeat(17) { drawCircle(Color.White.copy(alpha=.12f),this.size.width*(.30f+it*.011f),
                style=androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())) }
        }
        val spin = phase(vinyl && state.playing, screens[ScreenOpt.SPIN])
        val duration = design.duration(Param.ART)
        val cover = state.currentCoverUrl to state.currentService
        val art = Modifier.fillMaxSize(if (vinyl) .58f else 1f).rotate(spin*360f)
        if (duration == 0) CoverArt(cover.first,cover.second,0.dp,art,radius,showSourceBadge = !vinyl)
        else androidx.compose.animation.Crossfade(cover, art, tween(duration), label = "player cover") {
            CoverArt(it.first,it.second,0.dp,Modifier.fillMaxSize(),radius,showSourceBadge = !vinyl)
        }
        if (vinyl) Box(Modifier.size(14.dp).background(Color.Black,CircleShape))
    }
}

@Composable
internal fun FreezePalette() {
    val frozen = screens.frozen != null
    if (screens[ScreenOpt.DYNAMIC] == 0 || screens[ScreenOpt.LOCK] == 0) return
    val seed = LocalSeed.current
    TextButton(onClick = { AppSettingsStore.freeze(if (frozen) null else seed) }, enabled = seed != null) {
        Text(stringResource(if (frozen) R.string.sc_auto else R.string.sc_fix))
    }
}

@Composable
internal fun TimelineTrack(fraction: Float, buffered: Float, playing: Boolean) {
    val thickness = screens[ScreenOpt.THICK].dp
    val amp = screens.waveHeight.dp
    val cycle = phase(playing && amp.value > 0, screens[ScreenOpt.RATE]*12)
    val tint = LocalPaint.current?.get(PaintRole.TRACK) ?: sky
    val base = sub
    val show = screens[ScreenOpt.BUFFER] == 1
    val cap = if (screens[ScreenOpt.CAP] == 0) StrokeCap.Round else StrokeCap.Butt
    Canvas(Modifier.fillMaxWidth().height(32.dp)) {
        val mid = size.height / 2
        val w = size.width
        val stroke = thickness.toPx()
        val end = w * fraction.coerceIn(0f,1f)
        drawLine(base.copy(alpha=.24f),Offset(0f,mid),Offset(w,mid),stroke,cap)
        if (show) drawLine(base.copy(alpha=.44f),Offset(0f,mid),Offset(w*buffered.coerceIn(0f,1f),mid),stroke,cap)
        if (amp.value == 0f) drawLine(tint,Offset(0f,mid),Offset(end,mid),stroke,cap)
        else {
            val path = Path().apply {
                moveTo(0f,mid)
                for (i in 1..160) {
                    val x = i * end / 160
                    lineTo(x, mid + amp.toPx()*sin((x / 48.dp.toPx() - cycle)*2*PI).toFloat())
                }
            }
            drawPath(path,tint, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke,cap = cap))
        }
    }
}

// Animate the content, never the 48 dp hit target.
@Composable
internal fun PlayerButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
    heart: Boolean = false, liked: Boolean = false,
    content: @Composable () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val d = design
    val time = d.duration(if (heart) Param.HEART else Param.PRESS)
    val feedback = LocalHapticFeedback.current
    val scale by animateFloatAsState(
        when {
            time == 0 -> 1f
            pressed -> .8f
            heart && liked -> 1.16f
            else -> 1f
        },
        if (time == 0) snap() else spring(dampingRatio = 1f - d[Param.BOUNCE]*.007f,
            stiffness = 110000f / time), label = "player press")
    IconButton(onClick = {
        if (d[Param.HAPTIC] == 1) feedback.performHapticFeedback(HapticFeedbackType.LongPress)
        onClick()
    }, modifier = modifier, enabled = enabled, colors = colors, interactionSource = source) {
        Box(Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) { content() }
    }
}

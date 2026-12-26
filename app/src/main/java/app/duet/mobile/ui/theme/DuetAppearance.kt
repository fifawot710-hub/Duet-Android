package app.duet.mobile.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.duet.mobile.settings.Look

@Immutable
internal data class DuetColors(
    val background: Color, val surface: Color, val raised: Color,
    val text: Color, val muted: Color,
    val accent: Color, val onAccent: Color, val link: Color,
    val selected: Color, val error: Color,
    val yandex: Color, val vk: Color, val local: Color
)

internal val lightDuet = DuetColors(
    Color(0xFFF2F5FB), Color.White, Color(0xFFE7ECF5),
    Color(0xFF151B28), Color(0xFF4A556A),
    Color(0xFF075BC3), Color.White, Color(0xFF004DAD),
    Color(0xFFD8E7FF), Color(0xFFA2182D),
    Color(0xFF785000), Color(0xFF004DAD), Color(0xFF00604A)
)
internal val darkDuet = DuetColors(
    Color(0xFF0B0B0D), Color(0xFF151518), Color(0xFF1C1C21),
    Color(0xFFF4F4F6), Color(0xFFBCBCC5),
    Color(0xFF0A84FF), Color(0xFF0B0B0D), Color(0xFF96C5FF),
    Color(0xFF133258), Color(0xFFFFB4AB),
    gold, blue, mint
)
internal val midnight = darkDuet.copy(
    background = Color.Black, surface = Color.Black, raised = Color(0xFF111114),
    text = Color.White, selected = Color(0xFF071D36)
)
internal val classic = DuetColors(
    paper, panel, Color(0xFF242636), Color(0xFFF6F4FC), sub,
    sky, paper, sky, Color(0xFF302B48), Color(0xFFFFB4AB), gold, blue, mint
)

internal fun Look.colors(systemDark: Boolean) = when (resolve(systemDark)) {
    Look.LIGHT -> lightDuet
    Look.DARK -> darkDuet
    Look.MIDNIGHT -> midnight
    Look.CLASSIC -> classic
    Look.SYSTEM -> error("Unresolved brightness")
}

@Immutable
internal data class DuetMetrics(
    val gap: androidx.compose.ui.unit.Dp = 8.dp,
    val inset: androidx.compose.ui.unit.Dp = 16.dp,
    val icon: androidx.compose.ui.unit.Dp = 24.dp,
    val target: androidx.compose.ui.unit.Dp = 48.dp,
    val feedbackMs: Int = 160
)

internal val LocalDuetColors = staticCompositionLocalOf { classic }
internal val LocalDuetMetrics = staticCompositionLocalOf { DuetMetrics() }

private val duetType = Typography().let {
    it.copy(
        titleMedium = it.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
        bodyMedium = it.bodyMedium.copy(fontSize = 14.sp),
        headlineSmall = it.headlineSmall.copy(fontSize = 24.sp, fontWeight = FontWeight.Bold)
    )
}

@Composable
internal fun DuetAppearance(look: Look, content: @Composable () -> Unit) {
    val c = look.colors(isSystemInDarkTheme())
    val scheme = remember(c) {
        val base = if (c == lightDuet) lightColorScheme() else darkColorScheme()
        base.copy(
            primary = c.accent, onPrimary = c.onAccent,
            primaryContainer = c.selected, onPrimaryContainer = c.link,
            surface = c.surface, onSurface = c.text,
            surfaceVariant = c.raised, onSurfaceVariant = c.muted,
            surfaceContainer = c.raised, surfaceContainerHigh = c.raised,
            background = c.background, onBackground = c.text,
            error = c.error, outline = c.muted
        )
    }
    val shapes = remember(look) {
        if (look == Look.CLASSIC) Shapes(medium = rounded, large = rounded, extraLarge = rounded)
        else Shapes(medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(22.dp),
            extraLarge = RoundedCornerShape(30.dp))
    }
    CompositionLocalProvider(LocalDuetColors provides c) {
        MaterialExpressiveTheme(colorScheme = scheme, shapes = shapes, typography = duetType,
            motionScheme = MotionScheme.expressive(), content = content)
    }
}

// Until all legacy screens are role-based they retain exactly the 1.2 surface colors.
@Composable
internal fun LegacyDuetTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(primary = classic.accent, surface = classic.background,
            background = classic.background, onSurface = classic.text, surfaceVariant = classic.surface),
        content = content
    )
}

package app.duet.mobile.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import app.duet.mobile.settings.*
import app.duet.mobile.settings.PaintRole.*

internal data class EditorPalette(
    val colors: DuetColors,
    val paints: Map<PaintRole, Color>,
    val conflicts: Set<PaintRole>
) {
    operator fun get(role: PaintRole) = paints.getValue(role)
}

internal fun contrastOf(a: Color, b: Color): Float {
    val x = a.luminance()
    val y = b.luminance()
    return (maxOf(x,y) + .05f) / (minOf(x,y) + .05f)
}

internal fun ThemeDraft.palette(night: Boolean, wallpaper: Color? = null): EditorPalette {
    val oled = night && get(Param.MODE) == 3
    val original = when {
        oled -> midnight
        !night -> lightDuet
        preset == Look.CLASSIC -> classic
        else -> darkDuet
    }
    val raw = if (oled) dark - BG else if (night) dark else light
    val hasSeed = Param.SEED in values || get(Param.WALL) == 1 && wallpaper != null ||
        get(Param.SATURATION) != 100 || get(Param.WARMTH) != 0
    val input = wallpaper?.takeIf { get(Param.WALL) == 1 } ?: Color(0xff000000.toInt() or get(Param.SEED))
    val warmth = get(Param.WARMTH) / 250f
    val sat = get(Param.SATURATION) / 100f
    val mid = (input.red + input.green + input.blue) / 3
    fun channel(x: Float) = (mid + (x-mid)*sat).coerceIn(0f,1f)
    val seed = Color(channel(input.red + warmth),channel(input.green),channel(input.blue - warmth))
    val ink = if (night) Color.White else Color.Black
    val paints = mutableMapOf<PaintRole, Color>()
    val conflicts = mutableSetOf<PaintRole>()
    val strength = get(Param.CONTRAST)/100f
    val opacity = get(Param.OPACITY)/100f
    fun put(k: PaintRole, color: Color): Color {
        val result = raw[k]?.let { Color(0xff000000.toInt() or it) } ?: color
        paints[k] = result
        return result
    }
    fun fit(color: Color, backgrounds: List<Color>, limit: Float, target: Color): Color? =
        (0..32).asSequence().map { if (it == 0) color else lerp(color, target, it / 32f) }
            .firstOrNull { candidate -> backgrounds.all { contrastOf(candidate, it) >= limit } }
    fun foreground(k: PaintRole, color: Color, backgrounds: List<Color>, limit: Float = 4.5f): Color {
        val start = if (strength > 0) lerp(color, ink, strength * .7f) else color
        val safe = fit(start, backgrounds, limit, ink)
        val chosen = put(k, safe ?: ink)
        if (backgrounds.any { contrastOf(chosen, it) < limit }) conflicts += k
        return chosen
    }
    fun tone(color: Color, amount: Float) = if (hasSeed) lerp(color, seed, amount) else color
    val bg = put(BG, if (oled) Color.Black else tone(original.background, .035f))
    fun layer(k: PaintRole, color: Color) = if (raw.containsKey(k)) put(k, color)
        else put(k, if (opacity == 1f) color else lerp(bg, color, opacity))
    val surface = layer(SURFACE, tone(original.surface, .045f))
    val mini = layer(MINI, tone(original.raised, .085f))
    val nav = layer(NAV, surface)
    val menu = layer(MENU, surface)
    val current = layer(CURRENT, if (hasSeed) lerp(surface, seed, .17f) else original.selected)
    val layers = listOf(bg,surface,mini,nav,menu,current)
    val text = foreground(TEXT, original.text, layers)
    val muted = foreground(MUTED, original.muted, layers)
    val link = foreground(ACTIVE, if (hasSeed) seed else original.link, layers)
    foreground(IDLE, muted, layers, 3f)
    foreground(TRACK, link, layers, 3f)
    foreground(LIKE, link, layers, 3f)
    val button = foreground(BUTTON, if (hasSeed) seed else original.accent, listOf(bg, surface, mini), 4.5f)
    val onButton = put(ONBUTTON, if (contrastOf(original.onAccent, button) >= 4.5f) original.onAccent
        else if (contrastOf(Color.Black, button) >= 4.5f) Color.Black else Color.White)
    if (contrastOf(onButton, button) < 4.5f) conflicts += ONBUTTON
    val rows = listOf(surface, current)
    val c = original.copy(background = bg, surface = surface, raised = mini, selected = current,
        text = text, muted = muted, link = link, accent = button, onAccent = onButton,
        yandex = foreground(YA, original.yandex, rows), vk = foreground(VK, original.vk, rows),
        local = foreground(FILE, original.local, rows))
    return EditorPalette(c, paints, conflicts)
}

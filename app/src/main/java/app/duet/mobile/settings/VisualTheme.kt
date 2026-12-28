package app.duet.mobile.settings

import androidx.datastore.preferences.core.*
import app.duet.mobile.settings.Param.*

// New settings remain private unless explicitly reviewed.
internal val visualKeys = setOf(MODE, WALL, SEED, SATURATION, WARMTH, CONTRAST,
    FONT, TITLEFONT, ARTISTFONT, SIZE, WEIGHT, WIDTH, LINE, HEADING, TITLE, ARTIST,
    STYLE, FILL, STROKE, RADIUS, CARD, BUTTON, COVER, MINI, BAR, BORDER, SHADOW, OPACITY,
    ANIMATION, SPEED, BOUNCE, TRANSITION, ART, EXPAND, HEART, PRESS, LIST)

internal data class VisualTheme(val draft: ThemeDraft, val dynamic: Int = 0, val frozen: Int? = null) {
    init {
        require(dynamic in 0..2 && (frozen == null || dynamic != 0 && frozen in 0..0xffffff))
        require(draft.values.keys.all { it in visualKeys })
    }

    fun over(old: ThemeDraft) = draft.copy(values = old.values.filterKeys { it !in visualKeys } + draft.values)
    fun encode() = "DUET/1|$dynamic|" + (frozen ?: "-") + "|" + draft.encode()

    companion object {
        const val LIMIT = 5120
        fun from(d: ThemeDraft, screens: ScreenPrefs): VisualTheme {
            val mode = screens[ScreenOpt.DYNAMIC]
            return VisualTheme(d.copy(values = d.values.filterKeys { it in visualKeys }),
                mode, screens.frozen.takeIf { mode != 0 })
        }
        fun parse(raw: String): VisualTheme {
            require(raw.length <= LIMIT)
            val fields = raw.split('|', limit = 4)
            require(fields.size == 4 && fields[0] == "DUET/1")
            val result = VisualTheme(requireNotNull(ThemeDraft.decode(fields[3])),
                fields[1].toInt(), fields[2].takeUnless { it == "-" }?.toInt())
            require(raw == result.encode()) // duplicate fields, trailing content
            return result
        }
    }
}

internal fun ThemeDraft.accent(rgb: Int): ThemeDraft {
    val replace = setOf(PaintRole.ACTIVE, PaintRole.BUTTON, PaintRole.ONBUTTON, PaintRole.CURRENT,
        PaintRole.LIKE, PaintRole.TRACK)
    return copy(light = light - replace, dark = dark - replace,
        values = values - WALL - WARMTH - SATURATION + (SEED to rgb))
}

internal val gallery = linkedMapOf(
    "Duet" to VisualTheme(ThemeDraft()),
    "OLED" to VisualTheme(ThemeDraft(Look.MIDNIGHT)),
    "Pure Android" to VisualTheme(ThemeDraft(values = mapOf(WALL to 1, FONT to 0, STYLE to 1, RADIUS to 16))),
    "Expressive" to VisualTheme(ThemeDraft(values = mapOf(SEED to 0xa43fe7, ANIMATION to 3,
        BOUNCE to 65, WEIGHT to 525, RADIUS to 28, BUTTON to 36, COVER to 16, HEADING to 28))),
    "Ambient" to VisualTheme(ThemeDraft(Look.DARK, mapOf(RADIUS to 26, SHADOW to 4)), 1),
    "Minimal" to VisualTheme(ThemeDraft(values = mapOf(SEED to 0x008579, STYLE to 1, RADIUS to 10,
        WEIGHT to 400, ANIMATION to 1, HEADING to 21, LINE to 125))),
    "Glass" to VisualTheme(ThemeDraft(values = mapOf(SEED to 0x008fb4, OPACITY to 68,
        RADIUS to 30, BORDER to 1, SHADOW to 3))),
    "Monochrome" to VisualTheme(ThemeDraft(values = mapOf(SEED to 0x777777, SATURATION to 0,
        STYLE to 2, RADIUS to 6), light = mapOf(PaintRole.BG to 0xf6f6f6, PaintRole.SURFACE to 0xffffff,
        PaintRole.MINI to 0xe9e9e9), dark = mapOf(PaintRole.BG to 0x101010,
        PaintRole.SURFACE to 0x202020, PaintRole.MINI to 0x292929))),
    "Pastel" to VisualTheme(ThemeDraft(values = mapOf(SEED to 0xd777ab, RADIUS to 32, FONT to 4),
        light = mapOf(PaintRole.BG to 0xfff0f3), dark = mapOf(PaintRole.BG to 0x221822))),
    "Classic" to VisualTheme(ThemeDraft(Look.CLASSIC))
)

internal object ThemeShelf {
    val saved = stringSetPreferencesKey("visual_shelf_v1")
    val actions = intPreferencesKey("media_extras")
    val font = stringPreferencesKey("private_type")
    val image = stringPreferencesKey("private_backdrop")
    val previousColors = stringPreferencesKey("previous_dynamic")
    fun read(p: Preferences) = p[saved].orEmpty().mapNotNull { item ->
        runCatching { item.substringBefore('|') to VisualTheme.parse(item.substringAfter('|')) }.getOrNull()
    }.toMap()
    fun change(p: MutablePreferences, original: Map<String,VisualTheme>, old: String?,
               name: String?, value: VisualTheme?) {
        check(read(p) == original && p[saved].orEmpty().size == original.size)
        val next = original.toMutableMap()
        if (old != null) check(next.remove(old) != null)
        if (name != null) {
            require(name.isNotBlank() && name.length <= 40 && name.none { it == '|' || it.isISOControl() })
            require((gallery.keys + next.keys).none { it.equals(name,true) } && next.size < 60)
            next[name] = requireNotNull(value)
        }
        p[saved] = next.map { (k,v) -> "$k|" + v.encode() }.toSet()
    }

    fun apply(p: MutablePreferences, old: VisualTheme, next: VisualTheme) {
        val current = ThemeHistory.read(p)
        check(VisualTheme.from(current, ScreenPrefs.read(p)) == old)
        if (old == next) return
        ThemeHistory.commit(p, current, next.over(current), force = true)
        if (old.dynamic != next.dynamic || old.frozen != next.frozen) {
            p[previousColors] = old.encode()
            p[ScreenPrefs.key(ScreenOpt.DYNAMIC)] = next.dynamic
            if (next.frozen == null) p.remove(ScreenPrefs.freeze) else p[ScreenPrefs.freeze] = next.frozen
        }
    }
}

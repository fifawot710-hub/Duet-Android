package app.duet.mobile.settings

import androidx.datastore.preferences.core.*

internal enum class Param(val initial: Int, val min: Int, val max: Int, val group: Int) {
    MODE(0, 0, 3, 0),
    SCHEDULE(0, 0, 1, 0),
    DAY(480, 0, 1439, 0),
    NIGHT(1200, 0, 1439, 0),
    WALL(0, 0, 1, 0),
    SEED(0, 0, 16777215, 0),
    SATURATION(100, 0, 150, 0),
    WARMTH(0, -50, 50, 0),
    CONTRAST(0, 0, 100, 0),
    FONT(2, 0, 4, 1),
    TITLEFONT(-1, -1, 4, 1),
    ARTISTFONT(-1, -1, 4, 1),
    SIZE(100, 85, 140, 1),
    WEIGHT(450, 300, 700, 1),
    WIDTH(100, 75, 125, 1),
    LINE(135, 120, 180, 1),
    HEADING(24, 20, 34, 1),
    TITLE(16, 14, 24, 1),
    ARTIST(14, 12, 22, 1),
    SCROLL(0, 0, 1, 1),
    DELAY(1500, 0, 5000, 1),
    VELOCITY(35, 15, 100, 1),
    STYLE(0, 0, 2, 2),
    FILL(0, 0, 2, 2),
    STROKE(400, 100, 700, 2),
    ICON(24, 24, 36, 2),
    RADIUS(20, 0, 48, 3),
    CARD(-1, -1, 48, 3),
    BUTTON(-1, -1, 48, 3),
    COVER(-1, -1, 48, 3),
    MINI(-1, -1, 48, 3),
    BAR(-1, -1, 48, 3),
    GAP(8, 4, 20, 3),
    PADDING(10, 4, 20, 3),
    BORDER(0, 0, 4, 3),
    SHADOW(0, 0, 12, 3),
    OPACITY(100, 50, 100, 3),
    ANIMATION(2, 0, 3, 4),
    SPEED(100, 50, 200, 4),
    BOUNCE(30, 0, 100, 4),
    TRANSITION(1, 0, 1, 4),
    ART(1, 0, 1, 4),
    EXPAND(1, 0, 1, 4),
    HEART(1, 0, 1, 4),
    PRESS(1, 0, 1, 4),
    LIST(1, 0, 1, 4),
    HAPTIC(0, 0, 1, 4),
    SEEK(0, 0, 1, 4),
    ECONOMY(0, 0, 1, 4)
}

internal enum class PaintRole { BG, SURFACE, MENU, NAV, TEXT, MUTED, ACTIVE, IDLE, BUTTON, ONBUTTON, MINI, TRACK, LIKE, CURRENT, VK, YA, FILE }

internal data class ThemeDraft(
    val preset: Look = Look.SYSTEM,
    val values: Map<Param, Int> = emptyMap(),
    val light: Map<PaintRole, Int> = emptyMap(),
    val dark: Map<PaintRole, Int> = emptyMap()
) {
    operator fun get(p: Param): Int = values[p] ?: when (p) {
        Param.MODE -> when (preset) {
            Look.CLASSIC, Look.DARK -> 2
            Look.MIDNIGHT -> 3
            else -> preset.ordinal
        }
        Param.SEED -> if (preset == Look.CLASSIC) 0xb7adf9 else 0x0a84ff
        Param.FONT -> if (preset == Look.CLASSIC) 0 else p.initial
        else -> p.initial
    }

    fun edit(p: Param, n: Int?): ThemeDraft {
        require(n == null || n in p.min..p.max)
        return copy(values = if (n == null) values - p else values + (p to n))
    }
    // A quick change switches the base, not the user's per-mode overrides.
    val selectedBase: Look? get() = when {
        get(Param.SCHEDULE) == 1 -> null
        preset == Look.CLASSIC && get(Param.MODE) == 2 -> Look.CLASSIC
        else -> Look.entries[get(Param.MODE)]
    }

    fun quickBase(look: Look): ThemeDraft {
        if (selectedBase == look) return this
        return copy(preset = look, values = values - Param.MODE - Param.SCHEDULE)
    }

    // Player and lyrics override colors only, including when nested.
    fun screenColors(look: Look) = ThemeDraft(look,
        values.filterKeys { it.group != 0 } + (Param.FONT to get(Param.FONT)) +
            (Param.CONTRAST to get(Param.CONTRAST)))

    fun reset(group: Int) = copy(
        values = values.filterKeys { it.group != group },
        light = if (group == 0) emptyMap() else light,
        dark = if (group == 0) emptyMap() else dark
    )
    fun paint(night: Boolean, role: PaintRole, rgb: Int?): ThemeDraft {
        require(rgb == null || rgb in 0..0xffffff)
        val old = if (night) dark else light
        val next = if (rgb == null) old - role else old + (role to rgb)
        return if (night) copy(dark = next) else copy(light = next)
    }
    fun radius(key: Param) = get(key).takeIf { it >= 0 } ?: get(Param.RADIUS)
    fun night(system: Boolean, minute: Int): Boolean {
        if (get(Param.SCHEDULE) == 1) {
            val a = get(Param.NIGHT)
            val b = get(Param.DAY)
            return if (a < b) minute in a until b else minute >= a || minute < b
        }
        return when (get(Param.MODE)) { 0 -> system; 1 -> false; else -> true }
    }
    fun encode(): String = buildList {
        add("1:" + preset.name)
        values.forEach { (k,v) -> add("v" + k.name + ":" + v) }
        light.forEach { (k,v) -> add("l" + k.name + ":" + v) }
        dark.forEach { (k,v) -> add("d" + k.name + ":" + v) }
    }.joinToString(";")

    companion object {
        fun decode(raw: String?): ThemeDraft? = runCatching {
            require(raw != null && raw.length <= 5000 && raw.startsWith("1:"))
            val parts = raw.split(';')
            var result = ThemeDraft(Look.valueOf(parts.first().drop(2)))
            for (part in parts.drop(1)) {
                val key = part.substringBefore(':').drop(1)
                val n = part.substringAfter(':').toInt()
                result = when (part.first()) {
                    'v' -> result.edit(Param.valueOf(key), n)
                    'l', 'd' -> result.paint(part.first() == 'd', PaintRole.valueOf(key), n)
                    else -> error("Unknown option")
                }
            }
            result
        }.getOrNull()
    }
}

internal object ThemeHistory {
    private val current = stringPreferencesKey("design_current")
    private val previous = stringPreferencesKey("design_previous")
    fun read(p: Preferences) = ThemeDraft.decode(p[current]) ?:
        ThemeDraft(AppearancePrefs.preview(p) ?: AppearancePrefs.read(p).base)
    fun previous(p: Preferences) = ThemeDraft.decode(p[previous])
    fun commit(p: MutablePreferences, expected: ThemeDraft, next: ThemeDraft, force: Boolean = false) {
        check(p[current] == null || p[current]?.startsWith("1:") == true)
        check(read(p) == expected)
        if (!force && expected == next) return
        p.remove(ThemeShelf.previousColors)
        val raw = next.encode()
        require(ThemeDraft.decode(raw) == next)
        p[previous] = expected.encode()
        p[current] = raw
    }
}

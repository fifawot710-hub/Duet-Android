package app.duet.mobile.settings

import androidx.datastore.preferences.core.*
import app.duet.mobile.R

internal enum class ScreenOpt(val group: Int, val min: Int, val max: Int, val default: Int,
                              val label: Int, val choices: Int = 0) {
    DENSITY(0, 0, 4, 0, R.string.sc_density, R.string.sc_density_items),
    ART(0, 0, 1, 1, R.string.sc_art),
    SOURCE(0, 0, 2, 0, R.string.sc_source, R.string.sc_source_items),
    NUMBERS(0, 0, 1, 0, R.string.sc_numbers),
    SELECT(0, 0, 2, 0, R.string.sc_select, R.string.sc_select_items),
    FAST(0, 0, 1, 1, R.string.sc_fast),
    PIN(0, 0, 1, 1, R.string.sc_pin),
    GRID(0, 0, 1, 0, R.string.sc_grid),
    BAR_HEIGHT(1, 48, 96, 64, R.string.sc_bar_height),
    LABEL(1, 0, 2, 0, R.string.sc_label, R.string.sc_label_items),
    BAR(1, 0, 2, 0, R.string.sc_bar, R.string.sc_bar_items),
    MINI(2, 0, 3, 0, R.string.sc_mini, R.string.sc_mini_items),
    MINISTYLE(2, 0, 2, 0, R.string.sc_actions, R.string.sc_actions_items),
    THUMB(2, 0, 1, 1, R.string.sc_thumb),
    SEEK(2, 0, 2, 1, R.string.sc_seek, R.string.sc_seek_items),
    LAYOUT(3, 0, 5, 0, R.string.sc_layout, R.string.sc_layout_items),
    THEME(3, 0, 5, 0, R.string.sc_theme, R.string.sc_theme_items),
    DYNAMIC(3, 0, 2, 0, R.string.sc_dynamic, R.string.sc_dynamic_items),
    LOCK(3, 0, 1, 0, R.string.sc_lock),
    COVER(4, 0, 1, 1, R.string.sc_cover),
    SIZE(4, 35, 100, 86, R.string.sc_size),
    ROUND(4, 0, 2, 0, R.string.sc_round, R.string.sc_round_items),
    SPIN(4, 0, 12, 3, R.string.sc_spin),
    SHADOW(4, 0, 30, 4, R.string.sc_shadow),
    GLOW(4, 0, 100, 0, R.string.sc_glow),
    BACKDROP(4, 0, 0xffffff, 0x18263a, R.string.sc_backdrop),
    BG(4, 0, 5, 0, R.string.sc_bg, R.string.sc_bg_items),
    BLUR(4, 1, 50, 18, R.string.sc_blur),
    DIM(4, 0, 100, 65, R.string.sc_dim),
    SAT(4, 0, 200, 100, R.string.sc_sat),
    ALPHA(4, 0, 100, 70, R.string.sc_alpha),
    THICK(5, 2, 12, 5, R.string.sc_thick),
    KNOB(5, 8, 26, 16, R.string.sc_knob),
    LINE(5, 0, 1, 0, R.string.sc_line, R.string.sc_line_items),
    WAVE(5, 1, 10, 4, R.string.sc_wave),
    RATE(5, 0, 10, 3, R.string.sc_rate),
    BUFFER(5, 0, 1, 1, R.string.sc_buffer),
    LEFT(5, 0, 1, 0, R.string.sc_left),
    ACTIONS(6, 0, 2, 0, R.string.sc_actions, R.string.sc_actions_items),
    BUTTON(6, 24, 36, 26, R.string.sc_button),
    HEADER_UP(6, 0, 3, 0, R.string.sc_header_up, R.string.sc_header_items),
    HEADER_DOWN(6, 0, 3, 1, R.string.sc_header_down, R.string.sc_header_items),
    DOUBLE(6, 0, 3, 0, R.string.sc_double, R.string.sc_double_items),
    HOLD(6, 0, 3, 0, R.string.sc_hold, R.string.sc_hold_items),
    RIGHT(6, 0, 3, 0, R.string.sc_right, R.string.sc_right_items),
    LEFTROW(6, 0, 3, 0, R.string.sc_leftrow, R.string.sc_leftrow_items),
    LYRICS(7, 0, 5, 0, R.string.sc_lyrics, R.string.sc_lyrics_items),
    TEXT(7, 14, 36, 18, R.string.sc_text),
    SPACE(7, 0, 26, 8, R.string.sc_space),
    ALIGN(7, 0, 2, 0, R.string.sc_align, R.string.sc_align_items),
    FADE(7, 0, 1, 1, R.string.sc_fade),
    TIGHT(0, 0, 22, 7, R.string.sc_tight),
    TIME(0, 0, 1, 1, R.string.sc_time),
    PLAYING(0, 0, 1, 1, R.string.sc_playing),
    BOTTOM(2, 0, 1, 0, R.string.sc_bottom),
    SUBTITLE(2, 0, 1, 1, R.string.sc_subtitle),
    SWIPE(2, 0, 1, 1, R.string.sc_swipe),
    BACK(6, 0, 3, 0, R.string.sc_back, R.string.sc_back_items),
    NEXT(6, 0, 3, 0, R.string.sc_next, R.string.sc_next_items),
    WEIGHT(7, 300, 800, 500, R.string.sc_weight),
    LIT(7, 0, 1, 1, R.string.sc_lit),
    SOFT(7, 0, 5, 0, R.string.sc_soft),
    ARTBG(7, 0, 1, 0, R.string.sc_artbg),
    ANIM(7, 0, 1, 1, R.string.sc_anim),
    GLOWCOLOR(4, 0, 3, 0, R.string.sc_glowcolor, R.string.sc_glowcolor_items),
    CAP(5, 0, 1, 0, R.string.sc_cap, R.string.sc_cap_items),
    KNOBTYPE(5, 0, 2, 0, R.string.sc_knobtype, R.string.sc_knobtype_items)
}

internal enum class ControlSet(val count: Int, val required: Int, val visible: Int, val names: Int) {
    TABS(7, 3, 4, R.string.sc_tabs),
    TOOLS(9, -1, 6, R.string.sc_tools),
    TRANSPORT(5, 2, 5, R.string.sc_transport),
    MINI(3, 1, 2, R.string.sc_small);

    val key = stringPreferencesKey("screen_order_" + name)
    val ids get() = (0 until count).toList()
    fun read(raw: String?): ControlOrder {
        val defaults = if (this == MINI) listOf(1,2,0) else ids
        val order = raw?.substringBefore(':')?.split(',')?.mapNotNull { it.toIntOrNull() }
            ?.let { if (this == TOOLS && it.sorted() == (0..5).toList()) it + listOf(6,7,8) else it }
            ?.takeIf { it.sorted() == ids } ?: return ControlOrder(defaults, defaults.take(visible).toSet())
        val shown = raw.substringAfter(':',"").split(',').mapNotNull { it.toIntOrNull() }.filter { it in ids }
        return ControlOrder(order, (shown + required).filter { it in ids }.toSet())
    }
}

internal data class ControlOrder(val order: List<Int>, val shown: Set<Int>) {
    fun encode() = order.joinToString(",") + ":" + shown.joinToString(",")
    val active get() = order.filter { it in shown }
}
internal data class ScreenPrefs(
    val values: Map<ScreenOpt,Int> = emptyMap(),
    val controls: Map<ControlSet,ControlOrder> = emptyMap(),
    val frozen: Int? = null,
    val studio: Studio = Studio()
) {
    operator fun get(opt: ScreenOpt) = values[opt] ?: opt.default
    operator fun get(set: ControlSet) = controls[set] ?: set.read(null)
    val waveHeight get() = if (get(ScreenOpt.LINE) == 1) get(ScreenOpt.WAVE) else 0
    fun start(id: Int) = id.takeIf { it in get(ControlSet.TABS).shown } ?: get(ControlSet.TABS).active.first()
    companion object {
        val freeze = intPreferencesKey("screen_frozen_rgb")
        fun key(o: ScreenOpt) = intPreferencesKey("screen_opt_" + o.name)
        fun read(p: Preferences) = ScreenPrefs(ScreenOpt.entries.associateWith {
            // Before a4 amplitude zero meant a straight line. Keep old waves on upgrade.
            val saved = p[key(it)]
            if (it == ScreenOpt.LINE && saved == null && (p[key(ScreenOpt.WAVE)] ?: 0) in 1..10) 1
            else saved?.takeIf { v -> v in it.min..it.max } ?: it.default
        }, ControlSet.entries.associateWith { it.read(p[it.key]) }, p[freeze]?.takeIf { it in 0..0xffffff },
            Studio.read(p[Studio.key]))
    }
}

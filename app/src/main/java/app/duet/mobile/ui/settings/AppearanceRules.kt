package app.duet.mobile.ui.settings

import app.duet.mobile.R
import app.duet.mobile.settings.*
import app.duet.mobile.settings.ScreenOpt.*

// Reasons, not destructive resets. The same rules apply when opened from search.
internal fun ScreenPrefs.blocked(o: ScreenOpt, d: ThemeDraft): Int? {
    val layout = get(LAYOUT)
    val bg = get(BG)
    val economy = d[Param.ECONOMY] == 1
    val reduced = economy || d[Param.ANIMATION] == 0
    val image = bg == 2 || bg == 3 || (layout == 2 && bg == 0)
    return when {
        o == TIGHT && get(DENSITY) != 4 -> R.string.sc_need_manual
        o == BAR && get(MINI) == 3 -> R.string.sc_joined
        o == SUBTITLE && get(MINI) == 2 -> R.string.sc_compact
        o == BOTTOM && get(SEEK) == 0 -> R.string.sc_need_seek
        o == LOCK && get(DYNAMIC) == 0 -> R.string.sc_need_dynamic
        layout == 4 && o in listOf(DOUBLE,HOLD,BACK,NEXT,COVER,SIZE,ROUND,SPIN,SHADOW,GLOW,GLOWCOLOR,ACTIONS,BUTTON) -> R.string.sc_minimal
        get(COVER) == 0 && o in listOf(DOUBLE,HOLD,BACK,NEXT,SIZE,ROUND,SPIN,SHADOW,GLOW,GLOWCOLOR) -> R.string.sc_need_art
        o == SIZE && layout == 2 -> R.string.sc_immersive
        o == ROUND && layout == 3 -> R.string.sc_round_vinyl
        o == SPIN && layout != 3 -> R.string.sc_vinyl
        economy && o in listOf(SHADOW,GLOW,GLOWCOLOR,BLUR,SAT,SOFT) -> R.string.sc_saving
        o == GLOWCOLOR && get(GLOW) == 0 -> R.string.sc_need_glow
        o == BLUR && bg != 3 -> R.string.sc_need_blur
        o == SAT && !image -> R.string.sc_need_bg
        (o == DIM || o == ALPHA) && !image && bg != 1 -> R.string.sc_need_layer
        (o == WAVE || o == RATE) && get(LINE) == 0 -> R.string.sc_need_wave
        o in listOf(LIT,SOFT,ANIM) && get(FADE) == 0 -> R.string.sc_need_sync
        reduced && o in listOf(SPIN,RATE,ANIM) -> R.string.sc_reduced
        else -> null
    }
}

internal fun ThemeDraft.blocked(p: Param, sdk: Int): Int? {
    val reduced = get(Param.ANIMATION) == 0 || get(Param.ECONOMY) == 1
    return when {
        p == Param.WALL && sdk < 31 -> R.string.system_colors_hint
        (p == Param.DAY || p == Param.NIGHT) && get(Param.SCHEDULE) == 0 -> R.string.sc_need_schedule
        (p == Param.DELAY || p == Param.VELOCITY) && get(Param.SCROLL) == 0 -> R.string.sc_need_scroll
        p == Param.WIDTH && listOf(Param.FONT,Param.TITLEFONT,Param.ARTISTFONT).none { get(it) == 2 } -> R.string.sc_flex
        reduced && p in listOf(Param.DELAY,Param.VELOCITY,Param.SCROLL,Param.SPEED,Param.BOUNCE,
            Param.TRANSITION,Param.ART,Param.EXPAND,Param.HEART,Param.PRESS,Param.LIST) -> R.string.sc_reduced
        else -> null
    }
}

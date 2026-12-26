package app.duet.mobile.ui.settings

import app.duet.mobile.R
import app.duet.mobile.settings.Param
import app.duet.mobile.settings.PaintRole

internal val Param.label: Int get() = when (this) {
    Param.MODE -> R.string.opt_mode
    Param.SCHEDULE -> R.string.opt_schedule
    Param.DAY -> R.string.opt_day
    Param.NIGHT -> R.string.opt_night
    Param.WALL -> R.string.opt_wall
    Param.SEED -> R.string.opt_seed
    Param.SATURATION -> R.string.opt_saturation
    Param.WARMTH -> R.string.opt_warmth
    Param.CONTRAST -> R.string.opt_contrast
    Param.FONT -> R.string.opt_font
    Param.TITLEFONT -> R.string.opt_titlefont
    Param.ARTISTFONT -> R.string.opt_artistfont
    Param.SIZE -> R.string.opt_size
    Param.WEIGHT -> R.string.opt_weight
    Param.WIDTH -> R.string.opt_width
    Param.LINE -> R.string.opt_line
    Param.HEADING -> R.string.opt_heading
    Param.TITLE -> R.string.opt_title
    Param.ARTIST -> R.string.opt_artist
    Param.SCROLL -> R.string.opt_scroll
    Param.DELAY -> R.string.opt_delay
    Param.VELOCITY -> R.string.opt_velocity
    Param.STYLE -> R.string.opt_style
    Param.FILL -> R.string.opt_fill
    Param.STROKE -> R.string.opt_stroke
    Param.ICON -> R.string.opt_icon
    Param.RADIUS -> R.string.opt_radius
    Param.CARD -> R.string.opt_card
    Param.BUTTON -> R.string.opt_button
    Param.COVER -> R.string.opt_cover
    Param.MINI -> R.string.opt_mini
    Param.BAR -> R.string.opt_bar
    Param.GAP -> R.string.opt_gap
    Param.PADDING -> R.string.opt_padding
    Param.BORDER -> R.string.opt_border
    Param.SHADOW -> R.string.opt_shadow
    Param.OPACITY -> R.string.opt_opacity
    Param.ANIMATION -> R.string.opt_animation
    Param.SPEED -> R.string.opt_speed
    Param.BOUNCE -> R.string.opt_bounce
    Param.TRANSITION -> R.string.opt_transition
    Param.ART -> R.string.opt_art
    Param.EXPAND -> R.string.opt_expand
    Param.HEART -> R.string.opt_heart
    Param.PRESS -> R.string.opt_press
    Param.LIST -> R.string.opt_list
    Param.HAPTIC -> R.string.opt_haptic
    Param.SEEK -> R.string.opt_seek
    Param.ECONOMY -> R.string.opt_economy
}

internal val PaintRole.label: Int get() = when (this) {
    PaintRole.BG -> R.string.role_bg
    PaintRole.SURFACE -> R.string.role_surface
    PaintRole.MENU -> R.string.role_menu
    PaintRole.NAV -> R.string.role_nav
    PaintRole.TEXT -> R.string.role_text
    PaintRole.MUTED -> R.string.role_muted
    PaintRole.ACTIVE -> R.string.role_active
    PaintRole.IDLE -> R.string.role_idle
    PaintRole.BUTTON -> R.string.role_button
    PaintRole.ONBUTTON -> R.string.role_onbutton
    PaintRole.MINI -> R.string.role_mini
    PaintRole.TRACK -> R.string.role_track
    PaintRole.LIKE -> R.string.role_like
    PaintRole.CURRENT -> R.string.role_current
    PaintRole.VK -> R.string.role_vk
    PaintRole.YA -> R.string.role_ya
    PaintRole.FILE -> R.string.role_file
}

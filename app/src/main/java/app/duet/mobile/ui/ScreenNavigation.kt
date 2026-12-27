package app.duet.mobile.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.duet.mobile.R
import app.duet.mobile.settings.*
import app.duet.mobile.ui.player.PlayerIcons
import app.duet.mobile.ui.theme.*

@Composable
internal fun ScreenNavigation(tab: Int, section: Int, select: (Int) -> Unit) {
    val labels = listOf(stringResource(R.string.nav_wave), stringResource(R.string.nav_library),
        stringResource(R.string.nav_search), stringResource(R.string.nav_settings)) +
        stringResource(R.string.sc_tabs).split(',').drop(4)
    val icons = listOf(PlayerIcons.Wave, Icons.Default.Favorite, Icons.Default.Search, Icons.Default.Settings,
        PlayerIcons.QueueMusic, Icons.Default.DateRange, PlayerIcons.Download)
    val ids = screens[ControlSet.TABS].active
    val current = if (tab in listOf(1,4,5)) when {
        section == 1 && 4 in ids -> 4
        section == 2 && 5 in ids -> 5
        else -> 1
    } else tab
    val mode = screens[ScreenOpt.LABEL]
    val style = if (screens[ScreenOpt.MINI] == 3) 0 else screens[ScreenOpt.BAR]
    val decoration = if (style == 1) Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        .clip(RoundedCornerShape(design.radius(Param.BAR).dp)) else Modifier
    BoxWithConstraints(decoration.fillMaxWidth()) {
        val width = maxOf(maxWidth, (ids.size * if (mode == 2) 52 else 68).dp)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            NavigationBar(Modifier.width(width), containerColor = if (style == 2) paper else
                LocalPaint.current?.get(PaintRole.NAV) ?: panel, windowInsets = WindowInsets(0)) {
                ids.forEach { id ->
                    NavigationBarItem(selected = current == id, onClick = { select(id) },
                        icon = { Icon(icons[id], if (mode == 2 || (mode == 1 && current != id)) labels[id] else null) },
                        label = if (mode != 2) {{ Text(labels[id], maxLines = 1) }} else null,
                        alwaysShowLabel = mode == 0,
                        colors = NavigationBarItemDefaults.colors(indicatorColor = LocalDuetColors.current.selected,
                            selectedIconColor = sky, selectedTextColor = ink, unselectedTextColor = sub,
                            unselectedIconColor = LocalPaint.current?.get(PaintRole.IDLE) ?: sub))
                }
            }
        }
    }
}

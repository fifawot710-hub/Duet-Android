package app.duet.mobile.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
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
            val colors = LocalDuetColors.current
            val height = screens[ScreenOpt.BAR_HEIGHT].dp
            Row(Modifier.width(width).selectableGroup()
                .background(if (style == 2) paper else LocalPaint.current?.get(PaintRole.NAV) ?: panel)
                .height(IntrinsicSize.Min)) {
                ids.forEach { id ->
                    val selected = current == id
                    val showLabel = mode == 0 || mode == 1 && selected
                    Column(Modifier.weight(1f).heightIn(min = height).fillMaxHeight()
                        .selectable(selected, role = Role.Tab) { select(id) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        Box(Modifier.size(54.dp, 30.dp)
                            .background(if (selected) colors.selected else androidx.compose.ui.graphics.Color.Transparent,
                                RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                            Icon(icons[id], if (showLabel) null else labels[id],
                                tint = if (selected) sky else LocalPaint.current?.get(PaintRole.IDLE) ?: sub)
                        }
                        if (showLabel) Text(labels[id], maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelMedium, color = if (selected) ink else sub)
                    }
                }
            }
        }
    }
}

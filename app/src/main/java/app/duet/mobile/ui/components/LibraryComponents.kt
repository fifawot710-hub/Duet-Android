package app.duet.mobile.ui.components

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.ui.theme.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import app.duet.mobile.core.Source
import app.duet.mobile.ui.theme.gold
import app.duet.mobile.ui.theme.rounded
import app.duet.mobile.ui.theme.tint

@Composable internal fun BadgeIcon(s: Source, enabled: Boolean = true, label: String? = null) {
    val alpha = if (enabled) 1f else 0.35f
    Box(
        Modifier
            .size(43.dp)
            .background(s.tint.copy(alpha = if (enabled) .14f else .07f), RoundedCornerShape(14.dp))
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Text(if (s == Source.VK) "VK" else appText(R.string.msg_yandex_initial), color = s.tint.copy(alpha = alpha), fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

@Composable internal fun SyncWarning(message: String, retry: () -> Unit, accept: (() -> Unit)? = null) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .background(gold.copy(alpha = .09f), rounded)
            .padding(start = 12.dp, top = 8.dp, end = 6.dp, bottom = 4.dp)
    ) {
        Text(message, fontSize = 13.sp, lineHeight = 17.sp, color = gold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (accept != null) TextButton(onClick = accept) { Text(appText(R.string.msg_accept)) }
            TextButton(onClick = retry) { Text(appText(R.string.msg_retry)) }
        }
    }
}

@Composable
internal fun Modifier.trackCard(current: Boolean): Modifier {
    val mode = screens[app.duet.mobile.settings.ScreenOpt.SELECT]
    val edge = if (current && mode == 1) 2 else design[app.duet.mobile.settings.Param.BORDER]
    val inset = when (screens[app.duet.mobile.settings.ScreenOpt.DENSITY]) { 1 -> 2; 2 -> 14; 3 -> 0; 4 -> screens[app.duet.mobile.settings.ScreenOpt.TIGHT]; else -> 7 }
    return this.heightIn(min = 48.dp)
        .background(if (current && mode == 0) LocalDuetColors.current.selected else panel, rounded)
        .then(if (edge == 0) Modifier else Modifier.border(edge.dp, if (current) sky else sub, rounded))
        .padding(vertical = inset.dp, horizontal = (design[app.duet.mobile.settings.Param.PADDING] / 2).dp)
}

@Composable
internal fun TrackPrefix(source: Source, number: Int? = null) {
    if (number != null && screens[app.duet.mobile.settings.ScreenOpt.NUMBERS] == 1)
        Text(number.toString(), color = sub, style = MaterialTheme.typography.labelSmall)
    val badge = screens[app.duet.mobile.settings.ScreenOpt.SOURCE]
    if (badge == 1 || (badge == 0 && screens[app.duet.mobile.settings.ScreenOpt.ART] == 0))
        Text(source.label, Modifier.widthIn(max = 62.dp), maxLines = 1, color = source.tint,
            style = MaterialTheme.typography.labelSmall, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

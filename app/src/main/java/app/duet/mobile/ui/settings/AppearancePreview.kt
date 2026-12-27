package app.duet.mobile.ui.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.duet.mobile.R
import app.duet.mobile.settings.*
import app.duet.mobile.ui.player.PlayerIcons
import app.duet.mobile.ui.theme.*

private val Look.titleId get() = when (this) {
    Look.SYSTEM -> R.string.look_system
    Look.LIGHT -> R.string.look_light
    Look.DARK -> R.string.look_dark
    Look.MIDNIGHT -> R.string.midnight
    Look.CLASSIC -> R.string.classic
}

@Composable
internal fun AppearancePreview(settings: InterfaceSettings) {
    var edit by rememberSaveable { mutableStateOf<String?>(null) }
    val applied = settings.design
    Text(stringResource(R.string.editor_hint), color = LocalDuetColors.current.muted, style = MaterialTheme.typography.bodyMedium)
    Button(onClick = { edit = applied.encode() }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Icon(PlayerIcons.Palette, null)
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.customize))
    }
    ScreenEditor()
    Text(stringResource(R.string.preset_hint), style = MaterialTheme.typography.titleMedium)
    Options(Look.entries, applied.preset, { stringResource(it.titleId) }, {
        edit = ThemeDraft(it).encode()
    })
    if (applied != ThemeDraft(applied.preset)) {
        val dark = applied.isNight()
        val mode = when {
            dark && applied[Param.MODE] == 3 -> R.string.midnight
            dark -> R.string.look_dark
            else -> R.string.look_light
        }
        Text(stringResource(R.string.custom_design, stringResource(mode)),
            color = LocalDuetColors.current.muted, style = MaterialTheme.typography.bodyMedium)
    }
    DesignSample(applied)
    settings.previous?.let { old ->
        OutlinedButton(onClick = { edit = old.encode() }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.revert_design))
        }
    }
    edit?.let { raw ->
        CompositionLocalProvider(LocalDesign provides ThemeDraft(Look.CLASSIC), LocalDuetColors provides classic) {
            DuetAppearance(Look.CLASSIC, true, classic) { DesignEditor(raw, applied) { edit = null } }
        }
    }
    HorizontalDivider()
    Text(stringResource(R.string.language), style = MaterialTheme.typography.titleMedium)
    Options(AppLanguage.entries, settings.language, {
        stringResource(when (it) {
            AppLanguage.SYSTEM -> R.string.look_system
            AppLanguage.RUSSIAN -> R.string.language_ru
            AppLanguage.ENGLISH -> R.string.language_en
        })
    }, AppSettingsStore::setLanguage)
    Text(stringResource(R.string.language_info), color = LocalDuetColors.current.muted, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun <T> Options(
    values: List<T>, chosen: T, title: @Composable (T) -> String, onPick: (T) -> Unit
) {
    FlowRow(
        Modifier.fillMaxWidth().selectableGroup(),
        maxItemsInEachRow = if (LocalDensity.current.fontScale > 1.25f) 1 else 3,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        values.forEach { option ->
            val selected = option == chosen
            val radius by animateDpAsState(
                if (selected) 14.dp else 28.dp,
                tween(LocalDuetMetrics.current.feedbackMs), label = "choice"
            )
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(radius))
                    .background(if (selected) LocalDuetColors.current.accent else LocalDuetColors.current.surface)
                    .selectable(selected, role = Role.RadioButton) { onPick(option) }
                    .heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selected) {
                    Icon(Icons.Default.Check, null, tint = LocalDuetColors.current.onAccent)
                    Spacer(Modifier.width(4.dp))
                }
                Text(title(option), color = if (selected) LocalDuetColors.current.onAccent else LocalDuetColors.current.text,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
internal fun Artwork(index: Int, modifier: Modifier) {
    val tones = when (index) {
        0 -> listOf(Color(0xFF3953C5), Color(0xFF87D8FF), Color(0xFF142E67))
        1 -> listOf(Color(0xFFBE445B), Color(0xFFFFC078), Color(0xFF642842))
        else -> listOf(Color(0xFF103955), Color(0xFF71F0CD), Color(0xFF103C45))
    }
    Canvas(modifier) {
        val w = size.width
        drawRect(Brush.verticalGradient(tones.take(2)))
        drawCircle(Color(0xFFFFF3CE), w * .17f, Offset(w * (.7f - .17f * index), w * .36f))
        repeat(2) { layer ->
            val h = w * (.5f + .2f * layer)
            drawPath(Path().apply {
                moveTo(0f, h)
                cubicTo(w * .35f, h - w * .4f, w * .55f, h + w * .5f, w, h)
                lineTo(w, w); lineTo(0f, w); close()
            }, tones.last(), alpha = if (layer == 0) .55f else 1f)
        }
    }
}

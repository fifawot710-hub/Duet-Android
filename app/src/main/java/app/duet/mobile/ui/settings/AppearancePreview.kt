package app.duet.mobile.ui.settings

import app.duet.mobile.ui.components.controlledSliderState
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
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.duet.mobile.R
import app.duet.mobile.settings.*
import app.duet.mobile.ui.player.PlayerIcons
import app.duet.mobile.ui.theme.*
import kotlinx.coroutines.delay

private val Look.titleId get() = when (this) {
    Look.SYSTEM -> R.string.look_system
    Look.LIGHT -> R.string.look_light
    Look.DARK -> R.string.look_dark
    Look.MIDNIGHT -> R.string.midnight
    Look.CLASSIC -> R.string.classic
}

@Composable
internal fun AppearancePreview(settings: InterfaceSettings) {
    val look = settings.previewLook ?: settings.appearance.base
    var about by rememberSaveable { mutableStateOf(false) }
    Text(stringResource(R.string.look_info), color = classic.muted, style = MaterialTheme.typography.bodyMedium)
    Options(Look.entries, look, { stringResource(it.titleId) }, AppSettingsStore::setPreview)
    DuetAppearance(look) {
        SampleLibrary(look)
    }
    Button(onClick = { about = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Icon(PlayerIcons.Palette, null)
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.customize))
    }
    if (about) {
        AlertDialog(
            onDismissRequest = { about = false },
            title = { Text(stringResource(R.string.customize)) },
            text = { Text(stringResource(R.string.customize_info)) },
            confirmButton = { TextButton(onClick = { about = false }) { Text(stringResource(R.string.close)) } }
        )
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
    Text(stringResource(R.string.language_info), color = classic.muted, style = MaterialTheme.typography.bodyMedium)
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
                    .background(if (selected) classic.accent else classic.surface)
                    .selectable(selected, role = Role.RadioButton) { onPick(option) }
                    .heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selected) {
                    Icon(Icons.Default.Check, null, tint = classic.onAccent)
                    Spacer(Modifier.width(4.dp))
                }
                Text(title(option), color = if (selected) classic.onAccent else classic.text,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

private data class Sample(val title: Int, val artist: String, val source: Int, val duration: Int)
private val samples = listOf(
    Sample(R.string.sample_a, "Mira Vale", R.string.source_ya, 214),
    Sample(R.string.sample_b, "Northline", R.string.source_vk, 183),
    Sample(R.string.sample_c, "Arco Bay", R.string.source_local, 257)
)

@Composable
private fun sampleTime(seconds: Int) = stringResource(R.string.sample_time, seconds / 60, seconds % 60)

// No controller, audio, URLs or library access. All interactions stay within this card.
@Composable
private fun SampleLibrary(look: Look) {
    val c = LocalDuetColors.current
    val m = LocalDuetMetrics.current
    var index by rememberSaveable { mutableIntStateOf(0) }
    var seconds by rememberSaveable { mutableIntStateOf(68) }
    var playing by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var covers by rememberSaveable { mutableStateOf(true) }
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    val track = samples[index]
    LaunchedEffect(playing, index) {
        while (playing) {
            delay(1000)
            seconds = (seconds + 1) % track.duration
        }
    }
    val label = when (look) {
        Look.MIDNIGHT, Look.CLASSIC -> stringResource(look.titleId)
        else -> stringResource(R.string.duet_name) + " · " +
            stringResource(if (c == lightDuet) R.string.look_light else R.string.look_dark)
    }
    Surface(shape = MaterialTheme.shapes.extraLarge, color = c.background, contentColor = c.text) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(m.gap)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.look_preview, label), modifier = Modifier.weight(1f).padding(start = m.gap),
                    style = MaterialTheme.typography.labelLarge, color = c.link)
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Default.MoreVert, stringResource(R.string.sample_options))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.sample_covers)) },
                            trailingIcon = { Switch(checked = covers, onCheckedChange = null) },
                            onClick = { covers = !covers; menu = false }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.sample_filter)) },
                            onClick = { filter = filter.orEmpty(); menu = false }
                        )
                    }
                }
            }
            if (filter != null) {
                OutlinedTextField(
                    value = filter.orEmpty(), onValueChange = { filter = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.sample_filter)) },
                    trailingIcon = {
                        IconButton(onClick = { filter = null }) {
                            Icon(Icons.Default.Close, stringResource(R.string.close))
                        }
                    }
                )
            }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val query = filter.orEmpty().trim()
                var found = false
                samples.forEachIndexed { i, sample ->
                    val title = stringResource(sample.title)
                    if (!title.contains(query, true) && !sample.artist.contains(query, true)) return@forEachIndexed
                    found = true
                    val active = i == index
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                            .background(if (active) c.selected else c.surface)
                            .selectable(active, role = Role.RadioButton) {
                                if (index != i) { index = i; seconds = 0 }
                            }.padding(m.gap),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(m.gap)
                    ) {
                        if (covers) Artwork(i)
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.sample_source, sample.artist, stringResource(sample.source)),
                                style = MaterialTheme.typography.bodyMedium, color = c.muted)
                        }
                        if (active) Icon(Icons.Default.Check, null, tint = c.link, modifier = Modifier.size(m.icon))
                        else Text(sampleTime(sample.duration), color = c.muted, style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (!found) Text(stringResource(R.string.sample_empty), color = c.muted)
            }
            Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(c.raised)
                .padding(horizontal = m.inset, vertical = m.gap)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(m.gap)) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(track.title), maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium)
                        Text(track.artist, color = c.muted, style = MaterialTheme.typography.bodyMedium)
                    }
                    FilledIconButton(
                        onClick = { playing = !playing }, modifier = Modifier.size(m.target),
                        shape = if (playing) MaterialTheme.shapes.medium else CircleShape
                    ) {
                        Icon(if (playing) PlayerIcons.Pause else Icons.Default.PlayArrow,
                            stringResource(if (playing) R.string.sample_pause else R.string.sample_play))
                    }
                }
                val desc = stringResource(R.string.sample_progress)
                Slider(state = controlledSliderState(seconds.toFloat(), 0f..track.duration.toFloat()),
                    onValueChange = { seconds = it.toInt() },
                    colors = SliderDefaults.colors(thumbColor = c.link, activeTrackColor = c.link,
                        inactiveTrackColor = c.muted.copy(alpha = 0.35f)),
                    modifier = Modifier.semantics { contentDescription = desc })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(sampleTime(seconds), style = MaterialTheme.typography.labelMedium, color = c.muted)
                    Text(sampleTime(track.duration), style = MaterialTheme.typography.labelMedium, color = c.muted)
                }
            }
        }
    }
}

@Composable
private fun Artwork(index: Int) {
    val tones = when (index) {
        0 -> listOf(Color(0xFF3953C5), Color(0xFF87D8FF), Color(0xFF142E67))
        1 -> listOf(Color(0xFFBE445B), Color(0xFFFFC078), Color(0xFF642842))
        else -> listOf(Color(0xFF103955), Color(0xFF71F0CD), Color(0xFF103C45))
    }
    Canvas(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp))) {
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

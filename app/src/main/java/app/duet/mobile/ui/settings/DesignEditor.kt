package app.duet.mobile.ui.settings

import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.duet.mobile.R
import app.duet.mobile.settings.*
import app.duet.mobile.settings.Param.*
import app.duet.mobile.ui.components.controlledSliderState
import app.duet.mobile.ui.theme.*
import kotlinx.coroutines.*
import java.time.LocalTime
import kotlin.math.roundToInt

internal val sections = listOf(R.string.colors_group, R.string.fonts_group, R.string.icons_group,
    R.string.forms_group, R.string.motion_group)

@Composable
internal fun wallpaperSeed(): Color? {
    val context = LocalContext.current
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    return remember(context, config) {
        if (Build.VERSION.SDK_INT >= 31) dynamicLightColorScheme(context).primary else null
    }
}

@Composable
internal fun ThemeDraft.isNight(): Boolean {
    var minute by remember { mutableIntStateOf(LocalTime.now().toSecondOfDay() / 60) }
    if (get(SCHEDULE) == 1) LaunchedEffect(Unit) {
        while (true) {
            val now = LocalTime.now()
            minute = now.toSecondOfDay() / 60
            delay((60L - now.second) * 1000)
        }
    }
    return night(isSystemInDarkTheme(), minute)
}

@Composable
internal fun DesignEditor(initial: String, saved: ThemeDraft, target: Param? = null, role: PaintRole? = null, close: () -> Unit) {
    val saver = remember {
        androidx.compose.runtime.saveable.Saver<ThemeDraft,String>(
            save = { it.encode() }, restore = { ThemeDraft.decode(it) })
    }
    var draft by rememberSaveable(stateSaver = saver) { mutableStateOf(ThemeDraft.decode(initial) ?: saved) }
    val change: (ThemeDraft) -> Unit = { draft = it }
    var page by rememberSaveable { mutableIntStateOf(target?.group ?: -1) }
    val slide = remember(page) { mutableStateOf<Pair<Param,Int>?>(null) }
    var confirm by rememberSaveable { mutableIntStateOf(0) }
    var failure by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val night = draft.isNight()
    val wallpaper = wallpaperSeed()
    val conflict = remember(draft, night, wallpaper) {
        val both = draft[MODE] == 0 || draft[SCHEDULE] == 1
        val schemes = if (both) listOf(night, !night) else listOf(night)
        schemes.map { it to draft.palette(it, wallpaper).conflicts }.firstOrNull { it.second.isNotEmpty() }
    }
    val badTime = draft[SCHEDULE] == 1 && draft[DAY] == draft[NIGHT]
    fun leave() {
        if (!busy) {
            if (draft != saved) confirm = 1 else close()
        }
    }
    Dialog(onDismissRequest = { if (page >= 0) page = -1 else leave() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Surface(color = paper, contentColor = ink, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { if (page >= 0) page = -1 else leave() }) {
                        Icon(if (page >= 0) Icons.AutoMirrored.Filled.KeyboardArrowLeft else Icons.Default.Close,
                            stringResource(R.string.back_editor))
                    }
                    Text(stringResource(sections.getOrNull(page) ?: R.string.customize),
                        style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                }
                var visible by rememberSaveable { mutableStateOf(true) }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val pin = maxHeight >= 430.dp &&
                        androidx.compose.ui.platform.LocalDensity.current.fontScale < 1.4f && page >= 0
                    Column {
                        if (pin && visible) DraftPreview(draft, page, slide)
                        key(page) {
                            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (page < 0) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        sections.forEachIndexed { index, label ->
                                            FilledTonalButton(onClick = { page = index; visible = true },
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
                                                Text(stringResource(label))
                                            }
                                        }
                                    }
                                }
                                if (!pin && (visible || page < 0)) DraftPreview(draft, page, slide)
                                if (page >= 0) {
                                    TextButton(onClick = { visible = !visible }) {
                                        Text(stringResource(if (visible) R.string.hide_preview else R.string.show_preview))
                                    }
                                    Text(stringResource(R.string.sc_draft), color = sub, style = MaterialTheme.typography.bodySmall)
                                    EditorSection(page, draft, night, change, target, role, slide)
                                    OutlinedButton(onClick = { change(draft.reset(page)) }, modifier = Modifier.fillMaxWidth()) {
                                        Text(stringResource(R.string.reset_group))
                                    }
                                } else {
                                    Text(stringResource(R.string.editor_hint), color = sub)
                                    TextButton(onClick = { confirm = 2 }) { Text(stringResource(R.string.reset_all)) }
                                }
                            }
                        }
                    }
                }
                if (badTime) Text(stringResource(R.string.bad_time), color = alertInk)
                if (conflict != null) {
                    val scheme = stringResource(if (conflict.first) R.string.look_dark else R.string.look_light)
                    val role = stringResource(conflict.second.first().label)
                    Text(stringResource(R.string.low_contrast, "$scheme · $role"), color = alertInk,
                        style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        var fix = draft
                        for (dark in listOf(false, true)) {
                            val bad = fix.palette(dark, wallpaper).conflicts
                            if (bad.isEmpty()) continue
                            for (key in bad) fix = fix.paint(dark, key, null)
                            if (fix.palette(dark, wallpaper).conflicts.isNotEmpty())
                                fix = if (dark) fix.copy(dark = emptyMap()) else fix.copy(light = emptyMap())
                        }
                        change(fix)
                    }) { Text(stringResource(R.string.repair)) }
                }
                if (failure) Text(stringResource(R.string.not_saved), color = alertInk)
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = ::leave, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.discard))
                    }
                    Button(enabled = !busy && !badTime && conflict == null,
                        modifier = Modifier.weight(1f), onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    AppSettingsStore.applyDesign(saved, draft)
                                    if (page >= 0) page = -1 else close()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) { failure = true }
                                finally { busy = false }
                            }
                        }) { Text(stringResource(R.string.apply_design)) }
                }
            }
        }
        if (confirm != 0) AlertDialog(
            onDismissRequest = { confirm = 0 },
            title = { Text(stringResource(if (confirm == 1) R.string.discard_title else R.string.reset_question)) },
            confirmButton = {
                TextButton(onClick = {
                    if (confirm == 1) close() else change(ThemeDraft())
                    confirm = 0
                }) { Text(stringResource(if (confirm == 1) R.string.discard else R.string.erase)) }
            },
            dismissButton = { TextButton(onClick = { confirm = 0 }) { Text(stringResource(R.string.keep_editing)) } }
        )
    }
}

internal fun roundedSetting(raw: Float, range: IntRange, step: Int): Int =
    (range.first + ((raw - range.first) / step).roundToInt() * step).coerceIn(range)

// A float follows the pointer. Only the displayed number and final result are quantized.
// No animation clock or polling; the rest of the form never observes raw drag positions.
@Composable
internal fun ValueRow(title: String, value: Int, range: IntRange, step: Int = 1,
                      reset: (() -> Unit)? = null, preview: ((Int?) -> Unit)? = null,
                      change: (Int) -> Unit) {
    var drag by remember(range, step) { mutableStateOf<Float?>(null) }
    val raw = drag ?: value.toFloat()
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(roundedSetting(raw,range,step).toString(), color = sky)
            if (reset != null) ResetButton(title, reset)
        }
        Slider(state = controlledSliderState(raw, range.first.toFloat()..range.last.toFloat()),
            onValueChange = {
                drag = it
                preview?.invoke(roundedSetting(it,range,step))
            },
            onValueChangeFinished = {
                drag?.let { change(roundedSetting(it,range,step)) }
                drag = null
                preview?.invoke(null)
            },
            modifier = Modifier.semantics { contentDescription = title })
    }
}

@Composable
private fun DraftPreview(d: ThemeDraft, section: Int, slide: State<Pair<Param, Int>?>) {
    val partial = slide.value
    DesignSample(if (partial == null) d else d.edit(partial.first,partial.second), section)
}

@Composable
internal fun ResetButton(title: String, reset: () -> Unit) {
    IconButton(onClick = reset) {
        Icon(Icons.Default.Refresh, stringResource(R.string.reset_one, title), tint = sub)
    }
}

@Composable
private fun EditorSection(group: Int, d: ThemeDraft, night: Boolean, change: (ThemeDraft) -> Unit, target: Param?, role: PaintRole?, slide: MutableState<Pair<Param,Int>?>) {

    val context = LocalContext.current
    if (group == 2) Text(stringResource(R.string.sc_icons_hint), color = sub)
    if (group == 3) Text(stringResource(R.string.sc_shapes_hint), color = sub)
    for (p in Param.entries.filter { it.group == group && it != SEED }
        .sortedBy { if (it == target) 0 else if (it == MODE) 1 else 2 }) {
        val reason = d.blocked(p, Build.VERSION.SDK_INT)
        if (reason != null) {
            if (target == p || p == WIDTH || (reason == R.string.sc_reduced && (p == SCROLL || p == SPEED))) {
                Text(stringResource(p.label) + " · " + stringResource(reason), color = sub)
            }
            continue
        }
        val name = (if (p == target) "→ " else "") + stringResource(p.label)
        if (p == MODE && d[SCHEDULE] == 1) Text(stringResource(R.string.sc_schedule_hint), color = sub)
        val set: (Int) -> Unit = {
            val next = d.edit(p,it)
            change(if (p == MODE) next.edit(SCHEDULE,0) else next)
        }
        val reset: () -> Unit = { change(d.edit(p, null)) }
        val options = when (p) {
            MODE -> listOf(R.string.look_system, R.string.look_light, R.string.look_dark, R.string.midnight).map { stringResource(it) }
            FONT, TITLEFONT, ARTISTFONT -> listOfNotNull(
                if (p != FONT) stringResource(R.string.default_value) else null,
                stringResource(R.string.default_type), "Roboto", "Roboto Flex", "Inter", "Manrope")
            STYLE -> listOf("Rounded", "Outlined", "Sharp")
            FILL -> listOf(R.string.only_active, R.string.always, R.string.never).map { stringResource(it) }
            ANIMATION -> listOf(stringResource(R.string.motion_off), stringResource(R.string.motion_min),
                stringResource(R.string.motion_std), "Expressive")
            else -> null
        }
        when {
            options != null -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f))
                    ResetButton(name, reset)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    options.forEachIndexed { index, label ->
                        val v = index + p.min
                        FilterChip(selected = d[p] == v && (p != MODE || d[SCHEDULE] == 0), onClick = { set(v) }, label = { Text(label) },
                            leadingIcon = if (d[p] == v && (p != MODE || d[SCHEDULE] == 0)) {{ Icon(Icons.Default.Check, null) }} else null)
                    }
                }
            }
            p == DAY || p == NIGHT -> Row(verticalAlignment = Alignment.CenterVertically) {
                val n = d[p]
                Text(name, Modifier.weight(1f))
                OutlinedButton(onClick = {
                    android.app.TimePickerDialog(context, { _, h, m -> set(h * 60 + m) }, n/60, n%60, true).show()
                }) { Text("%02d:%02d".format(n/60,n%60)) }
                ResetButton(name, reset)
            }
            p.max == 1 -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f))
                Switch(checked = d[p] == 1, onCheckedChange = { set(if (it) 1 else 0) },
                    modifier = Modifier.semantics { contentDescription = name })
                ResetButton(name, reset)
            }
            else -> ValueRow(if (d[p] == -1) name + " · " + stringResource(R.string.default_value) else name,
                if (d[p] == -1) d[RADIUS] else d[p], maxOf(0,p.min)..p.max,
                when (p) { STROKE -> 100; WEIGHT -> 50; DELAY -> 250; else -> 1 }, reset, { n -> slide.value = n?.let { p to it } }, set)
        }
        if (p == MODE) ColorTools(d, night, change, target == SEED, role)
    }

    if (group == 4) Text(stringResource(R.string.haptic_hint), color = sub)
}

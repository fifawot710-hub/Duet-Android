package app.duet.mobile.ui.settings


import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.duet.mobile.R
import app.duet.mobile.settings.*
import app.duet.mobile.ui.theme.*

internal const val progressAliases = "шкала времени перемотка песни ползунок трека полоса прогресса timeline progress seek bar slider"

internal fun settingsMatch(query: String, vararg labels: String): Boolean {
    val text = labels.joinToString(" ").lowercase().replace('ё','е')
    return query.lowercase().replace('ё','е').split(" ").all { part -> part in text }
}

@Composable
internal fun ScreenEditor(
    global: ((SettingsSection,String) -> Unit)? = null,
    diagnostics: Boolean = false,
    results: MutableState<String>? = null,
    reopen: MutableState<Boolean>? = null,
    searchOnly: Boolean = false
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val localQuery = rememberSaveable { mutableStateOf("") }
    var query by (results ?: localQuery)
    LaunchedEffect(Unit) {
        if (reopen?.value == true) { open = true; reopen.value = false }
    }
    var page by rememberSaveable { mutableIntStateOf(-1) }
    var focus by rememberSaveable { mutableStateOf("") }
    var studioOpen by rememberSaveable { mutableStateOf(false) }
    var advanced by rememberSaveable { mutableStateOf<String?>(null) }
    val heading = stringResource(when {
        searchOnly -> R.string.sc_search_design
        global != null -> R.string.sc_find
        else -> R.string.sc_sections
    })
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Icon(if (searchOnly || global != null) Icons.Default.Search else app.duet.mobile.ui.player.PlayerIcons.Tune, null)
        Spacer(Modifier.width(10.dp))
        Text(heading)
    }
    if (!open) return
    val groups = stringResource(R.string.sc_groups).split(',')
    val current = androidx.compose.ui.platform.LocalResources.current.configuration.locales[0].language
    val other = languageResources(if (current == "en") AppLanguage.RUSSIAN else AppLanguage.ENGLISH)
    val otherGroups = remember(other) { other.getString(R.string.sc_groups).split(',') }
    val ui by AppSettingsStore.interfaceSettings.collectAsStateWithLifecycle()
    fun back() {
        if (page >= 0) { page = -1; focus = "" } else open = false
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = paper, contentColor = ink, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = ::back) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.back_editor)) }
                    Text(groups.getOrNull(page) ?: heading, style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f))
                }
                val target = remember(page,focus) { mutableStateOf(ScreenOpt.entries.find { it.name == focus }) }
                var showPreview by rememberSaveable { mutableStateOf(false) }
                val slide = remember(page) { mutableStateOf<Pair<ScreenOpt,Int>?>(null) }
                if (page >= 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val previewLabel = stringResource(R.string.sc_preview)
                        Column(Modifier.weight(1f)) {
                            Text(previewLabel)
                            Text(stringResource(R.string.sc_instant), color = sub, style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(showPreview, { showPreview = it }, Modifier.semantics { contentDescription = previewLabel })
                    }
                    if (showPreview) ScreenPreview(page,slide,target)
                }
                if (page < 0 && (searchOnly || global != null)) OutlinedTextField(query, { query = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = rounded,
                    label = { Text(heading) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                        Icon(Icons.Default.Close, stringResource(R.string.close)) } })
                CompositionLocalProvider(LocalScreenSlide provides slide, LocalSampleTarget provides target) {
                    key(page) {
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (page >= 0) {
                                val hint = when (page) {
                                    2 -> R.string.sc_mini_hint
                                    3 -> if (screens.frozen != null) R.string.sc_frozen else R.string.sc_lock_hint
                                    5 -> R.string.sc_wave_hint
                                    6 -> R.string.sc_tools_hint
                                    7 -> R.string.sc_sync_hint
                                    else -> null
                                }
                                if (hint != null) Text(stringResource(hint), color = sub)
                                if (page == 3 || page == 4 || page == 6) {
                                    if (screens.studio.free) Text(stringResource(R.string.st_override),color = sub)
                                    TextButton({ studioOpen = true }) { Text(stringResource(R.string.st_editor)) }
                                }
                                val control = when(page) { 1 -> ControlSet.TABS; 2 -> ControlSet.MINI; 6 -> ControlSet.TOOLS; else -> null }
                                if (page == 6 && focus.isEmpty()) {
                                    Text(stringResource(R.string.playback),style = MaterialTheme.typography.titleMedium)
                                    OrderEditor(ControlSet.TRANSPORT)
                                    Text(stringResource(R.string.sc_quick_row),style = MaterialTheme.typography.titleMedium)
                                }
                                if (control != null && focus.isEmpty()) OrderEditor(control)
                                ScreenOpt.entries.filter { it.group == page }.sortedBy { it.name != focus }.forEach { o ->
                                    Column(Modifier.fillMaxWidth().background(if (o.name == focus) LocalDuetColors.current.selected else panel, rounded)
                                        .padding(horizontal = 14.dp, vertical = 10.dp)) {
                                        key(o) { ScreenValue(o) }
                                    }
                                }
                                if (control != null && focus.isNotEmpty()) {
                                    if (page == 6) {
                                        Text(stringResource(R.string.playback),style = MaterialTheme.typography.titleMedium)
                                        OrderEditor(ControlSet.TRANSPORT)
                                        Text(stringResource(R.string.sc_quick_row),style = MaterialTheme.typography.titleMedium)
                                    }
                                    OrderEditor(control)
                                }
                                if (page == 3 && screens.frozen != null) OutlinedButton(onClick = { AppSettingsStore.freeze(null) }) {
                                    Text(stringResource(R.string.sc_auto))
                                }
                                OutlinedButton(onClick = { AppSettingsStore.resetScreen(page) }) { Text(stringResource(R.string.sc_reset)) }
                            } else {
                                var found = false
                                val studioLabel = stringResource(R.string.st_editor)
                                if (settingsMatch(query,studioLabel,other.getString(R.string.st_editor),
                                        "конструктор плеера кнопки блоки свободный расположение сетка иконки player layout free grid buttons icons")) {
                                    Button(onClick = { studioOpen = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                                        Text(studioLabel)
                                    }
                                    found = true
                                }
                                groups.forEachIndexed { index, title ->
                                    val names = when(index) { 1 -> R.string.sc_tabs; 2 -> R.string.sc_small; 6 -> R.string.sc_tools; else -> null }
                                    if (settingsMatch(query, title, otherGroups[index],
                                            if (index == 5) progressAliases else "",
                                            names?.let { stringResource(it) + " " + other.getString(it) }.orEmpty(),
                                            if (index == 1) stringResource(R.string.sc_start) + " " + other.getString(R.string.sc_start) else "",
                                            if (index == 6) stringResource(R.string.sc_transport) + " " + other.getString(R.string.sc_transport) else "")) {
                                        ResultRow(title) { page = index }
                                        found = true
                                    }
                                }
                                if (query.isNotBlank()) {
                                    ScreenOpt.entries.forEach { o ->
                                        val label = stringResource(o.label)
                                        if (settingsMatch(query,label,other.getString(o.label),o.name,
                                                when (o) {
                                                    ScreenOpt.THEME -> "тема плеера player theme midnight олед"
                                                    ScreenOpt.LYRICS -> "тема текста lyrics theme midnight олед"
                                                    ScreenOpt.THICK -> "толщина линии шкалы progress thickness"
                                                    ScreenOpt.LINE -> "шкала времени полоса прогресса вид линии волна wave timeline"
                                                    ScreenOpt.KNOB -> "ползунок песни бегунок thumb slider"
                                                    ScreenOpt.BUFFER -> "буферизация буфер buffer"
                                                    ScreenOpt.FAST -> "крутилка ползунок прокрутка scroll slider"
                                                    ScreenOpt.BAR_HEIGHT -> "высота нижней панели навигации bottom navigation height"
                                                    else -> ""
                                                },
                                                o.choices.takeIf { it != 0 }?.let { stringResource(it) + " " + other.getString(it) }.orEmpty())) {
                                            ResultRow(label + " · " + groups[o.group]) { focus = o.name; page = o.group }
                                            found = true
                                        }
                                    }
                                    PaintRole.entries.forEach { role ->
                                        val label = stringResource(role.label)
                                        if (settingsMatch(query,label,other.getString(role.label),"цвет color",
                                                if (role == PaintRole.TRACK) "прогресса progress" else "")) {
                                            ResultRow(label + " · " + stringResource(R.string.custom_roles)) { advanced = "role:" + role.name }
                                            found = true
                                        }
                                    }
                                    Param.entries.forEach { p ->
                                        val label = stringResource(p.label)
                                        val group = stringResource(sections[p.group])
                                        if (settingsMatch(query,label,other.getString(p.label),group,other.getString(sections[p.group]),p.name,
                                                when (p) {
                                                    Param.MODE -> "OLED олед Midnight"
                                                    Param.HEADING -> "заголовок плеера"
                                                    Param.SCROLL -> "бегущая строка marquee"
                                                    Param.GAP -> "интервалы"
                                                    else -> ""
                                                })) {
                                            ResultRow(label + " · " + group) { advanced = p.name }
                                            found = true
                                        }
                                    }
                                    if (global != null) SettingsSection.entries.forEach { entry ->
                                        if (entry == SettingsSection.DIAGNOSTICS && !diagnostics) return@forEach
                                        val label = stringResource(entry.titleId)
                                        val synonyms = when(entry) {
                                            SettingsSection.ACCOUNTS -> "вход яндекс vk yandex login"
                                            SettingsSection.STATS -> "прослушивания история время топ исполнители песни статистика listening stats artists tracks history"
                                            SettingsSection.OFFLINE -> "загрузки файлы папки offline downloads files"
                                            SettingsSection.APPEARANCE -> "тема язык дизайн language theme"
                                            else -> entry.name
                                        }
                                        for (card in settingCards.filter { it.section == entry }) {
                                            val title = stringResource(card.titleId)
                                            if (settingsMatch(query, title, other.getString(card.titleId), card.aliases)) {
                                                ResultRow("$label · $title") {
                                                    global(entry, title)
                                                }
                                                found = true
                                            }
                                        }
                                        if (settingsMatch(query,label,other.getString(entry.titleId),synonyms)) {
                                            ResultRow(label) { open = false; global(entry,"") }
                                            found = true
                                        }
                                    }
                                }
                                if (!found) Text(stringResource(R.string.sc_empty))
                            }
                        }
                    }
                }
            }
        }
        if (studioOpen) PlayerStudio(ui.screens) { studioOpen = false }
        advanced?.let { name ->
            val role = if (name.startsWith("role:")) PaintRole.valueOf(name.substringAfter(':')) else null
            DesignEditor(ui.design.encode(),ui.design,if (role == null) Param.valueOf(name) else Param.MODE,role) { advanced = null }
        }
    }
}

@Composable
private fun ResultRow(text: String, click: () -> Unit) {
    Surface(onClick = click, shape = rounded, color = panel, contentColor = ink, modifier = Modifier.fillMaxWidth()) {
        Text(text,Modifier.heightIn(min = 48.dp).padding(16.dp))
    }
}

@Composable
private fun ScreenValue(o: ScreenOpt) {
    val name = stringResource(o.label)
    val reason = screens.blocked(o,design)
    if (reason != null) {
        Text(name)
        Text(stringResource(reason), style = MaterialTheme.typography.bodySmall, color = sub)
        return
    }
    val value = screens[o]
    val target = LocalSampleTarget.current
    fun set(v: Int) {
        target?.value = o
        AppSettingsStore.screen(o,v)
    }
    if (o == ScreenOpt.SOURCE && screens[ScreenOpt.ART] == 0)
        Text(stringResource(R.string.sc_badge_hint), color = sub, style = MaterialTheme.typography.bodySmall)
    if (o == ScreenOpt.BACKDROP) {
        var open by rememberSaveable { mutableStateOf(false) }
        ColorRow(name, value, { open = true }, { set(o.default) })
        if (open) ColorPicker(name, value, { open = false }) {
            set(it)
            AppSettingsStore.screen(ScreenOpt.BG, 5)
            open = false
        }
    } else if (o.choices != 0) {
        Text(name)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val choices = stringResource(o.choices).split(',')
            val inherited = when (o) {
                ScreenOpt.RIGHT, ScreenOpt.LEFTROW, ScreenOpt.BACK, ScreenOpt.NEXT -> {
                    val app by AppSettingsStore.state.collectAsStateWithLifecycle()
                    when (o) {
                        ScreenOpt.RIGHT -> if (app.swipeListRightPlayNext) 2 else 1
                        ScreenOpt.LEFTROW -> if (app.swipeListLeftAddEnd) 3 else 1
                        ScreenOpt.BACK -> if (app.swipeCoverPrev) 2 else 1
                        else -> if (app.swipeCoverNext) 3 else 1
                    }
                }
                else -> null
            }
            choices.forEachIndexed { id, item ->
                val label = if (id == 0 && inherited != null) "$item: " + choices[inherited] else item
                FilterChip(value == id, { set(id) }, label = { Text(label) })
            }
        }
    } else if (o.max == 1) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f))
            Switch(value == 1, { set(if (it) 1 else 0) }, Modifier.semantics { contentDescription = name })
        }
    } else {
        // The serialized DataStore writer can take several frames to confirm the new value.
        var pending by remember(o) { mutableStateOf<Int?>(null) }
        val slide = LocalScreenSlide.current
        LaunchedEffect(pending, value) {
            if (pending != null) {
                if (pending != value) kotlinx.coroutines.delay(3000) // also recover from failed writes
                if (slide != null && slide.value == (o to pending)) slide.value = null
                pending = null
            }
        }
        DisposableEffect(o) {
            onDispose { if (slide?.value?.first == o) slide.value = null }
        }
        ValueRow(name, pending ?: value, o.min..o.max, preview = { n ->
            if (n != null) {
                target?.value = o
                slide?.value = o to n
            }
            else if (pending == null) slide?.value = null
        }) { v ->
            pending = v
            set(v)
        }

    }
}

@Composable
internal fun OrderEditor(set: ControlSet, update: ((ControlOrder) -> Unit)? = null) {
    val data = screens[set]
    val names = stringResource(set.names).split(',')
    fun save(order: ControlOrder) = update?.invoke(order) ?: AppSettingsStore.controls(set,order)
    data.order.forEachIndexed { idx,id ->
        var distance by remember(set,id) { mutableFloatStateOf(0f) }
        val hint = stringResource(R.string.sc_move)
        Row(Modifier.zIndex(if (distance == 0f) 0f else 1f)
            .graphicsLayer { translationY = distance }
            .background(if (distance == 0f) paper else raised, rounded),verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Menu, hint,Modifier.size(48.dp).pointerInput(set,data,id) {
                detectDragGesturesAfterLongPress(
                    onDragCancel = { distance = 0f },
                    onDragEnd = {
                        val dest = (idx + (distance / 58.dp.toPx()).roundToInt()).coerceIn(data.order.indices)
                        if (dest != idx) save(data.copy(order = data.order.toMutableList().apply { add(dest,removeAt(idx)) }))
                        distance = 0f
                    }
                ) { change, delta -> change.consume(); distance += delta.y }
            }.padding(12.dp), tint = sub)
            Checkbox(id in data.shown, { checked ->
                save(data.copy(shown = if (checked) data.shown + id else data.shown - id))
            }, enabled = id != set.required, modifier = Modifier.semantics { contentDescription = names[id] })
            Text(names[id],Modifier.weight(1f))
            for (step in listOf(-1,1)) {
                IconButton(enabled = idx+step in data.order.indices, onClick = {
                    save(data.copy(order = data.order.toMutableList().apply { add(idx+step,removeAt(idx)) }))
                }) {
                    Icon(if (step < 0) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        stringResource(if (step < 0) R.string.sc_up else R.string.sc_down) + " " + names[id])
                }
            }
        }
    }
    if (set == ControlSet.TABS) {
        val settings by AppSettingsStore.state.collectAsStateWithLifecycle()
        Text(stringResource(R.string.sc_start))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            data.active.forEach { id ->
                FilterChip(screens.start(settings.startTab.index) == id,
                    { AppSettingsStore.setStartTab(StartTab.entries.first { it.index == id }) }, label = { Text(names[id]) })
            }
        }
    }
}

private data class SettingCard(val section: SettingsSection, val titleId: Int, val aliases: String)
private val settingCards = listOf(
    SettingCard(SettingsSection.APP, R.string.msg_interface, "Interface|startup tab notifications запуск старт вкладка уведомления"),
    SettingCard(SettingsSection.APP, R.string.msg_gestures, "Gestures|swipe обложка"),
    SettingCard(SettingsSection.APP, R.string.msg_uncensored_yandex_tracks, "Yandex explicit tracks|uncensor"),
    SettingCard(SettingsSection.APP, R.string.msg_sync, "Sync|refresh обновление"),
    SettingCard(SettingsSection.APP, R.string.msg_storage_and_cache, "Cache|memory"),
    SettingCard(SettingsSection.APP, R.string.msg_updates_and_about, "App updates|version версия"),
    SettingCard(SettingsSection.PLAYBACK, R.string.msg_audio_quality, "Audio quality|bitrate битрейт"),
    SettingCard(SettingsSection.PLAYBACK, R.string.msg_volume_leveling, "Volume leveling|normalize громкость"),
    SettingCard(SettingsSection.PLAYBACK, R.string.msg_5_band_equalizer, "Equalizer|eq"),
    SettingCard(SettingsSection.PLAYBACK, R.string.msg_transitions_and_speed, "Playback speed|transition fade плавный"),
    SettingCard(SettingsSection.PLAYBACK, R.string.msg_lyrics_149, "Lyrics|scroll автопрокрутка"),
    SettingCard(SettingsSection.PLAYBACK, R.string.msg_track_radio_source, "Track radio source|рекомендации волна по песне яндекс vk yandex wave"),
    SettingCard(SettingsSection.PLAYBACK, R.string.msg_behavior, "Behavior|repeat autoplay повтор автоплей"),
    SettingCard(SettingsSection.DIAGNOSTICS, R.string.msg_live_audio_diagnostics, "Audio diagnostics"),
    SettingCard(SettingsSection.DIAGNOSTICS, R.string.msg_storage_and_caches, "Storage"),
    SettingCard(SettingsSection.DIAGNOSTICS, R.string.msg_test_audio, "Test sound"),
    SettingCard(SettingsSection.DIAGNOSTICS, R.string.msg_log_and_bug_report, "Log and report"),
)

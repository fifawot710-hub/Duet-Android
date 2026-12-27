package app.duet.mobile.ui.settings

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import app.duet.mobile.R
import app.duet.mobile.core.Source
import app.duet.mobile.downloads.DownloadsSnapshot
import app.duet.mobile.settings.*
import app.duet.mobile.ui.player.*
import app.duet.mobile.ui.theme.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun PlayerStudio(initial: ScreenPrefs, close: () -> Unit) {
    val original = rememberSaveable { StudioDraft.from(initial).encode() }
    var raw by rememberSaveable { mutableStateOf(original) }
    val draft = remember(raw) { StudioDraft.read(raw) }
    val d = draft.layout
    val undo = remember { mutableStateListOf<String>() }
    val redo = remember { mutableStateListOf<String>() }
    var confirm by rememberSaveable { mutableIntStateOf(0) }
    var sheet by rememberSaveable { mutableIntStateOf(0) }
    var selected by rememberSaveable { mutableStateOf(Part.PLAY) }
    var error by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val names = stringResource(R.string.st_parts).split(',')
    val preview = remember(initial,draft) { initial.copy(studio = d,controls = initial.controls +
        (ControlSet.TOOLS to draft.tools) + (ControlSet.TRANSPORT to draft.transport)) }
    fun change(next: StudioDraft) {
        if (busy) return
        error = 0
        if (next == draft) return
        if (undo.size >= 40) undo.removeAt(0)
        undo.add(raw)
        redo.clear()
        raw = next.encode()
    }
    fun edit(next: Studio?) {
        if (next == null) error = R.string.st_blocked else change(draft.copy(layout = next))
    }
    fun leave() {
        if (busy) return
        if (draft != StudioDraft.read(original)) confirm = 1 else close()
    }
    fun save() {
        if (busy) return
        busy = true
        scope.launch {
            try {
                AppSettingsStore.applyStudio(StudioDraft.read(original),draft)
                close()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = R.string.not_saved }
            finally { busy = false }
        }
    }
    Dialog(onDismissRequest = ::leave, properties = DialogProperties(usePlatformDefaultWidth = false,
        dismissOnClickOutside = false)) {
        Surface(color = paper, contentColor = ink, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = ::leave) { Icon(Icons.Default.Close,stringResource(R.string.close)) }
                    Text(stringResource(R.string.st_editor), Modifier.weight(1f),style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = ::save, enabled = !busy) { Text(stringResource(R.string.apply_design)) }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (free in listOf(false,true)) {
                        val label = stringResource(if (free) R.string.st_free else R.string.st_simple)
                        FilterChip(d.free == free, { edit(d.copy(free = free)) }, { Text(label) },Modifier.weight(1f),
                            leadingIcon = if (d.free == free) {{ Icon(Icons.Default.Check,null) }} else null)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp),verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = undo.isNotEmpty() && !busy, onClick = {
                        redo.add(raw); raw = undo.removeAt(undo.lastIndex); error = 0
                    }) { MusicIcon(MusicSymbol.UNDO,stringResource(R.string.st_undo),LocalContentColor.current,size = 24) }
                    IconButton(enabled = redo.isNotEmpty() && !busy, onClick = {
                        undo.add(raw); raw = redo.removeAt(redo.lastIndex); error = 0
                    }) { MusicIcon(MusicSymbol.REDO,stringResource(R.string.st_redo),LocalContentColor.current,size = 24) }
                    TextButton({ confirm = 2 }) { Text(stringResource(R.string.st_reset)) }
                    Spacer(Modifier.weight(1f))
                    if (d.free) {
                        val label = stringResource(R.string.st_snap)
                        Text(label,Modifier.weight(2.6f), style = MaterialTheme.typography.bodySmall)
                        Switch(d.snap,{ edit(d.copy(snap = it)) },Modifier.semantics { contentDescription = label })
                    }
                }
                if (error != 0 && sheet == 0) Text(stringResource(error),Modifier.padding(horizontal = 16.dp),color = alertInk)
                CompositionLocalProvider(LocalScreens provides preview) {
                    if (d.free) {
                        Text(stringResource(R.string.st_drag), Modifier.padding(horizontal = 16.dp),
                            color = sub, style = MaterialTheme.typography.bodySmall)
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            StudioPreview(BoardEditor(selected,{ selected = it; error = 0 },::edit))
                        }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({ sheet = 1 }) { Text(stringResource(R.string.st_items)) }
                            Button({ sheet = 2 },Modifier.weight(1f)) {
                                Text(names[selected.ordinal] + " · " + stringResource(R.string.st_edit))
                            }
                        }
                    } else {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton({ sheet = 3 },Modifier.fillMaxWidth()) { Text(stringResource(R.string.st_preview)) }
                            Text(stringResource(R.string.st_simple_order),style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.st_hint),color = sub,style = MaterialTheme.typography.bodySmall)
                            BlockOrder(d.blocks) { edit(d.copy(blocks = it)) }
                            Text(stringResource(R.string.playback),style = MaterialTheme.typography.titleMedium)
                            OrderEditor(ControlSet.TRANSPORT) { change(draft.copy(transport = it)) }
                            Text(stringResource(R.string.sc_quick_row),style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.st_more),color = sub)
                            OrderEditor(ControlSet.TOOLS) { change(draft.copy(tools = it)) }
                            Text(stringResource(R.string.st_choices),style = MaterialTheme.typography.titleMedium)
                            for (id in iconChoices.keys) IconPicker(id,d,::edit)
                            Spacer(Modifier.height(24.dp))
                        }
                    }
                    if (sheet == 3) Dialog({ sheet = 0 },properties = DialogProperties(usePlatformDefaultWidth = false)) {
                        Column(Modifier.fillMaxSize().background(paper).safeDrawingPadding()) {
                            TextButton({ sheet = 0 }) { Text(stringResource(R.string.back_editor)) }
                            Box(Modifier.weight(1f)) {
                                StudioPreview(null)
                                Box(Modifier.matchParentSize().clickable { sheet = 0 })
                            }
                        }
                    }
                    ActionSheet(sheet == 1 || sheet == 2,{ sheet = 0; error = 0 },startExpanded = true) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp),verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (sheet == 1) {
                                Text(stringResource(R.string.st_items),style = MaterialTheme.typography.titleLarge)
                                Text(stringResource(R.string.st_fallback),color = sub)
                                for (id in Part.entries) Row(Modifier.fillMaxWidth().clickable {
                                    selected = id; sheet = 2; error = 0
                                }.heightIn(min = 52.dp),verticalAlignment = Alignment.CenterVertically) {
                                    Text(names[id.ordinal],Modifier.weight(1f))
                                    if (id in d.slots) Icon(Icons.Default.Check,stringResource(R.string.st_show),tint = sky)
                                }
                            } else {
                                val id = selected
                                val slot = d.slots[id]
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(names[id.ordinal],Modifier.weight(1f),style = MaterialTheme.typography.titleLarge)
                                    TextButton({ sheet = 0; error = 0 }) { Text(stringResource(R.string.st_finish)) }
                                }
                                if (error != 0) Text(stringResource(error),color = alertInk)
                                if (!id.required) OutlinedButton({ edit(d.toggle(id)) }) {
                                    Text(stringResource(if (slot != null) R.string.st_hide else R.string.st_show))
                                } else Text(stringResource(R.string.st_must),color = sub)
                                if (slot != null) {
                                    ValueRow(stringResource(if (id == Part.SEEK || id == Part.TITLE) R.string.st_width else R.string.st_size),
                                        slot.width,id.sizes) { w ->
                                        edit(d.place(id,id.slot(0,0,w).centered(slot.x+slot.width/2,slot.y+slot.height/2)))
                                    }
                                    Text(stringResource(R.string.st_adjust))
                                    val x = slot.width/2
                                    val y = slot.height/2
                                    if (slot.width < BOARD_W) ValueRow("X",slot.x+x,x..BOARD_W-slot.width+x) {
                                        edit(d.place(id,slot.copy(x = it-x)))
                                    }
                                    ValueRow("Y",slot.y+y,y..BOARD_H-slot.height+y) {
                                        edit(d.place(id,slot.copy(y = it-y)))
                                    }
                                }
                                IconPicker(id,d,::edit)
                            }
                        }
                    }
                }
            }
        }
        if (confirm != 0) AlertDialog(onDismissRequest = { confirm = 0 },
            text = { Text(stringResource(if (confirm == 1) R.string.st_exit else R.string.st_reset_hint)) },
            confirmButton = { TextButton({
                if (confirm == 1) close() else change(StudioDraft.from(ScreenPrefs()))
                confirm = 0
            }) { Text(stringResource(if (confirm == 1) R.string.st_drop else R.string.st_reset)) } },
            dismissButton = { TextButton({ confirm = 0 }) { Text(stringResource(R.string.st_stay)) } })
    }
}

@Composable
private fun IconPicker(id: Part, d: Studio, edit: (Studio) -> Unit) {
    val choices = iconChoices[id] ?: return
    val label = stringResource(R.string.st_parts).split(',')[id.ordinal]
    Text(stringResource(R.string.st_icon) + " · " + label)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEachIndexed { index, icon ->
            val active = (d.variants[id] ?: 0) == index
            IconButton(onClick = {
                edit(d.copy(variants = if (index == 0) d.variants-id else d.variants+(id to index)))
            },modifier = Modifier.background(if (active) LocalDuetColors.current.selected else panel,rounded)
                .semantics { selected = active }) {
                MusicIcon(icon,"$label · ${index+1}",if (active) sky else ink,active)
            }
        }
    }
}

@Composable
private fun BlockOrder(blocks: List<Block>, update: (List<Block>) -> Unit) {
    val names = stringResource(R.string.st_blocks).split(',')
    val rowHeight = with(LocalDensity.current) { 62.dp.toPx() }
    blocks.forEachIndexed { index,id ->
        fun move(to: Int) {
            if (to != index && to in blocks.indices) update(blocks.toMutableList().apply {
                add(to,removeAt(index))
            })
        }
        var delta by remember(id) { mutableFloatStateOf(0f) }
        Row(Modifier.fillMaxWidth().zIndex(if (delta != 0f) 1f else 0f)
            .graphicsLayer { translationY = delta }.background(panel,RoundedCornerShape(18.dp))
            .heightIn(min = 56.dp),verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Menu,stringResource(R.string.sc_move),Modifier.size(48.dp)
                .pointerInput(blocks,id) {
                    detectDragGesturesAfterLongPress(onDragCancel = { delta = 0f },onDragEnd = {
                        move((index+(delta/rowHeight).roundToInt()).coerceIn(blocks.indices))
                        delta = 0f
                    }) { change, amount -> change.consume(); delta += amount.y }
                }.padding(12.dp))
            Text(names[id.ordinal],Modifier.weight(1f))
            IconButton({ move(index-1) },enabled = index > 0) {
                Icon(Icons.Default.KeyboardArrowUp,stringResource(R.string.sc_up)+" "+names[id.ordinal])
            }
            IconButton({ move(index+1) },enabled = index < blocks.lastIndex) {
                Icon(Icons.Default.KeyboardArrowDown,stringResource(R.string.sc_down)+" "+names[id.ordinal])
            }
        }
    }
}

@Composable
private fun StudioPreview(editor: BoardEditor?) {
    val state = remember { demoPlayer() }
    val cover = remember { demoCover() }
    val services = remember { setOf(Source.YANDEX,Source.VK) }
    val downloads = remember { DownloadsSnapshot() }
    CompositionLocalProvider(LocalDemoCover provides cover,LocalBoardEditor provides editor,
        LocalDemoMoving provides false,LocalSeed provides 0xffa471) {
        PlayerTheme {
            FullPlayer(state,null,services,false,downloads,{ true },emptySet(),
                onToggleLike = {}, onDislike = {}, onStartTrackWave = {},
                onDownloadTrack = {}, onRemoveDownload = {}, onAddToPlaylist = {},
                onOpenArtist = {}, onOpenAlbum = {}, onSaveQueueAsPlaylist = { _,_ -> },
                onClearQueue = {}, onCollapse = {})
        }
    }
}

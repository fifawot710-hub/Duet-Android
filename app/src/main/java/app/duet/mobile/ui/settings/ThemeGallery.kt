package app.duet.mobile.ui.settings

import android.content.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.duet.mobile.R
import app.duet.mobile.settings.*
import app.duet.mobile.ui.theme.*
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID

@Composable
private fun Heading(label: Int) {
    Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
}

@Composable
internal fun QuickAccents(ui: InterfaceSettings) {
    val d = ui.design
    val night = d.isNight()
    val automatic = ui.screens[ScreenOpt.DYNAMIC] != 0 || d[Param.WALL] != 0
    Heading(R.string.theme_accent)
    if (automatic) Text(stringResource(R.string.theme_fixed),color = sub)
    val seeds = listOf(0x0a84ff,0x514bde,0x8e40d4,0xd63185,0xde283a,
        0xe87525,0xe6b200,0x45a234,0x00a783,0x009dce)
    val colors = remember(d,night) {
        seeds.map { d.accent(it).palette(night).colors.accent.toArgb() and 0xffffff }
    }
    val chosen = seeds.indexOf(d[Param.SEED]).takeIf {
        d[Param.SATURATION] == 100 && d[Param.WARMTH] == 0 &&
            PaintRole.BUTTON !in (if (night) d.dark else d.light)
    } ?: -1
    SwatchGrid(colors,colors.getOrNull(chosen).takeUnless { automatic }, quick = true) {
        AppSettingsStore.chooseAccent(seeds[colors.indexOf(it)])
    }
}

@Composable
private fun ThemeTile(name: String, hint: String?, value: VisualTheme, active: Boolean,
                      action: () -> Unit, more: (() -> Unit)? = null) {
    val d = value.draft
    val night = d.isNight()
    val wall = wallpaperSeed()
    val c = remember(d,night,wall) { d.palette(night,wall).colors }
    val shape = RoundedCornerShape(d.radius(Param.CARD).coerceIn(8,28).dp)
    Row(Modifier.fillMaxWidth().background(c.background,shape)
        .border(if (active) 2.dp else 1.dp, if (active) c.accent else c.muted.copy(alpha=.45f),shape),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).semantics { selected = active }.clickable(onClick = action)
            .padding(12.dp),verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(42.dp).background(c.accent,CircleShape),contentAlignment = Alignment.Center) {
                Text(if (active) "✓" else "Aa",color = c.onAccent,style = d.sampleType(16,bold=true))
            }
            Column(Modifier.weight(1f)) {
                Text(name,color=c.text,style=d.sampleType(16,bold=true))
                if (hint != null) Text(hint,color=c.muted,style=MaterialTheme.typography.bodyMedium)
            }
        }
        if (more != null) IconButton(onClick=more) {
            Icon(Icons.Default.MoreVert,stringResource(R.string.theme_more),tint=c.text)
        }
    }
}

@Composable
internal fun ThemeGallery(ui: InterfaceSettings) {
    val current = VisualTheme.from(ui.design,ui.screens)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableIntStateOf(0) }
    var preview by remember { mutableStateOf<VisualTheme?>(null) }
    var menu by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var copy by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var exportData by rememberSaveable { mutableStateOf<String?>(null) }

    fun runTask(error: Int = R.string.theme_error, job: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = 0
        scope.launch {
            try { job() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = error }
            finally { busy = false }
        }
    }
    fun apply(value: VisualTheme) = runTask {
        AppSettingsStore.applyVisual(current,value)
        preview = null
    }
    val save = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
        val raw = exportData
        exportData = null
        if (uri != null && raw != null) runTask {
            withContext(Dispatchers.IO) {
                require(uri.scheme == "content")
                requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use { it.write(raw.toByteArray()) }
            }
            status = R.string.theme_done
        }
    }
    val load = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) runTask(R.string.theme_bad) {
            preview = withContext(Dispatchers.IO) {
                VisualTheme.parse(context.bounded(uri,VisualTheme.LIMIT).decodeToString(throwOnInvalidSequence=true))
            }
        }
    }
    fun nameDialog(source: String? = null, rename: Boolean = false) {
        editing = if (rename) source else ""
        copy = source
        menu = null
    }
    Heading(R.string.theme_catalog)
    val descriptions = stringResource(R.string.theme_descriptions).split(',')
    gallery.entries.forEachIndexed { index, (name,value) ->
        ThemeTile(name,descriptions[index],value,current == value,{ apply(value) })
    }
    Heading(R.string.theme_mine)
    OutlinedButton(onClick = { nameDialog() },modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.theme_save))
    }
    ui.themes.toSortedMap().forEach { (name,value) ->
        ThemeTile(name,null,value,current == value,{ apply(value) }) { menu = name }
    }
    Heading(R.string.theme_exchange)
    Text(stringResource(R.string.theme_scope),color=sub)
    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Button(onClick={ runTask { load.launch(arrayOf("*/*")) } }) { Text(stringResource(R.string.theme_import)) }
        OutlinedButton(onClick={ runTask {
            exportData = current.encode()
            save.launch("Duet.duettheme")
        } }) { Text(stringResource(R.string.theme_export)) }
        OutlinedButton(onClick={ runTask {
            val uri = withContext(Dispatchers.IO) {
                val dir = File(context.cacheDir,"visual-share").apply { mkdirs() }
                dir.listFiles()?.filter { System.currentTimeMillis()-it.lastModified()>86400000L }?.forEach { it.delete() }
                val file = File(dir,"Duet-" + UUID.randomUUID() + ".duettheme")
                file.writeText(current.encode())
                FileProvider.getUriForFile(context,context.packageName+".fileprovider",file)
            }
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type="application/octet-stream"
                putExtra(Intent.EXTRA_STREAM,uri)
                clipData = ClipData.newRawUri("Duet",uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },null))
        } }) { Text(stringResource(R.string.theme_share)) }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (status != 0) Text(stringResource(status))

    menu?.let { name ->
        AlertDialog(onDismissRequest={menu=null},title={Text(name)},text={
            Column {
                TextButton(onClick={nameDialog(name,true)}) { Text(stringResource(R.string.theme_rename)) }
                TextButton(onClick={nameDialog(name)}) { Text(stringResource(R.string.theme_copy)) }
                TextButton(onClick={deleting=name;menu=null}) { Text(stringResource(R.string.theme_delete)) }
            }
        },confirmButton={TextButton(onClick={menu=null}) { Text(stringResource(R.string.close)) }})
    }
    editing?.let { old ->
        var name by rememberSaveable(old,copy) { mutableStateOf(old) }
        val clean = name.trim()
        val invalid = clean.isBlank() || clean.any { it == '|' || it.isISOControl() } ||
            (gallery.keys + ui.themes.keys).any { it != old && it.equals(clean,true) } ||
            (old.isEmpty() && ui.themes.size >= 60)
        AlertDialog(onDismissRequest={editing=null},title={Heading(R.string.theme_name)},text={
            Column {
                OutlinedTextField(name,{ if (it.length<=40) name=it },singleLine=true,isError=invalid && name.isNotEmpty())
                if (invalid) Text(stringResource(R.string.theme_badname))
            }
        },confirmButton={
            Button(enabled=!invalid && !busy,onClick={runTask {
                val source = copy?.let { ui.themes.getValue(it) } ?: current
                AppSettingsStore.changeShelf(ui.themes,old.ifEmpty { null },clean,source)
                editing=null
            }}) { Text(stringResource(R.string.theme_ok)) }
        },dismissButton={TextButton(onClick={editing=null}) { Text(stringResource(R.string.theme_cancel)) }})
    }
    deleting?.let { name ->
        AlertDialog(onDismissRequest={deleting=null},title={Text(name)},text={Text(stringResource(R.string.theme_confirm))},
            confirmButton={Button(onClick={runTask {
                AppSettingsStore.changeShelf(ui.themes,name,null,null)
                deleting=null
            }}) { Text(stringResource(R.string.theme_delete)) }},
            dismissButton={TextButton(onClick={deleting=null}) { Text(stringResource(R.string.theme_cancel)) }})
    }
    preview?.let { incoming ->
        val d = incoming.over(ui.design)
        val wall = wallpaperSeed()
        val valid = remember(d,wall) {
            val modes = if (d[Param.MODE] == 0 || d[Param.SCHEDULE] == 1) listOf(false,true)
                else listOf(d[Param.MODE] != 1)
            modes.all { d.palette(it,wall).conflicts.isEmpty() }
        }
        AlertDialog(onDismissRequest={preview=null},title={Heading(R.string.theme_preview)},text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                if (valid) {
                    DesignSample(d)
                    if (d[Param.SCHEDULE] == 1) Text(stringResource(R.string.sc_schedule_hint))
                    Heading(R.string.theme_diff)
                    val labels = visualKeys.filter { d[it] != ui.design[it] }.map { stringResource(it.label) } +
                        PaintRole.entries.filter { d.light[it] != ui.design.light[it] || d.dark[it] != ui.design.dark[it] }
                            .map { stringResource(it.label) }
                    if (labels.isNotEmpty()) Text(labels.distinct().joinToString(", "))
                    if (current.dynamic != incoming.dynamic || current.frozen != incoming.frozen)
                        Text(stringResource(R.string.theme_dynamic) + ": " +
                            stringResource(R.string.sc_dynamic_items).split(',')[incoming.dynamic])
                    if (current.draft.preset != incoming.draft.preset) {
                        Text(stringResource(R.string.theme_mode) + ": " + stringResource(d.preset.titleId))
                    }
                    if (current == incoming) Text(stringResource(R.string.theme_same))
                    if (wall == null && d[Param.WALL] == 1) Text(stringResource(R.string.theme_wall))
                    Text(stringResource(R.string.theme_scope),color=sub)
                } else Text(stringResource(R.string.theme_bad))
            }
        },confirmButton={Button(enabled=valid && !busy,onClick={apply(incoming)}) { Text(stringResource(R.string.theme_apply)) }},
            dismissButton={TextButton(onClick={preview=null}) { Text(stringResource(R.string.theme_cancel)) }})
    }
}

@Composable
internal fun DeviceStyle(ui: InterfaceSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var launcher by remember { mutableStateOf(context.currentIcon()) }
    var failed by remember { mutableStateOf(false) }
    HorizontalDivider()
    Heading(R.string.theme_personal)
    Text(stringResource(R.string.theme_files),color=sub)
    listOf(false,true).forEach { font ->
        key(font) {
            val old = if (font) ui.localFont else ui.localImage
            var busy by remember { mutableStateOf(false) }
            var invalid by remember { mutableStateOf(false) }
            fun replace(uri: android.net.Uri?) {
                if (busy) return
                busy=true
                invalid=false
                scope.launch {
                    try { context.replaceAsset(font,old,uri) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { invalid=true }
                    finally { busy=false }
                }
            }
            val pick = rememberLauncherForActivityResult(OpenDocument()) { if (it != null) replace(it) }
            val label = stringResource(if (font) R.string.theme_font else R.string.theme_image)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled=!busy,onClick={
                    try { pick.launch(arrayOf(if (font) "*/*" else "image/*")) }
                    catch (_: ActivityNotFoundException) { invalid=true }
                }) { Text(if (old == null) label else label+" · "+stringResource(R.string.theme_replace)) }
                if (old != null) TextButton(enabled=!busy,onClick={replace(null)}) { Text(stringResource(R.string.theme_delete)) }
            }
            if (invalid) Text(stringResource(R.string.theme_bad))
            if (old != null && (if (font) LocalFace.current == null else LocalBackdrop.current == null))
                Text(stringResource(R.string.theme_missing))
        }
    }
    Heading(R.string.theme_icon)
    val icons = stringResource(R.string.theme_icons).split(',')
    Options(launchers,launcher,{icons[launchers.indexOf(it)]}) {
        failed = runCatching { context.changeIcon(it) }.isFailure
        launcher = context.currentIcon()
    }
    Text(stringResource(if (failed) R.string.theme_error else R.string.theme_icon_hint),color=sub)
    Heading(R.string.theme_media)
    Text(stringResource(R.string.theme_tap))
    val settings by AppSettingsStore.state.collectAsStateWithLifecycle()
    val taps = stringResource(R.string.theme_tap_items).split(',')
    Options(NotificationTapAction.entries,settings.notificationTapAction,{taps[it.ordinal]},AppSettingsStore::setNotificationTapAction)
    Text(stringResource(R.string.theme_extras),color=sub)
    listOf(R.string.theme_shuffle,R.string.theme_repeat).forEachIndexed { i,label ->
        val bit = 1 shl i
        val on = ui.mediaExtras and bit != 0
        Row(Modifier.fillMaxWidth().toggleable(on,role=Role.Switch) {
            AppSettingsStore.toggleExtra(bit)
        }.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(stringResource(label),Modifier.weight(1f))
            Switch(on,null)
        }
    }
}

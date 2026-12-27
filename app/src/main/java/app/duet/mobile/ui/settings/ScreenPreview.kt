package app.duet.mobile.ui.settings

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import app.duet.mobile.ui.collection.PlaylistsView
import app.duet.mobile.sync.PlaylistsState
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.duet.mobile.R
import app.duet.mobile.core.*
import app.duet.mobile.downloads.DownloadsSnapshot
import app.duet.mobile.settings.*
import app.duet.mobile.sync.Library
import app.duet.mobile.ui.ScreenNavigation
import app.duet.mobile.ui.library.Catalogue
import app.duet.mobile.ui.player.*
import app.duet.mobile.ui.theme.*
import kotlin.math.roundToInt

internal val LocalScreenSlide = compositionLocalOf<MutableState<Pair<ScreenOpt,Int>?>?> { null }

internal val LocalSampleTarget = compositionLocalOf<MutableState<ScreenOpt?>?> { null }

internal fun demoCover(): Bitmap {
    val bitmap = createBitmap(256,256)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = LinearGradient(0f,0f,175f,256f,0xff293277.toInt(),0xffffa471.toInt(),Shader.TileMode.CLAMP)
    canvas.drawPaint(paint)
    paint.shader = null
    paint.color = 0xffffe8bb.toInt()
    canvas.drawCircle(165f,95f,48f,paint)
    paint.color = 0xff512d58.toInt()
    canvas.drawCircle(60f,340f,208f,paint)
    paint.color = 0xff142441.toInt()
    canvas.drawCircle(270f,330f,170f,paint)
    return bitmap
}

internal fun demoPlayer(): PlayerUiState {
    val items = listOf("Aurora","Horizon").mapIndexed { i,title ->
        MediaItem.Builder().setMediaId("yandex/" + (i+1)).setMediaMetadata(
            MediaMetadata.Builder().setTitle(title).setArtist("Mira Vale").build()).build()
    }
    return PlayerUiState(items,0,true,false,true,0,false,68000,180000,0,false,0,
        false, WaveMode.ALL,false,null,null,null,null,emptyMap())
}

@Composable
internal fun ScreenPreview(page: Int, slide: State<Pair<ScreenOpt,Int>?>, target: State<ScreenOpt?>) {
    var plain by rememberSaveable { mutableStateOf(false) }
    if (page == 7) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(!plain, { plain = false }, label = { Text(stringResource(R.string.sc_synced)) })
        FilterChip(plain, { plain = true }, label = { Text(stringResource(R.string.sc_plain)) })
    }
    var large by rememberSaveable(page) { mutableStateOf(false) }
    val cover = remember { demoCover() }
    val state = remember { demoPlayer() }
    val container = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val screenHeight = with(androidx.compose.ui.platform.LocalDensity.current) { container.height.toDp() }
    val height = when (page) {
        1, 5 -> 114.dp
        2 -> 150.dp
        else -> (screenHeight * .33f).coerceIn(110.dp,285.dp)
    }.coerceAtMost(screenHeight * .32f)
    val zoom = stringResource(R.string.sc_preview_zoom)
    @Composable fun Content(big: Boolean) {
        val prefs = screens
        val live = slide.value
        val selected = if (live == null) prefs else prefs.copy(values = prefs.values + live)
        val options = if (page in 4..6 && selected[ScreenOpt.LAYOUT] == 5)
            selected.copy(values = selected.values + (ScreenOpt.LAYOUT to 0)) else selected
        var moving by remember { mutableStateOf(true) }
        LaunchedEffect(page, options[ScreenOpt.LAYOUT], options[ScreenOpt.SPIN], options.waveHeight, options[ScreenOpt.RATE]) {
            moving = true
            kotlinx.coroutines.delay(3500)
            moving = false
        }
        CompositionLocalProvider(LocalDemoPlain provides (page == 7 && plain), LocalScreens provides options, LocalDemoCover provides cover, LocalDemoMoving provides moving,
            LocalSeed provides (options.frozen ?: 0xffa471)) {
            ReadOnlyScreen(page, big) {
                val downloads = remember { DownloadsSnapshot() }
                val services = remember { setOf(Source.YANDEX,Source.VK) }
                when (page) {
                    0 -> if (target.value == ScreenOpt.GRID) DemoPlaylists(services)
                        else DemoLibrary(services,downloads,target.value == ScreenOpt.PIN)
                    1 -> {
                        val app by AppSettingsStore.state.collectAsState()
                        val id = screens.start(app.startTab.index)
                        ScreenNavigation(id,when (id) { 4 -> 1; 5 -> 2; else -> 0 }) {}
                    }
                    2 -> Column {
                        PlayerTheme { MiniPlayer(state,null,{}) }
                        ScreenNavigation(1,0) {}
                    }
                    7 -> PlayerTheme { PlayerTheme(lyrics = true) { LyricsPanel(state,null,{}) } }
                    else -> PlayerTheme {
                        if (page == 5 && !big) {
                            Box(Modifier.fillMaxWidth().background(paper).padding(12.dp)) {
                                FullPlayerSeekSection(null,true,true,state.seedPos,state.duration,0)
                            }
                        } else FullPlayer(state,null,services,false,downloads,{ true },emptySet(),
                            onToggleLike = {}, onDislike = {}, onStartTrackWave = {},
                            onDownloadTrack = {}, onRemoveDownload = {}, onAddToPlaylist = {},
                            onOpenArtist = {}, onOpenAlbum = {}, onSaveQueueAsPlaylist = { _,_ -> },
                            onClearQueue = {}, onCollapse = {})
                    }
                }
            }
        }
    }
    Box(Modifier.fillMaxWidth().height(height).clip(rounded).background(sub.copy(alpha = .14f))) {
        if (!large) Content(false)
        // The transparent sibling owns all taps, including sliders, links and overflow actions.
        Box(Modifier.matchParentSize().clickable(onClickLabel = zoom) { large = true })
        if (page !in 1..2 && page != 5) Icon(Icons.Default.Add,null,
            Modifier.align(Alignment.TopEnd).padding(8.dp).size(24.dp), tint = ink)
    }
    if (large) Dialog(onDismissRequest = { large = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = paper, contentColor = ink, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.sc_preview_demo),Modifier.weight(1f).padding(start = 12.dp))
                    TextButton(onClick = { large = false }) { Text(stringResource(R.string.close)) }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Content(true)
                    Box(Modifier.matchParentSize().clickable { large = false })
                }
            }
        }
    }
}

@Composable
private fun ReadOnlyScreen(page: Int, big: Boolean, content: @Composable () -> Unit) {
    // Measure real components at phone width, then scale only the display layer.
    Layout(content = { Box(Modifier.fillMaxSize(),contentAlignment = Alignment.Center) { content() } },
        modifier = Modifier.fillMaxSize().clipToBounds().focusProperties { canFocus = false }.clearAndSetSemantics {}) { children, bounds ->
        val width = bounds.maxWidth
        val height = bounds.maxHeight
        val natural = when {
            big -> height
            page == 1 || page == 5 -> 112.dp.roundToPx()
            page == 2 -> 216.dp.roundToPx()
            page == 0 -> 470.dp.roundToPx()
            else -> 750.dp.roundToPx()
        }
        val scale = minOf(1f,height.toFloat() / natural)
        val child = children.single().measure(Constraints.fixed(width,natural))
        layout(width,height) {
            child.placeWithLayer(((width-width*scale)/2).roundToInt(),((height-natural*scale)/2).roundToInt()) {
                transformOrigin = TransformOrigin(0f,0f)
                scaleX = scale
                scaleY = scale
            }
        }
    }
}

internal fun previewLibrary() = Library(List(110) { i ->
    val source = if (i % 2 == 0) Source.YANDEX else Source.VK
    val id = if (source == Source.VK) "0_" + (i + 1) else (i + 1).toString()
    Track(source, id, listOf("Aurora","Horizon","Skyline")[i%3],"Mira Vale",180000)
})

@Composable
private fun DemoPlaylists(services: Set<Source>) {
    val playlists = remember {
        PlaylistsState(List(6) { i -> PlaylistItem(Source.YANDEX, (i+1).toString(),
            listOf("Aurora","Horizon","Skyline")[i%3],trackCount = i + 8) })
    }
    Column(Modifier.fillMaxSize().background(paper)) {
        PlaylistsView(playlists,null,{},services,false,{},{},{},{ _,_ -> },{})
    }
}

@Composable
private fun DemoLibrary(services: Set<Source>, downloads: DownloadsSnapshot, scrolled: Boolean) {
    val library = remember { previewLibrary() }
    Column(Modifier.fillMaxSize().background(paper).padding(horizontal = 12.dp)) {
        val list = key(scrolled) { rememberLazyListState(if (scrolled) 6 else 0) }
        Catalogue(library,"",{},null,{},list,services,false,downloads,false,
            "yandex/1",true,onTogglePlayPause = {},retry = {},acceptMassDrop = {},
            playNext = {},addToEnd = {},unlike = {},playShuffled = {},autoRescueEnabled = false,
            onRescueTrack = {},onStartTrackWave = {},onDownloadTracks = {},onRemoveDownload = {},
            onAddToPlaylist = {},onOpenArtist = {},onOpenAlbum = {},librarySort = LibrarySort.ADDED_DESC,
            onSelectSort = {},hideDuplicates = false,duplicatePriority = DuplicatePriority.YANDEX_FIRST,
            swipeRightPlayNext = false,swipeLeftAddEnd = false,onOpenAccounts = {},onOpenOfflineSettings = {},
            play = { _,_ -> })
    }
}

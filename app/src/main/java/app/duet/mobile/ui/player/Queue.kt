package app.duet.mobile.ui.player

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.ui.theme.*
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import app.duet.mobile.core.Track
import app.duet.mobile.queue.itemService
import app.duet.mobile.ui.collection.trackCountLabel
import app.duet.mobile.ui.components.CoverArt
import app.duet.mobile.ui.library.shareTrack
import app.duet.mobile.ui.theme.mint
import app.duet.mobile.ui.theme.panel
import app.duet.mobile.ui.theme.paper
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class QueueEntry(val uid: Long, val item: MediaItem)

internal fun <T> moveItem(list: List<T>, from: Int, to: Int): List<T> {
    if (from == to || from !in list.indices || to !in list.indices) return list
    val copy = list.toMutableList()
    val moved = copy.removeAt(from)
    copy.add(to, moved)
    return copy
}

internal fun adjustedActiveIndex(originalActive: Int, dragFrom: Int, dragTo: Int): Int {
    if (originalActive < 0 || dragFrom < 0 || dragTo < 0 || dragFrom == dragTo) return originalActive
    return when {
        originalActive == dragFrom -> dragTo
        dragFrom < originalActive && dragTo >= originalActive -> originalActive - 1
        dragFrom > originalActive && dragTo <= originalActive -> originalActive + 1
        else -> originalActive
    }
}

/**
 * Right-side queue drawer opened from the full-screen player.
 * Shows cover art on every track, highlights the active item, supports animated drag reorder and item actions.
 */
@Composable
internal fun QueuePanel(
    state: PlayerUiState,
    player: MediaController?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onStartTrackWave: (Track) -> Unit = {},
    onAddToPlaylist: (Track) -> Unit = {},
    onDownloadTrack: (Track) -> Unit = {},
    onOpenArtist: (Track) -> Unit = {},
    onOpenAlbum: (Track) -> Unit = {},
    onSaveQueueAsPlaylist: (name: String, tracks: List<Track>) -> Unit = { _, _ -> },
    onClearQueue: () -> Unit = {}
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current

    var saveDialogOpen by remember { mutableStateOf(false) }
    var confirmClearOpen by remember { mutableStateOf(false) }

    var nextUid by remember { mutableLongStateOf(1L) }
    var entries by remember { mutableStateOf<List<QueueEntry>>(emptyList()) }
    var draggingUid by remember { mutableLongStateOf(-1L) }
    var dragStartIndex by remember { mutableIntStateOf(-1) }
    var dragCurrentIndex by remember { mutableIntStateOf(-1) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(state.items, draggingUid) {
        if (draggingUid != -1L) return@LaunchedEffect
        val sameOrder = entries.size == state.items.size &&
            entries.indices.all { entries[it].item.mediaId == state.items[it].mediaId }
        entries = if (sameOrder) {
            entries.mapIndexed { idx, old -> old.copy(item = state.items[idx]) }
        } else {
            state.items.map { item -> QueueEntry(nextUid++, item) }
        }
    }

    LaunchedEffect(Unit) {
        if (state.index in state.items.indices) {
            listState.scrollToItem((state.index - 2).coerceAtLeast(0))
        }
    }

    fun checkAndSwapDragged() {
        val uid = draggingUid
        if (uid == -1L) return
        val currentIdx = dragCurrentIndex
        if (currentIdx !in entries.indices) return
        val visible = listState.layoutInfo.visibleItemsInfo
        val draggedInfo = visible.firstOrNull { it.key == uid } ?: return
        val draggedCenter = draggedInfo.offset + dragOffsetY + draggedInfo.size / 2f

        val targetInfo = visible.firstOrNull { other ->
            other.key != uid &&
                other.index in entries.indices &&
                if (other.index > currentIdx) {
                    draggedCenter > other.offset + other.size / 2f
                } else {
                    draggedCenter < other.offset + other.size / 2f
                }
        } ?: return

        val targetIdx = targetInfo.index
        val anchorIndex = listState.firstVisibleItemIndex
        val anchorOffset = listState.firstVisibleItemScrollOffset
        val offsetDelta = draggedInfo.offset - targetInfo.offset

        entries = moveItem(entries, currentIdx, targetIdx)
        dragCurrentIndex = targetIdx
        dragOffsetY += offsetDelta
        if (currentIdx == 0 || targetIdx == 0) {
            listState.requestScrollToItem(anchorIndex, anchorOffset)
        }
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    val edgePx = with(density) { 72.dp.toPx() }
    val maxScrollStepPx = with(density) { 18.dp.toPx() }
    LaunchedEffect(draggingUid) {
        if (draggingUid == -1L) return@LaunchedEffect
        while (draggingUid != -1L) {
            val layout = listState.layoutInfo
            val info = layout.visibleItemsInfo.firstOrNull { it.key == draggingUid }
            if (info != null) {
                val top = info.offset + dragOffsetY
                val bottom = top + info.size
                val viewStart = layout.viewportStartOffset
                val viewEnd = layout.viewportEndOffset
                val delta = when {
                    bottom > viewEnd - edgePx -> {
                        val ratio = ((bottom - (viewEnd - edgePx)) / edgePx).coerceIn(0.15f, 1f)
                        maxScrollStepPx * ratio
                    }
                    top < viewStart + edgePx -> {
                        val ratio = (((viewStart + edgePx) - top) / edgePx).coerceIn(0.15f, 1f)
                        -maxScrollStepPx * ratio
                    }
                    else -> 0f
                }
                if (delta != 0f) {
                    val consumed = listState.scrollBy(delta)
                    if (consumed != 0f) {
                        dragOffsetY += consumed
                        checkAndSwapDragged()
                    }
                }
            }
            delay(16L)
        }
    }

    val visualActiveIndex = if (draggingUid != -1L) {
        adjustedActiveIndex(state.index, dragStartIndex, dragCurrentIndex)
    } else {
        state.index
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = paper
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(panel)
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = appText(R.string.msg_back_to_player),
                        tint = ink
                    )
                }
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(
                        text = appText(R.string.msg_queue_251),
                        color = ink,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    if (entries.isNotEmpty() && visualActiveIndex in entries.indices) {
                        Text(
                            text = appText(R.string.msg_queue_position, visualActiveIndex + 1, entries.size),
                            color = sub,
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                }
                if (entries.size > 1) {
                    OutlinedButton(
                        onClick = {
                            if (visualActiveIndex in entries.indices) {
                                scope.launch {
                                    listState.animateScrollToItem((visualActiveIndex - 1).coerceAtLeast(0))
                                }
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        border = BorderStroke(1.dp, sub.copy(alpha = 0.35f)),
                        modifier = Modifier.heightIn(min = 40.dp)
                    ) {
                        Text(appText(R.string.msg_current_track), fontSize = 13.sp, color = ink)
                    }
                }
                IconButton(
                    onClick = { togglePlayPause(player) },
                    modifier = Modifier
                        .size(48.dp)
                        .semantics { contentDescription = if (state.showPause) appText(R.string.msg_pause) else appText(R.string.msg_play_135) }
                ) {
                    Icon(
                        imageVector = if (state.showPause) PlayerIcons.Pause else Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = sky,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            if (entries.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(panel.copy(alpha = 0.72f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { saveDialogOpen = true },
                        modifier = Modifier.weight(1f).heightIn(min = 38.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        border = BorderStroke(1.dp, mint.copy(alpha = 0.4f))
                    ) {
                        Icon(PlayerIcons.PlaylistAdd, null, tint = mint, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(appText(R.string.msg_save_as_playlist), color = mint, fontSize = 12.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { confirmClearOpen = true },
                        modifier = Modifier.heightIn(min = 38.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        border = BorderStroke(1.dp, sub.copy(alpha = 0.3f))
                    ) {
                        Text(appText(R.string.msg_clear), color = sub, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }

            if (entries.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(appText(R.string.msg_queue_is_empty), color = sub, fontSize = 15.sp)
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    itemsIndexed(entries, key = { _, entry -> entry.uid }) { i, entry ->
                        val item = entry.item
                        var rowMenuOpen by remember(entry.uid) { mutableStateOf(false) }
                        val isCurrent = i == visualActiveIndex
                        val isDragging = entry.uid == draggingUid
                        val scale by animateFloatAsState(
                            targetValue = if (isDragging) 1.03f else 1f,
                            label = "queueDragScale"
                        )
                        val elevation by animateDpAsState(
                            targetValue = if (isDragging) 12.dp else 0.dp,
                            label = "queueDragElevation"
                        )
                        val service = itemService(item.mediaId)
                        val title = item.mediaMetadata.title?.toString().orEmpty().ifBlank { appText(R.string.msg_untitled) }
                        val artist = item.mediaMetadata.artist?.toString().orEmpty()
                        val rowShape = RoundedCornerShape(14.dp)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (isDragging) Modifier else Modifier.animateItem())
                                .zIndex(if (isDragging) 1f else 0f)
                                .graphicsLayer {
                                    translationY = if (isDragging) dragOffsetY else 0f
                                    scaleX = scale
                                    scaleY = scale
                                    shadowElevation = elevation.toPx()
                                    shape = rowShape
                                    clip = true
                                }
                                .clip(rowShape)
                                .background(
                                    when {
                                        isDragging -> raised
                                        isCurrent -> LocalDuetColors.current.selected
                                        else -> Color.Transparent
                                    }
                                )
                                .then(
                                    if (isDragging) Modifier.border(1.dp, sky.copy(alpha = 0.65f), rowShape)
                                    else Modifier
                                )
                                .clickable(enabled = draggingUid == -1L) {
                                    if (player?.isConnected == true) {
                                        if (isCurrent) {
                                            togglePlayPause(player)
                                        } else {
                                            player.seekTo(i, 0)
                                            player.prepare()
                                            player.play()
                                        }
                                    }
                                }
                                .padding(start = 8.dp, end = 2.dp, top = 7.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CoverArt(
                                coverUrl = state.coverFor(item),
                                source = service,
                                size = if (screens[app.duet.mobile.settings.ScreenOpt.DENSITY] == 1) 36.dp else 44.dp,
                                cornerRadius = 10.dp,
                                showSourceBadge = true
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = if (isCurrent) "▶ $title" else title,
                                    color = if (isCurrent) sky else ink,
                                    fontSize = 15.sp,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val subLine = when {
                                    isCurrent && artist.isNotEmpty() ->
                                        (if (state.playing) appText(R.string.msg_playing) else appText(R.string.msg_paused)) + " · " + artist
                                    isCurrent -> if (state.playing) appText(R.string.msg_playing) else appText(R.string.msg_paused)
                                    else -> artist
                                }
                                if (subLine.isNotEmpty()) {
                                    Text(
                                        text = subLine,
                                        color = if (isCurrent) sky.copy(alpha = 0.85f) else sub,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (entries.size > 1 && player != null) {
                                Box(
                                    Modifier
                                        .size(48.dp)
                                        .pointerInput(entry.uid) {
                                            detectVerticalDragGestures(
                                                onDragStart = {
                                                    val idx = entries.indexOfFirst { it.uid == entry.uid }
                                                    if (idx >= 0) {
                                                        draggingUid = entry.uid
                                                        dragStartIndex = idx
                                                        dragCurrentIndex = idx
                                                        dragOffsetY = 0f
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    }
                                                },
                                                onDragEnd = {
                                                    val from = dragStartIndex
                                                    val to = dragCurrentIndex
                                                    draggingUid = -1L
                                                    dragStartIndex = -1
                                                    dragCurrentIndex = -1
                                                    dragOffsetY = 0f
                                                    if (from >= 0 && to >= 0 && from != to && player.isConnected) {
                                                        player.moveMediaItem(from, to)
                                                    }
                                                },
                                                onDragCancel = {
                                                    val from = dragStartIndex
                                                    val to = dragCurrentIndex
                                                    draggingUid = -1L
                                                    dragStartIndex = -1
                                                    dragCurrentIndex = -1
                                                    dragOffsetY = 0f
                                                    if (from >= 0 && to >= 0 && from != to && player.isConnected) {
                                                        player.moveMediaItem(from, to)
                                                    }
                                                }
                                            ) { change, dragAmount ->
                                                change.consume()
                                                if (draggingUid == entry.uid) {
                                                    dragOffsetY += dragAmount
                                                    checkAndSwapDragged()
                                                }
                                            }
                                        }
                                        .semantics { contentDescription = appText(R.string.msg_drag_track) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Default.Menu,
                                        contentDescription = null,
                                        tint = if (isDragging) sky else sub.copy(alpha = 0.7f),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            if (player != null) {
                                Box {
                                    IconButton(
                                        onClick = { rowMenuOpen = true },
                                        enabled = draggingUid == -1L,
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(Icons.Default.MoreVert, appText(R.string.msg_queue_actions), tint = sub)
                                    }
                                    ActionSheet(expanded = rowMenuOpen, startExpanded = true, onDismissRequest = { rowMenuOpen = false }) {
                                        val rowTrack = state.toTrack(item)
                                        if (rowTrack != null) {
                                            TrackActionItem(MusicSymbol.WAVE, appText(R.string.msg_track_radio),
                                                onClick = {
                                                    rowMenuOpen = false
                                                    onStartTrackWave(rowTrack)
                                                }
                                            )
                                            TrackActionItem(MusicSymbol.PLAYLIST, appText(R.string.msg_add_to_playlist),
                                                onClick = {
                                                    rowMenuOpen = false
                                                    onAddToPlaylist(rowTrack)
                                                }
                                            )
                                            if (rowTrack.artist.isNotBlank()) {
                                                TrackActionItem(MusicSymbol.ARTIST, appText(R.string.msg_go_to_artist),
                                                    onClick = {
                                                        rowMenuOpen = false
                                                        onOpenArtist(rowTrack)
                                                    }
                                                )
                                            }
                                            if (rowTrack.source.isOnlineService) {
                                                TrackActionItem(MusicSymbol.ALBUM, appText(R.string.msg_open_album),
                                                    onClick = {
                                                        rowMenuOpen = false
                                                        onOpenAlbum(rowTrack)
                                                    }
                                                )
                                                TrackActionItem(MusicSymbol.DOWNLOAD, appText(R.string.msg_download),
                                                    onClick = {
                                                        rowMenuOpen = false
                                                        onDownloadTrack(rowTrack)
                                                    }
                                                )
                                            }
                                            TrackActionItem(MusicSymbol.SHARE, appText(R.string.msg_share),
                                                onClick = {
                                                    rowMenuOpen = false
                                                    context.shareTrack(rowTrack)
                                                }
                                            )
                                        }
                                        if (i != state.index && i != state.index + 1) {
                                            TrackActionItem(MusicSymbol.PLAY_NEXT, appText(R.string.msg_play_next),
                                                onClick = {
                                                    rowMenuOpen = false
                                                    val target = if (i < state.index) state.index
                                                        else (state.index + 1).coerceAtMost(entries.lastIndex)
                                                    player.moveMediaItem(i, target)
                                                }
                                            )
                                        }
                                        if (i > 0) {
                                            TrackActionItem(MusicSymbol.UP, appText(R.string.msg_move_up),
                                                onClick = { rowMenuOpen = false; player.moveMediaItem(i, i - 1) }
                                            )
                                        }
                                        if (i < entries.lastIndex) {
                                            TrackActionItem(MusicSymbol.DOWN, appText(R.string.msg_move_down),
                                                onClick = { rowMenuOpen = false; player.moveMediaItem(i, i + 1) }
                                            )
                                        }
                                        TrackActionItem(MusicSymbol.REMOVE, appText(R.string.msg_remove_from_queue),
                                            onClick = { rowMenuOpen = false; player.removeMediaItem(i) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (saveDialogOpen) {
        val allTracks = remember(entries) { entries.mapNotNull { state.toTrack(it.item) } }
        val activeStart = visualActiveIndex.coerceIn(0, (allTracks.size - 1).coerceAtLeast(0))
        val fromCurrentTracks = remember(allTracks, activeStart) {
            if (activeStart > 0 && activeStart < allTracks.size) allTracks.subList(activeStart, allTracks.size)
            else allTracks
        }
        var draftName by remember { mutableStateOf("") }
        var onlyFromCurrent by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { saveDialogOpen = false },
            title = { Text(appText(R.string.msg_save_queue_as_playlist)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = draftName,
                        onValueChange = { draftName = it },
                        singleLine = true,
                        label = { Text(appText(R.string.msg_playlist_name)) },
                        placeholder = { Text(appText(R.string.msg_for_example_evening_mix)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (activeStart > 0 && fromCurrentTracks.size < allTracks.size) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = !onlyFromCurrent,
                                onClick = { onlyFromCurrent = false },
                                label = { Text(appText(R.string.msg_all_260, allTracks.size), fontSize = 12.sp) }
                            )
                            FilterChip(
                                selected = onlyFromCurrent,
                                onClick = { onlyFromCurrent = true },
                                label = { Text(appText(R.string.msg_from_here, fromCurrentTracks.size), fontSize = 12.sp) }
                            )
                        }
                    } else {
                        Text(
                            text = appText(R.string.msg_to_save, trackCountLabel(allTracks.size)),
                            color = sub,
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val chosen = if (onlyFromCurrent) fromCurrentTracks else allTracks
                        if (chosen.isNotEmpty()) {
                            onSaveQueueAsPlaylist(draftName.trim().ifEmpty { appText(R.string.msg_queue_251) }, chosen)
                        }
                        saveDialogOpen = false
                    },
                    enabled = allTracks.isNotEmpty()
                ) {
                    Text(appText(R.string.msg_save), color = mint, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { saveDialogOpen = false }) { Text(appText(R.string.msg_cancel)) }
            }
        )
    }

    if (confirmClearOpen) {
        AlertDialog(
            onDismissRequest = { confirmClearOpen = false },
            title = { Text(appText(R.string.msg_clear_the_current_queue)) },
            text = {
                Text(
                    appText(R.string.msg_this_clears_the_queue_use_play)
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearOpen = false
                        onClearQueue()
                    }
                ) {
                    Text(appText(R.string.msg_clear), color = alertInk)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearOpen = false }) { Text(appText(R.string.msg_cancel)) }
            }
        )
    }
}

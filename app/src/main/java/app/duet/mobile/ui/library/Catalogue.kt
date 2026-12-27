package app.duet.mobile.ui.library

import androidx.compose.ui.semantics.*
import app.duet.mobile.ui.theme.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import app.duet.mobile.ui.components.trackCard
import app.duet.mobile.ui.components.TrackPrefix
import app.duet.mobile.ui.settings.sampleType
import app.duet.mobile.settings.ScreenOpt
import app.duet.mobile.settings.Param
import app.duet.mobile.ui.settings.duration
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.media3.common.*
import app.duet.mobile.core.DuplicatePriority
import app.duet.mobile.core.LibrarySort
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.clock
import app.duet.mobile.core.favoriteOrder
import app.duet.mobile.core.matching
import app.duet.mobile.downloads.DOWNLOAD_STATUS_DONE
import app.duet.mobile.downloads.DOWNLOAD_STATUS_DOWNLOADING
import app.duet.mobile.downloads.DOWNLOAD_STATUS_QUEUED
import app.duet.mobile.downloads.DownloadsSnapshot
import app.duet.mobile.playback.asMediaItem
import app.duet.mobile.queue.isDirectlyPlayable
import app.duet.mobile.queue.favoritePlayback
import app.duet.mobile.sync.Library
import app.duet.mobile.ui.collection.trackCountLabel
import app.duet.mobile.ui.components.CoverArt
import app.duet.mobile.ui.components.SwipeableTrackRow
import app.duet.mobile.ui.components.SyncWarning
import app.duet.mobile.ui.player.PlayerIcons
import app.duet.mobile.ui.player.isTrackActive
import app.duet.mobile.ui.theme.blue
import app.duet.mobile.ui.theme.gold
import app.duet.mobile.ui.theme.mint
import app.duet.mobile.ui.theme.panel
import app.duet.mobile.ui.theme.paper
import app.duet.mobile.ui.theme.rounded
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub
import app.duet.mobile.ui.theme.tint
import kotlinx.coroutines.*

@Composable
internal fun ColumnScope.Catalogue(
    library: Library?,
    query: String,
    onQuery: (String) -> Unit,
    filter: Source?,
    onFilter: (Source?) -> Unit,
    state: LazyListState,
    connected: Set<Source>,
    offlineActive: Boolean,
    downloads: DownloadsSnapshot,
    hasLocalFolders: Boolean,
    activeMediaId: String?,
    isPlaying: Boolean,
    onTogglePlayPause: () -> Unit,
    retry: (Source) -> Unit,
    acceptMassDrop: (Source) -> Unit,
    playNext: (Track) -> Unit,
    addToEnd: (Track) -> Unit,
    unlike: (Track) -> Unit,
    playShuffled: (List<Track>) -> Unit,
    autoRescueEnabled: Boolean,
    onRescueTrack: (Track) -> Unit,
    onStartTrackWave: (Track) -> Unit,
    onDownloadTracks: (List<Track>) -> Unit,
    onRemoveDownload: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onOpenArtist: (Track) -> Unit,
    onOpenAlbum: (Track) -> Unit,
    librarySort: LibrarySort,
    onSelectSort: (LibrarySort) -> Unit,
    hideDuplicates: Boolean,
    duplicatePriority: DuplicatePriority,
    swipeRightPlayNext: Boolean,
    swipeLeftAddEnd: Boolean,
    onOpenAccounts: () -> Unit,
    onOpenOfflineSettings: () -> Unit,
    play: (List<MediaItem>, Int) -> Unit
) {
    if (library == null) { CircularProgressIndicator(); return }
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val offlineReadyKeys = downloads.doneTrackKeys
    val processed = remember(library.tracks, filter, librarySort, hideDuplicates, duplicatePriority, offlineReadyKeys) {
        favoriteOrder(library.tracks, filter, librarySort, offlineReadyKeys, hideDuplicates, duplicatePriority)
    }
    val order = processed.tracks
    val results = remember(order, query) { order.matching(null, query) }
    val hiddenDuplicatesCount = if (query.isBlank()) processed.hiddenCount else 0
    var sortMenuOpen by remember { mutableStateOf(false) }
    val playableCount = remember(results, connected, offlineReadyKeys) {
        results.count { it.isDirectlyPlayable(connected, offlineReadyKeys) }
    }
    val downloadableResults = remember(results, connected, offlineReadyKeys, offlineActive) {
        if (offlineActive) emptyList()
        else results.filter {
            it.source.isOnlineService && it.available && it.source in connected && it.key !in offlineReadyKeys
        }
    }
    var confirmBatchDownload by remember { mutableStateOf(false) }

    if (connected.isEmpty() && library.tracks.isEmpty() && !offlineActive) {
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(panel, RoundedCornerShape(22.dp))
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(30.dp).background(gold, CircleShape))
                    Box(Modifier.offset(x = (-10).dp).size(30.dp).background(blue.copy(alpha = 0.92f), CircleShape))
                }
                Text(
                    text = "Добро пожаловать в Дуэт",
                    color = ink,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Яндекс Музыка, VK Музыка и локальные файлы телефона в одном плеере — общая очередь, перемешивание, оффлайн-загрузки и «Моя волна».",
                    color = sub,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
                Button(
                    onClick = onOpenAccounts,
                    colors = ButtonDefaults.buttonColors(containerColor = sky, contentColor = paper),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = 48.dp)
                ) {
                    Text("Подключить аккаунты", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                }
                OutlinedButton(
                    onClick = onOpenOfflineSettings,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Icon(PlayerIcons.Folder, null, tint = mint, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Добавить локальные папки", color = mint, fontWeight = FontWeight.Medium)
                }
            }
        }
        return
    }
    var pending by remember(order, connected, offlineReadyKeys, offlineActive) { mutableStateOf<Track?>(null) }
    val start by rememberUpdatedState(play)
    LaunchedEffect(pending, order, connected, offlineReadyKeys, offlineActive) {
        val selected = pending ?: return@LaunchedEffect
        val queue = withContext(Dispatchers.Default) {
            favoritePlayback(order, selected, connected, offlineReadyKeys, offlineActive)?.let { plan ->
                plan.items.map { it.asMediaItem() } to plan.start
            }
        }
        if (queue != null) start(queue.first, queue.second)
        pending = null
    }
    fun reset() { scope.launch { state.scrollToItem(0) } }
    if (library.syncing) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 6.dp).height(2.dp))
    val hideSearch by remember(state) { derivedStateOf { state.firstVisibleItemIndex > 0 } }
    if (screens[ScreenOpt.PIN] == 1 || !hideSearch || query.isNotEmpty()) TextField(
        query, { onQuery(it); reset() }, Modifier.fillMaxWidth(), singleLine = true,
        leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = {
            if (query.isNotEmpty()) IconButton({ onQuery(""); reset() }) {
                Icon(Icons.Default.Close, "Очистить")
            }
        },
        placeholder = { Text("Трек или исполнитель", color = sub) }, shape = rounded,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = panel, unfocusedContainerColor = panel,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
        )
    )
    if (screens[ScreenOpt.FAST] == 1 && results.size >= 100) {
        var dragging by remember(results) { mutableStateOf<Float?>(null) }
        val pos by remember(state) { derivedStateOf { state.firstVisibleItemIndex } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(((dragging?.toInt() ?: pos) + 1).coerceAtMost(results.size).toString() + " / " + results.size,
                style = MaterialTheme.typography.labelMedium, color = sub)
            Slider(state = app.duet.mobile.ui.components.controlledSliderState(dragging ?: pos.toFloat(), 0f..results.lastIndex.toFloat()), onValueChange = { dragging = it },
                onValueChangeFinished = {
                    dragging?.let { scope.launch { state.scrollToItem(it.toInt()) } }
                    dragging = null
                }, modifier = Modifier.weight(1f).semantics { contentDescription = "Быстрая прокрутка" })
        }
    }
    val showLocalChip = hasLocalFolders || (library.counts[Source.LOCAL] ?: 0) > 0 || filter == Source.LOCAL
    val filterOptions = remember(showLocalChip) {
        buildList {
            add(null)
            add(Source.YANDEX)
            add(Source.VK)
            if (showLocalChip) add(Source.LOCAL)
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            filterOptions.forEach { s ->
                val count = if (s == null) library.tracks.size else library.counts[s] ?: 0
                val color = s?.tint ?: sky
                FilterChip(
                    selected = s == filter,
                    onClick = { onFilter(s); reset(); focus.clearFocus() },
                    label = { Text((s?.label ?: "Все") + "  " + count, color = if (filter == s) paper else color) },
                    shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = color)
                )
            }
        }
        Box {
            TextButton(
                onClick = { focus.clearFocus(); sortMenuOpen = true },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.heightIn(min = 40.dp)
            ) {
                Icon(PlayerIcons.Sort, contentDescription = "Сортировка", tint = sky, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(librarySort.shortLabel, color = sky, fontSize = 12.sp, maxLines = 1)
            }
            DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                LibrarySort.entries.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = (if (option == librarySort) "✓ " else "") + option.label,
                                color = if (option == librarySort) sky else ink,
                                fontWeight = if (option == librarySort) FontWeight.SemiBold else FontWeight.Normal
                            )
                        },
                        onClick = {
                            sortMenuOpen = false
                            onSelectSort(option)
                            reset()
                        }
                    )
                }
            }
        }
    }
    if (hiddenDuplicatesCount > 0) {
        Text(
            text = "Скрыто дубликатов: $hiddenDuplicatesCount",
            color = sub,
            fontSize = 11.sp,
            modifier = Modifier.padding(bottom = 4.dp)
        )
    }
    library.message?.let { message ->
        Text(
            message, color = sub, fontSize = 12.sp, lineHeight = 17.sp,
            modifier = Modifier.padding(bottom = 6.dp)
        )
    }
    library.warnings.forEach { (service, message) ->
        if (filter == null || filter == service) {
            SyncWarning(
                message = message,
                retry = { retry(service) },
                accept = if (service in library.massDropServices) ({ acceptMassDrop(service) }) else null
            )
        }
    }
    if (pending != null) LinearProgressIndicator(Modifier.fillMaxWidth())

    if (playableCount > 0) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    focus.clearFocus()
                    playShuffled(order)
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = sky.copy(alpha = 0.14f),
                    contentColor = sky
                ),
                border = BorderStroke(1.dp, sky.copy(alpha = 0.35f)),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Icon(
                    imageVector = PlayerIcons.Shuffle,
                    contentDescription = null,
                    tint = sky,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Вперемешку",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
            }
            if (downloadableResults.isNotEmpty()) {
                OutlinedButton(
                    onClick = {
                        focus.clearFocus()
                        if (downloadableResults.size > 20) {
                            confirmBatchDownload = true
                        } else {
                            onDownloadTracks(downloadableResults)
                        }
                    },
                    modifier = Modifier.heightIn(min = 44.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = panel,
                        contentColor = mint
                    ),
                    border = BorderStroke(1.dp, mint.copy(alpha = 0.35f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = PlayerIcons.Download,
                        contentDescription = null,
                        tint = mint,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("Скачать", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
            }
        }
    }

    if (confirmBatchDownload) {
        AlertDialog(
            onDismissRequest = { confirmBatchDownload = false },
            title = { Text("Скачать ${trackCountLabel(downloadableResults.size)}?") },
            text = {
                Text(
                    "Треки будут сохраняться в папку Music/Duet спокойно, по 2 одновременно. " +
                        "В любой момент можно поставить на паузу или отменить в «Настройках → Загрузки и оффлайн»."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmBatchDownload = false
                        onDownloadTracks(downloadableResults)
                    }
                ) {
                    Text("Скачать", color = mint, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmBatchDownload = false }) { Text("Отмена") }
            }
        )
    }

    if (results.isEmpty() && library.tracks.isNotEmpty()) {
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Text("Ничего не найдено", Modifier.padding(top = 20.dp))
        }
    } else if (results.isEmpty() && offlineActive) {
        Box(Modifier.weight(1f).fillMaxWidth().padding(top = 12.dp)) {
            OutlinedButton(
                onClick = onOpenOfflineSettings,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Text("Открыть «Загрузки и оффлайн»", color = mint)
            }
        }
    } else {
        val fadeMs = design.duration(Param.LIST)
        val opacity = remember { androidx.compose.animation.core.Animatable(if (fadeMs == 0) 1f else 0f) }
        LaunchedEffect(fadeMs) {
            if (fadeMs == 0) opacity.snapTo(1f)
            else opacity.animateTo(1f, androidx.compose.animation.core.tween(fadeMs))
        }
        LazyColumn(
            state = state,
            modifier = Modifier.weight(1f).fillMaxWidth().graphicsLayer { alpha = opacity.value },
            contentPadding = PaddingValues(bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(design[Param.GAP].dp)
        ) {
            itemsIndexed(results, key = { _, t -> t.key }) { position, track ->
                val dlRow = downloads.byTrackKey[track.key]
                val isDownloaded = dlRow?.status == DOWNLOAD_STATUS_DONE
                val isDownloading = dlRow?.status == DOWNLOAD_STATUS_DOWNLOADING || dlRow?.status == DOWNLOAD_STATUS_QUEUED
                val playable = track.available
                val otherService = if (track.source == Source.YANDEX) Source.VK else Source.YANDEX
                val canRescue = !offlineActive && track.source.isOnlineService && !playable && autoRescueEnabled && otherService in connected
                val canPlay = playable && (track.isDirectlyPlayable(connected, offlineReadyKeys) || track.source == Source.YANDEX)
                val canQueue = track.isDirectlyPlayable(connected, offlineReadyKeys)
                val isCurrent = isTrackActive(track, activeMediaId)
                var menuOpen by remember(track.key) { mutableStateOf(false) }

                SwipeableTrackRow(
                    eligible = canQueue,
                    swipeRightEnabled = swipeRightPlayNext && canQueue,
                    swipeLeftEnabled = swipeLeftAddEnd && canQueue,
                    onSwipeRight = { playNext(track) },
                    onSwipeLeft = { addToEnd(track) }
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(rounded)

                            .then(
                                if (canPlay || isCurrent || canRescue) Modifier.clickable {
                                    focus.clearFocus()
                                    when {
                                        isCurrent -> onTogglePlayPause()
                                        canRescue -> onRescueTrack(track)
                                        else -> pending = track
                                    }
                                } else Modifier
                            )
                            .trackCard(isCurrent),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TrackPrefix(track.source, position + 1)
                        if (screens[ScreenOpt.ART] == 1) CoverArt(
                            coverUrl = dlRow?.coverLocalPath?.takeIf { it.isNotBlank() } ?: track.coverUrl,
                            source = track.source,
                            size = when (screens[ScreenOpt.DENSITY]) { 1 -> 36.dp; 3 -> 30.dp; else -> 44.dp },
                            cornerRadius = 12.dp,
                            enabled = playable || canRescue,
                            showSourceBadge = screens[ScreenOpt.SOURCE] == 0,
                            label = if (!playable) "Недоступен: ${track.title}" else null
                        )
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            val titlePrefix = when {
                                isCurrent && isPlaying -> "▶ "
                                isCurrent -> "⏸ "
                                else -> ""
                            }
                            Text(
                                text = (if (screens[ScreenOpt.PLAYING] == 1) titlePrefix else "") + track.title,
                                style = design.sampleType(design[app.duet.mobile.settings.Param.TITLE], app.duet.mobile.settings.Param.TITLEFONT),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                                color = when {
                                    isCurrent -> sky
                                    playable -> Color.Unspecified
                                    canRescue -> ink
                                    else -> sub.copy(alpha = 0.65f)
                                }
                            )
                            val subText = when {
                                canRescue -> listOfNotNull(
                                    track.artist.ifBlank { null },
                                    "Найти в ${otherService.label}"
                                ).joinToString(" · ")
                                !playable -> listOfNotNull(track.artist.ifBlank { null }, "Недоступен").joinToString(" · ")
                                isCurrent -> listOfNotNull(
                                    if (isPlaying) "Играет" else "На паузе",
                                    track.artist.ifBlank { null }
                                ).joinToString(" · ")
                                else -> track.artist
                            }
                            Text(
                                text = subText,
                                color = when {
                                    isCurrent -> sky.copy(alpha = 0.85f)
                                    canRescue -> gold.copy(alpha = 0.9f)
                                    playable -> sub
                                    else -> sub.copy(alpha = 0.5f)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 13.sp
                            )
                        }
                        if (isDownloaded) {
                            Icon(
                                imageVector = PlayerIcons.DownloadDone,
                                contentDescription = "Скачан оффлайн",
                                tint = mint,
                                modifier = Modifier.padding(end = 6.dp).size(16.dp)
                            )
                        } else if (isDownloading) {
                            CircularProgressIndicator(
                                modifier = Modifier.padding(end = 6.dp).size(14.dp),
                                strokeWidth = 2.dp,
                                color = sky
                            )
                        }
                        if (screens[ScreenOpt.TIME] == 1) Text(
                            clock(track.duration),
                            color = if (isCurrent) sky else if (playable) sub else sub.copy(alpha = 0.5f),
                            fontSize = 13.sp,
                            modifier = Modifier.padding(end = 2.dp)
                        )
                        Box {
                            IconButton(
                                onClick = { focus.clearFocus(); menuOpen = true },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Default.MoreVert, "Действия с треком: ${track.title}", tint = sub)
                            }
                            ActionSheet(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                if (canQueue) {
                                    DropdownMenuItem(
                                        text = { Text("Играть следующим") },
                                        onClick = { menuOpen = false; playNext(track) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Добавить в конец очереди") },
                                        onClick = { menuOpen = false; addToEnd(track) }
                                    )
                                    if (!offlineActive && (track.source in connected || (track.source == Source.LOCAL && connected.isNotEmpty()))) {
                                        DropdownMenuItem(
                                            text = { Text("Волна по треку") },
                                            onClick = { menuOpen = false; onStartTrackWave(track) }
                                        )
                                    }
                                } else if (canRescue) {
                                    DropdownMenuItem(
                                        text = { Text("Найти и играть из ${otherService.label}") },
                                        onClick = { menuOpen = false; onRescueTrack(track) }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Добавить в плейлист…") },
                                    onClick = { menuOpen = false; onAddToPlaylist(track) }
                                )
                                if (track.artist.isNotBlank()) {
                                    DropdownMenuItem(
                                        text = { Text("Перейти к исполнителю") },
                                        onClick = { menuOpen = false; onOpenArtist(track) }
                                    )
                                }
                                if (!offlineActive && track.source.isOnlineService && track.source in connected) {
                                    DropdownMenuItem(
                                        text = { Text("Открыть альбом") },
                                        onClick = { menuOpen = false; onOpenAlbum(track) }
                                    )
                                }
                                if (track.source.isOnlineService && playable) {
                                    if (isDownloaded || isDownloading) {
                                        DropdownMenuItem(
                                            text = { Text("Удалить из загрузок") },
                                            onClick = { menuOpen = false; onRemoveDownload(track) }
                                        )
                                    } else if (!offlineActive && track.source in connected) {
                                        DropdownMenuItem(
                                            text = { Text("Скачать оффлайн") },
                                            onClick = { menuOpen = false; onDownloadTracks(listOf(track)) }
                                        )
                                    }
                                }
                                DropdownMenuItem(
                                    text = { Text("Поделиться") },
                                    onClick = { menuOpen = false; context.shareTrack(track) }
                                )
                                if (track.source.isOnlineService) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (track.source == Source.YANDEX) "Открыть в Яндекс Музыке"
                                                else "Открыть в VK"
                                            )
                                        },
                                        onClick = { menuOpen = false; context.openTrack(track) }
                                    )
                                    if (!offlineActive && track.source in connected) {
                                        DropdownMenuItem(
                                            text = { Text("Убрать из избранного") },
                                            onClick = { menuOpen = false; unlike(track) }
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
}

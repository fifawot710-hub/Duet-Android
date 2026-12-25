package app.duet.mobile.ui.library

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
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
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.clock
import app.duet.mobile.core.matching
import app.duet.mobile.playback.asMediaItem
import app.duet.mobile.queue.playlist
import app.duet.mobile.sync.Library
import app.duet.mobile.ui.components.CoverArt
import app.duet.mobile.ui.components.SyncWarning
import app.duet.mobile.ui.player.PlayerIcons
import app.duet.mobile.ui.player.isTrackActive
import app.duet.mobile.ui.theme.blue
import app.duet.mobile.ui.theme.gold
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
    onOpenAccounts: () -> Unit,
    play: (List<MediaItem>, Int) -> Unit
) {
    if (library == null) { CircularProgressIndicator(); return }
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val results = remember(library, filter, query) { library.tracks.matching(filter, query) }
    val playableCount = remember(results, connected) {
        results.count { it.available && it.source in connected }
    }
    if (connected.isEmpty() && library.tracks.isEmpty()) {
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
                    color = Color(0xFFF6F4FC),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Яндекс Музыка и VK Музыка в одном плеере — общая очередь, перемешивание и «Моя волна». Войдите в один или оба сервиса, чтобы загрузить свою музыку.",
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
            }
        }
        return
    }
    var pending by remember(results, connected) { mutableStateOf<Track?>(null) }
    val start by rememberUpdatedState(play)
    LaunchedEffect(pending, results, connected) {
        val selected = pending ?: return@LaunchedEffect
        val queue = withContext(Dispatchers.Default) {
            playlist(results, selected, connected)?.let { plan ->
                plan.items.map { it.asMediaItem() } to plan.start
            }
        }
        if (queue != null) start(queue.first, queue.second)
        pending = null
    }
    fun reset() { scope.launch { state.scrollToItem(0) } }
    if (library.syncing) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 6.dp).height(2.dp))
    TextField(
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
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        listOf(null, Source.YANDEX, Source.VK).forEach { s ->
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
        OutlinedButton(
            onClick = {
                focus.clearFocus()
                playShuffled(results)
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp)
                .heightIn(min = 44.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = sky.copy(alpha = 0.14f),
                contentColor = sky
            ),
            border = BorderStroke(1.dp, sky.copy(alpha = 0.35f)),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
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
    }

    if (results.isEmpty() && library.tracks.isNotEmpty()) {
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Text("Ничего не найдено", Modifier.padding(top = 20.dp))
        }
    } else {
        LazyColumn(
            state = state,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(results, key = { it.key }) { track ->
                val playable = track.available
                val otherService = if (track.source == Source.YANDEX) Source.VK else Source.YANDEX
                val canRescue = !playable && autoRescueEnabled && otherService in connected
                val canPlay = playable && (track.source == Source.YANDEX || track.source in connected)
                val canQueue = playable && track.source in connected
                val isCurrent = isTrackActive(track, activeMediaId)
                var menuOpen by remember(track.key) { mutableStateOf(false) }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(rounded)
                        .background(if (isCurrent) sky.copy(alpha = 0.14f) else Color.Transparent)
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
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverArt(
                        coverUrl = track.coverUrl,
                        source = track.source,
                        size = 44.dp,
                        cornerRadius = 12.dp,
                        enabled = playable || canRescue,
                        showSourceBadge = true,
                        label = if (!playable) "Недоступен: ${track.title}" else null
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        val titlePrefix = when {
                            isCurrent && isPlaying -> "▶ "
                            isCurrent -> "⏸ "
                            else -> ""
                        }
                        Text(
                            text = titlePrefix + track.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                            color = when {
                                isCurrent -> sky
                                playable -> Color.Unspecified
                                canRescue -> Color(0xFFD5D2E3)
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
                    Text(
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
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (canQueue) {
                                DropdownMenuItem(
                                    text = { Text("Играть следующим") },
                                    onClick = { menuOpen = false; playNext(track) }
                                )
                                DropdownMenuItem(
                                    text = { Text("Добавить в конец очереди") },
                                    onClick = { menuOpen = false; addToEnd(track) }
                                )
                                DropdownMenuItem(
                                    text = { Text("Волна по треку") },
                                    onClick = { menuOpen = false; onStartTrackWave(track) }
                                )
                            } else if (canRescue) {
                                DropdownMenuItem(
                                    text = { Text("Найти и играть из ${otherService.label}") },
                                    onClick = { menuOpen = false; onRescueTrack(track) }
                                )
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (track.source == Source.YANDEX) "Открыть в Яндекс Музыке"
                                        else "Открыть в VK"
                                    )
                                },
                                onClick = { menuOpen = false; context.openTrack(track) }
                            )
                            if (track.source in connected) {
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

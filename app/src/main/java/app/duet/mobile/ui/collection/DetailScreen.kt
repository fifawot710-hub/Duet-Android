package app.duet.mobile.ui.collection

import app.duet.mobile.ui.theme.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import app.duet.mobile.ui.components.trackCard
import app.duet.mobile.ui.components.TrackPrefix
import app.duet.mobile.ui.settings.sampleType
import app.duet.mobile.settings.ScreenOpt
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.duet.mobile.core.CollectionDetail
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.clock
import app.duet.mobile.downloads.DOWNLOAD_STATUS_DONE
import app.duet.mobile.downloads.DOWNLOAD_STATUS_DOWNLOADING
import app.duet.mobile.downloads.DOWNLOAD_STATUS_QUEUED
import app.duet.mobile.downloads.DownloadsSnapshot
import app.duet.mobile.queue.isDirectlyPlayable
import app.duet.mobile.sources.Sources
import app.duet.mobile.ui.components.CoverArt
import app.duet.mobile.ui.components.SwipeableTrackRow
import app.duet.mobile.ui.library.shareTrack
import app.duet.mobile.ui.player.PlayerIcons
import app.duet.mobile.ui.player.isTrackActive
import app.duet.mobile.ui.theme.gold
import app.duet.mobile.ui.theme.mint
import app.duet.mobile.ui.theme.panel
import app.duet.mobile.ui.theme.paper
import app.duet.mobile.ui.theme.rounded
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub
import kotlinx.coroutines.flow.Flow

/**
 * Full list screen for a Playlist (own Duet playlist, Yandex/VK playlist, or search), Album, or Artist.
 */
@Composable
internal fun DetailScreen(
    detail: CollectionDetail,
    connected: Set<Source>,
    offlineActive: Boolean,
    downloads: DownloadsSnapshot,
    observeLocalPlaylistTracks: (String) -> Flow<List<Track>>,
    activeMediaId: String?,
    isPlaying: Boolean,
    onTogglePlayPause: () -> Unit,
    isLiked: (Track) -> Boolean,
    likeBusy: Set<String>,
    onBack: () -> Unit,
    onPlayTracks: (List<Track>, Int, Boolean) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToEnd: (Track) -> Unit,
    onStartTrackWave: (Track) -> Unit,
    onToggleLike: (Track) -> Unit,
    onDownloadTracks: (List<Track>) -> Unit,
    onRemoveDownload: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onOpenArtist: (Track) -> Unit,
    onOpenAlbum: (Track) -> Unit,
    swipeRightPlayNext: Boolean,
    swipeLeftAddEnd: Boolean,
    onRemoveFromLocalPlaylist: (playlistId: String, trackKey: String) -> Unit,
    onMoveInLocalPlaylist: (playlistId: String, fromIndex: Int, toIndex: Int) -> Unit
) {
    BackHandler { onBack() }
    val context = LocalContext.current

    val localPlaylistId = (detail as? CollectionDetail.Playlist)
        ?.item?.takeIf { it.isLocalDuetPlaylist }?.id

    var tracks by remember(detail) { mutableStateOf<List<Track>>(emptyList()) }
    var loading by remember(detail) { mutableStateOf(localPlaylistId == null) }
    var error by remember(detail) { mutableStateOf<String?>(null) }
    var reloadSeq by remember(detail) { mutableIntStateOf(0) }

    if (localPlaylistId != null) {
        val flow = remember(localPlaylistId) { observeLocalPlaylistTracks(localPlaylistId) }
        LaunchedEffect(flow) {
            loading = false
            error = null
            flow.collect { tracks = it }
        }
    } else {
        LaunchedEffect(detail, reloadSeq) {
            loading = true
            error = null
            try {
                tracks = Sources.loadDetailTracks(detail)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Не удалось загрузить треки"
            } finally {
                loading = false
            }
        }
    }

    val offlineReadyKeys = downloads.doneTrackKeys
    val playableTracks = remember(tracks, connected, offlineReadyKeys, offlineActive) {
        tracks.filter { t ->
            if (offlineActive) t.source == Source.LOCAL || t.key in offlineReadyKeys
            else t.isDirectlyPlayable(connected, offlineReadyKeys)
        }
    }
    val downloadableTracks = remember(tracks, connected, offlineReadyKeys, offlineActive) {
        if (offlineActive) emptyList()
        else tracks.filter {
            it.source.isOnlineService && it.available && it.source in connected && it.key !in offlineReadyKeys
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад", tint = ink)
            }
            Text(
                text = when {
                    localPlaylistId != null -> "Плейлист Дуэта"
                    detail is CollectionDetail.Playlist -> "Плейлист"
                    detail is CollectionDetail.Album -> "Альбом"
                    else -> "Исполнитель"
                },
                color = sub,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (localPlaylistId != null) "Дуэт" else detail.source.label,
                color = if (localPlaylistId != null) mint else sky,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 14.dp)
        ) {
            item(key = "detail-header") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverArt(
                        coverUrl = tracks.firstNotNullOfOrNull { it.coverUrl } ?: detail.coverUrl,
                        source = detail.source,
                        size = 96.dp,
                        cornerRadius = if (detail is CollectionDetail.Artist) 48.dp else 16.dp,
                        showSourceBadge = true
                    )
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(
                            text = detail.title,
                            color = ink,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subText = when (detail) {
                            is CollectionDetail.Playlist -> listOfNotNull(
                                detail.item.subtitle?.takeIf { it.isNotBlank() && !detail.item.isLocalDuetPlaylist },
                                if (tracks.isNotEmpty() || localPlaylistId != null) trackCountLabel(tracks.size)
                                else detail.item.trackCount.takeIf { it > 0 }?.let(::trackCountLabel)
                            ).joinToString(" · ")
                            is CollectionDetail.Album -> listOfNotNull(
                                detail.item.artist.takeIf { it.isNotBlank() },
                                detail.item.year?.toString(),
                                if (tracks.isNotEmpty()) trackCountLabel(tracks.size) else null
                            ).joinToString(" · ")
                            is CollectionDetail.Artist -> if (tracks.isNotEmpty()) trackCountLabel(tracks.size) else detail.source.label
                        }
                        if (subText.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(subText, color = sub, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                if (playableTracks.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { onPlayTracks(playableTracks, 0, false) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = sky, contentColor = paper)
                        ) {
                            Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Слушать", fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = { onPlayTracks(playableTracks, 0, true) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = panel),
                            border = BorderStroke(1.dp, sub.copy(alpha = 0.35f))
                        ) {
                            Icon(PlayerIcons.Shuffle, null, tint = sky, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Вперемешку", color = ink)
                        }
                    }
                }

                if (downloadableTracks.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { onDownloadTracks(downloadableTracks) },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).heightIn(min = 44.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = mint.copy(alpha = 0.12f),
                            contentColor = mint
                        ),
                        border = BorderStroke(1.dp, mint.copy(alpha = 0.35f))
                    ) {
                        Icon(PlayerIcons.Download, null, tint = mint, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Скачать оффлайн (${downloadableTracks.size})",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                    }
                }

                if (loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                }
                error?.let { err ->
                    Column(Modifier.padding(vertical = 8.dp)) {
                        Text(err, color = gold, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(onClick = { reloadSeq++ }) { Text("Повторить") }
                    }
                }
                if (!loading && error == null && tracks.isEmpty()) {
                    Text(
                        text = if (localPlaylistId != null) {
                            "Плейлист пока пуст. Добавьте любые треки через меню ⋮ («Добавить в плейлист…»)."
                        } else {
                            "Треков не найдено"
                        },
                        color = sub,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                }
            }

            itemsIndexed(tracks, key = { i, t -> "$i:${t.key}" }) { idx, track ->
                val dlRow = downloads.byTrackKey[track.key]
                val isDownloaded = dlRow?.status == DOWNLOAD_STATUS_DONE
                val isDownloading = dlRow?.status == DOWNLOAD_STATUS_DOWNLOADING || dlRow?.status == DOWNLOAD_STATUS_QUEUED
                val playable = if (offlineActive) {
                    track.source == Source.LOCAL || isDownloaded
                } else {
                    track.isDirectlyPlayable(connected, offlineReadyKeys)
                }
                val isCurrent = isTrackActive(track, activeMediaId)
                val liked = track.source.isOnlineService && isLiked(track)
                val busy = track.key in likeBusy
                var menuOpen by remember(track.key) { mutableStateOf(false) }

                SwipeableTrackRow(
                    eligible = playable,
                    swipeRightEnabled = swipeRightPlayNext && playable,
                    swipeLeftEnabled = swipeLeftAddEnd && playable,
                    onSwipeRight = { onPlayNext(track) },
                    onSwipeLeft = { onAddToEnd(track) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(rounded)

                            .then(if (playable || isCurrent) Modifier.clickable {
                                if (isCurrent) {
                                    onTogglePlayPause()
                                } else {
                                    val playIdx = playableTracks.indexOfFirst { it.key == track.key }.coerceAtLeast(0)
                                    onPlayTracks(playableTracks, playIdx, false)
                                }
                            } else Modifier)
                            .trackCard(isCurrent),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TrackPrefix(track.source)
                        if (screens[ScreenOpt.ART] == 1) CoverArt(
                            coverUrl = dlRow?.coverLocalPath?.takeIf { it.isNotBlank() } ?: track.coverUrl,
                            source = track.source,
                            size = when (screens[ScreenOpt.DENSITY]) { 1 -> 36.dp; 3 -> 30.dp; else -> 44.dp },
                            cornerRadius = 10.dp,
                            enabled = playable,
                            showSourceBadge = screens[ScreenOpt.SOURCE] == 0
                        )
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            val titlePrefix = when {
                                isCurrent && isPlaying -> "▶ "
                                isCurrent -> "⏸ "
                                else -> ""
                            }
                            Text(
                                text = (if (screens[ScreenOpt.PLAYING] == 1) titlePrefix else "") + track.title,
                                style = design.sampleType(design[app.duet.mobile.settings.Param.TITLE], app.duet.mobile.settings.Param.TITLEFONT),
                                color = when {
                                    isCurrent -> sky
                                    playable -> ink
                                    else -> sub.copy(alpha = 0.65f)
                                },
                                fontSize = 15.sp,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val subLine = when {
                                !playable && offlineActive -> listOfNotNull(track.artist.ifBlank { null }, "Не скачан").joinToString(" · ")
                                !playable -> listOfNotNull(track.artist.ifBlank { null }, "Недоступен").joinToString(" · ")
                                isCurrent -> listOfNotNull(
                                    if (isPlaying) "Играет" else "На паузе",
                                    track.artist.ifBlank { null }
                                ).joinToString(" · ")
                                else -> track.artist
                            }
                            Text(
                                text = subLine,
                                color = when {
                                    isCurrent -> sky.copy(alpha = 0.85f)
                                    playable -> sub
                                    else -> sub.copy(alpha = 0.5f)
                                },
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isDownloaded) {
                            Icon(
                                imageVector = PlayerIcons.DownloadDone,
                                contentDescription = "Скачан оффлайн",
                                tint = mint,
                                modifier = Modifier.padding(end = 4.dp).size(16.dp)
                            )
                        } else if (isDownloading) {
                            CircularProgressIndicator(
                                modifier = Modifier.padding(end = 4.dp).size(14.dp),
                                strokeWidth = 2.dp,
                                color = sky
                            )
                        }
                        if (screens[ScreenOpt.TIME] == 1) Text(
                            text = clock(track.duration),
                            color = if (isCurrent) sky else if (playable) sub else sub.copy(alpha = 0.5f),
                            fontSize = 12.sp
                        )
                        if (track.source.isOnlineService && !offlineActive && track.source in connected) {
                            IconButton(
                                onClick = { onToggleLike(track) },
                                enabled = !busy,
                                modifier = Modifier
                                    .size(44.dp)
                                    .semantics {
                                        contentDescription = if (liked) "Убрать из избранного" else "Добавить в избранное"
                                    }
                            ) {
                                Icon(
                                    imageVector = if (liked) PlayerIcons.HeartFilled else PlayerIcons.HeartOutline,
                                    contentDescription = null,
                                    tint = if (liked) LocalPaint.current?.get(app.duet.mobile.settings.PaintRole.LIKE) ?: sky else sub,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
                        Box {
                            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(44.dp)) {
                                Icon(Icons.Default.MoreVert, "Действия с треком", tint = sub)
                            }
                            ActionSheet(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                if (playable) {
                                    DropdownMenuItem(
                                        text = { Text("Играть следующим") },
                                        onClick = { menuOpen = false; onPlayNext(track) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Добавить в конец очереди") },
                                        onClick = { menuOpen = false; onAddToEnd(track) }
                                    )
                                    if (!offlineActive && (track.source in connected || (track.source == Source.LOCAL && connected.isNotEmpty()))) {
                                        DropdownMenuItem(
                                            text = { Text("Волна по треку") },
                                            onClick = { menuOpen = false; onStartTrackWave(track) }
                                        )
                                    }
                                }
                                if (localPlaylistId == null) {
                                    DropdownMenuItem(
                                        text = { Text("Добавить в плейлист…") },
                                        onClick = { menuOpen = false; onAddToPlaylist(track) }
                                    )
                                }
                                if (track.artist.isNotBlank()) {
                                    DropdownMenuItem(
                                        text = { Text("Перейти к исполнителю") },
                                        onClick = { menuOpen = false; onOpenArtist(track) }
                                    )
                                }
                                if (detail !is CollectionDetail.Album && !offlineActive && track.source.isOnlineService && track.source in connected) {
                                    DropdownMenuItem(
                                        text = { Text("Открыть альбом") },
                                        onClick = { menuOpen = false; onOpenAlbum(track) }
                                    )
                                }
                                if (track.source.isOnlineService && track.available) {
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
                                if (localPlaylistId != null) {
                                    if (idx > 0) {
                                        DropdownMenuItem(
                                            text = { Text("Поднять выше") },
                                            onClick = { menuOpen = false; onMoveInLocalPlaylist(localPlaylistId, idx, idx - 1) }
                                        )
                                    }
                                    if (idx < tracks.lastIndex) {
                                        DropdownMenuItem(
                                            text = { Text("Опустить ниже") },
                                            onClick = { menuOpen = false; onMoveInLocalPlaylist(localPlaylistId, idx, idx + 1) }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Убрать из плейлиста") },
                                        onClick = { menuOpen = false; onRemoveFromLocalPlaylist(localPlaylistId, track.key) }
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

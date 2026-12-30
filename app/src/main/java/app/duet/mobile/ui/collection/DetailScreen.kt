package app.duet.mobile.ui.collection

import app.duet.mobile.appText
import app.duet.mobile.R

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
    localIds: Set<String>,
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
    onMoveInLocalPlaylist: (playlistId: String, trackKey: String, delta: Int) -> Unit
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
                error = e.message ?: appText(R.string.msg_couldn_t_load_tracks)
            } finally {
                loading = false
            }
        }
    }

    val offlineReadyKeys = downloads.doneTrackKeys
    val playableTracks = remember(tracks, connected, offlineReadyKeys, offlineActive, localIds) {
        tracks.filter { t ->
            if (t.source == Source.LOCAL) t.id in localIds
            else if (offlineActive) t.key in offlineReadyKeys
            else t.isDirectlyPlayable(connected, offlineReadyKeys)
        }
    }
    val downloadableTracks = remember(tracks, connected, offlineReadyKeys, offlineActive, localIds) {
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
                Icon(Icons.AutoMirrored.Filled.ArrowBack, appText(R.string.msg_back), tint = ink)
            }
            Text(
                text = when {
                    localPlaylistId != null -> appText(R.string.msg_duet_playlist)
                    detail is CollectionDetail.Playlist -> appText(R.string.msg_playlist)
                    detail is CollectionDetail.Album -> appText(R.string.msg_album)
                    else -> appText(R.string.msg_artist)
                },
                color = sub,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (localPlaylistId != null) appText(R.string.app_name) else detail.source.label,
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
                            Text(appText(R.string.msg_play), fontWeight = FontWeight.SemiBold)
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
                            Text(appText(R.string.msg_shuffle), color = ink)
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
                            text = appText(R.string.msg_download_46, downloadableTracks.size),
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
                        OutlinedButton(onClick = { reloadSeq++ }) { Text(appText(R.string.msg_retry)) }
                    }
                }
                if (!loading && error == null && tracks.isEmpty()) {
                    Text(
                        text = if (localPlaylistId != null) {
                            appText(R.string.msg_this_playlist_is_empty_choose_add)
                        } else {
                            appText(R.string.msg_no_tracks_found)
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
                val playable = if (track.source == Source.LOCAL) track.id in localIds else if (offlineActive) {
                    isDownloaded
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

                            .then(if (playable || (isCurrent && track.source != Source.LOCAL)) Modifier.clickable {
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
                                !playable && offlineActive && track.source != Source.LOCAL -> listOfNotNull(track.artist.ifBlank { null }, appText(R.string.msg_not_downloaded)).joinToString(" · ")
                                !playable -> listOfNotNull(track.artist.ifBlank { null }, appText(R.string.msg_unavailable_20)).joinToString(" · ")
                                isCurrent -> listOfNotNull(
                                    if (isPlaying) appText(R.string.msg_playing) else appText(R.string.msg_paused),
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
                                contentDescription = appText(R.string.msg_downloaded),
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
                                        contentDescription = if (liked) appText(R.string.msg_remove_from_favorites) else appText(R.string.msg_add_to_favorites)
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
                                Icon(Icons.Default.MoreVert, appText(R.string.msg_track_actions_52), tint = sub)
                            }
                            ActionSheet(expanded = menuOpen, startExpanded = true, onDismissRequest = { menuOpen = false }) {
                                if (playable) {
                                    TrackActionItem(MusicSymbol.PLAY_NEXT, appText(R.string.msg_play_next),
                                        onClick = { menuOpen = false; onPlayNext(track) }
                                    )
                                    TrackActionItem(MusicSymbol.APPEND, appText(R.string.msg_add_to_end_of_queue),
                                        onClick = { menuOpen = false; onAddToEnd(track) }
                                    )
                                    if (!offlineActive && (track.source in connected || (track.source == Source.LOCAL && connected.isNotEmpty()))) {
                                        TrackActionItem(MusicSymbol.WAVE, appText(R.string.msg_track_radio),
                                            onClick = { menuOpen = false; onStartTrackWave(track) }
                                        )
                                    }
                                }
                                if (localPlaylistId == null) {
                                    TrackActionItem(MusicSymbol.PLAYLIST, appText(R.string.msg_add_to_playlist),
                                        onClick = { menuOpen = false; onAddToPlaylist(track) }
                                    )
                                }
                                if (track.artist.isNotBlank()) {
                                    TrackActionItem(MusicSymbol.ARTIST, appText(R.string.msg_go_to_artist),
                                        onClick = { menuOpen = false; onOpenArtist(track) }
                                    )
                                }
                                if (detail !is CollectionDetail.Album && !offlineActive && track.source.isOnlineService && track.source in connected) {
                                    TrackActionItem(MusicSymbol.ALBUM, appText(R.string.msg_open_album),
                                        onClick = { menuOpen = false; onOpenAlbum(track) }
                                    )
                                }
                                if (track.source.isOnlineService && track.available) {
                                    if (isDownloaded || isDownloading) {
                                        TrackActionItem(MusicSymbol.DELETE, appText(R.string.msg_remove_download),
                                            onClick = { menuOpen = false; onRemoveDownload(track) }
                                        )
                                    } else if (!offlineActive && track.source in connected) {
                                        TrackActionItem(MusicSymbol.DOWNLOAD, appText(R.string.msg_download),
                                            onClick = { menuOpen = false; onDownloadTracks(listOf(track)) }
                                        )
                                    }
                                }
                                TrackActionItem(MusicSymbol.SHARE, appText(R.string.msg_share),
                                    onClick = { menuOpen = false; context.shareTrack(track) }
                                )
                                if (localPlaylistId != null) {
                                    if (idx > 0) {
                                        TrackActionItem(MusicSymbol.UP, appText(R.string.msg_move_up),
                                            onClick = { menuOpen = false; onMoveInLocalPlaylist(localPlaylistId, track.key, -1) }
                                        )
                                    }
                                    if (idx < tracks.lastIndex) {
                                        TrackActionItem(MusicSymbol.DOWN, appText(R.string.msg_move_down),
                                            onClick = { menuOpen = false; onMoveInLocalPlaylist(localPlaylistId, track.key, +1) }
                                        )
                                    }
                                    TrackActionItem(MusicSymbol.REMOVE, appText(R.string.msg_remove_from_playlist),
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

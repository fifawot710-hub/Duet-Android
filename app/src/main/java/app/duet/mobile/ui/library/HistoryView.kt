package app.duet.mobile.ui.library

import app.duet.mobile.appText

import app.duet.mobile.ui.theme.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.clock
import app.duet.mobile.database.PlayHistoryRow
import app.duet.mobile.downloads.DOWNLOAD_STATUS_DONE
import app.duet.mobile.downloads.DOWNLOAD_STATUS_DOWNLOADING
import app.duet.mobile.downloads.DOWNLOAD_STATUS_QUEUED
import app.duet.mobile.downloads.DownloadsSnapshot
import app.duet.mobile.R
import androidx.compose.ui.res.stringResource
import app.duet.mobile.playback.toTrackOrNull
import app.duet.mobile.queue.isDirectlyPlayable
import app.duet.mobile.ui.components.CoverArt
import app.duet.mobile.ui.player.isTrackActive

@Composable
internal fun HistoryView(
    localIds: Set<String>,
    rows: List<PlayHistoryRow>,
    historyEnabled: Boolean,
    connected: Set<Source>,
    offlineActive: Boolean,
    downloads: DownloadsSnapshot,
    activeMediaId: String?,
    isPlaying: Boolean,
    onTogglePlayPause: () -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToEnd: (Track) -> Unit,
    onStartTrackWave: (Track) -> Unit,
    onDownloadTrack: (Track) -> Unit,
    onRemoveDownload: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onOpenArtist: (Track) -> Unit,
    onOpenAlbum: (Track) -> Unit
) {
    val context = LocalContext.current
    val locale = androidx.compose.ui.platform.LocalResources.current.configuration.locales[0]
    val zone = java.time.ZoneId.systemDefault()
    val today = java.time.LocalDate.now(zone)
    val todayText = stringResource(R.string.hist_today)
    val yesterdayText = stringResource(R.string.hist_yesterday)
    val dateTime = remember(locale) { java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm", locale) }
    val time = remember(locale) { java.time.format.DateTimeFormatter.ofPattern("HH:mm", locale) }
    val offlineReadyKeys = downloads.doneTrackKeys

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (!historyEnabled) {
            item(key = "history-paused-banner") {
                Text(
                    text = stringResource(R.string.hist_paused),
                    color = gold,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(panel, RoundedCornerShape(14.dp))
                        .padding(12.dp)
                )
            }
        }

        if (rows.isEmpty()) {
            item(key = "history-empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 24.dp)
                        .background(panel, RoundedCornerShape(18.dp))
                        .padding(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = stringResource(R.string.hist_empty),
                            color = ink,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.hist_empty_hint),
                            color = sub,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
            }
        } else {
            itemsIndexed(rows, key = { _, r -> "h:${r.id}" }) { index, row ->
                val track = row.toTrackOrNull() ?: return@itemsIndexed
                val dlRow = downloads.byTrackKey[track.key]
                val isDownloaded = dlRow?.status == DOWNLOAD_STATUS_DONE
                val isDownloading = dlRow?.status == DOWNLOAD_STATUS_DOWNLOADING || dlRow?.status == DOWNLOAD_STATUS_QUEUED
                val canPlay = if (track.source == Source.LOCAL) track.id in localIds else if (offlineActive) {
                    isDownloaded
                } else {
                    track.isDirectlyPlayable(connected, offlineReadyKeys)
                }
                val isCurrent = isTrackActive(track, activeMediaId)
                var menuOpen by remember(row.id) { mutableStateOf(false) }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(rounded)
                        .background(if (isCurrent) sky.copy(alpha = 0.14f) else Color.Transparent)
                        .then(
                            if (canPlay || (isCurrent && track.source != Source.LOCAL)) Modifier.clickable {
                                if (isCurrent) {
                                    onTogglePlayPause()
                                } else {
                                    // Keep the original recent-history queue (200), but include
                                    // older selections without converting the entire log on tap.
                                    val from = if (index < 200) 0 else index
                                    val window = rows.subList(from, minOf(from + 200, rows.size))
                                    val playable = window.mapNotNull { it.toTrackOrNull() }.filter {
                                        if (it.source == Source.LOCAL) it.id in localIds
                                        else if (offlineActive) it.key in offlineReadyKeys
                                        else it.isDirectlyPlayable(connected, offlineReadyKeys)
                                    }.distinctBy { it.key }
                                    val start = playable.indexOfFirst { it.key == track.key }
                                    if (start >= 0) onPlayTracks(playable, start)
                                }
                            } else Modifier
                        )
                        .padding(vertical = 7.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverArt(
                        coverUrl = dlRow?.coverLocalPath?.takeIf { it.isNotBlank() } ?: track.coverUrl,
                        source = track.source,
                        size = 44.dp,
                        cornerRadius = 10.dp,
                        enabled = canPlay,
                        showSourceBadge = true
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        val prefix = when {
                            isCurrent && isPlaying -> "▶ "
                            isCurrent -> "⏸ "
                            else -> ""
                        }
                        Text(
                            text = prefix + track.title,
                            color = if (isCurrent) sky else if (canPlay) ink else sub,
                            fontSize = 14.sp,
                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val at = java.time.Instant.ofEpochMilli(row.playedAtMs).atZone(zone)
                        val whenLabel = when (at.toLocalDate()) {
                            today -> "$todayText · ${time.format(at)}"
                            today.minusDays(1) -> "$yesterdayText · ${time.format(at)}"
                            else -> dateTime.format(at)
                        }
                        val rescueNote = row.rescuedFrom?.let {
                            val src = runCatching { Source.valueOf(it).label }.getOrNull()
                            if (src != null) stringResource(R.string.hist_rescue, src) else null
                        }
                        val subLine = listOfNotNull(
                            if (!canPlay && track.source == Source.LOCAL) appText(R.string.msg_unavailable_20) else null,
                            track.artist.ifBlank { null },
                            rescueNote
                        ).joinToString(" · ")
                        Text(whenLabel, color = sub, fontSize = 12.sp)
                        if (subLine.isNotBlank()) Text(
                            text = subLine,
                            color = if (isCurrent) sky.copy(alpha = 0.85f) else sub,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (track.duration > 0L) {
                        Text(clock(track.duration), color = sub, fontSize = 12.sp)
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.MoreVert, appText(R.string.msg_track_actions_52), tint = sub)
                        }
                        ActionSheet(expanded = menuOpen, startExpanded = true, onDismissRequest = { menuOpen = false }) {
                            if (canPlay) {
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
                            TrackActionItem(MusicSymbol.PLAYLIST, appText(R.string.msg_add_to_playlist),
                                onClick = { menuOpen = false; onAddToPlaylist(track) }
                            )
                            if (track.artist.isNotBlank()) {
                                TrackActionItem(MusicSymbol.ARTIST, appText(R.string.msg_go_to_artist),
                                    onClick = { menuOpen = false; onOpenArtist(track) }
                                )
                            }
                            if (!offlineActive && track.source.isOnlineService && track.source in connected) {
                                TrackActionItem(MusicSymbol.ALBUM, appText(R.string.msg_open_album),
                                    onClick = { menuOpen = false; onOpenAlbum(track) }
                                )
                            }
                            if (track.source.isOnlineService) {
                                if (isDownloaded || isDownloading) {
                                    TrackActionItem(MusicSymbol.DELETE, appText(R.string.msg_remove_download),
                                        onClick = { menuOpen = false; onRemoveDownload(track) }
                                    )
                                } else if (!offlineActive && track.source in connected) {
                                    TrackActionItem(MusicSymbol.DOWNLOAD, appText(R.string.msg_download),
                                        onClick = { menuOpen = false; onDownloadTrack(track) }
                                    )
                                }
                                TrackActionItem(MusicSymbol.EXTERNAL,
                                        if (track.source == Source.YANDEX) appText(R.string.msg_open_in_yandex_music) else appText(R.string.msg_open_in_vk),
                                    onClick = { menuOpen = false; context.openTrack(track) }
                                )
                            }
                            TrackActionItem(MusicSymbol.SHARE, appText(R.string.msg_share),
                                onClick = { menuOpen = false; context.shareTrack(track) }
                            )
                        }
                    }
                }
            }
        }
    }
}

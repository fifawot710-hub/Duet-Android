package app.duet.mobile.ui.collection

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
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.duet.mobile.core.CollectionDetail
import app.duet.mobile.core.Track
import app.duet.mobile.core.clock
import app.duet.mobile.sources.Sources
import app.duet.mobile.ui.components.CoverArt
import app.duet.mobile.ui.player.PlayerIcons
import app.duet.mobile.ui.player.isTrackActive
import app.duet.mobile.ui.theme.gold
import app.duet.mobile.ui.theme.panel
import app.duet.mobile.ui.theme.paper
import app.duet.mobile.ui.theme.rounded
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub

/**
 * Full list screen for a Playlist (own or from search), Album, or Artist.
 */
@Composable
internal fun DetailScreen(
    detail: CollectionDetail,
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
    onToggleLike: (Track) -> Unit
) {
    BackHandler { onBack() }

    var tracks by remember(detail) { mutableStateOf<List<Track>>(emptyList()) }
    var loading by remember(detail) { mutableStateOf(true) }
    var error by remember(detail) { mutableStateOf<String?>(null) }
    var reloadSeq by remember(detail) { mutableIntStateOf(0) }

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

    val playableTracks = remember(tracks) { tracks.filter { it.available } }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад", tint = Color(0xFFF6F4FC))
            }
            Text(
                text = when (detail) {
                    is CollectionDetail.Playlist -> "Плейлист"
                    is CollectionDetail.Album -> "Альбом"
                    is CollectionDetail.Artist -> "Исполнитель"
                },
                color = sub,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(detail.source.label, color = sky, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
                        coverUrl = detail.coverUrl,
                        source = detail.source,
                        size = 96.dp,
                        cornerRadius = if (detail is CollectionDetail.Artist) 48.dp else 16.dp,
                        showSourceBadge = true
                    )
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(
                            text = detail.title,
                            color = Color(0xFFF6F4FC),
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subText = when (detail) {
                            is CollectionDetail.Playlist -> listOfNotNull(
                                detail.item.subtitle?.takeIf { it.isNotBlank() },
                                if (tracks.isNotEmpty()) trackCountLabel(tracks.size)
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
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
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
                            Text("Вперемешку", color = Color(0xFFF6F4FC))
                        }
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
                    Text("Треков не найдено", color = sub, fontSize = 14.sp, modifier = Modifier.padding(top = 12.dp))
                }
            }

            itemsIndexed(tracks, key = { i, t -> "$i:${t.key}" }) { _, track ->
                val playable = track.available
                val isCurrent = isTrackActive(track, activeMediaId)
                val liked = isLiked(track)
                val busy = track.key in likeBusy
                var menuOpen by remember(track.key) { mutableStateOf(false) }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(rounded)
                        .background(if (isCurrent) sky.copy(alpha = 0.14f) else Color.Transparent)
                        .then(if (playable || isCurrent) Modifier.clickable {
                            if (isCurrent) {
                                onTogglePlayPause()
                            } else {
                                val idx = playableTracks.indexOfFirst { it.key == track.key }.coerceAtLeast(0)
                                onPlayTracks(playableTracks, idx, false)
                            }
                        } else Modifier)
                        .padding(vertical = 7.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverArt(
                        coverUrl = track.coverUrl,
                        source = track.source,
                        size = 44.dp,
                        cornerRadius = 10.dp,
                        enabled = playable,
                        showSourceBadge = true
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        val titlePrefix = when {
                            isCurrent && isPlaying -> "▶ "
                            isCurrent -> "⏸ "
                            else -> ""
                        }
                        Text(
                            text = titlePrefix + track.title,
                            color = when {
                                isCurrent -> sky
                                playable -> Color(0xFFF6F4FC)
                                else -> sub.copy(alpha = 0.65f)
                            },
                            fontSize = 15.sp,
                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subLine = when {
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
                    Text(
                        text = clock(track.duration),
                        color = if (isCurrent) sky else if (playable) sub else sub.copy(alpha = 0.5f),
                        fontSize = 12.sp
                    )
                    IconButton(
                        onClick = { onToggleLike(track) },
                        enabled = !busy,
                        modifier = Modifier
                            .size(48.dp)
                            .semantics {
                                contentDescription = if (liked) "Убрать из избранного" else "Добавить в избранное"
                            }
                    ) {
                        Icon(
                            imageVector = if (liked) PlayerIcons.HeartFilled else PlayerIcons.HeartOutline,
                            contentDescription = null,
                            tint = if (liked) Color(0xFFFF5C8A) else sub,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    if (playable) {
                        Box {
                            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.MoreVert, "Действия с треком", tint = sub)
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("Играть следующим") },
                                    onClick = { menuOpen = false; onPlayNext(track) }
                                )
                                DropdownMenuItem(
                                    text = { Text("Добавить в конец очереди") },
                                    onClick = { menuOpen = false; onAddToEnd(track) }
                                )
                                DropdownMenuItem(
                                    text = { Text("Волна по треку") },
                                    onClick = { menuOpen = false; onStartTrackWave(track) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

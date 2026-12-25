package app.duet.mobile.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import app.duet.mobile.playback.HistoryPeriod
import app.duet.mobile.playback.computeHistoryStats
import app.duet.mobile.playback.toTrackOrNull
import app.duet.mobile.queue.isDirectlyPlayable
import app.duet.mobile.ui.components.CoverArt
import app.duet.mobile.ui.player.isTrackActive
import app.duet.mobile.ui.theme.blue
import app.duet.mobile.ui.theme.gold
import app.duet.mobile.ui.theme.mint
import app.duet.mobile.ui.theme.panel
import app.duet.mobile.ui.theme.paper
import app.duet.mobile.ui.theme.rounded
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val RU_LOCALE = Locale.forLanguageTag("ru")

/**
 * Third sub-section of Favorites: local listening history + compact personal stats card
 * (total time, Yandex vs VK split, top 5 tracks & top 5 artists for 30 days or all time).
 */
@Composable
internal fun HistoryView(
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
    var period by rememberSaveable { mutableStateOf(HistoryPeriod.MONTH) }
    var statsExpanded by rememberSaveable { mutableStateOf(true) }
    val nowMs = remember(rows.size) { System.currentTimeMillis() }
    val stats = remember(rows, period, nowMs) { computeHistoryStats(rows, period, nowMs) }
    val recentRows = remember(rows) { rows.take(200) }
    val recentTracks = remember(recentRows) { recentRows.mapNotNull { it.toTrackOrNull() } }
    val offlineReadyKeys = downloads.doneTrackKeys

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (!historyEnabled) {
            item(key = "history-paused-banner") {
                Text(
                    text = "Запись истории отключена в «Настройки → Приложение». Старые записи сохранены.",
                    color = gold,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(panel, RoundedCornerShape(14.dp))
                        .padding(12.dp)
                )
            }
        }

        if (rows.isNotEmpty()) {
            item(key = "history-stats") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(panel, RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Статистика",
                            color = Color(0xFFF6F4FC),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        HistoryPeriod.entries.forEach { p ->
                            val selected = period == p
                            FilterChip(
                                selected = selected,
                                onClick = { period = p },
                                label = { Text(p.label, color = if (selected) paper else sky, fontSize = 12.sp) },
                                shape = CircleShape,
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                            )
                        }
                    }

                    if (stats.totalPlays == 0) {
                        Text(
                            text = "За выбранный период прослушиваний пока нет.",
                            color = sub,
                            fontSize = 13.sp
                        )
                    } else {
                        // Summary row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            StatPill("Прослушиваний", stats.totalPlays.toString(), Modifier.weight(1f))
                            StatPill("Время", formatMinutesRu(stats.totalMinutes), Modifier.weight(1f))
                        }

                        // Yandex vs VK share bar
                        val yaPct = (stats.yandexShare * 100f).toInt()
                        val vkPct = 100 - yaPct
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Яндекс · $yaPct% (${stats.yandexPlays})", color = gold, fontSize = 12.sp)
                                Text("VK · $vkPct% (${stats.vkPlays})", color = blue, fontSize = 12.sp)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.08f))
                            ) {
                                if (stats.yandexPlays > 0) {
                                    Box(
                                        Modifier
                                            .fillMaxHeight()
                                            .weight(stats.yandexPlays.toFloat())
                                            .background(gold)
                                    )
                                }
                                if (stats.vkPlays > 0) {
                                    Box(
                                        Modifier
                                            .fillMaxHeight()
                                            .weight(stats.vkPlays.toFloat())
                                            .background(blue)
                                    )
                                }
                                if (stats.localPlays > 0) {
                                    Box(
                                        Modifier
                                            .fillMaxHeight()
                                            .weight(stats.localPlays.toFloat())
                                            .background(mint)
                                    )
                                }
                            }
                            if (stats.localPlays > 0) {
                                Text(
                                    text = "Локальные файлы: ${stats.localPlays}",
                                    color = mint,
                                    fontSize = 11.sp
                                )
                            }
                            if (stats.rescuedCount > 0) {
                                Text(
                                    text = "Спасено автоподменой: ${stats.rescuedCount}",
                                    color = sub,
                                    fontSize = 11.sp
                                )
                            }
                        }

                        // Collapsible top tracks & top artists
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { statsExpanded = !statsExpanded }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Топ треков и исполнителей",
                                color = sky,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(if (statsExpanded) "Скрыть" else "Показать", color = sub, fontSize = 12.sp)
                        }

                        if (statsExpanded) {
                            if (stats.topTracks.isNotEmpty()) {
                                Text("Топ треков", color = sub, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                stats.topTracks.forEachIndexed { idx, item ->
                                    val playable = item.track.isDirectlyPlayable(connected, offlineReadyKeys) &&
                                        (!offlineActive || item.track.source == Source.LOCAL || item.track.key in offlineReadyKeys)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .then(
                                                if (playable) Modifier.clickable {
                                                    val playableTop = stats.topTracks.map { it.track }
                                                        .filter {
                                                            it.isDirectlyPlayable(connected, offlineReadyKeys) &&
                                                                (!offlineActive || it.source == Source.LOCAL || it.key in offlineReadyKeys)
                                                        }
                                                    val start = playableTop.indexOfFirst { it.key == item.track.key }
                                                        .coerceAtLeast(0)
                                                    onPlayTracks(playableTop, start)
                                                } else Modifier
                                            )
                                            .padding(vertical = 4.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${idx + 1}.",
                                            color = sky,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.width(22.dp)
                                        )
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = item.track.title,
                                                color = Color(0xFFF6F4FC),
                                                fontSize = 13.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (item.track.artist.isNotBlank()) {
                                                Text(
                                                    text = item.track.artist,
                                                    color = sub,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        Text("${item.plays}×", color = sub, fontSize = 12.sp)
                                    }
                                }
                            }
                            if (stats.topArtists.isNotEmpty()) {
                                Text(
                                    text = "Топ исполнителей",
                                    color = sub,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                                stats.topArtists.forEachIndexed { idx, art ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp, horizontal = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${idx + 1}.",
                                            color = gold,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.width(22.dp)
                                        )
                                        Text(
                                            text = art.name,
                                            color = Color(0xFFF6F4FC),
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text("${art.plays}×", color = sub, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item(key = "history-list-header") {
                Text(
                    text = "Недавно прослушано",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                )
            }
        }

        if (recentRows.isEmpty()) {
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
                            text = "История пока пуста",
                            color = Color(0xFFF6F4FC),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Треки попадают сюда после 30 секунд прослушивания. Журнал хранится только на этом телефоне.",
                            color = sub,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
            }
        } else {
            itemsIndexed(recentRows, key = { _, r -> "h:${r.id}" }) { _, row ->
                val track = row.toTrackOrNull() ?: return@itemsIndexed
                val dlRow = downloads.byTrackKey[track.key]
                val isDownloaded = dlRow?.status == DOWNLOAD_STATUS_DONE
                val isDownloading = dlRow?.status == DOWNLOAD_STATUS_DOWNLOADING || dlRow?.status == DOWNLOAD_STATUS_QUEUED
                val canPlay = if (offlineActive) {
                    track.source == Source.LOCAL || isDownloaded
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
                            if (canPlay || isCurrent) Modifier.clickable {
                                if (isCurrent) {
                                    onTogglePlayPause()
                                } else {
                                    val playable = recentTracks.filter {
                                        if (offlineActive) it.source == Source.LOCAL || it.key in offlineReadyKeys
                                        else it.isDirectlyPlayable(connected, offlineReadyKeys)
                                    }.distinctBy { it.key }
                                    val start = playable.indexOfFirst { it.key == track.key }.coerceAtLeast(0)
                                    onPlayTracks(playable, start)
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
                            color = if (isCurrent) sky else if (canPlay) Color(0xFFF6F4FC) else sub,
                            fontSize = 14.sp,
                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val whenLabel = formatPlayedAt(row.playedAtMs, nowMs)
                        val rescueNote = row.rescuedFrom?.let {
                            val src = runCatching { Source.valueOf(it).label }.getOrNull()
                            if (src != null) "спасён из $src" else null
                        }
                        val subLine = listOfNotNull(
                            track.artist.ifBlank { null },
                            whenLabel,
                            rescueNote
                        ).joinToString(" · ")
                        Text(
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
                            Icon(Icons.Default.MoreVert, "Действия с треком", tint = sub)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (canPlay) {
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
                            if (track.source.isOnlineService) {
                                if (isDownloaded || isDownloading) {
                                    DropdownMenuItem(
                                        text = { Text("Удалить из загрузок") },
                                        onClick = { menuOpen = false; onRemoveDownload(track) }
                                    )
                                } else if (!offlineActive && track.source in connected) {
                                    DropdownMenuItem(
                                        text = { Text("Скачать оффлайн") },
                                        onClick = { menuOpen = false; onDownloadTrack(track) }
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
                            }
                            DropdownMenuItem(
                                text = { Text("Поделиться") },
                                onClick = { menuOpen = false; context.shareTrack(track) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatPill(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(value, color = Color(0xFFF6F4FC), fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(label, color = sub, fontSize = 12.sp)
    }
}

private fun formatMinutesRu(totalMinutes: Int): String {
    val safe = totalMinutes.coerceAtLeast(0)
    val hours = safe / 60
    val mins = safe % 60
    return when {
        hours == 0 -> "$mins мин"
        mins == 0 -> "$hours ч"
        else -> "$hours ч $mins мин"
    }
}

private fun formatPlayedAt(playedAtMs: Long, nowMs: Long): String {
    val calNow = Calendar.getInstance().apply { timeInMillis = nowMs }
    val calThen = Calendar.getInstance().apply { timeInMillis = playedAtMs }
    val timeFmt = SimpleDateFormat("HH:mm", RU_LOCALE)
    val sameYear = calNow.get(Calendar.YEAR) == calThen.get(Calendar.YEAR)
    val dayDiff = calNow.get(Calendar.DAY_OF_YEAR) - calThen.get(Calendar.DAY_OF_YEAR)
    return when {
        sameYear && dayDiff == 0 -> "сегодня, ${timeFmt.format(Date(playedAtMs))}"
        sameYear && dayDiff == 1 -> "вчера, ${timeFmt.format(Date(playedAtMs))}"
        sameYear -> SimpleDateFormat("d MMM, HH:mm", RU_LOCALE).format(Date(playedAtMs))
        else -> SimpleDateFormat("d MMM yyyy", RU_LOCALE).format(Date(playedAtMs))
    }
}

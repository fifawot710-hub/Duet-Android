package app.duet.mobile.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.duet.mobile.R
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.database.PlayHistoryRow
import app.duet.mobile.playback.*
import app.duet.mobile.ui.components.CoverArt
import app.duet.mobile.ui.theme.*
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ListeningStats(
    rows: List<PlayHistoryRow>,
    enabled: Boolean,
    canPlay: (Track) -> Boolean,
    play: (List<Track>, Int) -> Unit
) {
    var period by rememberSaveable { mutableStateOf(HistoryPeriod.MONTH) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (choice in HistoryPeriod.entries) {
            val label = when (choice) {
                HistoryPeriod.WEEK -> R.string.stats_week
                HistoryPeriod.MONTH -> R.string.stats_month
                HistoryPeriod.ALL -> R.string.stats_all
            }
            FilterChip(period == choice, { period = choice }, { Text(stringResource(label)) })
        }
    }
    if (!enabled) Text(stringResource(R.string.hist_paused), color = sub)
    if (rows.isEmpty()) {
        Text(stringResource(R.string.hist_empty), color = ink)
        Text(stringResource(R.string.hist_empty_hint), color = sub)
        return
    }
    // Never normalize thousands of song titles on the UI thread.
    val computed = key(period) {
        produceState<HistoryStats?>(null, rows) {
            value = withContext(Dispatchers.Default) { computeHistoryStats(rows, period) }
        }
    }
    val stats = computed.value
    if (stats == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    if (stats.totalPlays == 0) {
        Text(stringResource(R.string.stats_empty), color = sub)
    } else {
        StatsSummary(stats)
        SettingsSectionCard(stringResource(R.string.stats_sources)) {
            Text(stringResource(R.string.stats_source_detail), style = MaterialTheme.typography.bodySmall, color = sub)
            for (source in Source.entries) {
                val (name, count) = when (source) {
                    Source.YANDEX -> stringResource(R.string.stats_ya) to stats.yandexPlays
                    Source.VK -> "VK" to stats.vkPlays
                    Source.LOCAL -> stringResource(R.string.stats_local) to stats.localPlays
                }
                if (count == 0) continue
                val share = count.toFloat() / stats.totalPlays
                val duration = listeningTime(stats.sourceMs[source.name] ?: 0L)
                val pct = (share * 100).roundToInt()
                val percent = when {
                    pct == 0 -> "<1%"
                    pct == 100 && count < stats.totalPlays -> ">99%"
                    else -> "$pct%"
                }
                Metric(name, "$percent · $count · $duration")
                Box(Modifier.fillMaxWidth().clip(CircleShape).background(ink.copy(alpha = .09f))) {
                    Box(Modifier.fillMaxWidth(share).height(6.dp).background(source.tint, CircleShape))
                }
            }
        }
        val playable = stats.topTracks.map { it.track }.filter(canPlay)
        if (stats.topTracks.isNotEmpty()) SettingsSectionCard(stringResource(R.string.stats_tracks)) {
            stats.topTracks.forEachIndexed { index, item ->
                val track = item.track
                val start = playable.indexOfFirst { it.key == track.key }
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .then(if (start >= 0) Modifier.clickable { play(playable, start) } else Modifier)
                    .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CoverArt(track.coverUrl, track.source, size = 40.dp, cornerRadius = 9.dp,
                        enabled = start >= 0, showSourceBadge = true)
                    Column(Modifier.weight(1f)) {
                        Text("${index + 1}. ${track.title}", maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = if (start >= 0) ink else sub)
                        val subtitle = if (start < 0 && track.source == Source.LOCAL)
                            stringResource(R.string.msg_unavailable_20) + " · " + track.artist else track.artist
                        Text(subtitle, color = sub, style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("×${item.plays}", color = ink)
                        Text(topTime(item.minutes), color = sub, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (stats.topArtists.isNotEmpty()) SettingsSectionCard(stringResource(R.string.stats_top_artists)) {
            stats.topArtists.forEachIndexed { index, item ->
                Metric("${index + 1}. ${item.name}", "×${item.plays} · ${topTime(item.minutes)}")
            }
        }
        Text(stringResource(R.string.stats_matched), style = MaterialTheme.typography.bodySmall, color = sub)
    }
    Text(stringResource(R.string.stats_note), style = MaterialTheme.typography.bodySmall, color = sub)
}

@Composable
private fun StatsSummary(stats: HistoryStats) {
    SettingsSectionCard(stringResource(R.string.stats_summary)) {
        Text(listeningTime(stats.totalMs), style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold, color = ink)
        Metric(stringResource(R.string.stats_plays), stats.totalPlays.toString())
        Metric(stringResource(R.string.stats_distinct), stats.distinctTracks.toString())
        Metric(stringResource(R.string.stats_artists), stats.distinctArtists.toString())
        Metric(stringResource(R.string.stats_days), stats.activeDays.toString())
        Metric(stringResource(R.string.stats_average), listeningTime(stats.totalMs / stats.activeDays))
        stats.bestDate?.let { date ->
            val locale = LocalResources.current.configuration.locales[0]
            val day = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
            Metric(stringResource(R.string.stats_record) + " · " + day, listeningTime(stats.bestDayMs))
        }
        if (stats.wavePlays > 0) Metric(stringResource(R.string.stats_wave), stats.wavePlays.toString())
        if (stats.rescuedCount > 0) Metric(stringResource(R.string.stats_rescued), stats.rescuedCount.toString())
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1.25f), color = sub, style = MaterialTheme.typography.bodyMedium)
        Text(value, Modifier.weight(1f), textAlign = TextAlign.End, color = ink, fontWeight = FontWeight.Medium,
            style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun topTime(minutes: Int) =
    if (minutes == 0) stringResource(R.string.stats_under) else listeningTime(minutes * 60_000L)

@Composable
private fun listeningTime(ms: Long): String = when {
    ms < 60_000 -> stringResource(R.string.stats_sec, ms / 1_000)
    ms < 3_600_000 -> stringResource(R.string.stats_min, ms / 60_000)
    else -> stringResource(R.string.stats_hm, ms / 3_600_000, ms / 60_000 % 60)
}

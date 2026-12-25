package app.duet.mobile.ui.collection

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.duet.mobile.core.PlaylistItem
import app.duet.mobile.core.Source
import app.duet.mobile.sync.PlaylistsState
import app.duet.mobile.ui.components.CoverArt
import app.duet.mobile.ui.theme.gold
import app.duet.mobile.ui.theme.paper
import app.duet.mobile.ui.theme.rounded
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub
import app.duet.mobile.ui.theme.tint

@Composable
internal fun ColumnScope.PlaylistsView(
    state: PlaylistsState,
    filter: Source?,
    onFilter: (Source?) -> Unit,
    connected: Set<Source>,
    onOpenAccounts: () -> Unit,
    onOpenPlaylist: (PlaylistItem) -> Unit
) {
    val visible = remember(state.items, filter) {
        if (filter == null) state.items else state.items.filter { it.source == filter }
    }
    val counts = remember(state.items) { state.items.groupingBy { it.source }.eachCount() }

    if (state.loading) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 4.dp).height(2.dp))
    }

    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        listOf(null, Source.YANDEX, Source.VK).forEach { s ->
            val count = if (s == null) state.items.size else counts[s] ?: 0
            val color = s?.tint ?: sky
            FilterChip(
                selected = s == filter,
                onClick = { onFilter(s) },
                label = { Text((s?.label ?: "Все") + "  " + count, color = if (filter == s) paper else color) },
                shape = CircleShape,
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = color)
            )
        }
    }

    state.warnings.forEach { (service, msg) ->
        if (filter == null || filter == service) {
            Text(msg, color = gold, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
        }
    }

    if (connected.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Подключите Яндекс или VK в «Настройках → Аккаунты», чтобы увидеть свои плейлисты.",
                color = sub,
                fontSize = 14.sp
            )
            OutlinedButton(
                onClick = onOpenAccounts,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Подключить аккаунты", color = sky)
            }
        }
        return
    }

    if (!state.loading && visible.isEmpty()) {
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Text(
                "Плейлистов пока нет. Потяните вниз или нажмите «Обновить».",
                color = sub,
                fontSize = 14.sp,
                modifier = Modifier.padding(top = 16.dp)
            )
        }
    } else {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(visible, key = { it.key }) { pl ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(rounded)
                        .clickable { onOpenPlaylist(pl) }
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverArt(
                        coverUrl = pl.coverUrl,
                        source = pl.source,
                        size = 54.dp,
                        cornerRadius = 12.dp,
                        showSourceBadge = true
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(
                            text = pl.title,
                            color = Color(0xFFF6F4FC),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val meta = buildList {
                            add(pl.source.label)
                            if (pl.trackCount > 0) add(trackCountLabel(pl.trackCount))
                            pl.subtitle?.takeIf { it.isNotBlank() }?.let { add(it) }
                        }.joinToString(" · ")
                        Text(
                            text = meta,
                            color = sub,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

internal fun trackCountLabel(count: Int): String {
    val mod100 = count % 100
    val mod10 = count % 10
    val word = when {
        mod100 in 11..14 -> "треков"
        mod10 == 1 -> "трек"
        mod10 in 2..4 -> "трека"
        else -> "треков"
    }
    return "$count $word"
}

package app.duet.mobile.ui.collection

import androidx.compose.foundation.background
import app.duet.mobile.ui.theme.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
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
import app.duet.mobile.ui.theme.mint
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
    offlineActive: Boolean,
    onOpenAccounts: () -> Unit,
    onOpenPlaylist: (PlaylistItem) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onRenamePlaylist: (String, String) -> Unit,
    onDeletePlaylist: (String) -> Unit
) {
    val visible = remember(state.items, filter) {
        if (filter == null) state.items else state.items.filter { it.source == filter }
    }
    val counts = remember(state.items) { state.items.groupingBy { it.source }.eachCount() }

    var createOpen by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<PlaylistItem?>(null) }
    var deleteTarget by remember { mutableStateOf<PlaylistItem?>(null) }

    if (state.loading) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 4.dp).height(2.dp))
    }

    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        listOf(null, Source.LOCAL, Source.YANDEX, Source.VK).forEach { s ->
            val count = if (s == null) state.items.size else counts[s] ?: 0
            val color = s?.tint ?: sky
            val label = when (s) {
                null -> "Все"
                Source.LOCAL -> "Дуэт"
                else -> s.label
            }
            FilterChip(
                selected = s == filter,
                onClick = { onFilter(s) },
                label = { Text("$label  $count", color = if (filter == s) paper else color) },
                shape = CircleShape,
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = color)
            )
        }
    }

    OutlinedButton(
        onClick = { createOpen = true },
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .heightIn(min = 44.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = mint.copy(alpha = 0.12f),
            contentColor = mint
        ),
        border = BorderStroke(1.dp, mint.copy(alpha = 0.35f)),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Icon(Icons.Default.Add, contentDescription = null, tint = mint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Создать свой плейлист", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }

    state.warnings.forEach { (service, msg) ->
        if (filter == null || filter == service) {
            Text(msg, color = gold, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
        }
    }

    if (connected.isEmpty() && state.items.isEmpty() && !offlineActive) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Создайте свой плейлист для локальных и смешанных треков, или подключите Яндекс / VK в «Настройках → Аккаунты».",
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
    } else if (!state.loading && visible.isEmpty()) {
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
            Text(
                if (offlineActive) "Своих плейлистов пока нет. Создайте плейлист и добавляйте туда локальные или скачанные треки."
                else "Плейлистов пока нет. Создайте свой или потяните вниз, чтобы обновить.",
                color = sub,
                fontSize = 14.sp,
                modifier = Modifier.padding(top = 12.dp)
            )
        }
    } else {
        val grid = screens[app.duet.mobile.settings.ScreenOpt.GRID] == 1
        LazyVerticalGrid(columns = if (grid) GridCells.Adaptive(154.dp) else GridCells.Fixed(1),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(visible, key = { it.key }) { pl ->
                var menuOpen by remember(pl.key) { mutableStateOf(false) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(rounded)
                        .background(panel, rounded).clickable { onOpenPlaylist(pl) }
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverArt(
                        coverUrl = pl.coverUrl,
                        source = pl.source,
                        size = if (grid) 32.dp else 54.dp,
                        cornerRadius = 12.dp,
                        showSourceBadge = true
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(
                            text = pl.title,
                            color = ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val meta = buildList {
                            add(if (pl.isLocalDuetPlaylist) "Плейлист Дуэта" else pl.source.label)
                            if (pl.trackCount > 0 || pl.isLocalDuetPlaylist) add(trackCountLabel(pl.trackCount))
                            if (!pl.isLocalDuetPlaylist) pl.subtitle?.takeIf { it.isNotBlank() }?.let { add(it) }
                        }.joinToString(" · ")
                        Text(
                            text = meta,
                            color = sub,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (pl.isLocalDuetPlaylist) {
                        Box {
                            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.MoreVert, "Действия с плейлистом", tint = sub)
                            }
                            ActionSheet(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("Переименовать") },
                                    onClick = { menuOpen = false; renameTarget = pl }
                                )
                                DropdownMenuItem(
                                    text = { Text("Удалить плейлист") },
                                    onClick = { menuOpen = false; deleteTarget = pl }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (createOpen) {
        PlaylistNameDialog(
            title = "Новый плейлист Дуэта",
            confirmLabel = "Создать",
            onDismiss = { createOpen = false },
            onConfirm = { name ->
                createOpen = false
                onCreatePlaylist(name)
            }
        )
    }

    renameTarget?.let { pl ->
        PlaylistNameDialog(
            title = "Переименовать плейлист",
            initialName = pl.title,
            confirmLabel = "Сохранить",
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                renameTarget = null
                onRenamePlaylist(pl.id, newName)
            }
        )
    }

    deleteTarget?.let { pl ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Удалить «${pl.title}»?") },
            text = { Text("Удалится только сам список. Файлы на телефоне и избранное в сервисах останутся на месте.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        onDeletePlaylist(pl.id)
                    }
                ) {
                    Text("Удалить", color = alertInk)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Отмена") }
            }
        )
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

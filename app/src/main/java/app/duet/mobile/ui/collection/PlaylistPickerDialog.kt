package app.duet.mobile.ui.collection

import app.duet.mobile.ui.theme.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import app.duet.mobile.core.Track
import app.duet.mobile.ui.theme.mint
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub

/**
 * Dialog for adding a track (Yandex, VK, or Local) into one of the user's own Duet playlists,
 * or creating a brand-new mixed playlist right away.
 */
@Composable
internal fun PlaylistPickerDialog(
    track: Track,
    duetPlaylists: List<PlaylistItem>,
    onDismiss: () -> Unit,
    onSelectPlaylist: (PlaylistItem) -> Unit,
    onCreateAndAdd: (String) -> Unit
) {
    var creating by remember { mutableStateOf(duetPlaylists.isEmpty()) }
    var draftName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Добавить в плейлист")
                Text(
                    text = listOfNotNull(track.artist.ifBlank { null }, track.title).joinToString(" — "),
                    color = sub,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (creating) {
                    OutlinedTextField(
                        value = draftName,
                        onValueChange = { draftName = it },
                        singleLine = true,
                        label = { Text("Название нового плейлиста") },
                        placeholder = { Text("Например: В самолёт") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (duetPlaylists.isNotEmpty()) {
                        TextButton(onClick = { creating = false }) {
                            Text("Выбрать из существующих", color = sky)
                        }
                    }
                } else {
                    TextButton(
                        onClick = { creating = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("+ Создать новый плейлист", color = mint, fontWeight = FontWeight.SemiBold)
                    }
                    HorizontalDivider(color = ink.copy(alpha = 0.08f))
                    duetPlaylists.forEach { pl ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSelectPlaylist(pl) }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = pl.title,
                                    color = ink,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = trackCountLabel(pl.trackCount),
                                    color = sub,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (creating) {
                TextButton(
                    onClick = {
                        val name = draftName.trim().ifEmpty { "Новый плейлист" }
                        onCreateAndAdd(name)
                    }
                ) {
                    Text("Создать и добавить", color = sky)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

@Composable
internal fun PlaylistNameDialog(
    title: String,
    initialName: String = "",
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var draft by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                singleLine = true,
                label = { Text("Название плейлиста") },
                placeholder = { Text("Например: Дорога или Редкое") },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val clean = draft.trim()
                    if (clean.isNotEmpty()) onConfirm(clean)
                },
                enabled = draft.trim().isNotEmpty()
            ) {
                Text(confirmLabel, color = sky)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

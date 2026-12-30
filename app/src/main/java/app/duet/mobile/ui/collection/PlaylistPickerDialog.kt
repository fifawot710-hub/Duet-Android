package app.duet.mobile.ui.collection

import app.duet.mobile.appText
import app.duet.mobile.R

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
                Text(appText(R.string.msg_add_to_playlist_223))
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
                        label = { Text(appText(R.string.msg_new_playlist_name)) },
                        placeholder = { Text(appText(R.string.msg_for_example_flight)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (duetPlaylists.isNotEmpty()) {
                        TextButton(onClick = { creating = false }) {
                            Text(appText(R.string.msg_choose_an_existing_playlist), color = sky)
                        }
                    }
                } else {
                    TextButton(
                        onClick = { creating = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(appText(R.string.msg_create_a_new_playlist), color = mint, fontWeight = FontWeight.SemiBold)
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
                        val name = draftName.trim().ifEmpty { appText(R.string.msg_new_playlist) }
                        onCreateAndAdd(name)
                    }
                ) {
                    Text(appText(R.string.msg_create_and_add), color = sky)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(appText(R.string.msg_cancel)) }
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
                label = { Text(appText(R.string.msg_playlist_name)) },
                placeholder = { Text(appText(R.string.msg_for_example_road_trip_or_rarities)) },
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
            TextButton(onClick = onDismiss) { Text(appText(R.string.msg_cancel)) }
        }
    )
}

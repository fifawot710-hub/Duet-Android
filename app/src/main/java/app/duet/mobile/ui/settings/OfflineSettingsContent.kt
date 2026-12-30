package app.duet.mobile.ui.settings

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.ui.theme.*
import androidx.compose.runtime.saveable.rememberSaveable
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.duet.mobile.core.NetworkMonitor
import app.duet.mobile.downloads.DOWNLOAD_STATUS_DONE
import app.duet.mobile.downloads.DOWNLOAD_STATUS_DOWNLOADING
import app.duet.mobile.downloads.DOWNLOAD_STATUS_FAILED
import app.duet.mobile.downloads.DOWNLOAD_STATUS_QUEUED
import app.duet.mobile.downloads.DownloadManager
import app.duet.mobile.downloads.downloadFailureText
import app.duet.mobile.local.LocalAudioManager
import app.duet.mobile.local.LocalFolderMode
import app.duet.mobile.local.extractDisplayFolderName
import app.duet.mobile.settings.AppSettings
import app.duet.mobile.settings.AppSettingsStore
import app.duet.mobile.settings.MIN_LOCAL_DURATION_OPTIONS_SEC
import app.duet.mobile.settings.effectiveOfflineMode
import app.duet.mobile.settings.formatBytes
import app.duet.mobile.ui.collection.trackCountLabel
import app.duet.mobile.ui.player.PlayerIcons
import app.duet.mobile.ui.theme.gold
import app.duet.mobile.ui.theme.mint
import app.duet.mobile.ui.theme.panel
import app.duet.mobile.ui.theme.paper
import app.duet.mobile.ui.theme.rounded
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub

@Composable
internal fun OfflineSettingsContent(
    settings: AppSettings,
    onShowToast: (String) -> Unit
) {
    val downloads by DownloadManager.state.collectAsStateWithLifecycle()
    val requestRemoval = rememberDownloadRemoval(onShowToast)
    val localState by LocalAudioManager.state.collectAsStateWithLifecycle()
    val net by NetworkMonitor.status.collectAsStateWithLifecycle()

    val isOfflineEffective = effectiveOfflineMode(
        manualOffline = settings.offlineMode,
        autoOfflineOnNoNetwork = settings.autoOfflineOnNoNetwork,
        isOnline = net.isOnline
    )

    var pendingFolderUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var confirmClearDownloads by rememberSaveable { mutableStateOf(false) }
    var showDownloadsList by rememberSaveable { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            pendingFolderUri = uri
        }
    }

    // 1. Оффлайн-режим
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(panel, rounded)
            .padding(16.dp)
    ) {
        Text(
            text = appText(R.string.msg_offline_mode),
            color = sky,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 10.dp)
        )

        val statusBadge = when {
            settings.offlineMode -> appText(R.string.msg_on_manually_music_on_this_device)
            isOfflineEffective -> appText(R.string.msg_on_automatically_no_network)
            !net.isOnline -> appText(R.string.msg_no_network_waiting_for_a_connection)
            net.isWifi -> appText(R.string.msg_online_wi_fi)
            else -> appText(R.string.msg_online_mobile_data)
        }
        val statusColor = when {
            isOfflineEffective -> mint
            !net.isOnline -> gold
            else -> sub
        }
        Text(
            text = statusBadge,
            color = statusColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .fillMaxWidth()
                .background(paper.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp)
        )

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_offline_mode),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_show_only_downloads_and_all_local),
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.offlineMode,
                onCheckedChange = { AppSettingsStore.setOfflineMode(it) }
            )
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_go_offline_automatically_when_disconnected),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_off_by_default_duet_keeps_trying),
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.autoOfflineOnNoNetwork,
                onCheckedChange = { AppSettingsStore.setAutoOfflineOnNoNetwork(it) }
            )
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_prefer_downloaded_music),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_play_tracks_saved_in_music_duet),
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.preferDownloadedAudio,
                onCheckedChange = { AppSettingsStore.setPreferDownloadedAudio(it) }
            )
        }
    }

    // 2. Загрузки в Music/Duet
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(panel, rounded)
            .padding(16.dp)
    ) {
        Text(
            text = appText(R.string.msg_downloads_music_duet),
            color = sky,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 10.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_download_over_wi_fi_only),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_downloads_two_tracks_at_a_time),
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.downloadWifiOnly,
                onCheckedChange = { AppSettingsStore.setDownloadWifiOnly(it) }
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp)
                .background(paper.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = appText(R.string.msg_downloaded_175, trackCountLabel(downloads.doneCount), formatBytes(downloads.totalBytes)),
                color = ink,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = appText(R.string.msg_folder_music_duet_yandex_mp3_decoded),
                color = sub,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
            if (downloads.activeCount > 0) {
                val queueLine = when {
                    settings.offlineMode -> appText(R.string.msg_queued_paused, downloads.activeCount)
                    downloads.waitingForWifi -> appText(R.string.msg_queued_waiting_for_wi_fi, downloads.activeCount)
                    downloads.paused -> downloads.pauseReason ?: appText(R.string.msg_queued_paused, downloads.activeCount)
                    else -> appText(R.string.msg_downloading_queued, downloads.activeCount)
                }
                Text(
                    text = queueLine,
                    color = if (downloads.waitingForWifi || downloads.paused) gold else mint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            if (downloads.failedItems.isNotEmpty()) {
                Text(
                    text = appText(R.string.msg_failed_downloads, downloads.failedItems.size),
                    color = gold,
                    fontSize = 12.sp
                )
            }
        }

        if (downloads.activeCount > 0) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (downloads.paused) {
                    Button(
                        onClick = { DownloadManager.resumeAll() },
                        colors = ButtonDefaults.buttonColors(containerColor = sky, contentColor = paper),
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                    ) {
                        Text(appText(R.string.msg_resume), fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    OutlinedButton(
                        onClick = { DownloadManager.pauseAll() },
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                    ) {
                        Text(appText(R.string.msg_pause))
                    }
                }
                OutlinedButton(
                    onClick = {
                        DownloadManager.cancelPendingAndFailed { ok ->
                            onShowToast(if (ok) appText(R.string.msg_download_queue_canceled) else appText(R.string.msg_couldn_t_cancel_the_entire_queue))
                        }
                    },
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text(appText(R.string.msg_cancel_184))
                }
            }
        }

        if (downloads.failedItems.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { DownloadManager.retryAllFailed() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
            ) {
                Text(appText(R.string.msg_retry_failed, downloads.failedItems.size), color = sky)
            }
        }

        if (downloads.items.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { showDownloadsList = !showDownloadsList },
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                ) {
                    Text(if (showDownloadsList) appText(R.string.msg_hide_list) else appText(R.string.msg_show_list, downloads.items.size))
                }
                OutlinedButton(
                    onClick = { confirmClearDownloads = true },
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text(appText(R.string.msg_delete_all), color = alertInk)
                }
            }
        }

        if (showDownloadsList && downloads.items.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            downloads.items.take(40).forEach { row ->
                val prog = downloads.progressByTrackKey[row.trackKey]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .background(paper.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = row.title,
                            color = ink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val detail = when (row.status) {
                            DOWNLOAD_STATUS_DONE -> "${row.artist} · ${formatBytes(row.sizeBytes)}"
                            DOWNLOAD_STATUS_DOWNLOADING -> {
                                val pct = ((prog ?: 0f) * 100f).toInt()
                                appText(R.string.msg_downloading, row.artist, pct)
                            }
                            DOWNLOAD_STATUS_QUEUED -> appText(R.string.msg_queued, row.artist)
                            DOWNLOAD_STATUS_FAILED -> downloadFailureText(row.error)
                            else -> row.artist
                        }
                        Text(
                            text = detail,
                            color = when (row.status) {
                                DOWNLOAD_STATUS_DONE -> mint
                                DOWNLOAD_STATUS_FAILED -> gold
                                else -> sub
                            },
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (row.status == DOWNLOAD_STATUS_DOWNLOADING && prog != null) {
                            LinearProgressIndicator(
                                progress = { prog },
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(2.dp),
                                color = sky
                            )
                        }
                    }
                    if (row.status == DOWNLOAD_STATUS_FAILED) {
                        IconButton(
                            onClick = { DownloadManager.retry(row.trackKey) },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(Icons.Default.Refresh, appText(R.string.msg_retry), tint = sky, modifier = Modifier.size(18.dp))
                        }
                    }
                    IconButton(
                        onClick = { requestRemoval(row.trackKey) },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Default.Close, appText(R.string.msg_delete_download), tint = sub, modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (downloads.items.size > 40) {
                Text(
                    text = appText(R.string.msg_showing_the_latest_40_of, downloads.items.size),
                    color = sub,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }

    // 3. Локальные папки телефона
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(panel, rounded)
            .padding(16.dp)
    ) {
        Text(
            text = appText(R.string.msg_folders_on_this_device),
            color = sky,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 6.dp)
        )
        Text(
            text = appText(R.string.msg_add_folders_with_mp3_flac_or),
            color = sub,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            modifier = Modifier.padding(bottom = 10.dp)
        )

        if (localState.scanning) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 8.dp).height(2.dp), color = mint)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { folderPicker.launch(null) },
                colors = ButtonDefaults.buttonColors(containerColor = mint, contentColor = paper),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            ) {
                Icon(PlayerIcons.Folder, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(appText(R.string.msg_add_folder), fontWeight = FontWeight.SemiBold)
            }
            if (localState.folders.isNotEmpty()) {
                OutlinedButton(
                    enabled = !localState.scanning,
                    onClick = {
                        LocalAudioManager.rescanAll { total ->
                            onShowToast(if (total == null) appText(R.string.msg_some_folders_couldn_t_be_read) else appText(R.string.msg_local_tracks_found, total))
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.Refresh, appText(R.string.msg_rescan), modifier = Modifier.size(18.dp))
                }
            }
        }

        if (localState.folders.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                localState.folders.forEach { folder ->
                    val mode = LocalFolderMode.fromName(folder.mode)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(paper.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(PlayerIcons.Folder, null, tint = mint, modifier = Modifier.size(20.dp))
                            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                Text(
                                    text = folder.displayName,
                                    color = ink,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${trackCountLabel(folder.trackCount)} · ${mode.shortLabel}",
                                    color = sub,
                                    fontSize = 12.sp
                                )
                            }
                            IconButton(
                                onClick = {
                                    LocalAudioManager.rescanFolder(folder.treeUri) { n ->
                                        onShowToast(if (n == null) appText(R.string.msg_couldn_t_read_this_folder_the) else "${folder.displayName}: ${trackCountLabel(n)}")
                                    }
                                },
                                enabled = !localState.scanning,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(Icons.Default.Refresh, appText(R.string.msg_refresh_folder), tint = sky, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = {
                                    LocalAudioManager.removeFolder(folder.treeUri) { ok ->
                                        onShowToast(if (ok) appText(R.string.msg_removed_from_duet, folder.displayName)
                                            else appText(R.string.action_clear_failed))
                                    }
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(Icons.Default.Close, appText(R.string.msg_remove_folder), tint = sub, modifier = Modifier.size(18.dp))
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            LocalFolderMode.entries.forEach { opt ->
                                val selected = mode == opt
                                FilterChip(
                                    selected = selected,
                                    onClick = { LocalAudioManager.setFolderMode(folder.treeUri, opt) },
                                    label = { Text(opt.shortLabel, color = if (selected) paper else mint, fontSize = 12.sp) },
                                    shape = CircleShape,
                                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = mint)
                                )
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = ink.copy(alpha = 0.07f))

        Text(
            text = appText(R.string.msg_skip_short_sounds_and_ringtones),
            color = ink,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = appText(R.string.msg_ignore_files_shorter_than_the_selected),
            color = sub,
            fontSize = 12.sp
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MIN_LOCAL_DURATION_OPTIONS_SEC.forEach { sec ->
                val selected = settings.minLocalDurationSec == sec
                FilterChip(
                    selected = selected,
                    onClick = {
                        AppSettingsStore.setMinLocalDurationSec(sec)
                        if (localState.folders.isNotEmpty()) LocalAudioManager.rescanAll()
                    },
                    label = {
                        Text(
                            text = if (sec == 0) appText(R.string.msg_off) else appText(R.string.msg_s_or_longer, sec),
                            color = if (selected) paper else sky
                        )
                    },
                    shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                )
            }
        }
    }

    // Mode chooser dialog right after picking a folder from SAF
    pendingFolderUri?.let { pickedUri ->
        val folderTitle = remember(pickedUri) { extractDisplayFolderName(pickedUri.toString()) }
        var chosenMode by remember(pickedUri) { mutableStateOf(LocalFolderMode.ALWAYS_IN_LIBRARY) }
        AlertDialog(
            onDismissRequest = { pendingFolderUri = null },
            title = { Text(appText(R.string.msg_folder, folderTitle)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        appText(R.string.msg_when_should_tracks_from_this_folder),
                        color = sub,
                        fontSize = 13.sp
                    )
                    LocalFolderMode.entries.forEach { opt ->
                        val selected = chosenMode == opt
                        Surface(
                            onClick = { chosenMode = opt },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) mint.copy(alpha = 0.16f) else paper.copy(alpha = 0.6f)
                        ) {
                            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                Text(
                                    text = opt.label,
                                    color = if (selected) mint else ink,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(opt.hint, color = sub, fontSize = 12.sp, lineHeight = 16.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val uri = pickedUri
                        pendingFolderUri = null
                        LocalAudioManager.addFolder(uri, chosenMode) { msg -> onShowToast(msg) }
                    }
                ) {
                    Text(appText(R.string.msg_add), color = mint, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingFolderUri = null }) { Text(appText(R.string.msg_cancel)) }
            }
        )
    }

    if (confirmClearDownloads) {
        AlertDialog(
            onDismissRequest = { confirmClearDownloads = false },
            title = { Text(appText(R.string.msg_delete_all_downloaded_tracks)) },
            text = {
                Text(
                    appText(R.string.msg_this_will_delete_all, trackCountLabel(downloads.doneCount), formatBytes(downloads.totalBytes))
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearDownloads = false
                        DownloadManager.removeAll { ok ->
                            onShowToast(if (ok) appText(R.string.msg_all_downloads_deleted) else appText(R.string.msg_some_downloads_couldn_t_be_deleted))
                        }
                    }
                ) {
                    Text(appText(R.string.msg_delete), color = alertInk)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearDownloads = false }) { Text(appText(R.string.msg_cancel)) }
            }
        )
    }
}

@Composable
internal fun rememberDownloadRemoval(message: (String) -> Unit): (String) -> Unit {
    var pending by remember { mutableStateOf<app.duet.mobile.database.DownloadedTrackRow?>(null) }
    fun remove(row: app.duet.mobile.database.DownloadedTrackRow, confirmedUri: String?) {
        DownloadManager.remove(row.trackKey, confirmedUri) { ok ->
            message(if (ok) appText(R.string.msg_removed_download, row.title)
                else appText(R.string.msg_couldn_t_delete_the_file_try))
        }
    }
    pending?.let { row ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(appText(R.string.download_delete_title)) },
            text = { Text(appText(R.string.download_delete_body, row.title, row.artist)) },
            confirmButton = {
                TextButton(onClick = { pending = null; remove(row, row.fileUri) }) {
                    Text(appText(R.string.msg_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pending = null }) { Text(appText(R.string.msg_cancel)) }
            }
        )
    }
    return { key ->
        val row = DownloadManager.state.value.byTrackKey[key]
        when {
            row == null -> message(appText(R.string.msg_couldn_t_delete_the_file_try))
            row.status == DOWNLOAD_STATUS_DONE || row.fileUri.isNotBlank() -> pending = row
            else -> remove(row, null)
        }
    }
}

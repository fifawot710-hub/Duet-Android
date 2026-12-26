package app.duet.mobile.ui.settings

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
            text = "Оффлайн-режим",
            color = sky,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 10.dp)
        )

        val statusBadge = when {
            settings.offlineMode -> "Включён вручную · играют только треки на телефоне"
            isOfflineEffective -> "Активен автоматически · нет подключения к сети"
            !net.isOnline -> "Нет сети · приложение продолжает ждать интернет"
            net.isWifi -> "Онлайн · Wi-Fi"
            else -> "Онлайн · мобильная сеть"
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
                    text = "Оффлайн-режим",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Показывает только скачанные треки и все локальные папки телефона (удобно в самолёте и поезде)",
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

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Автоматически переходить в оффлайн, если нет сети",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "По умолчанию выключено — Дуэт всегда пытается подключиться к сервисам. Включите, если хотите автопереход без сети.",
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

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Играть скачанное вместо интернета",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Если песня уже сохранена в Music/Duet, плеер откроет её с диска без расхода трафика",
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
            text = "Загрузки (Music/Duet)",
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
                    text = "Скачивать только по Wi-Fi",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Качает спокойно по 2 трека одновременно, чтобы не ловить ограничения сервисов",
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
                text = "Скачано: ${trackCountLabel(downloads.doneCount)} · ${formatBytes(downloads.totalBytes)}",
                color = Color(0xFFE6E4F0),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "Папка: Music/Duet (Яндекс MP3 и VK расшифрованный MP3/AAC + обложки и тексты)",
                color = sub,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
            if (downloads.activeCount > 0) {
                val queueLine = when {
                    downloads.waitingForWifi -> "В очереди: ${downloads.activeCount} · ждёт Wi-Fi"
                    downloads.paused -> downloads.pauseReason ?: "В очереди: ${downloads.activeCount} · на паузе"
                    else -> "Скачивается сейчас: ${downloads.activeCount} в очереди"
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
                    text = "Ошибок загрузки: ${downloads.failedItems.size}",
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
                        Text("Продолжить", fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    OutlinedButton(
                        onClick = { DownloadManager.pauseAll() },
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp)
                    ) {
                        Text("Пауза")
                    }
                }
                OutlinedButton(
                    onClick = {
                        DownloadManager.cancelPendingAndFailed { ok ->
                            onShowToast(if (ok) "Очередь загрузок отменена" else "Не удалось отменить всю очередь")
                        }
                    },
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text("Отменить")
                }
            }
        }

        if (downloads.failedItems.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { DownloadManager.retryAllFailed() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
            ) {
                Text("Повторить неудавшиеся (${downloads.failedItems.size})", color = sky)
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
                    Text(if (showDownloadsList) "Скрыть список" else "Список (${downloads.items.size})")
                }
                OutlinedButton(
                    onClick = { confirmClearDownloads = true },
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text("Удалить всё", color = Color(0xFFFF7A90))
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
                            color = Color(0xFFF6F4FC),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val detail = when (row.status) {
                            DOWNLOAD_STATUS_DONE -> "${row.artist} · ${formatBytes(row.sizeBytes)}"
                            DOWNLOAD_STATUS_DOWNLOADING -> {
                                val pct = ((prog ?: 0f) * 100f).toInt()
                                "${row.artist} · скачивание $pct%"
                            }
                            DOWNLOAD_STATUS_QUEUED -> "${row.artist} · в очереди"
                            DOWNLOAD_STATUS_FAILED -> row.error ?: "Ошибка загрузки"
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
                            Icon(Icons.Default.Refresh, "Повторить", tint = sky, modifier = Modifier.size(18.dp))
                        }
                    }
                    IconButton(
                        onClick = {
                            DownloadManager.remove(row.trackKey) { ok ->
                                if (!ok) onShowToast("Не удалось удалить файл. Повторите удаление.")
                            }
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(Icons.Default.Close, "Удалить загрузку", tint = sub, modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (downloads.items.size > 40) {
                Text(
                    text = "Показаны последние 40 из ${downloads.items.size}",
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
            text = "Локальные папки телефона",
            color = sky,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 6.dp)
        )
        Text(
            text = "Добавьте папки со своими MP3/FLAC/M4A. Для каждой папки можно выбрать: показывать всегда рядом с VK и Яндексом, или только в оффлайн-режиме (чтобы не плодить дубли). Папка Music/Duet пропускается автоматически.",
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
                Text("Добавить папку", fontWeight = FontWeight.SemiBold)
            }
            if (localState.folders.isNotEmpty()) {
                OutlinedButton(
                    enabled = !localState.scanning,
                    onClick = {
                        LocalAudioManager.rescanAll { total ->
                            onShowToast(if (total == null) "Не все папки прочитаны. Для них оставлен прежний список." else "Найдено локальных треков: $total")
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Default.Refresh, "Пересканировать", modifier = Modifier.size(18.dp))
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
                                    color = Color(0xFFF6F4FC),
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
                                        onShowToast(if (n == null) "Не удалось прочитать папку. Оставлен прежний список." else "${folder.displayName}: ${trackCountLabel(n)}")
                                    }
                                },
                                enabled = !localState.scanning,
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(Icons.Default.Refresh, "Обновить папку", tint = sky, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = {
                                    LocalAudioManager.removeFolder(folder.treeUri)
                                    onShowToast("Папка «${folder.displayName}» убрана из Дуэта")
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(Icons.Default.Close, "Убрать папку", tint = sub, modifier = Modifier.size(18.dp))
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

        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Color.White.copy(alpha = 0.07f))

        Text(
            text = "Отсекать короткие звуки и рингтоны",
            color = Color(0xFFF6F4FC),
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = "Игнорировать файлы короче выбранного порога при сканировании папок",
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
                            text = if (sec == 0) "Выкл" else "от $sec с",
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
            title = { Text("Папка «$folderTitle»") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Как показывать треки из этой папки?",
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
                                    color = if (selected) mint else Color(0xFFF6F4FC),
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
                    Text("Добавить", color = mint, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingFolderUri = null }) { Text("Отмена") }
            }
        )
    }

    if (confirmClearDownloads) {
        AlertDialog(
            onDismissRequest = { confirmClearDownloads = false },
            title = { Text("Удалить все скачанные треки?") },
            text = {
                Text(
                    "Будут удалены все ${trackCountLabel(downloads.doneCount)} (${formatBytes(downloads.totalBytes)}) " +
                        "из папки Music/Duet. Ваши собственные локальные папки телефона не затронутся."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearDownloads = false
                        DownloadManager.removeAll { ok ->
                            onShowToast(if (ok) "Все загрузки удалены" else "Часть загрузок не удалена. Повторите удаление.")
                        }
                    }
                ) {
                    Text("Удалить", color = Color(0xFFFF7A90))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearDownloads = false }) { Text("Отмена") }
            }
        )
    }
}

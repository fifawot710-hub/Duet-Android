package app.duet.mobile.ui.settings

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.core.content.ContextCompat
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.duet.mobile.BuildConfig
import app.duet.mobile.core.CoverCache
import app.duet.mobile.core.DuplicatePriority
import app.duet.mobile.core.Source
import app.duet.mobile.diagnostics.BugReportSnapshot
import app.duet.mobile.diagnostics.DiagnosticsLog
import app.duet.mobile.diagnostics.buildBugReportText
import app.duet.mobile.diagnostics.formatEventTime
import app.duet.mobile.downloads.DownloadManager
import app.duet.mobile.local.LocalAudioManager
import app.duet.mobile.playback.EQ_BAND_LABELS
import app.duet.mobile.settings.AppSettings
import app.duet.mobile.settings.AppSettingsStore
import app.duet.mobile.settings.AudioQuality
import app.duet.mobile.settings.AutoSyncPolicy
import app.duet.mobile.settings.COVER_CACHE_LIMITS_MB
import app.duet.mobile.settings.EqPreset
import app.duet.mobile.settings.LoudnessTarget
import app.duet.mobile.settings.LyricsAutoScroll
import app.duet.mobile.settings.NotificationTapAction
import app.duet.mobile.settings.PLAYBACK_SPEED_OPTIONS
import app.duet.mobile.settings.SOFT_TRANSITION_OPTIONS_SEC
import app.duet.mobile.settings.StartTab
import app.duet.mobile.settings.coverCacheLimitHint
import app.duet.mobile.settings.formatBytes
import app.duet.mobile.settings.formatDb
import app.duet.mobile.settings.formatSpeed
import app.duet.mobile.settings.validateHttpsJsonUrl
import app.duet.mobile.sources.Sources
import app.duet.mobile.sources.yandex.UncensorCatalog
import app.duet.mobile.sync.Library
import app.duet.mobile.sync.PlaylistsState
import kotlinx.coroutines.launch
import app.duet.mobile.ui.collection.trackCountLabel
import app.duet.mobile.ui.components.CoverArt
import app.duet.mobile.ui.components.SyncWarning
import app.duet.mobile.ui.player.PlayerIcons
import app.duet.mobile.ui.theme.gold
import app.duet.mobile.ui.theme.panel
import app.duet.mobile.ui.theme.paper
import app.duet.mobile.ui.theme.rounded
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub
import app.duet.mobile.ui.theme.tint
import app.duet.mobile.updates.UpdateManager
import app.duet.mobile.updates.UpdateUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class SettingsSection(val title: String) {
    ACCOUNTS("Аккаунты"),
    APPEARANCE("Оформление"),
    APP("Приложение"),
    PLAYBACK("Воспроизведение"),
    OFFLINE("Загрузки и оффлайн"),
    DIAGNOSTICS("Диагностика")
}

internal fun accountsSummary(connected: Set<Source>): String = when {
    Source.YANDEX in connected && Source.VK in connected -> "Яндекс и VK подключены"
    Source.YANDEX in connected -> "Подключён Яндекс · VK не подключён"
    Source.VK in connected -> "Подключён VK · Яндекс не подключён"
    else -> "Яндекс Музыка и VK Музыка"
}

internal fun playlistCountLabel(count: Int): String {
    val mod100 = count % 100
    val mod10 = count % 10
    val word = when {
        mod100 in 11..14 -> "плейлистов"
        mod10 == 1 -> "плейлист"
        mod10 in 2..4 -> "плейлиста"
        else -> "плейлистов"
    }
    return "$count $word"
}

internal fun formatSyncTime(lastSyncedMs: Long?, nowMs: Long = System.currentTimeMillis()): String {
    if (lastSyncedMs == null || lastSyncedMs <= 0L) return "Ещё не синхронизировано"
    val diffSec = ((nowMs - lastSyncedMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "Обновлено только что"
        diffSec < 3600L -> "Обновлено ${diffSec / 60L} мин назад"
        diffSec < 86_400L -> {
            val formatted = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(lastSyncedMs))
            "Обновлено в $formatted"
        }
        else -> {
            val formatted = SimpleDateFormat("dd.MM в HH:mm", Locale.getDefault()).format(Date(lastSyncedMs))
            "Обновлено $formatted"
        }
    }
}

@Composable
internal fun SettingsScreen(
    section: SettingsSection?,
    onSelectSection: (SettingsSection?) -> Unit,
    library: Library?,
    playlistsState: PlaylistsState,
    appSettings: AppSettings,
    connected: Set<Source>,
    queueTrackCount: Int,
    historyCount: Int,
    retry: (Source) -> Unit,
    acceptMassDrop: (Source) -> Unit,
    refreshService: (Source) -> Unit,
    onClearVkDisliked: () -> Unit,
    onClearSearchHistory: () -> Unit,
    onClearPlayHistory: () -> Unit,
    onPlaySamples: () -> Unit,
    onShowToast: (String) -> Unit
) {
    when (section) {
        null -> SettingsHome(
            connected = connected,
            offlineActive = appSettings.offlineMode,
            diagnosticsUnlocked = appSettings.diagnosticsUnlocked,
            onSelect = onSelectSection
        )
        SettingsSection.ACCOUNTS -> SettingsSubPage(
            title = section.title,
            onBack = { onSelectSection(null) }
        ) {
            AccountsSettingsContent(
                library = library,
                playlistsState = playlistsState,
                retry = retry,
                acceptMassDrop = acceptMassDrop,
                refreshService = refreshService,
                onClearVkDisliked = onClearVkDisliked
            )
        }
        SettingsSection.APPEARANCE -> SettingsSubPage(
            title = section.title,
            onBack = { onSelectSection(null) }
        ) {
            SettingsPlaceholderCard(
                icon = PlayerIcons.Palette,
                heading = "Настройки оформления скоро появятся",
                planned = listOf(
                    "Готовые темы: Duet, Midnight (OLED), Pure Android и другие",
                    "Полная кастомизация цветов, шрифтов, иконок и форм",
                    "Отдельное оформление экрана плеера и полосы прогресса"
                )
            )
        }
        SettingsSection.APP -> SettingsSubPage(
            title = section.title,
            onBack = { onSelectSection(null) }
        ) {
            AppSettingsContent(
                settings = appSettings,
                library = library,
                historyCount = historyCount,
                onClearSearchHistory = onClearSearchHistory,
                onClearPlayHistory = onClearPlayHistory,
                onOpenDiagnostics = { onSelectSection(SettingsSection.DIAGNOSTICS) },
                onShowToast = onShowToast
            )
        }
        SettingsSection.PLAYBACK -> SettingsSubPage(
            title = section.title,
            onBack = { onSelectSection(null) }
        ) {
            PlaybackSettingsContent(
                settings = appSettings,
                onShowToast = onShowToast
            )
        }
        SettingsSection.OFFLINE -> SettingsSubPage(
            title = section.title,
            onBack = { onSelectSection(null) }
        ) {
            OfflineSettingsContent(
                settings = appSettings,
                onShowToast = onShowToast
            )
        }
        SettingsSection.DIAGNOSTICS -> SettingsSubPage(
            title = section.title,
            onBack = { onSelectSection(null) }
        ) {
            DiagnosticsSettingsContent(
                settings = appSettings,
                library = library,
                duetPlaylistCount = playlistsState.items.count { it.isLocalDuetPlaylist },
                connected = connected,
                queueTrackCount = queueTrackCount,
                onPlaySamples = onPlaySamples,
                onHideDiagnostics = {
                    AppSettingsStore.setDiagnosticsUnlocked(false)
                    onSelectSection(null)
                    onShowToast("Режим диагностики скрыт")
                },
                onShowToast = onShowToast
            )
        }
    }
}

@Composable
private fun SettingsHome(
    connected: Set<Source>,
    offlineActive: Boolean,
    diagnosticsUnlocked: Boolean,
    onSelect: (SettingsSection) -> Unit
) {
    val downloads by DownloadManager.state.collectAsStateWithLifecycle()
    val localState by LocalAudioManager.state.collectAsStateWithLifecycle()
    val offlineSummary = buildList {
        if (offlineActive) add("Оффлайн включён")
        if (downloads.doneCount > 0) add("Скачано: ${downloads.doneCount} (${formatBytes(downloads.totalBytes)})")
        if (localState.folders.isNotEmpty()) add("Папок: ${localState.folders.size}")
    }.joinToString(" · ").ifEmpty { "Оффлайн-режим, Music/Duet и локальные папки" }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Настройки",
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFFF6F4FC),
            modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
        )

        SettingsMenuCard(
            icon = Icons.Default.AccountCircle,
            title = SettingsSection.ACCOUNTS.title,
            subtitle = accountsSummary(connected),
            onClick = { onSelect(SettingsSection.ACCOUNTS) }
        )
        SettingsMenuCard(
            icon = PlayerIcons.Palette,
            title = SettingsSection.APPEARANCE.title,
            subtitle = "Темы, цвета, иконки, шрифты · скоро",
            onClick = { onSelect(SettingsSection.APPEARANCE) }
        )
        SettingsMenuCard(
            icon = Icons.Default.Settings,
            title = SettingsSection.APP.title,
            subtitle = "Шторка, расцензуривание, кэш, синхронизация",
            onClick = { onSelect(SettingsSection.APP) }
        )
        SettingsMenuCard(
            icon = PlayerIcons.Tune,
            title = SettingsSection.PLAYBACK.title,
            subtitle = "Эквалайзер, выравнивание, переход, скорость",
            onClick = { onSelect(SettingsSection.PLAYBACK) }
        )
        SettingsMenuCard(
            icon = PlayerIcons.Download,
            title = SettingsSection.OFFLINE.title,
            subtitle = offlineSummary,
            onClick = { onSelect(SettingsSection.OFFLINE) }
        )
        if (diagnosticsUnlocked) {
            SettingsMenuCard(
                icon = Icons.Default.Build,
                title = SettingsSection.DIAGNOSTICS.title,
                subtitle = "Звук, кэши, журнал и проба звука",
                onClick = { onSelect(SettingsSection.DIAGNOSTICS) }
            )
        }

        Spacer(Modifier.height(8.dp))
        Text(
            text = "Дуэт · версия ${BuildConfig.VERSION_NAME}",
            color = sub.copy(alpha = 0.7f),
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun SettingsMenuCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = panel,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.06f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 68.dp)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(sky.copy(alpha = 0.14f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = sky,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 14.dp)
            ) {
                Text(
                    text = title,
                    color = Color(0xFFF6F4FC),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = sub,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = sub,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun SettingsSubPage(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Назад к настройкам",
                    tint = Color(0xFFF6F4FC)
                )
            }
            Text(
                text = title,
                color = Color(0xFFF6F4FC),
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp)
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

@Composable
private fun AccountsSettingsContent(
    library: Library?,
    playlistsState: PlaylistsState,
    retry: (Source) -> Unit,
    acceptMassDrop: (Source) -> Unit,
    refreshService: (Source) -> Unit,
    onClearVkDisliked: () -> Unit
) {
    val busy by Sources.busy.collectAsStateWithLifecycle()
    val warning by Sources.storageWarning.collectAsStateWithLifecycle()
    val connections by Sources.connections.collectAsStateWithLifecycle()
    val vkDislikedCount by Sources.vkDislikedCount.collectAsStateWithLifecycle()
    val playlistCounts = remember(playlistsState.items) {
        playlistsState.items.groupingBy { it.source }.eachCount()
    }

    if (busy) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    warning?.let { message ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(panel, rounded)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(message, color = Color(0xFFF6F4FC), fontSize = 14.sp)
            OutlinedButton(
                enabled = !busy,
                onClick = Sources::retryPreparation,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Повторить проверку")
            }
        }
    }

    Source.ONLINE_SERVICES.forEach { service ->
        val connection = connections.first { it.service == service }
        val tint = service.tint
        val isServiceSyncing = library?.syncingServices?.contains(service) == true
        var confirmLogout by remember(service) { mutableStateOf(false) }
        var confirmForget by remember(service) { mutableStateOf(false) }
        var confirmResetDisliked by remember(service) { mutableStateOf(false) }

        val statusLabel = when {
            connection.connected -> "Подключён"
            connection.error != null -> "Нужен вход"
            else -> "Не подключён"
        }
        val statusColor = when {
            connection.connected -> Color(0xFF4ADE80)
            connection.error != null -> gold
            else -> sub
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(panel, rounded)
                .padding(18.dp)
        ) {
            // Header: circular profile avatar + service name, user display name, status badge
            Row(verticalAlignment = Alignment.CenterVertically) {
                CoverArt(
                    coverUrl = connection.account?.avatarUrl,
                    source = service,
                    size = 54.dp,
                    cornerRadius = 27.dp,
                    showSourceBadge = true
                )
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "${service.label} Музыка",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFF6F4FC),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                    Text(
                        text = connection.account?.displayName ?: "Аккаунт не подключён",
                        color = if (connection.connected) tint else sub,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(statusColor, CircleShape)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = statusLabel,
                            color = statusColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Subscription & playback mode line
            if (connection.connected) {
                val subLine = when (service) {
                    Source.YANDEX -> when (connection.account?.hasPlus) {
                        true -> "Яндекс Плюс активен · полные треки"
                        false -> "Без Яндекс Плюса · фрагменты до 30 с"
                        null -> "Проверка подписки Яндекс Плюс…"
                    }
                    Source.VK -> "Полные треки VK Музыки"
                    Source.LOCAL -> "Локальные файлы телефона"
                }
                val subLineColor = when {
                    service == Source.YANDEX && connection.account?.hasPlus == false -> gold
                    service == Source.YANDEX && connection.account?.hasPlus == true -> sky
                    else -> sub
                }
                Text(
                    text = subLine,
                    color = subLineColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 12.dp)
                )

                // Library stats: tracks (+ unavailable), playlists, last sync time
                val trackCount = library?.counts?.get(service) ?: 0
                val unavailableCount = library?.unavailableCounts?.get(service) ?: 0
                val playlistsCount = playlistCounts[service] ?: 0
                val lastSync = library?.lastSyncedAt?.get(service)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .background(paper.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Избранное: ${trackCountLabel(trackCount)}",
                            color = Color(0xFFE6E4F0),
                            fontSize = 13.sp
                        )
                        if (unavailableCount > 0) {
                            Text(
                                text = "$unavailableCount недоступны",
                                color = gold,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Text(
                        text = "Плейлисты: ${playlistCountLabel(playlistsCount)}",
                        color = sub,
                        fontSize = 13.sp
                    )
                    Text(
                        text = if (isServiceSyncing) "Синхронизация…" else formatSyncTime(lastSync),
                        color = if (isServiceSyncing) sky else sub,
                        fontSize = 12.sp
                    )
                }
            }

            // VK locally hidden wave tracks
            if (service == Source.VK && connection.connected && vkDislikedCount > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Скрыто из волны: $vkDislikedCount",
                        color = sub,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { confirmResetDisliked = true },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Сбросить", color = sky)
                    }
                }
            }

            connection.error?.let { err ->
                Text(
                    text = err,
                    color = gold,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }

            library?.warnings?.get(service)?.let { message ->
                Spacer(Modifier.height(10.dp))
                SyncWarning(
                    message = message,
                    retry = { retry(service) },
                    accept = if (service in library.massDropServices) ({ acceptMassDrop(service) }) else null
                )
            }

            // Action buttons
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (connection.connected) {
                    OutlinedButton(
                        enabled = !busy && !isServiceSyncing,
                        onClick = { refreshService(service) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (isServiceSyncing) "Обновляем…" else "Обновить", maxLines = 1)
                    }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { confirmLogout = true },
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text("Выйти")
                    }
                } else {
                    Button(
                        enabled = !busy && warning == null,
                        onClick = { Sources.connect(service) },
                        colors = ButtonDefaults.buttonColors(containerColor = tint, contentColor = paper),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Войти")
                    }
                    if (connection.error != null) {
                        OutlinedButton(
                            enabled = !busy && warning == null,
                            onClick = { confirmForget = true },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Забыть вход")
                        }
                    }
                }
            }
        }

        if (confirmLogout) {
            AlertDialog(
                onDismissRequest = { confirmLogout = false },
                title = { Text("Выйти из ${service.label} Музыки?") },
                text = {
                    Text(
                        "Треки и плейлисты ${service.label} скроются из приложения до повторного входа. " +
                            "Второй аккаунт и его музыка останутся на месте."
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmLogout = false
                        Sources.disconnect(service)
                    }) { Text("Выйти") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmLogout = false }) { Text("Отмена") }
                }
            )
        }

        if (confirmForget) {
            AlertDialog(
                onDismissRequest = { confirmForget = false },
                title = { Text("Забыть вход в ${service.label}?") },
                text = { Text("Для подключения понадобится войти заново. Другой сервис останется подключён.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmForget = false
                        Sources.disconnect(service)
                    }) { Text("Забыть") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmForget = false }) { Text("Отмена") }
                }
            )
        }

        if (confirmResetDisliked) {
            AlertDialog(
                onDismissRequest = { confirmResetDisliked = false },
                title = { Text("Сбросить скрытые треки VK?") },
                text = {
                    Text(
                        "Все $vkDislikedCount скрытых треков VK снова смогут попадаться в «Моей волне»."
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmResetDisliked = false
                        onClearVkDisliked()
                    }) { Text("Сбросить") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmResetDisliked = false }) { Text("Отмена") }
                }
            )
        }
    }
}

@Composable
private fun AppSettingsContent(
    settings: AppSettings,
    library: Library?,
    historyCount: Int,
    onClearSearchHistory: () -> Unit,
    onClearPlayHistory: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uncensor by Sources.uncensorStatus.collectAsStateWithLifecycle()
    val updateState by UpdateManager.state.collectAsStateWithLifecycle()

    var coverBytes by remember { mutableLongStateOf(0L) }
    var clearingCovers by remember { mutableStateOf(false) }
    var urlDialogOpen by remember { mutableStateOf(false) }
    var confirmResetOpen by remember { mutableStateOf(false) }
    var confirmClearHistoryOpen by remember { mutableStateOf(false) }
    var versionTaps by remember { mutableIntStateOf(0) }
    var lastVersionTapMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(settings.coverCacheLimitMb) {
        CoverCache.diskChanges.collect {
            kotlinx.coroutines.delay(250)
            coverBytes = CoverCache.diskUsageBytes(context)
        }
    }

    // 1. Поведение и интерфейс
    SettingsSectionCard(title = "Поведение и интерфейс") {
        Text(
            text = "Клик по плееру в шторке уведомлений",
            color = Color(0xFFF6F4FC),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = settings.notificationTapAction.description,
            color = sub,
            fontSize = 12.sp
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            NotificationTapAction.entries.forEach { option ->
                val selected = settings.notificationTapAction == option
                FilterChip(
                    selected = selected,
                    onClick = { AppSettingsStore.setNotificationTapAction(option) },
                    label = { Text(option.label, color = if (selected) paper else sky) },
                    shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                )
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Text(
            text = "Стартовая вкладка при запуске",
            color = Color(0xFFF6F4FC),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StartTab.entries.forEach { option ->
                val selected = settings.startTab == option
                FilterChip(
                    selected = selected,
                    onClick = { AppSettingsStore.setStartTab(option) },
                    label = { Text(option.label, color = if (selected) paper else sky) },
                    shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                )
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Не выключать экран в плеере",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Экран не гаснет, пока открыт большой плеер (удобно в машине и на столе)",
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.keepScreenOnInPlayer,
                onCheckedChange = { AppSettingsStore.setKeepScreenOnInPlayer(it) }
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val notificationsAllowed = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!notificationsAllowed) {
                HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Уведомления плеера отключены",
                            color = gold,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Разрешите уведомления, чтобы плеер отображался в шторке и на экране блокировки",
                            color = sub,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            }
                            runCatching { context.startActivity(intent) }
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Включить")
                    }
                }
            }
        }
    }

    // 2. Жесты и свайпы
    SettingsSectionCard(title = "Жесты и свайпы") {
        Text(
            text = "Все жесты по умолчанию выключены — включите только те, которыми удобно пользоваться одной рукой.",
            color = sub,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            modifier = Modifier.padding(bottom = 10.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Свайп трека вправо → Играть следующим",
                    color = Color(0xFFF6F4FC),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Проведите трек слева направо в Избранном, Плейлисте или Поиске, чтобы поставить его сразу после текущей песни",
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.swipeListRightPlayNext,
                onCheckedChange = { AppSettingsStore.setSwipeListRightPlayNext(it) }
            )
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Свайп трека влево → В конец очереди",
                    color = Color(0xFFF6F4FC),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Проведите трек справа налево в списках, чтобы добавить песню в конец текущей очереди",
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.swipeListLeftAddEnd,
                onCheckedChange = { AppSettingsStore.setSwipeListLeftAddEnd(it) }
            )
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Свайп обложки влево → Следующий трек",
                    color = Color(0xFFF6F4FC),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "В большом плеере проведите по обложке справа налево, чтобы переключить на следующую песню",
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.swipeCoverNext,
                onCheckedChange = { AppSettingsStore.setSwipeCoverNext(it) }
            )
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Свайп обложки вправо → Предыдущий трек",
                    color = Color(0xFFF6F4FC),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "В большом плеере проведите по обложке слева направо, чтобы вернуться к предыдущей песне",
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.swipeCoverPrev,
                onCheckedChange = { AppSettingsStore.setSwipeCoverPrev(it) }
            )
        }
    }

    // 3. Расцензуривание Яндекса
    SettingsSectionCard(title = "Расцензуривание Яндекса") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Заменять зацензуренные треки",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Только для Яндекс Музыки. При сбое автоматически откатывается на Яндекс.",
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.uncensorEnabled,
                onCheckedChange = { AppSettingsStore.setUncensorEnabled(it) }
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
                text = "В базе: ${trackCountLabel(uncensor.trackCount)}",
                color = Color(0xFFE6E4F0),
                fontSize = 13.sp
            )
            Text(
                text = if (uncensor.refreshing) "Обновление базы…" else formatSyncTime(uncensor.lastCheckedMs.takeIf { it > 0L }),
                color = if (uncensor.refreshing) sky else sub,
                fontSize = 12.sp
            )
            val isDefaultUrl = settings.uncensorUrl == UncensorCatalog.DEFAULT_INDEX_URL
            Text(
                text = if (isDefaultUrl) "Источник: fcensor-data/FkCensorData" else "Источник: ${settings.uncensorUrl}",
                color = sub,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            uncensor.lastError?.let { err ->
                Text(
                    text = err,
                    color = gold,
                    fontSize = 12.sp
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { Sources.refreshUncensorNow(force = true) },
                enabled = !uncensor.refreshing,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (uncensor.refreshing) "Обновляем…" else "Обновить базу", maxLines = 1)
            }
            OutlinedButton(
                onClick = { urlDialogOpen = true },
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text("Адрес…", maxLines = 1)
            }
        }
    }

    // 3. Синхронизация
    SettingsSectionCard(title = "Синхронизация") {
        Text(
            text = "Автопроверка избранного при открытии",
            color = Color(0xFFF6F4FC),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = settings.autoSyncPolicy.hint,
            color = sub,
            fontSize = 12.sp
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AutoSyncPolicy.entries.forEach { policy ->
                val selected = settings.autoSyncPolicy == policy
                FilterChip(
                    selected = selected,
                    onClick = { AppSettingsStore.setAutoSyncPolicy(policy) },
                    label = { Text(policy.label, color = if (selected) paper else sky) },
                    shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                )
            }
        }
    }

    // 4. Память и кэш
    SettingsSectionCard(title = "Память и кэш") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Кэш обложек",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Занято: ${formatBytes(coverBytes)} из ${settings.coverCacheLimitMb} МБ",
                    color = sub,
                    fontSize = 12.sp
                )
            }
            OutlinedButton(
                enabled = !clearingCovers && coverBytes > 0L,
                onClick = {
                    scope.launch {
                        clearingCovers = true
                        CoverCache.clear(context)
                        coverBytes = CoverCache.diskUsageBytes(context)
                        clearingCovers = false
                        onShowToast("Кэш обложек очищен")
                    }
                },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(if (clearingCovers) "Очистка…" else "Очистить")
            }
        }

        Text(
            text = "Лимит кэша обложек",
            color = sub,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 8.dp)
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            COVER_CACHE_LIMITS_MB.forEach { limitMb ->
                val selected = settings.coverCacheLimitMb == limitMb
                FilterChip(
                    selected = selected,
                    onClick = { AppSettingsStore.setCoverCacheLimitMb(limitMb) },
                    label = { Text("$limitMb МБ", color = if (selected) paper else sky) },
                    shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                )
            }
        }
        Text(
            text = coverCacheLimitHint(settings.coverCacheLimitMb),
            color = sub,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp)
        )

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "История поиска",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = if (settings.recentSearches.isEmpty()) "Недавних запросов нет"
                    else "Сохранено запросов: ${settings.recentSearches.size}",
                    color = sub,
                    fontSize = 12.sp
                )
            }
            OutlinedButton(
                enabled = settings.recentSearches.isNotEmpty(),
                onClick = onClearSearchHistory,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Очистить")
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "История прослушиваний",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = if (historyCount == 0) "Записей пока нет · хранится только на телефоне"
                    else "Записей: $historyCount · хранится только на телефоне",
                    color = sub,
                    fontSize = 12.sp
                )
            }
            Switch(
                checked = settings.historyEnabled,
                onCheckedChange = { AppSettingsStore.setHistoryEnabled(it) }
            )
        }
        if (historyCount > 0) {
            Spacer(Modifier.height(6.dp))
            OutlinedButton(
                onClick = { confirmClearHistoryOpen = true },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Text("Очистить историю прослушиваний")
            }
        }
    }

    // 5. Обновления и о приложении
    SettingsSectionCard(title = "Обновления и о приложении") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Проверять обновления автоматически",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Раз в сутки тихо проверять новые релизы на GitHub",
                    color = sub,
                    fontSize = 12.sp
                )
            }
            Switch(
                checked = settings.autoCheckUpdates,
                onCheckedChange = { AppSettingsStore.setAutoCheckUpdates(it) }
            )
        }

        Spacer(Modifier.height(8.dp))

        when (val st = updateState) {
            is UpdateUiState.Checking -> {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = sky)
                    Text("Проверяем GitHub Releases…", color = sub, fontSize = 13.sp)
                }
            }

            is UpdateUiState.Available -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(sky.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Доступно обновление ${st.release.versionName}",
                        color = sky,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (st.release.notes.isNotBlank()) {
                        Text(
                            text = st.release.notes.take(360),
                            color = Color(0xFFE6E4F0),
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { UpdateManager.downloadAndInstall(context, st.release, onShowToast) },
                            colors = ButtonDefaults.buttonColors(containerColor = sky, contentColor = paper),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text("Скачать и установить", fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = { UpdateManager.openReleasePage(context, st.release.htmlUrl, onShowToast) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("GitHub")
                        }
                    }
                }
            }

            is UpdateUiState.Downloading -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(panel, RoundedCornerShape(14.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val progressText = if (st.totalBytes > 0L) {
                        "${formatBytes(st.bytesRead)} / ${formatBytes(st.totalBytes)}"
                    } else {
                        formatBytes(st.bytesRead)
                    }
                    Text(
                        text = "Скачиваем ${st.release.versionName}: $progressText",
                        color = Color(0xFFF6F4FC),
                        fontSize = 13.sp
                    )
                    val p = st.progress
                    if (p != null) {
                        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth(), color = sky)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = sky)
                    }
                    OutlinedButton(
                        onClick = { UpdateManager.cancelDownload() },
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        Text("Отмена")
                    }
                }
            }

            is UpdateUiState.ReadyToInstall -> {
                Button(
                    onClick = { UpdateManager.launchInstaller(context, st.apkFile, onShowToast) },
                    colors = ButtonDefaults.buttonColors(containerColor = sky, contentColor = paper),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text("Установить ${st.release.versionName}", fontWeight = FontWeight.SemiBold)
                }
            }

            is UpdateUiState.UpToDate -> {
                Text(
                    text = "Установлена последняя версия (${BuildConfig.VERSION_NAME})",
                    color = Color(0xFF8BE2A8),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                OutlinedButton(
                    onClick = { UpdateManager.checkNow(manual = true) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text("Проверить обновления")
                }
            }

            is UpdateUiState.Error -> {
                Text(
                    text = st.message,
                    color = if (st.notFound) sub else gold,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                OutlinedButton(
                    onClick = { UpdateManager.checkNow(manual = true) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text("Проверить снова")
                }
            }

            UpdateUiState.Idle -> {
                OutlinedButton(
                    onClick = { UpdateManager.checkNow(manual = true) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text("Проверить обновления")
                }
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable {
                    if (settings.diagnosticsUnlocked) {
                        onOpenDiagnostics()
                        return@clickable
                    }
                    val now = SystemClock.elapsedRealtime()
                    versionTaps = if (now - lastVersionTapMs <= 3_000L) versionTaps + 1 else 1
                    lastVersionTapMs = now
                    val left = 7 - versionTaps
                    when {
                        left <= 0 -> {
                            versionTaps = 0
                            AppSettingsStore.setDiagnosticsUnlocked(true)
                            onShowToast("Режим диагностики открыт в Настройках")
                            onOpenDiagnostics()
                        }
                        left <= 3 -> onShowToast("Ещё $left до режима диагностики")
                    }
                }
                .padding(vertical = 6.dp)
        ) {
            Text(
                text = "Дуэт · версия ${BuildConfig.VERSION_NAME} (сборка ${BuildConfig.VERSION_CODE})",
                color = Color(0xFFF6F4FC),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "Треков в локальной базе: ${library?.tracks?.size ?: 0}",
                color = sub,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { confirmResetOpen = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) {
            Text("Сбросить настройки раздела")
        }
    }

    if (confirmClearHistoryOpen) {
        AlertDialog(
            onDismissRequest = { confirmClearHistoryOpen = false },
            title = { Text("Очистить историю прослушиваний?") },
            text = { Text("Удалятся все локальные записи прослушиваний и статистика. Избранное и очередь не затронутся.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearHistoryOpen = false
                    onClearPlayHistory()
                }) { Text("Очистить", color = Color(0xFFFF7A90)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearHistoryOpen = false }) { Text("Отмена") }
            }
        )
    }

    if (urlDialogOpen) {
        var draft by remember(settings.uncensorUrl) { mutableStateOf(settings.uncensorUrl) }
        var errorText by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { urlDialogOpen = false },
            title = { Text("Адрес базы расцензуривания") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Укажите HTTPS-ссылку на файл list_v2.json в формате FkCensorData.",
                        color = sub,
                        fontSize = 13.sp
                    )
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it; errorText = null },
                        singleLine = true,
                        isError = errorText != null,
                        placeholder = { Text("https://…/list_v2.json") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    errorText?.let { Text(it, color = gold, fontSize = 12.sp) }
                    TextButton(
                        onClick = {
                            draft = UncensorCatalog.DEFAULT_INDEX_URL
                            errorText = null
                        }
                    ) {
                        Text("Подставить стандартный адрес", color = sky)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val valid = validateHttpsJsonUrl(draft)
                    if (valid == null) {
                        errorText = "Нужна корректная HTTPS-ссылка без пробелов"
                    } else {
                        AppSettingsStore.setUncensorUrl(valid)
                        urlDialogOpen = false
                        onShowToast("Адрес базы обновлён")
                    }
                }) { Text("Сохранить") }
            },
            dismissButton = {
                TextButton(onClick = { urlDialogOpen = false }) { Text("Отмена") }
            }
        )
    }

    if (confirmResetOpen) {
        AlertDialog(
            onDismissRequest = { confirmResetOpen = false },
            title = { Text("Сбросить настройки «Приложения»?") },
            text = {
                Text(
                    "Вернутся стандартные значения шторки, стартовой вкладки, расцензуривания, синхронизации и кэша. " +
                        "Аккаунты, избранное и очередь останутся нетронутыми."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmResetOpen = false
                    AppSettingsStore.resetAppSection()
                    onShowToast("Настройки раздела сброшены")
                }) { Text("Сбросить") }
            },
            dismissButton = {
                TextButton(onClick = { confirmResetOpen = false }) { Text("Отмена") }
            }
        )
    }
}

@Composable
private fun PlaybackSettingsContent(
    settings: AppSettings,
    onShowToast: (String) -> Unit
) {
    var confirmResetOpen by remember { mutableStateOf(false) }

    // 0. Качество звука (битрейт Яндекса)
    SettingsSectionCard(title = "Качество звука") {
        Text(
            text = "Битрейт Яндекс Музыки",
            color = Color(0xFFF6F4FC),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = settings.audioQuality.hint + ". Применяется к прослушиванию и скачиванию в Music/Duet (VK отдаёт фиксированный поток).",
            color = sub,
            fontSize = 12.sp,
            lineHeight = 16.sp
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AudioQuality.entries.forEach { q ->
                val selected = settings.audioQuality == q
                FilterChip(
                    selected = selected,
                    onClick = { AppSettingsStore.setAudioQuality(q) },
                    label = { Text(q.shortLabel, color = if (selected) paper else sky) },
                    shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                )
            }
        }
    }

    // 1. Выравнивание громкости
    SettingsSectionCard(title = "Выравнивание громкости") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Выравнивать громкость",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Яндекс — по точным замерам r128 из API, VK — по ручному балансу. Без рывков посреди песни.",
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.normalizeVolume,
                onCheckedChange = { AppSettingsStore.setNormalizeVolume(it) }
            )
        }

        if (settings.normalizeVolume) {
            Text(
                text = "Целевой уровень громкости",
                color = sub,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 10.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LoudnessTarget.entries.forEach { target ->
                    val selected = settings.loudnessTarget == target
                    FilterChip(
                        selected = selected,
                        onClick = { AppSettingsStore.setLoudnessTarget(target) },
                        label = { Text(target.label, color = if (selected) paper else sky) },
                        shape = CircleShape,
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                    )
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

            var balanceDraft by remember { mutableStateOf<Float?>(null) }
            val balance = balanceDraft ?: settings.vkBalanceDb
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Баланс громкости VK: ${formatDb(balance)}",
                    color = Color(0xFFF6F4FC),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                if (kotlin.math.abs(settings.vkBalanceDb) > 0.05f) {
                    TextButton(onClick = { AppSettingsStore.setVkBalanceDb(0f) }) {
                        Text("0 дБ", color = sky)
                    }
                }
            }
            Text(
                text = "Подстройте один раз, если треки VK звучат тише или громче Яндекса",
                color = sub,
                fontSize = 12.sp
            )
            Slider(
                value = balance,
                onValueChange = { balanceDraft = it },
                onValueChangeFinished = {
                    balanceDraft?.let(AppSettingsStore::setVkBalanceDb)
                    balanceDraft = null
                },
                valueRange = -6f..6f,
                steps = 23,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    // 2. Эквалайзер (5 полос)
    SettingsSectionCard(title = "Эквалайзер (5 полос)") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Включить эквалайзер",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Встроенный лимитер защищает от хрипов. В выключенном состоянии не тратит батарею.",
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.eqEnabled,
                onCheckedChange = { AppSettingsStore.setEqEnabled(it) }
            )
        }

        if (settings.eqEnabled) {
            Text(
                text = "Пресеты",
                color = sub,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 10.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 4.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EqPreset.entries.forEach { preset ->
                    val selected = settings.eqPreset == preset
                    FilterChip(
                        selected = selected,
                        onClick = { AppSettingsStore.setEqPreset(preset) },
                        label = { Text(preset.label, color = if (selected) paper else sky) },
                        shape = CircleShape,
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                    )
                }
            }

            EQ_BAND_LABELS.forEachIndexed { idx, freqLabel ->
                var draft by remember(idx) { mutableStateOf<Float?>(null) }
                val value = draft ?: settings.eqBandsDb.getOrElse(idx) { 0f }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = freqLabel,
                        color = Color(0xFFE6E4F0),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.width(64.dp)
                    )
                    Slider(
                        value = value,
                        onValueChange = { draft = it },
                        onValueChangeFinished = {
                            draft?.let { AppSettingsStore.setEqBandDb(idx, it) }
                            draft = null
                        },
                        valueRange = -10f..10f,
                        steps = 39,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = formatDb(value),
                        color = if (kotlin.math.abs(value) > 0.05f) sky else sub,
                        fontSize = 12.sp,
                        modifier = Modifier.width(56.dp),
                        maxLines = 1
                    )
                }
            }

            if (settings.eqPreset != EqPreset.FLAT) {
                OutlinedButton(
                    onClick = { AppSettingsStore.setEqPreset(EqPreset.FLAT) },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 48.dp)
                ) {
                    Text("Выровнять в 0 дБ")
                }
            }
        }
    }

    // 3. Переходы и скорость
    SettingsSectionCard(title = "Переходы и скорость") {
        Text(
            text = "Мягкий переход между треками",
            color = Color(0xFFF6F4FC),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = if (settings.softTransitionSec == 0) "Выключен — треки переключаются сразу"
            else "Плавное затухание в конце и нарастание в начале за ${settings.softTransitionSec} с",
            color = sub,
            fontSize = 12.sp
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SOFT_TRANSITION_OPTIONS_SEC.forEach { sec ->
                val selected = settings.softTransitionSec == sec
                FilterChip(
                    selected = selected,
                    onClick = { AppSettingsStore.setSoftTransitionSec(sec) },
                    label = {
                        Text(
                            text = if (sec == 0) "Выкл" else "$sec с",
                            color = if (selected) paper else sky
                        )
                    },
                    shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                )
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Text(
            text = "Скорость воспроизведения",
            color = Color(0xFFF6F4FC),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PLAYBACK_SPEED_OPTIONS.forEach { speed ->
                val selected = kotlin.math.abs(settings.playbackSpeed - speed) < 0.01f
                FilterChip(
                    selected = selected,
                    onClick = { AppSettingsStore.setPlaybackSpeed(speed) },
                    label = { Text(formatSpeed(speed), color = if (selected) paper else sky) },
                    shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                )
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Пропуск тишины",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Убирает длинные пустые паузы в начале и конце записей",
                    color = sub,
                    fontSize = 12.sp
                )
            }
            Switch(
                checked = settings.skipSilence,
                onCheckedChange = { AppSettingsStore.setSkipSilence(it) }
            )
        }
    }

    // 4. Текст песни
    SettingsSectionCard(title = "Текст песни") {
        Text(
            text = "Автопрокрутка к текущей строчке",
            color = Color(0xFFF6F4FC),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = settings.lyricsAutoScroll.hint,
            color = sub,
            fontSize = 12.sp,
            lineHeight = 16.sp
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LyricsAutoScroll.entries.forEach { mode ->
                val selected = settings.lyricsAutoScroll == mode
                FilterChip(
                    selected = selected,
                    onClick = { AppSettingsStore.setLyricsAutoScroll(mode) },
                    label = { Text(mode.label, color = if (selected) paper else sky) },
                    shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                )
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Не гасить экран на тексте песни",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Экран остаётся включённым, пока открыт экран текста песни",
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.lyricsKeepScreenOn,
                onCheckedChange = { AppSettingsStore.setLyricsKeepScreenOn(it) }
            )
        }
    }

    // 5. Наушники, автоподмена, рекомендации и сброс
    SettingsSectionCard(title = "Поведение") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Автоплей похожих треков",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Когда очередь доходит до конца, Дуэт автоматически подбирает похожие треки по последней песне",
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.autoplaySimilar,
                onCheckedChange = { AppSettingsStore.setAutoplaySimilar(it) }
            )
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Скрывать дубликаты в «Избранном»",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Прячет одинаковые песни (±5 с) из разных сервисов в общем списке «Все», оставляя лучшую копию",
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.hideDuplicates,
                onCheckedChange = { AppSettingsStore.setHideDuplicates(it) }
            )
        }
        if (settings.hideDuplicates) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DuplicatePriority.entries.forEach { prio ->
                    val selected = settings.duplicatePriority == prio
                    FilterChip(
                        selected = selected,
                        onClick = { AppSettingsStore.setDuplicatePriority(prio) },
                        label = { Text(prio.label, color = if (selected) paper else sky, fontSize = 12.sp) },
                        shape = CircleShape,
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                    )
                }
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Автоподмена недоступных треков",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Если песня недоступна или не открылась в одном сервисе, Дуэт поищет точную копию во втором подключённом сервисе (±5 с)",
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.autoRescueUnavailable,
                onCheckedChange = { AppSettingsStore.setAutoRescueUnavailable(it) }
            )
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Пауза при отключении наушников",
                    color = Color(0xFFF6F4FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Автоматически ставить на паузу при отключении Bluetooth или проводных наушников",
                    color = sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            Switch(
                checked = settings.pauseOnDisconnect,
                onCheckedChange = { AppSettingsStore.setPauseOnDisconnect(it) }
            )
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = Color.White.copy(alpha = 0.07f))

        Text(
            text = "О настройке «Меньше ИИ» в Яндексе",
            color = Color(0xFFE6E4F0),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = "Яндекс хранит этот переключатель на сервере без открытого API. Включите «Меньше ИИ» один раз в официальном приложении Яндекс Музыки — и «Моя волна» в Дуэте автоматически будет учитывать это для вашего аккаунта.",
            color = sub,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
        )

        OutlinedButton(
            onClick = { confirmResetOpen = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) {
            Text("Сбросить настройки раздела")
        }
    }

    if (confirmResetOpen) {
        AlertDialog(
            onDismissRequest = { confirmResetOpen = false },
            title = { Text("Сбросить настройки «Воспроизведения»?") },
            text = {
                Text(
                    "Отключатся выравнивание громкости, эквалайзер, мягкий переход и пропуск тишины, " +
                        "скорость вернётся на 1×. Очередь и аккаунты не затронутся."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmResetOpen = false
                    AppSettingsStore.resetPlaybackSection()
                    onShowToast("Настройки воспроизведения сброшены")
                }) { Text("Сбросить") }
            },
            dismissButton = {
                TextButton(onClick = { confirmResetOpen = false }) { Text("Отмена") }
            }
        )
    }
}

@Composable
private fun DiagnosticsSettingsContent(
    settings: AppSettings,
    library: Library?,
    duetPlaylistCount: Int,
    connected: Set<Source>,
    queueTrackCount: Int,
    onPlaySamples: () -> Unit,
    onHideDiagnostics: () -> Unit,
    onShowToast: (String) -> Unit
) {
    val context = LocalContext.current
    val audio by DiagnosticsLog.audio.collectAsStateWithLifecycle()
    val events by DiagnosticsLog.events.collectAsStateWithLifecycle()
    val uncensor by Sources.uncensorStatus.collectAsStateWithLifecycle()
    val vkDislikedCount by Sources.vkDislikedCount.collectAsStateWithLifecycle()
    val downloads by DownloadManager.state.collectAsStateWithLifecycle()
    val localState by LocalAudioManager.state.collectAsStateWithLifecycle()
    var coverBytes by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        CoverCache.diskChanges.collect {
            kotlinx.coroutines.delay(250)
            coverBytes = CoverCache.diskUsageBytes(context)
        }
    }

    val r128Count = remember(audio, library?.tracks?.size) { Sources.loudness.size() }

    // 1. Живая диагностика звука
    SettingsSectionCard(title = "Живая диагностика звука") {
        val sourceText = when {
            audio.isSample -> "Проба звука (WAV)"
            audio.activeSource != null -> audio.activeSource!!.label
            else -> "Нет активного трека"
        }
        DiagRow("Источник", sourceText)
        DiagRow(
            label = "Audio Offload",
            value = if (audio.offloadEnabled) "Вкл (аппаратный DSP)" else "Выкл (программный)",
            valueColor = if (audio.offloadEnabled) Color(0xFF4ADE80) else gold
        )
        DiagRow("Эффекты", "${audio.effectEngine} (session ${audio.audioSessionId})")
        val r128Text = if (audio.r128Lufs != null && audio.r128TruePeak != null) {
            String.format(Locale.US, "i=%.1f LUFS · tp=%.1f dBTP", audio.r128Lufs, audio.r128TruePeak)
        } else {
            "Нет замера"
        }
        DiagRow("Замер r128", r128Text)
        DiagRow(
            label = "Поправка громкости",
            value = if (audio.normalizeActive) {
                "${formatDb(audio.appliedGainDb)} (boost ${formatDb(audio.boostDb)}, vol ${String.format(Locale.US, "%.2f", audio.playerVolume)})"
            } else {
                "Выкл (vol ${String.format(Locale.US, "%.2f", audio.playerVolume)})"
            }
        )
        DiagRow(
            label = "Режим",
            value = "${formatSpeed(audio.speed)} · тишина: ${if (audio.skipSilence) "пропуск" else "нет"} · переход: ${audio.softTransitionSec} с"
        )
    }

    // 2. Хранилища и кэши
    SettingsSectionCard(title = "Хранилища и кэши") {
        DiagRow("Избранное (Room)", trackCountLabel(library?.tracks?.size ?: 0))
        DiagRow("Очередь плеера", trackCountLabel(queueTrackCount))
        DiagRow("Кэш r128", trackCountLabel(r128Count))
        DiagRow(
            label = "База расцензуривания",
            value = "${if (uncensor.enabled) "Вкл" else "Выкл"} · ${trackCountLabel(uncensor.trackCount)}"
        )
        DiagRow("Кэш обложек", "${formatBytes(coverBytes)} из ${settings.coverCacheLimitMb} МБ")
        DiagRow("Скачано (Music/Duet)", "${trackCountLabel(downloads.doneCount)} · ${formatBytes(downloads.totalBytes)}")
        DiagRow("Локальные файлы", "${trackCountLabel(localState.tracks.size)} (${localState.folders.size} папок)")
        DiagRow("Свои плейлисты Дуэта", "$duetPlaylistCount")
        DiagRow("Скрыто в волне VK", "$vkDislikedCount")
    }

    // 3. Тестовый звук
    SettingsSectionCard(title = "Тестовый звук") {
        Text(
            text = "Четыре встроенных 12-секундных синтезированных мелодии без интернета и аккаунтов. Удобно проверять эквалайзер, шторку и паузу. Сохранённая очередь в Room не затирается.",
            color = sub,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(bottom = 10.dp)
        )
        Button(
            onClick = onPlaySamples,
            colors = ButtonDefaults.buttonColors(containerColor = sky, contentColor = paper),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) {
            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text("Запустить пробу звука (4 × 12 с)", fontWeight = FontWeight.SemiBold)
        }
    }

    // 4. Журнал событий и баг-репорт
    SettingsSectionCard(title = "Журнал и баг-репорт") {
        Text(
            text = "В отчёт не попадают пароли, токены, куки, ссылки потоков и названия личных треков — его безопасно прикреплять к GitHub Issue.",
            color = sub,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(bottom = 10.dp)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    val report = buildBugReportText(
                        BugReportSnapshot(
                            yandexConnected = Source.YANDEX in connected,
                            vkConnected = Source.VK in connected,
                            libraryTrackCount = library?.tracks?.size ?: 0,
                            queueTrackCount = queueTrackCount,
                            r128CacheCount = r128Count,
                            uncensorEnabled = uncensor.enabled,
                            uncensorCount = uncensor.trackCount,
                            coverCacheBytes = coverBytes,
                            coverLimitMb = settings.coverCacheLimitMb,
                            vkDislikedCount = vkDislikedCount,
                            offlineMode = settings.offlineMode,
                            downloadedCount = downloads.doneCount,
                            localTrackCount = localState.tracks.size,
                            duetPlaylistCount = duetPlaylistCount,
                            audio = audio,
                            events = events
                        )
                    )
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("Duet Diagnostics", report))
                    onShowToast("Отчёт скопирован в буфер обмена")
                },
                colors = ButtonDefaults.buttonColors(containerColor = sky, contentColor = paper),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text("Скопировать отчёт", maxLines = 1, fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                enabled = events.isNotEmpty(),
                onClick = {
                    DiagnosticsLog.clear()
                    onShowToast("Журнал очищен")
                },
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text("Очистить", maxLines = 1)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .background(paper.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (events.isEmpty()) {
                Text("Событий пока нет", color = sub, fontSize = 12.sp)
            } else {
                events.asReversed().take(25).forEach { ev ->
                    Text(
                        text = "${formatEventTime(ev.timestampMs)} [${ev.tag}] ${ev.message}",
                        color = Color(0xFFDCD9EA),
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }

    OutlinedButton(
        onClick = onHideDiagnostics,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    ) {
        Text("Скрыть раздел диагностики")
    }
}

@Composable
private fun DiagRow(
    label: String,
    value: String,
    valueColor: Color = Color(0xFFE6E4F0)
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            color = sub,
            fontSize = 12.sp,
            modifier = Modifier.padding(end = 10.dp)
        )
        Text(
            text = value,
            color = valueColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(panel, rounded)
            .padding(16.dp)
    ) {
        Text(
            text = title,
            color = sky,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 10.dp)
        )
        content()
    }
}

@Composable
private fun SettingsPlaceholderCard(
    icon: ImageVector,
    heading: String,
    planned: List<String>
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(panel, RoundedCornerShape(18.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(sky.copy(alpha = 0.14f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = sky, modifier = Modifier.size(22.dp))
            }
            Text(
                text = heading,
                color = Color(0xFFF6F4FC),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 12.dp)
            )
        }
        Text(
            text = "Что планируется в этом разделе:",
            color = sub,
            fontSize = 13.sp
        )
        planned.forEach { line ->
            Text(
                text = "•  $line",
                color = Color(0xFFE6E4F0),
                fontSize = 14.sp,
                lineHeight = 20.sp
            )
        }
    }
}

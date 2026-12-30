package app.duet.mobile.ui.settings

import app.duet.mobile.appCount
import app.duet.mobile.appText
import app.duet.mobile.AppStrings

import androidx.compose.foundation.relocation.*
import androidx.compose.runtime.saveable.rememberSaveable
import app.duet.mobile.ui.theme.*
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import app.duet.mobile.ui.components.controlledSliderState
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
import app.duet.mobile.core.Track
import app.duet.mobile.database.PlayHistoryRow
import app.duet.mobile.playback.TrackWaveSource
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.res.stringResource
import app.duet.mobile.R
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

internal enum class SettingsSection(val titleId: Int) {
    ACCOUNTS(R.string.accounts),
    APPEARANCE(R.string.appearance),
    APP(R.string.application),
    PLAYBACK(R.string.playback),
    OFFLINE(R.string.offline),
    STATS(R.string.stats_title),
    DIAGNOSTICS(R.string.diagnostics)
}

internal fun accountsSummary(connected: Set<Source>): Int = when {
    Source.YANDEX in connected && Source.VK in connected -> R.string.both_connected
    Source.YANDEX in connected -> R.string.ya_connected
    Source.VK in connected -> R.string.vk_connected
    else -> R.string.accounts_hint
}

internal fun playlistCountLabel(count: Int): String = appCount(R.plurals.count_playlists, count)

internal fun formatSyncTime(lastSyncedMs: Long?, nowMs: Long = System.currentTimeMillis()): String {
    if (lastSyncedMs == null || lastSyncedMs <= 0L) return appText(R.string.msg_not_synced_yet)
    val diffSec = ((nowMs - lastSyncedMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> appText(R.string.msg_updated_just_now)
        diffSec < 3600L -> appText(R.string.msg_updated_min_ago, diffSec / 60L)
        diffSec < 86_400L -> {
            val formatted = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(lastSyncedMs))
            appText(R.string.msg_updated_at, formatted)
        }
        else -> {
            val formatted = SimpleDateFormat(appText(R.string.msg_mmm_d_hh_mm), AppStrings.locale).format(Date(lastSyncedMs))
            appText(R.string.msg_updated, formatted)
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
    historyRows: List<PlayHistoryRow>,
    onPlayTop: (List<Track>, Int) -> Unit,
    canPlayTop: (Track) -> Boolean,
    retry: (Source) -> Unit,
    acceptMassDrop: (Source) -> Unit,
    refreshService: (Source) -> Unit,
    onClearVkDisliked: () -> Unit,
    onClearSearchHistory: () -> Unit,
    onClearPlayHistory: () -> Unit,
    onPlaySamples: () -> Unit,
    onShowToast: (String) -> Unit
) {
    var target by rememberSaveable { mutableStateOf("") }
    val results = rememberSaveable { mutableStateOf("") }
    val reopen = rememberSaveable { mutableStateOf(false) }
    CompositionLocalProvider(LocalSectionTarget provides target) {
    when (section) {
        null -> SettingsHome(
            connected = connected,
            offlineActive = appSettings.offlineMode,
            diagnosticsUnlocked = appSettings.diagnosticsUnlocked,
            results = results,
            reopen = reopen,
            onMatch = { page, name ->
                target = name
                reopen.value = true
                onSelectSection(page)
            },
            onSelect = { target = ""; onSelectSection(it) }
        )
        SettingsSection.ACCOUNTS -> SettingsSubPage(
            title = stringResource(section.titleId),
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
            title = stringResource(section.titleId),
            onBack = { onSelectSection(null) }
        ) {
            AppearancePreview(AppSettingsStore.interfaceSettings.collectAsStateWithLifecycle().value)
        }
        SettingsSection.APP -> SettingsSubPage(
            title = stringResource(section.titleId),
            onBack = { onSelectSection(null) }
        ) {
            AppSettingsContent(
                settings = appSettings,
                library = library,
                historyCount = historyRows.size,
                onClearSearchHistory = onClearSearchHistory,
                onClearPlayHistory = onClearPlayHistory,
                onOpenDiagnostics = { onSelectSection(SettingsSection.DIAGNOSTICS) },
                onShowToast = onShowToast
            )
        }
        SettingsSection.PLAYBACK -> SettingsSubPage(
            title = stringResource(section.titleId),
            onBack = { onSelectSection(null) }
        ) {
            PlaybackSettingsContent(
                settings = appSettings,
                onShowToast = onShowToast
            )
        }
        SettingsSection.OFFLINE -> SettingsSubPage(
            title = stringResource(section.titleId),
            onBack = { onSelectSection(null) }
        ) {
            OfflineSettingsContent(
                settings = appSettings,
                onShowToast = onShowToast
            )
        }
        SettingsSection.STATS -> SettingsSubPage(
            title = stringResource(section.titleId),
            onBack = { onSelectSection(null) }
        ) {
            ListeningStats(historyRows, appSettings.historyEnabled, canPlayTop, onPlayTop)
        }
        SettingsSection.DIAGNOSTICS -> SettingsSubPage(
            title = stringResource(section.titleId),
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
                    AppSettingsStore.setDiagnosticsUnlocked(false) {
                        onSelectSection(null)
                        onShowToast(appText(R.string.msg_diagnostics_hidden))
                    }
                },
                onShowToast = onShowToast
            )
        }
    }
    }
}

private val LocalSectionTarget = compositionLocalOf { "" }

@Composable
private fun localizedSize(bytes: Long): String {
    val locale = androidx.compose.ui.platform.LocalResources.current.configuration.locales[0]
    return if (locale.language == "en") String.format(locale, "%.1f MB", bytes / 1048576.0)
    else formatBytes(bytes)
}

@Composable
private fun SettingsHome(
    connected: Set<Source>,
    offlineActive: Boolean,
    diagnosticsUnlocked: Boolean,
    results: MutableState<String>,
    reopen: MutableState<Boolean>,
    onMatch: (SettingsSection, String) -> Unit,
    onSelect: (SettingsSection) -> Unit
) {
    val downloads by DownloadManager.state.collectAsStateWithLifecycle()
    val localState by LocalAudioManager.state.collectAsStateWithLifecycle()
    val offlineSummary = buildList {
        if (offlineActive) add(stringResource(R.string.offline_on))
        if (downloads.doneCount > 0) add(stringResource(R.string.downloaded_total, downloads.doneCount, localizedSize(downloads.totalBytes)))
        if (localState.folders.isNotEmpty()) add(stringResource(R.string.local_folders, localState.folders.size))
    }.joinToString(" · ").ifEmpty { stringResource(R.string.offline_hint) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = stringResource(R.string.nav_settings),
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            color = ink,
            modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
        )

        ScreenEditor(onMatch, diagnosticsUnlocked,results,reopen)
        SettingsMenuCard(
            icon = Icons.Default.AccountCircle,
            title = stringResource(SettingsSection.ACCOUNTS.titleId),
            subtitle = stringResource(accountsSummary(connected)),
            onClick = { onSelect(SettingsSection.ACCOUNTS) }
        )
        SettingsMenuCard(
            icon = PlayerIcons.Palette,
            title = stringResource(SettingsSection.APPEARANCE.titleId),
            subtitle = stringResource(R.string.sc_quick),
            onClick = { onSelect(SettingsSection.APPEARANCE) }
        )
        SettingsMenuCard(
            icon = Icons.Default.Settings,
            title = stringResource(SettingsSection.APP.titleId),
            subtitle = stringResource(R.string.app_hint),
            onClick = { onSelect(SettingsSection.APP) }
        )
        SettingsMenuCard(
            icon = PlayerIcons.Tune,
            title = stringResource(SettingsSection.PLAYBACK.titleId),
            subtitle = stringResource(R.string.playback_hint),
            onClick = { onSelect(SettingsSection.PLAYBACK) }
        )
        SettingsMenuCard(
            icon = PlayerIcons.Download,
            title = stringResource(SettingsSection.OFFLINE.titleId),
            subtitle = offlineSummary,
            onClick = { onSelect(SettingsSection.OFFLINE) }
        )
        SettingsMenuCard(
            icon = PlayerIcons.Timer,
            title = stringResource(R.string.stats_title),
            subtitle = stringResource(R.string.stats_hint),
            onClick = { onSelect(SettingsSection.STATS) }
        )
        if (diagnosticsUnlocked) {
            SettingsMenuCard(
                icon = Icons.Default.Build,
                title = stringResource(SettingsSection.DIAGNOSTICS.titleId),
                subtitle = stringResource(R.string.diagnostics_hint),
                onClick = { onSelect(SettingsSection.DIAGNOSTICS) }
            )
        }

        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.duet_version, BuildConfig.VERSION_NAME),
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
        border = BorderStroke(1.dp, ink.copy(alpha = 0.06f))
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
                    color = ink,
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
                    contentDescription = stringResource(R.string.back_settings),
                    tint = ink
                )
            }
            Text(
                text = title,
                color = ink,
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
            Text(message, color = ink, fontSize = 14.sp)
            OutlinedButton(
                enabled = !busy,
                onClick = Sources::retryPreparation,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(appText(R.string.msg_check_again))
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
            connection.connected -> appText(R.string.msg_connected)
            connection.error != null -> appText(R.string.msg_sign_in_required)
            else -> appText(R.string.msg_not_connected)
        }
        val statusColor = when {
            connection.connected -> mint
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
                            text = appText(R.string.msg_music_service, service.label),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                    Text(
                        text = connection.account?.displayName ?: appText(R.string.msg_account_not_connected),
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
                        true -> appText(R.string.msg_yandex_plus_active_full_tracks)
                        false -> appText(R.string.msg_no_yandex_plus_previews_up_to)
                        null -> appText(R.string.msg_checking_yandex_plus_subscription)
                    }
                    Source.VK -> appText(R.string.msg_full_tracks_on_vk_music)
                    Source.LOCAL -> appText(R.string.msg_files_on_this_device)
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
                            text = appText(R.string.msg_favorites, trackCountLabel(trackCount)),
                            color = ink,
                            fontSize = 13.sp
                        )
                        if (unavailableCount > 0) {
                            Text(
                                text = appText(R.string.msg_unavailable_343, unavailableCount),
                                color = gold,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Text(
                        text = appText(R.string.msg_playlists_344, playlistCountLabel(playlistsCount)),
                        color = sub,
                        fontSize = 13.sp
                    )
                    Text(
                        text = if (isServiceSyncing) appText(R.string.msg_syncing) else formatSyncTime(lastSync),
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
                        text = appText(R.string.msg_hidden_from_my_wave, vkDislikedCount),
                        color = sub,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { confirmResetDisliked = true },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(appText(R.string.msg_reset), color = sky)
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
                        Text(if (isServiceSyncing) appText(R.string.msg_refreshing) else appText(R.string.msg_refresh), maxLines = 1)
                    }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = { confirmLogout = true },
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(appText(R.string.msg_sign_out))
                    }
                } else {
                    Button(
                        enabled = !busy && warning == null,
                        onClick = { Sources.connect(service) },
                        colors = ButtonDefaults.buttonColors(containerColor = tint, contentColor = paper),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(appText(R.string.msg_sign_in))
                    }
                    if (connection.error != null) {
                        OutlinedButton(
                            enabled = !busy && warning == null,
                            onClick = { confirmForget = true },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(appText(R.string.msg_forget_sign_in))
                        }
                    }
                }
            }
        }

        if (confirmLogout) {
            AlertDialog(
                onDismissRequest = { confirmLogout = false },
                title = { Text(appText(R.string.msg_sign_out_of_music, service.label)) },
                text = {
                    Text(
                        appText(R.string.msg_your_tracks_and_playlists_will_be, service.label)
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmLogout = false
                        Sources.disconnect(service)
                    }) { Text(appText(R.string.msg_sign_out)) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmLogout = false }) { Text(appText(R.string.msg_cancel)) }
                }
            )
        }

        if (confirmForget) {
            AlertDialog(
                onDismissRequest = { confirmForget = false },
                title = { Text(appText(R.string.msg_forget_sign_in_355, service.label)) },
                text = { Text(appText(R.string.msg_you_ll_need_to_sign_in)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmForget = false
                        Sources.disconnect(service)
                    }) { Text(appText(R.string.msg_forget)) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmForget = false }) { Text(appText(R.string.msg_cancel)) }
                }
            )
        }

        if (confirmResetDisliked) {
            AlertDialog(
                onDismissRequest = { confirmResetDisliked = false },
                title = { Text(appText(R.string.msg_reset_hidden_vk_tracks)) },
                text = {
                    Text(
                        appText(R.string.msg_all_hidden_vk_tracks_may_appear, vkDislikedCount)
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmResetDisliked = false
                        onClearVkDisliked()
                    }) { Text(appText(R.string.msg_reset)) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmResetDisliked = false }) { Text(appText(R.string.msg_cancel)) }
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
    SettingsSectionCard(title = appText(R.string.msg_interface)) {
        Text(
            text = appText(R.string.msg_when_tapping_the_player_notification),
            color = ink,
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

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

        Text(
            text = appText(R.string.msg_start_tab),
            color = ink,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val shown = screens[app.duet.mobile.settings.ControlSet.TABS].shown
            StartTab.entries.filter { it.index in shown }.forEach { option ->
                val selected = screens.start(settings.startTab.index) == option.index
                FilterChip(
                    selected = selected,
                    onClick = { AppSettingsStore.setStartTab(option) },
                    label = { Text(option.label, color = if (selected) paper else sky) },
                    shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                )
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_keep_screen_on_in_player),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_keep_the_screen_awake_while_the),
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
                HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = appText(R.string.msg_player_notifications_are_off),
                            color = gold,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = appText(R.string.msg_allow_notifications_to_show_playback_controls),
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
                        Text(appText(R.string.msg_enable))
                    }
                }
            }
        }
    }

    // 2. Жесты и свайпы
    SettingsSectionCard(title = appText(R.string.msg_gestures)) {
        Text(
            text = appText(R.string.msg_all_gestures_are_off_by_default),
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
                    text = appText(R.string.msg_swipe_track_right_play_next),
                    color = ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_swipe_right_on_a_track_in),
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

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_swipe_track_left_add_to_end),
                    color = ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_swipe_left_on_a_track_to),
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

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_swipe_artwork_left_next_track),
                    color = ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_in_the_full_player_swipe_left),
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

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_swipe_artwork_right_previous_track),
                    color = ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_in_the_full_player_swipe_right),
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
    SettingsSectionCard(title = appText(R.string.msg_uncensored_yandex_tracks)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_replace_censored_tracks),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_yandex_music_only_falls_back_to),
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
                text = appText(R.string.msg_database_entries, trackCountLabel(uncensor.trackCount)),
                color = ink,
                fontSize = 13.sp
            )
            Text(
                text = if (uncensor.refreshing) appText(R.string.msg_updating_database) else formatSyncTime(uncensor.lastCheckedMs.takeIf { it > 0L }),
                color = if (uncensor.refreshing) sky else sub,
                fontSize = 12.sp
            )
            val isDefaultUrl = settings.uncensorUrl == UncensorCatalog.DEFAULT_INDEX_URL
            Text(
                text = if (isDefaultUrl) appText(R.string.msg_source_fcensor_data_fkcensordata) else appText(R.string.msg_source, settings.uncensorUrl),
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
                enabled = !settings.offlineMode && !uncensor.refreshing,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (uncensor.refreshing) appText(R.string.msg_refreshing) else appText(R.string.msg_update_database), maxLines = 1)
            }
            OutlinedButton(
                onClick = { urlDialogOpen = true },
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(appText(R.string.msg_url), maxLines = 1)
            }
        }
    }

    // 3. Синхронизация
    SettingsSectionCard(title = appText(R.string.msg_sync)) {
        Text(
            text = appText(R.string.msg_check_favorites_on_launch),
            color = ink,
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
    SettingsSectionCard(title = appText(R.string.msg_storage_and_cache)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = appText(R.string.msg_artwork_cache),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_used_of_mb, formatBytes(coverBytes), settings.coverCacheLimitMb),
                    color = sub,
                    fontSize = 12.sp
                )
            }
            OutlinedButton(
                enabled = !clearingCovers && coverBytes > 0L,
                onClick = {
                    scope.launch {
                        clearingCovers = true
                        val cleared = CoverCache.clear(context)
                        coverBytes = CoverCache.diskUsageBytes(context)
                        clearingCovers = false
                        onShowToast(appText(if (cleared) R.string.msg_artwork_cache_cleared else R.string.action_clear_failed))
                    }
                },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(if (clearingCovers) appText(R.string.msg_clearing) else appText(R.string.msg_clear))
            }
        }

        Text(
            text = appText(R.string.msg_artwork_cache_limit),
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
                    label = { Text(appText(R.string.msg_mb, limitMb), color = if (selected) paper else sky) },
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

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = appText(R.string.msg_search_history),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = if (settings.recentSearches.isEmpty()) appText(R.string.msg_no_recent_searches)
                    else appText(R.string.msg_saved_searches, settings.recentSearches.size),
                    color = sub,
                    fontSize = 12.sp
                )
            }
            OutlinedButton(
                enabled = settings.recentSearches.isNotEmpty(),
                onClick = onClearSearchHistory,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(appText(R.string.msg_clear))
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_listening_history),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = if (historyCount == 0) appText(R.string.msg_no_entries_yet_stored_only_on)
                    else appText(R.string.msg_entries_stored_only_on_this_device, historyCount),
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
                Text(appText(R.string.msg_clear_listening_history))
            }
        }
    }

    // 5. Обновления и о приложении
    SettingsSectionCard(title = appText(R.string.msg_updates_and_about)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_check_for_updates_automatically),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_check_github_for_new_releases_once),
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
                    Text(appText(R.string.msg_checking_github_releases), color = sub, fontSize = 13.sp)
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
                        text = appText(R.string.msg_update_available, st.release.versionName),
                        color = sky,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (st.release.notes.isNotBlank()) {
                        Text(
                            text = st.release.notes.take(360),
                            color = ink,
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
                            Text(appText(R.string.msg_download_and_install), fontWeight = FontWeight.SemiBold)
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
                        text = appText(R.string.msg_downloading_403, st.release.versionName, progressText),
                        color = ink,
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
                        Text(appText(R.string.msg_cancel))
                    }
                }
            }

            is UpdateUiState.ReadyToInstall -> {
                Button(
                    onClick = { UpdateManager.launchInstaller(context, st.apkFile, onShowToast) },
                    colors = ButtonDefaults.buttonColors(containerColor = sky, contentColor = paper),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text(appText(R.string.msg_install, st.release.versionName), fontWeight = FontWeight.SemiBold)
                }
            }

            is UpdateUiState.UpToDate -> {
                Text(
                    text = appText(R.string.msg_you_re_up_to_date, BuildConfig.VERSION_NAME),
                    color = mint,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                OutlinedButton(
                    onClick = { UpdateManager.checkNow(manual = true) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text(appText(R.string.msg_check_for_updates))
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
                    Text(appText(R.string.msg_check_again_407))
                }
            }

            UpdateUiState.Idle -> {
                OutlinedButton(
                    onClick = { UpdateManager.checkNow(manual = true) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text(appText(R.string.msg_check_for_updates))
                }
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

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
                            AppSettingsStore.setDiagnosticsUnlocked(true) {
                                onShowToast(appText(R.string.msg_diagnostics_unlocked_in_settings))
                                onOpenDiagnostics()
                            }
                        }
                        left <= 3 -> onShowToast(appText(R.string.msg_taps_until_diagnostics, left))
                    }
                }
                .padding(vertical = 6.dp)
        ) {
            Text(
                text = appText(R.string.msg_duet_version_build, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                color = ink,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = appText(R.string.msg_tracks_in_local_database, library?.tracks?.size ?: 0),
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
            Text(appText(R.string.msg_reset_section_settings))
        }
    }

    if (confirmClearHistoryOpen) {
        AlertDialog(
            onDismissRequest = { confirmClearHistoryOpen = false },
            title = { Text(appText(R.string.msg_clear_listening_history_413)) },
            text = { Text(appText(R.string.msg_this_deletes_all_local_listening_history)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearHistoryOpen = false
                    onClearPlayHistory()
                }) { Text(appText(R.string.msg_clear), color = alertInk) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearHistoryOpen = false }) { Text(appText(R.string.msg_cancel)) }
            }
        )
    }

    if (urlDialogOpen) {
        var draft by remember(settings.uncensorUrl) { mutableStateOf(settings.uncensorUrl) }
        var errorText by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { urlDialogOpen = false },
            title = { Text(appText(R.string.msg_uncensored_track_database_url)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        appText(R.string.msg_enter_an_https_link_to_a),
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
                        Text(appText(R.string.msg_use_default_url), color = sky)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val valid = validateHttpsJsonUrl(draft)
                    if (valid == null) {
                        errorText = appText(R.string.msg_enter_a_valid_https_url_without)
                    } else {
                        AppSettingsStore.setUncensorUrl(valid) {
                            urlDialogOpen = false
                            onShowToast(appText(R.string.msg_database_url_updated))
                        }
                    }
                }) { Text(appText(R.string.msg_save)) }
            },
            dismissButton = {
                TextButton(onClick = { urlDialogOpen = false }) { Text(appText(R.string.msg_cancel)) }
            }
        )
    }

    if (confirmResetOpen) {
        AlertDialog(
            onDismissRequest = { confirmResetOpen = false },
            title = { Text(appText(R.string.msg_reset_app_settings)) },
            text = {
                Text(
                    appText(R.string.msg_notification_behavior_start_tab_uncensored_playback)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmResetOpen = false
                    AppSettingsStore.resetAppSection() {
                        onShowToast(appText(R.string.msg_section_settings_reset))
                    }
                }) { Text(appText(R.string.msg_reset)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmResetOpen = false }) { Text(appText(R.string.msg_cancel)) }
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
    SettingsSectionCard(title = appText(R.string.msg_audio_quality)) {
        Text(
            text = appText(R.string.msg_yandex_music_bitrate),
            color = ink,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = appText(R.string.msg_applies_to_streaming_and_downloads_to, settings.audioQuality.hint),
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
    SettingsSectionCard(title = appText(R.string.msg_volume_leveling)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_normalize_volume),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_uses_yandex_r128_measurements_and_a),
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
                text = appText(R.string.msg_target_loudness),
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

            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

            var balanceDraft by remember { mutableStateOf<Float?>(null) }
            val balance = balanceDraft ?: settings.vkBalanceDb
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = appText(R.string.msg_vk_volume_offset, formatDb(balance)),
                    color = ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                if (kotlin.math.abs(settings.vkBalanceDb) > 0.05f) {
                    TextButton(onClick = { AppSettingsStore.setVkBalanceDb(0f) }) {
                        Text(appText(R.string.msg_0_db), color = sky)
                    }
                }
            }
            Text(
                text = appText(R.string.msg_adjust_once_if_vk_tracks_sound),
                color = sub,
                fontSize = 12.sp
            )
            Slider(
                state = controlledSliderState(balance, -6f..6f, 23),
                onValueChange = { balanceDraft = it },
                onValueChangeFinished = {
                    balanceDraft?.let(AppSettingsStore::setVkBalanceDb)
                    balanceDraft = null
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    // 2. Эквалайзер (5 полос)
    EqualizerCard(settings)

    // 3. Переходы и скорость
    SettingsSectionCard(title = appText(R.string.msg_transitions_and_speed)) {
        Text(
            text = appText(R.string.msg_smooth_transitions),
            color = ink,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = if (settings.softTransitionSec == 0) appText(R.string.msg_off_switch_tracks_immediately)
            else appText(R.string.msg_fade_out_and_back_in_over, settings.softTransitionSec),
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
                            text = if (sec == 0) appText(R.string.msg_off) else appText(R.string.msg_s, sec),
                            color = if (selected) paper else sky
                        )
                    },
                    shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
                )
            }
        }

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

        Text(
            text = appText(R.string.msg_playback_speed),
            color = ink,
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

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_skip_silence),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_skip_long_silent_gaps_at_the),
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
    SettingsSectionCard(title = appText(R.string.msg_lyrics_149)) {
        Text(
            text = appText(R.string.msg_auto_scroll_to_current_line),
            color = ink,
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

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_keep_screen_on_for_lyrics),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_keep_the_screen_awake_while_viewing),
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

    SettingsSectionCard(title = stringResource(R.string.wave_pref), target = appText(R.string.msg_track_radio_source),
        revealContent = true) {
        for (option in TrackWaveSource.entries) {
            val label = when (option) {
                TrackWaveSource.SAME -> stringResource(R.string.wave_same)
                TrackWaveSource.YANDEX -> stringResource(R.string.stats_ya)
                TrackWaveSource.VK -> "VK"
                TrackWaveSource.ASK -> stringResource(R.string.wave_ask)
            }
            val selected = settings.trackWaveSource == option
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .selectable(selected, role = androidx.compose.ui.semantics.Role.RadioButton) {
                    AppSettingsStore.setTrackWaveSource(option)
                }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = selected, onClick = null)
                Text(label, Modifier.padding(start = 12.dp), color = ink)
            }
        }
        Text(stringResource(R.string.wave_pref_hint), color = sub, style = MaterialTheme.typography.bodySmall)
        if (settings.trackWaveSource == TrackWaveSource.SAME) {
            Text(stringResource(R.string.wave_auto_hint), color = sub, style = MaterialTheme.typography.bodySmall)
        }
    }

    // 5. Наушники, автоподмена, рекомендации и сброс
    SettingsSectionCard(title = appText(R.string.msg_behavior)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_autoplay_similar_tracks),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_when_the_queue_ends_duet_automatically),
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

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_hide_duplicates_in_favorites),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_show_the_best_copy_of_each),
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

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_automatically_replace_unavailable_tracks),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_if_a_song_is_unavailable_or),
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

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_pause_when_headphones_disconnect),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_pause_automatically_when_bluetooth_or_wired),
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

        HorizontalDivider(Modifier.padding(vertical = 10.dp), color = ink.copy(alpha = 0.07f))

        Text(
            text = appText(R.string.msg_about_the_less_ai_option_in),
            color = ink,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = appText(R.string.msg_yandex_stores_this_setting_on_its),
            color = sub,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
        )

        OutlinedButton(
            onClick = { confirmResetOpen = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) {
            Text(appText(R.string.msg_reset_section_settings))
        }
    }

    if (confirmResetOpen) {
        AlertDialog(
            onDismissRequest = { confirmResetOpen = false },
            title = { Text(appText(R.string.msg_reset_playback_settings)) },
            text = {
                Text(
                    appText(R.string.msg_volume_leveling_equalizer_smooth_transitions_and)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmResetOpen = false
                    AppSettingsStore.resetPlaybackSection() {
                        onShowToast(appText(R.string.msg_playback_settings_reset))
                    }
                }) { Text(appText(R.string.msg_reset)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmResetOpen = false }) { Text(appText(R.string.msg_cancel)) }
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
    SettingsSectionCard(title = appText(R.string.msg_live_audio_diagnostics)) {
        val sourceText = when {
            audio.isSample -> appText(R.string.msg_sound_test_wav)
            audio.activeSource != null -> audio.activeSource!!.label
            else -> appText(R.string.msg_no_active_track)
        }
        DiagRow(appText(R.string.msg_source_458), sourceText)
        DiagRow(
            label = "Audio Offload",
            value = if (audio.offloadEnabled) appText(R.string.msg_on_hardware_dsp) else appText(R.string.msg_off_software),
            valueColor = if (audio.offloadEnabled) mint else gold
        )
        DiagRow(appText(R.string.msg_effects), "${audio.effectEngine} (session ${audio.audioSessionId})")
        val r128Text = if (audio.r128Lufs != null && audio.r128TruePeak != null) {
            String.format(Locale.US, "i=%.1f LUFS · tp=%.1f dBTP", audio.r128Lufs, audio.r128TruePeak)
        } else {
            appText(R.string.msg_not_measured)
        }
        DiagRow(appText(R.string.msg_r128_measurement), r128Text)
        DiagRow(
            label = appText(R.string.msg_volume_adjustment),
            value = if (audio.normalizeActive) {
                "${formatDb(audio.appliedGainDb)} (boost ${formatDb(audio.boostDb)}, vol ${String.format(Locale.US, "%.2f", audio.playerVolume)})"
            } else {
                appText(R.string.msg_off_vol, String.format(Locale.US, "%.2f", audio.playerVolume))
            }
        )
        DiagRow(
            label = appText(R.string.msg_mode),
            value = appText(R.string.msg_silence_fade_s, formatSpeed(audio.speed), if (audio.skipSilence) appText(R.string.msg_skip) else appText(R.string.msg_no), audio.softTransitionSec)
        )
    }

    // 2. Хранилища и кэши
    SettingsSectionCard(title = appText(R.string.msg_storage_and_caches)) {
        DiagRow(appText(R.string.msg_favorites_room), trackCountLabel(library?.tracks?.size ?: 0))
        DiagRow(appText(R.string.msg_player_queue), trackCountLabel(queueTrackCount))
        DiagRow(appText(R.string.msg_r128_cache), trackCountLabel(r128Count))
        DiagRow(
            label = appText(R.string.msg_uncensored_track_database),
            value = "${if (uncensor.enabled) appText(R.string.msg_on) else appText(R.string.msg_off)} · ${trackCountLabel(uncensor.trackCount)}"
        )
        DiagRow(appText(R.string.msg_artwork_cache), appText(R.string.msg_of_mb, formatBytes(coverBytes), settings.coverCacheLimitMb))
        DiagRow(appText(R.string.msg_downloaded_music_duet), "${trackCountLabel(downloads.doneCount)} · ${formatBytes(downloads.totalBytes)}")
        DiagRow(appText(R.string.msg_local_files), appText(R.string.msg_folders, trackCountLabel(localState.tracks.size), localState.folders.size))
        DiagRow(appText(R.string.msg_your_duet_playlists), "$duetPlaylistCount")
        DiagRow(appText(R.string.msg_hidden_in_vk_radio), "$vkDislikedCount")
    }

    // 3. Тестовый звук
    SettingsSectionCard(title = appText(R.string.msg_test_audio)) {
        Text(
            text = appText(R.string.msg_four_built_in_12_second_synthesized),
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
            Text(appText(R.string.msg_start_sound_test_4_12_s), fontWeight = FontWeight.SemiBold)
        }
    }

    // 4. Журнал событий и баг-репорт
    SettingsSectionCard(title = appText(R.string.msg_log_and_bug_report)) {
        Text(
            text = appText(R.string.msg_the_report_excludes_passwords_tokens_cookies),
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
                    onShowToast(appText(R.string.msg_report_copied_to_clipboard))
                },
                colors = ButtonDefaults.buttonColors(containerColor = sky, contentColor = paper),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(appText(R.string.msg_copy_report), maxLines = 1, fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                enabled = events.isNotEmpty(),
                onClick = {
                    DiagnosticsLog.clear()
                    onShowToast(appText(R.string.msg_log_cleared))
                },
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(appText(R.string.msg_clear), maxLines = 1)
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
                Text(appText(R.string.msg_no_events_yet), color = sub, fontSize = 12.sp)
            } else {
                events.asReversed().take(25).forEach { ev ->
                    Text(
                        text = "${formatEventTime(ev.timestampMs)} [${ev.tag}] ${ev.message}",
                        color = ink,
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
        Text(appText(R.string.msg_hide_diagnostics))
    }
}

@Composable
private fun DiagRow(
    label: String,
    value: String,
    valueColor: Color = ink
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
internal fun SettingsSectionCard(
    title: String,
    target: String = title,
    revealContent: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val highlighted = LocalSectionTarget.current == target
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(highlighted) {
        if (highlighted) {
            withFrameNanos { }
            requester.bringIntoView()
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (revealContent) Modifier.bringIntoViewRequester(requester) else Modifier)
            .background(if (highlighted) LocalDuetColors.current.selected else panel, rounded)
            .padding(16.dp)
    ) {
        Text(
            text = title,
            color = sky,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = (if (revealContent) Modifier else Modifier.bringIntoViewRequester(requester)).padding(bottom = 10.dp)
        )
        content()
    }
}

@Composable
internal fun EqualizerCard(settings: AppSettings) {
    SettingsSectionCard(title = appText(R.string.msg_5_band_equalizer)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = appText(R.string.msg_enable_equalizer),
                    color = ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = appText(R.string.msg_a_built_in_limiter_prevents_clipping),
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
                text = appText(R.string.msg_presets),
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
                        color = ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.width(64.dp)
                    )
                    Slider(
                        state = controlledSliderState(value, -10f..10f, 39),
                        onValueChange = { draft = it },
                        onValueChangeFinished = {
                            draft?.let { AppSettingsStore.setEqBandDb(idx, it) }
                            draft = null
                        },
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
                    Text(appText(R.string.msg_reset_to_0_db))
                }
            }
        }
    }
}

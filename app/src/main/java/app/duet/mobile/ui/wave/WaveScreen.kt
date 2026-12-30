package app.duet.mobile.ui.wave

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.ui.theme.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.session.MediaController
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.WaveMode
import app.duet.mobile.sync.WaveTuningState
import app.duet.mobile.ui.components.CoverArt
import app.duet.mobile.ui.player.PlayerIcons
import app.duet.mobile.ui.player.PlayerUiState
import app.duet.mobile.ui.player.skipToNext
import app.duet.mobile.ui.player.togglePlayPause
import app.duet.mobile.ui.theme.gold
import app.duet.mobile.ui.theme.panel
import app.duet.mobile.ui.theme.paper
import app.duet.mobile.ui.theme.rounded
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub
import app.duet.mobile.ui.theme.tint

/**
 * Leftmost tab: "Моя волна" (Yandex + VK combined or individually),
 * with live Yandex wave tuning controls (mood, language, diversity) and endless queue feed.
 */
@Composable
internal fun WaveScreen(
    playerState: PlayerUiState,
    player: MediaController?,
    connected: Set<Source>,
    tuningState: WaveTuningState,
    isLiked: (Track) -> Boolean,
    likeBusy: Set<String>,
    onStartWave: (WaveMode) -> Unit,
    onLoadTuning: () -> Unit,
    onSelectTuning: (key: String, value: String) -> Unit,
    onToggleLike: (Track) -> Unit,
    onDislike: (Track) -> Unit,
    onOpenAccounts: () -> Unit
) {
    var selectedMode by rememberSaveable { mutableStateOf(WaveMode.ALL) }
    var tuningExpanded by rememberSaveable { mutableStateOf(true) }

    // Keep selected mode in sync if wave is already running from service.
    LaunchedEffect(playerState.waveActive, playerState.waveMode) {
        if (playerState.waveActive) selectedMode = playerState.waveMode
    }

    val isThisWavePlaying = playerState.waveActive && playerState.waveMode == selectedMode && playerState.showPause
    val isThisWaveActive = playerState.waveActive && playerState.waveMode == selectedMode
    val canRunMode = selectedMode.services(connected).isNotEmpty()
    val showYandexTuning = Source.YANDEX in connected && (selectedMode == WaveMode.YANDEX || selectedMode == WaveMode.ALL)

    LaunchedEffect(showYandexTuning) {
        if (showYandexTuning && tuningState.tuning == null && !tuningState.loading) {
            onLoadTuning()
        }
    }

    val upcoming = remember(playerState.waveActive, playerState.items, playerState.index) {
        if (!playerState.waveActive || playerState.items.isEmpty()) emptyList()
        else {
            val from = playerState.index.coerceIn(0, playerState.items.lastIndex)
            playerState.items.subList(from, minOf(playerState.items.size, from + 20)).mapIndexed { offset, item ->
                (from + offset) to item
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "wave-modes") {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                WaveMode.entries.forEach { mode ->
                    val available = mode.services(connected).isNotEmpty()
                    val accent = when (mode) {
                        WaveMode.ALL -> sky
                        WaveMode.YANDEX -> Source.YANDEX.tint
                        WaveMode.VK -> Source.VK.tint
                    }
                    FilterChip(
                        selected = selectedMode == mode,
                        onClick = {
                            selectedMode = mode
                            if (playerState.waveActive && available && playerState.waveMode != mode) {
                                onStartWave(mode)
                            }
                        },
                        enabled = available || connected.isEmpty(),
                        label = {
                            Text(
                                text = mode.label,
                                color = if (selectedMode == mode) paper else if (available) accent else sub.copy(alpha = 0.5f)
                            )
                        },
                        shape = CircleShape,
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = accent)
                    )
                }
            }
        }

        item(key = "wave-hero") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(panel, RoundedCornerShape(22.dp))
                    .padding(18.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val isTrackWave = playerState.waveActive && !playerState.waveSeedLabel.isNullOrBlank()
                        Text(
                            text = if (isTrackWave) appText(R.string.msg_track_radio) else appText(R.string.msg_my_wave),
                            color = ink,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold
                        )
                        val modeSubtitle = when {
                            isTrackWave -> playerState.waveSeedLabel.orEmpty()
                            selectedMode == WaveMode.ALL -> appText(R.string.msg_an_endless_mix_of_yandex_and)
                            selectedMode == WaveMode.YANDEX -> appText(R.string.msg_personal_yandex_music_station)
                            else -> appText(R.string.msg_vk_music_mix)
                        }
                        Text(
                            text = modeSubtitle,
                            color = if (isTrackWave) sky else sub,
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    if (isThisWaveActive) {
                        IconButton(
                            onClick = { onStartWave(selectedMode) },
                            enabled = !playerState.waveLoading && canRunMode,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Default.Refresh, appText(R.string.msg_refresh_my_wave), tint = sky)
                        }
                    }
                }

                if (isThisWaveActive && playerState.currentItem != null) {
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CoverArt(
                            coverUrl = playerState.currentCoverUrl,
                            source = playerState.currentService,
                            size = 56.dp,
                            cornerRadius = 12.dp,
                            showSourceBadge = true
                        )
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(
                                text = playerState.currentTitle.ifBlank { appText(R.string.msg_untitled) },
                                color = ink,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = playerState.currentArtist.ifBlank { playerState.currentService?.label.orEmpty() },
                                color = sky,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            if (isThisWaveActive) togglePlayPause(player) else onStartWave(selectedMode)
                        },
                        enabled = canRunMode && !playerState.waveLoading,
                        modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = sky, contentColor = paper)
                    ) {
                        if (playerState.waveLoading && !isThisWaveActive) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = paper
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(appText(R.string.msg_loading), fontWeight = FontWeight.SemiBold)
                        } else {
                            Icon(
                                imageVector = if (isThisWavePlaying) PlayerIcons.Pause else Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = when {
                                    isThisWavePlaying -> appText(R.string.msg_pause)
                                    isThisWaveActive -> appText(R.string.msg_resume)
                                    else -> appText(R.string.msg_play_my_wave)
                                },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    if (isThisWaveActive) {
                        val currentTrack = playerState.currentAsTrack()
                        if (currentTrack != null) {
                            val liked = isLiked(currentTrack)
                            val busy = currentTrack.key in likeBusy
                            FilledTonalIconButton(
                                onClick = { onDislike(currentTrack) },
                                modifier = Modifier
                                    .size(48.dp)
                                    .semantics { contentDescription = appText(R.string.msg_dislike) }
                            ) {
                                Icon(PlayerIcons.HeartOff, null, tint = sub, modifier = Modifier.size(22.dp))
                            }
                            FilledTonalIconButton(
                                onClick = { onToggleLike(currentTrack) },
                                enabled = !busy,
                                modifier = Modifier
                                    .size(48.dp)
                                    .semantics {
                                        contentDescription = if (liked) appText(R.string.msg_remove_from_favorites) else appText(R.string.msg_like)
                                    }
                            ) {
                                Icon(
                                    imageVector = if (liked) PlayerIcons.HeartFilled else PlayerIcons.HeartOutline,
                                    contentDescription = null,
                                    tint = if (liked) LocalPaint.current?.get(app.duet.mobile.settings.PaintRole.LIKE) ?: sky else ink,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        FilledTonalIconButton(
                            onClick = { skipToNext(player) },
                            enabled = playerState.canNext,
                            modifier = Modifier
                                .size(48.dp)
                                .semantics { contentDescription = appText(R.string.msg_next_track) }
                        ) {
                            Icon(PlayerIcons.SkipNext, null, tint = ink, modifier = Modifier.size(24.dp))
                        }
                    }
                }

                if (playerState.waveLoading && isThisWaveActive) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 10.dp).height(2.dp))
                }
                playerState.waveError?.let { err ->
                    Text(err, color = gold, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
                }
                if (connected.isEmpty()) {
                    Text(
                        appText(R.string.msg_sign_in_to_yandex_or_vk),
                        color = sub,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                    OutlinedButton(
                        onClick = onOpenAccounts,
                        modifier = Modifier.padding(top = 8.dp).heightIn(min = 48.dp)
                    ) {
                        Text(appText(R.string.msg_connect_accounts), color = sky)
                    }
                }
            }
        }

        // Wave settings (Yandex live settings; honest note for VK)
        item(key = "wave-tuning") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(panel, RoundedCornerShape(18.dp))
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { tuningExpanded = !tuningExpanded }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(PlayerIcons.Tune, null, tint = sky, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (selectedMode == WaveMode.ALL) appText(R.string.msg_wave_settings_yandex) else appText(R.string.msg_wave_settings),
                        color = ink,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    if (tuningState.saving || tuningState.loading) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = sky)
                    } else {
                        Text(if (tuningExpanded) appText(R.string.msg_hide) else appText(R.string.msg_open), color = sky, fontSize = 12.sp)
                    }
                }

                if (tuningExpanded) {
                    Spacer(Modifier.height(8.dp))
                    if (!showYandexTuning) {
                        val msg = if (selectedMode == WaveMode.VK) {
                            appText(R.string.msg_vk_doesn_t_support_saving_radio)
                        } else {
                            appText(R.string.msg_sign_in_to_yandex_music_in)
                        }
                        Text(msg, color = sub, fontSize = 13.sp, lineHeight = 18.sp)
                    } else if (tuningState.tuning != null && tuningState.tuning.groups.isNotEmpty()) {
                        tuningState.tuning.groups.forEach { group ->
                            val selectedVal = tuningState.tuning.values[group.key] ?: group.choices.firstOrNull()?.id
                            Text(
                                text = group.label,
                                color = sub,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                group.choices.forEach { option ->
                                    val picked = option.id == selectedVal
                                    FilterChip(
                                        selected = picked,
                                        enabled = !tuningState.saving,
                                        onClick = { if (!picked) onSelectTuning(group.key, option.id) },
                                        label = { Text(option.label, color = if (picked) paper else ink) },
                                        shape = CircleShape,
                                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky),
                                        border = BorderStroke(1.dp, if (picked) sky else sub.copy(alpha = 0.3f))
                                    )
                                }
                            }
                        }
                        if (selectedMode == WaveMode.ALL && Source.VK in connected) {
                            Text(
                                appText(R.string.msg_these_preferences_apply_to_yandex_tracks),
                                color = sub,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }
                    } else if (tuningState.error != null) {
                        Text(tuningState.error, color = gold, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(onClick = onLoadTuning) { Text(appText(R.string.msg_retry)) }
                    } else if (!tuningState.loading) {
                        Text(appText(R.string.msg_station_settings_unavailable), color = sub, fontSize = 13.sp)
                    }
                }
            }
        }

        // Upcoming wave tracks when active
        if (upcoming.isNotEmpty()) {
            item(key = "wave-upcoming-header") {
                Text(
                    text = appText(R.string.msg_now_and_next_in_my_wave),
                    color = ink,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            itemsIndexed(upcoming, key = { _, (idx, item) -> "w:$idx:${item.mediaId}" }) { _, (idx, item) ->
                val isCurrent = idx == playerState.index
                val track = playerState.toTrack(item)
                val liked = track != null && isLiked(track)
                val busy = track != null && track.key in likeBusy
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(rounded)
                        .background(if (isCurrent) sky.copy(alpha = 0.14f) else Color.Transparent)
                        .clickable {
                            if (player?.isConnected == true) {
                                if (isCurrent) {
                                    togglePlayPause(player)
                                } else {
                                    player.seekTo(idx, 0)
                                    player.prepare()
                                    player.play()
                                }
                            }
                        }
                        .padding(vertical = 6.dp, horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverArt(
                        coverUrl = playerState.coverFor(item),
                        source = track?.source,
                        size = 44.dp,
                        cornerRadius = 10.dp,
                        showSourceBadge = true
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        val title = item.mediaMetadata.title?.toString().orEmpty().ifBlank { appText(R.string.msg_untitled) }
                        Text(
                            text = if (isCurrent) "▶ $title" else title,
                            color = if (isCurrent) sky else ink,
                            fontSize = 14.sp,
                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val artist = item.mediaMetadata.artist?.toString().orEmpty()
                        if (artist.isNotEmpty()) {
                            Text(artist, color = sub, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (track != null) {
                        IconButton(
                            onClick = { onToggleLike(track) },
                            enabled = !busy,
                            modifier = Modifier
                                .size(48.dp)
                                .semantics {
                                    contentDescription = if (liked) appText(R.string.msg_remove_from_favorites) else appText(R.string.msg_add_to_favorites)
                                }
                        ) {
                            Icon(
                                imageVector = if (liked) PlayerIcons.HeartFilled else PlayerIcons.HeartOutline,
                                contentDescription = null,
                                tint = if (liked) LocalPaint.current?.get(app.duet.mobile.settings.PaintRole.LIKE) ?: sky else sub,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

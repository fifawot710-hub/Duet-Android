package app.duet.mobile.ui.search

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.ui.theme.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import app.duet.mobile.ui.components.trackCard
import app.duet.mobile.ui.components.TrackPrefix
import app.duet.mobile.ui.settings.sampleType
import app.duet.mobile.settings.ScreenOpt
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.duet.mobile.core.AlbumItem
import app.duet.mobile.core.ArtistItem
import app.duet.mobile.core.PlaylistItem
import app.duet.mobile.core.SearchCategory
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.clock
import app.duet.mobile.core.filteredByService
import app.duet.mobile.downloads.DOWNLOAD_STATUS_DONE
import app.duet.mobile.downloads.DOWNLOAD_STATUS_DOWNLOADING
import app.duet.mobile.downloads.DOWNLOAD_STATUS_QUEUED
import app.duet.mobile.downloads.DownloadsSnapshot
import app.duet.mobile.sync.SearchUiState
import app.duet.mobile.ui.collection.trackCountLabel
import app.duet.mobile.ui.components.CoverArt
import app.duet.mobile.ui.components.SwipeableTrackRow
import app.duet.mobile.ui.library.shareTrack
import app.duet.mobile.ui.player.PlayerIcons
import app.duet.mobile.ui.player.isTrackActive
import app.duet.mobile.ui.theme.gold
import app.duet.mobile.ui.theme.panel
import app.duet.mobile.ui.theme.paper
import app.duet.mobile.ui.theme.rounded
import app.duet.mobile.ui.theme.sky
import app.duet.mobile.ui.theme.sub
import app.duet.mobile.ui.theme.tint
import kotlinx.coroutines.delay

private const val PREVIEW_TRACKS_COUNT = 6

/**
 * Global search across Yandex Music and VK Music:
 * - Double filter row at top (result category + service)
 * - 4 distinct sections in strict order: Tracks -> Playlists -> Albums -> Artists
 * - Heart (like) button directly on track rows
 */
@Composable
internal fun SearchScreen(
    state: SearchUiState,
    connected: Set<Source>,
    offlineActive: Boolean,
    downloads: DownloadsSnapshot,
    activeMediaId: String?,
    isPlaying: Boolean,
    onTogglePlayPause: () -> Unit,
    isLiked: (Track) -> Boolean,
    likeBusy: Set<String>,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    onPlayTrack: (Track) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToEnd: (Track) -> Unit,
    onStartTrackWave: (Track) -> Unit,
    onToggleLike: (Track) -> Unit,
    onDownloadTrack: (Track) -> Unit,
    onRemoveDownload: (Track) -> Unit,
    onAddToPlaylist: (Track) -> Unit,
    onOpenTrackArtist: (Track) -> Unit,
    onOpenTrackAlbum: (Track) -> Unit,
    swipeRightPlayNext: Boolean,
    swipeLeftAddEnd: Boolean,
    onOpenPlaylist: (PlaylistItem) -> Unit,
    onOpenAlbum: (AlbumItem) -> Unit,
    onOpenArtist: (ArtistItem) -> Unit,
    onOpenAccounts: () -> Unit
) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var category by rememberSaveable { mutableStateOf(SearchCategory.ALL) }
    var serviceFilter by rememberSaveable { mutableStateOf<Source?>(null) }

    // Auto-search shortly after the user stops typing (skip if already queried for this text).
    LaunchedEffect(state.query, state.lastQueried) {
        val trimmed = state.query.trim()
        if (trimmed.length >= 2 && trimmed != state.lastQueried) {
            delay(450)
            onSearch(trimmed)
        }
    }

    val filtered = remember(state.result, serviceFilter) {
        state.result.filteredByService(serviceFilter)
    }

    TextField(
        value = state.query,
        onValueChange = { onQueryChange(it) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        leadingIcon = { Icon(Icons.Default.Search, null) },
        trailingIcon = {
            if (state.query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Default.Close, appText(R.string.msg_clear_search))
                }
            }
        },
        placeholder = { Text(appText(R.string.msg_tracks_playlists_albums_artists), color = sub) },
        shape = rounded,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = {
            focus.clearFocus()
            onSearch(state.query)
        }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = panel,
            unfocusedContainerColor = panel,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent
        )
    )

    Spacer(Modifier.height(6.dp))

    // Filter row 1: result category
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SearchCategory.entries.forEach { cat ->
            val count = when (cat) {
                SearchCategory.ALL -> null
                SearchCategory.TRACKS -> filtered.tracks.size
                SearchCategory.PLAYLISTS -> filtered.playlists.size
                SearchCategory.ALBUMS -> filtered.albums.size
                SearchCategory.ARTISTS -> filtered.artists.size
            }
            val label = if (state.searched && count != null) "${cat.label}  $count" else cat.label
            FilterChip(
                selected = category == cat,
                onClick = { category = cat; focus.clearFocus() },
                label = { Text(label, color = if (category == cat) paper else sky) },
                shape = CircleShape,
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = sky)
            )
        }
    }

    // Filter row 2: music service
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        listOf(null, Source.YANDEX, Source.VK).forEach { s ->
            val color = s?.tint ?: sky
            FilterChip(
                selected = serviceFilter == s,
                onClick = { serviceFilter = s; focus.clearFocus() },
                label = { Text(s?.label ?: appText(R.string.msg_all_services), color = if (serviceFilter == s) paper else color) },
                shape = CircleShape,
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = color)
            )
        }
    }

    if (state.loading) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(2.dp))
    }

    if (offlineActive) {
        Text(
            text = appText(R.string.msg_offline_mode_is_on_yandex_and),
            color = sub,
            fontSize = 14.sp,
            modifier = Modifier.padding(top = 16.dp)
        )
        return
    }

    if (connected.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                appText(R.string.msg_connect_yandex_or_vk_in_settings),
                color = sub,
                fontSize = 14.sp
            )
            OutlinedButton(
                onClick = onOpenAccounts,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(appText(R.string.msg_connect_accounts), color = sky)
            }
        }
        return
    }

    if (state.query.isBlank() && !state.searched) {
        Column(Modifier.fillMaxSize().padding(top = 14.dp)) {
            Text(
                appText(R.string.msg_enter_a_track_artist_album_or),
                color = sub,
                fontSize = 14.sp
            )
            if (state.recent.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text(appText(R.string.msg_recent_searches), color = sub, fontSize = 11.sp, letterSpacing = 1.4.sp)
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    state.recent.forEach { item ->
                        AssistChip(
                            onClick = { focus.clearFocus(); onSearch(item) },
                            label = { Text(item) }
                        )
                    }
                }
            }
        }
        return
    }

    filtered.errors.values.forEach { err ->
        Text(err, color = gold, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
    }

    val showTracks = category == SearchCategory.ALL || category == SearchCategory.TRACKS
    val showPlaylists = category == SearchCategory.ALL || category == SearchCategory.PLAYLISTS
    val showAlbums = category == SearchCategory.ALL || category == SearchCategory.ALBUMS
    val showArtists = category == SearchCategory.ALL || category == SearchCategory.ARTISTS

    val shownTracks = if (category == SearchCategory.ALL) {
        filtered.tracks.take(PREVIEW_TRACKS_COUNT)
    } else filtered.tracks

    val visibleEmpty = (!showTracks || shownTracks.isEmpty()) &&
        (!showPlaylists || filtered.playlists.isEmpty()) &&
        (!showAlbums || filtered.albums.isEmpty()) &&
        (!showArtists || filtered.artists.isEmpty())

    if (!state.loading && state.searched && visibleEmpty) {
        Text(appText(R.string.msg_no_results), color = sub, fontSize = 15.sp, modifier = Modifier.padding(top = 18.dp))
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 14.dp)
    ) {
        // 1. ТРЕКИ
        if (showTracks && shownTracks.isNotEmpty()) {
            item(key = "sec-tracks") {
                SectionHeader(
                    title = appText(R.string.msg_tracks),
                    count = filtered.tracks.size,
                    actionLabel = if (category == SearchCategory.ALL && filtered.tracks.size > PREVIEW_TRACKS_COUNT) {
                        appText(R.string.msg_all_318, filtered.tracks.size)
                    } else null,
                    onAction = { category = SearchCategory.TRACKS }
                )
            }
            itemsIndexed(shownTracks, key = { i, t -> "tr:$i:${t.key}" }) { _, track ->
                val playable = track.available
                val isCurrent = isTrackActive(track, activeMediaId)
                val liked = isLiked(track)
                val busy = track.key in likeBusy
                var menuOpen by remember(track.key) { mutableStateOf(false) }

                SwipeableTrackRow(
                    eligible = playable,
                    swipeRightEnabled = swipeRightPlayNext && playable,
                    swipeLeftEnabled = swipeLeftAddEnd && playable,
                    onSwipeRight = { onPlayNext(track) },
                    onSwipeLeft = { onAddToEnd(track) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(rounded)

                            .then(if (playable || isCurrent) Modifier.clickable {
                                focus.clearFocus()
                                if (isCurrent) {
                                    onTogglePlayPause()
                                } else {
                                    onPlayTrack(track)
                                }
                            } else Modifier)
                            .trackCard(isCurrent),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TrackPrefix(track.source)
                        if (screens[ScreenOpt.ART] == 1) CoverArt(
                            coverUrl = track.coverUrl,
                            source = track.source,
                            size = when (screens[ScreenOpt.DENSITY]) { 1 -> 36.dp; 3 -> 30.dp; else -> 44.dp },
                            cornerRadius = 10.dp,
                            enabled = playable,
                            showSourceBadge = screens[ScreenOpt.SOURCE] == 0
                        )
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            val titlePrefix = when {
                                isCurrent && isPlaying -> "▶ "
                                isCurrent -> "⏸ "
                                else -> ""
                            }
                            Text(
                                text = (if (screens[ScreenOpt.PLAYING] == 1) titlePrefix else "") + track.title,
                                style = design.sampleType(design[app.duet.mobile.settings.Param.TITLE], app.duet.mobile.settings.Param.TITLEFONT),
                                color = when {
                                    isCurrent -> sky
                                    playable -> ink
                                    else -> sub.copy(alpha = 0.65f)
                                },
                                fontSize = 15.sp,
                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val subLine = when {
                                !playable -> listOfNotNull(track.artist.ifBlank { null }, appText(R.string.msg_unavailable_20)).joinToString(" · ")
                                isCurrent -> listOfNotNull(
                                    if (isPlaying) appText(R.string.msg_playing) else appText(R.string.msg_paused),
                                    track.artist.ifBlank { null }
                                ).joinToString(" · ")
                                else -> track.artist
                            }
                            Text(
                                text = subLine,
                                color = when {
                                    isCurrent -> sky.copy(alpha = 0.85f)
                                    playable -> sub
                                    else -> sub.copy(alpha = 0.5f)
                                },
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (screens[ScreenOpt.TIME] == 1) Text(
                            text = clock(track.duration),
                            color = if (isCurrent) sky else if (playable) sub else sub.copy(alpha = 0.5f),
                            fontSize = 12.sp
                        )
                        IconButton(
                            onClick = { focus.clearFocus(); onToggleLike(track) },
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
                        if (playable) {
                            val dlStatus = downloads.byTrackKey[track.key]?.status
                            val isDl = dlStatus == DOWNLOAD_STATUS_DONE ||
                                dlStatus == DOWNLOAD_STATUS_DOWNLOADING ||
                                dlStatus == DOWNLOAD_STATUS_QUEUED
                            Box {
                                IconButton(
                                    onClick = { focus.clearFocus(); menuOpen = true },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Default.MoreVert, appText(R.string.msg_track_actions_52), tint = sub)
                                }
                                ActionSheet(expanded = menuOpen, startExpanded = true, onDismissRequest = { menuOpen = false }) {
                                    TrackActionItem(MusicSymbol.PLAY_NEXT, appText(R.string.msg_play_next),
                                        onClick = { menuOpen = false; onPlayNext(track) }
                                    )
                                    TrackActionItem(MusicSymbol.APPEND, appText(R.string.msg_add_to_end_of_queue),
                                        onClick = { menuOpen = false; onAddToEnd(track) }
                                    )
                                    TrackActionItem(MusicSymbol.WAVE, appText(R.string.msg_track_radio),
                                        onClick = { menuOpen = false; onStartTrackWave(track) }
                                    )
                                    TrackActionItem(MusicSymbol.PLAYLIST, appText(R.string.msg_add_to_playlist),
                                        onClick = { menuOpen = false; onAddToPlaylist(track) }
                                    )
                                    if (track.artist.isNotBlank()) {
                                        TrackActionItem(MusicSymbol.ARTIST, appText(R.string.msg_go_to_artist),
                                            onClick = { menuOpen = false; onOpenTrackArtist(track) }
                                        )
                                    }
                                    if (track.source.isOnlineService) {
                                        TrackActionItem(MusicSymbol.ALBUM, appText(R.string.msg_open_album),
                                            onClick = { menuOpen = false; onOpenTrackAlbum(track) }
                                        )
                                        TrackActionItem(if (isDl) MusicSymbol.DELETE else MusicSymbol.DOWNLOAD, if (isDl) appText(R.string.msg_remove_download) else appText(R.string.msg_download),
                                            onClick = {
                                                menuOpen = false
                                                if (isDl) onRemoveDownload(track) else onDownloadTrack(track)
                                            }
                                        )
                                    }
                                    TrackActionItem(MusicSymbol.SHARE, appText(R.string.msg_share),
                                        onClick = { menuOpen = false; context.shareTrack(track) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. ПЛЕЙЛИСТЫ
        if (showPlaylists && filtered.playlists.isNotEmpty()) {
            item(key = "sec-playlists") {
                SectionHeader(appText(R.string.msg_playlists), filtered.playlists.size)
            }
            itemsIndexed(filtered.playlists, key = { i, pl -> "pl:$i:${pl.key}" }) { _, pl ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(rounded)
                        .clickable { focus.clearFocus(); onOpenPlaylist(pl) }
                        .padding(vertical = 7.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverArt(
                        coverUrl = pl.coverUrl,
                        source = pl.source,
                        size = 50.dp,
                        cornerRadius = 10.dp,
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
                        val info = buildList {
                            add(pl.source.label)
                            if (pl.trackCount > 0) add(trackCountLabel(pl.trackCount))
                            pl.subtitle?.takeIf { it.isNotBlank() }?.let { add(it) }
                        }.joinToString(" · ")
                        Text(info, color = sub, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        // 3. АЛЬБОМЫ
        if (showAlbums && filtered.albums.isNotEmpty()) {
            item(key = "sec-albums") {
                SectionHeader(appText(R.string.msg_albums), filtered.albums.size)
            }
            itemsIndexed(filtered.albums, key = { i, alb -> "alb:$i:${alb.key}" }) { _, alb ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(rounded)
                        .clickable { focus.clearFocus(); onOpenAlbum(alb) }
                        .padding(vertical = 7.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverArt(
                        coverUrl = alb.coverUrl,
                        source = alb.source,
                        size = 50.dp,
                        cornerRadius = 10.dp,
                        showSourceBadge = true
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(
                            text = alb.title,
                            color = ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val info = listOfNotNull(
                            alb.artist.takeIf { it.isNotBlank() },
                            alb.year?.toString(),
                            alb.source.label
                        ).joinToString(" · ")
                        Text(info, color = sub, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        // 4. ИСПОЛНИТЕЛИ
        if (showArtists && filtered.artists.isNotEmpty()) {
            item(key = "sec-artists") {
                SectionHeader(appText(R.string.msg_artists), filtered.artists.size)
            }
            itemsIndexed(filtered.artists, key = { i, art -> "art:$i:${art.key}" }) { _, art ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(rounded)
                        .clickable { focus.clearFocus(); onOpenArtist(art) }
                        .padding(vertical = 7.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverArt(
                        coverUrl = art.coverUrl,
                        source = art.source,
                        size = 48.dp,
                        cornerRadius = 24.dp,
                        showSourceBadge = true
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(
                            text = art.name,
                            color = ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(art.source.label, color = sub, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    count: Int,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = ink,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) {
                Text(actionLabel, color = sky, fontSize = 13.sp)
            }
        } else {
            Text(count.toString(), color = sub, fontSize = 13.sp)
        }
    }
}

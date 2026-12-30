package app.duet.mobile.ui.player

import app.duet.mobile.appText
import app.duet.mobile.R

import android.os.Bundle
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import app.duet.mobile.core.CoverCache
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.WaveMode
import app.duet.mobile.downloads.DownloadManager
import app.duet.mobile.playback.PlaybackCommands
import app.duet.mobile.playback.TrackRescueRegistry
import app.duet.mobile.playback.playbackMessage
import app.duet.mobile.queue.fullId
import app.duet.mobile.queue.itemService
import app.duet.mobile.queue.localId
import app.duet.mobile.queue.previewId
import app.duet.mobile.queue.vkId
import app.duet.mobile.sync.parseMediaKey
import kotlinx.coroutines.delay

/**
 * Map library tracks to queue media keys (`yandex/<id>`, `preview/<id>`, `vk/<id>`)
 * so covers stay available even for queues restored before `coverUrl` existed in Room.
 */
private fun isSupportedCoverUri(uri: String?): Boolean = CoverCache.isSupportedCoverUri(uri)

internal fun buildCoverLookup(tracks: List<Track>): Map<String, String> {
    if (tracks.isEmpty()) return emptyMap()
    val map = HashMap<String, String>(tracks.size)
    for (track in tracks) {
        val cover = track.coverUrl?.takeIf(::isSupportedCoverUri) ?: continue
        when (track.source) {
            Source.YANDEX -> {
                map["yandex/${track.id}"] = cover
                map["preview/${track.id}"] = cover
            }
            Source.VK -> {
                map["vk/${track.id}"] = cover
            }
            Source.LOCAL -> {
                map["local/${track.id}"] = cover
            }
        }
    }
    return map
}

internal fun resolveCoverUrl(
    artworkUri: String?,
    mediaId: String,
    coverLookup: Map<String, String>
): String? = DownloadManager.offlineCoverForMediaKey(mediaId)
    ?: artworkUri?.takeIf(::isSupportedCoverUri)
    ?: coverLookup[mediaId]

internal fun isTrackActive(track: Track, activeMediaId: String?): Boolean {
    if (activeMediaId.isNullOrEmpty()) return false
    return when (track.source) {
        Source.YANDEX -> activeMediaId == "yandex/${track.id}" || activeMediaId == "preview/${track.id}"
        Source.VK -> activeMediaId == "vk/${track.id}"
        Source.LOCAL -> activeMediaId == "local/${track.id}"
    }
}

internal fun nextRepeatMode(current: Int): Int = when (current) {
    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
    else -> Player.REPEAT_MODE_OFF
}

internal fun canSkipNext(index: Int, count: Int, repeatMode: Int): Boolean {
    if (count <= 1) return false
    return index in 0 until (count - 1) || repeatMode == Player.REPEAT_MODE_ALL
}

internal fun showsPause(wantsPlay: Boolean, state: Int): Boolean =
    wantsPlay && (state == Player.STATE_BUFFERING || state == Player.STATE_READY)

internal fun togglePlayPause(player: MediaController?) {
    if (player == null || !player.isConnected) return
    if (showsPause(player.playWhenReady, player.playbackState)) {
        player.pause()
    } else {
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0, 0)
        player.prepare()
        player.play()
    }
}

internal fun skipToNext(player: MediaController?) {
    if (player == null || !player.isConnected) return
    if (player.hasNextMediaItem() || player.repeatMode == Player.REPEAT_MODE_ALL) {
        player.seekToNextMediaItem()
    }
}

internal fun skipToPrevious(player: MediaController?) {
    if (player == null || !player.isConnected) return
    player.seekToPrevious()
}

internal fun cycleRepeatMode(player: MediaController?) {
    if (player == null || !player.isConnected) return
    player.repeatMode = nextRepeatMode(player.repeatMode)
}

/**
 * Isolated live position ticker so only the progress bar / seek slider recomposes during playback,
 * instead of recomposing the entire Duet screen tree and 3000-track lists every 350ms.
 */
@Composable
internal fun rememberLivePositionMs(
    player: MediaController?,
    playing: Boolean,
    seedPos: Long,
    intervalMs: Long
): Long {
    val state = remember(player) { mutableLongStateOf(seedPos.coerceAtLeast(0L)) }
    LaunchedEffect(seedPos) {
        state.longValue = seedPos.coerceAtLeast(0L)
    }
    LaunchedEffect(player, playing, intervalMs) {
        if (player == null) return@LaunchedEffect
        state.longValue = player.currentPosition.coerceAtLeast(0L)
        while (playing) {
            delay(intervalMs)
            state.longValue = player.currentPosition.coerceAtLeast(0L)
        }
    }
    return state.longValue
}

@Stable
internal class PlayerUiState(
    val items: List<MediaItem>,
    val index: Int,
    val playing: Boolean,
    val buffering: Boolean,
    val seekable: Boolean,
    val repeatMode: Int,
    val shuffleEnabled: Boolean,
    val seedPos: Long,
    val duration: Long,
    val sleepEndMs: Long,
    val sleepAfterTrack: Boolean,
    val sleepRemainingMs: Long,
    val waveActive: Boolean,
    val waveMode: WaveMode,
    val waveLoading: Boolean,
    val waveError: String?,
    val waveSeedLabel: String?,
    val rescuedFrom: Source?,
    val errorMessage: String?,
    private val coverLookup: Map<String, String>
) {
    val showPause: Boolean get() = playing || buffering
    val hasQueue: Boolean get() = items.isNotEmpty()
    val currentItem: MediaItem? get() = items.getOrNull(index)
    val currentMediaId: String? get() = currentItem?.mediaId
    val currentService: Source? get() = currentItem?.let { itemService(it.mediaId) }
    val currentTitle: String get() = currentItem?.mediaMetadata?.title?.toString().orEmpty()
    val currentArtist: String get() = currentItem?.mediaMetadata?.artist?.toString().orEmpty()
    val currentCoverUrl: String? get() = currentItem?.let { coverFor(it) }
    val canNext: Boolean get() = canSkipNext(index, items.size, repeatMode)

    fun coverFor(item: MediaItem): String? =
        resolveCoverUrl(item.mediaMetadata.artworkUri?.toString(), item.mediaId, coverLookup)

    fun toTrack(item: MediaItem): Track? {
        val (source, nativeId) = parseMediaKey(item.mediaId) ?: return null
        val title = item.mediaMetadata.title?.toString().orEmpty().ifBlank { appText(R.string.msg_untitled) }
        val artist = item.mediaMetadata.artist?.toString().orEmpty()
        val dur = item.mediaMetadata.durationMs?.coerceAtLeast(0L) ?: 0L
        return runCatching {
            Track(
                source = source,
                id = nativeId,
                title = title,
                artist = artist,
                duration = dur,
                coverUrl = coverFor(item)
            )
        }.getOrNull()
    }

    fun currentAsTrack(): Track? = currentItem?.let(::toTrack)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun rememberPlayerUiState(
    player: MediaController?,
    sessionExtras: Bundle,
    coverLookup: Map<String, String>
): PlayerUiState {
    var items by remember(player) { mutableStateOf(emptyList<MediaItem>()) }
    var index by remember(player) { mutableIntStateOf(0) }
    var playing by remember(player) { mutableStateOf(false) }
    var buffering by remember(player) { mutableStateOf(false) }
    var seekable by remember(player) { mutableStateOf(false) }
    var repeatMode by remember(player) { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    var seedPos by remember(player) { mutableLongStateOf(0L) }
    var duration by remember(player) { mutableLongStateOf(0L) }
    var errorMessage by remember(player) { mutableStateOf<String?>(null) }

    val shuffleEnabled = sessionExtras.getBoolean(PlaybackCommands.EXTRA_SHUFFLE_ENABLED, false)
    val sleepEndMs = sessionExtras.getLong(PlaybackCommands.EXTRA_SLEEP_END_MS, 0L)
    val sleepAfterTrack = sessionExtras.getBoolean(PlaybackCommands.EXTRA_SLEEP_AFTER_TRACK, false)
    val waveActive = sessionExtras.getBoolean(PlaybackCommands.EXTRA_WAVE_ACTIVE, false)
    val waveMode = WaveMode.fromName(sessionExtras.getString(PlaybackCommands.EXTRA_WAVE_MODE))
    val waveLoading = sessionExtras.getBoolean(PlaybackCommands.EXTRA_WAVE_LOADING, false)
    val waveError = sessionExtras.getString(PlaybackCommands.EXTRA_WAVE_ERROR)?.ifBlank { null }
    val waveSeedLabel = sessionExtras.getString(PlaybackCommands.EXTRA_WAVE_SEED_LABEL)?.ifBlank { null }
    val rescuedMap by TrackRescueRegistry.rescued.collectAsStateWithLifecycle()
    val rescuedFrom = items.getOrNull(index)?.mediaId?.let { rescuedMap[it] }
    var sleepRemainingMs by remember(sleepEndMs) {
        mutableLongStateOf((sleepEndMs - System.currentTimeMillis()).coerceAtLeast(0L))
    }
    LaunchedEffect(sleepEndMs) {
        while (sleepEndMs > 0L) {
            val left = (sleepEndMs - System.currentTimeMillis()).coerceAtLeast(0L)
            sleepRemainingMs = left
            if (left == 0L) break
            delay(1000)
        }
    }

    DisposableEffect(player, androidx.compose.ui.platform.LocalResources.current) {
        if (player == null) return@DisposableEffect onDispose {}
        fun sync(reload: Boolean) {
            val count = player.mediaItemCount
            if (reload || count != items.size) {
                items = List(count, player::getMediaItemAt)
            }
            index = player.currentMediaItemIndex
            playing = player.isPlaying
            buffering = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING
            seekable = player.isCurrentMediaItemSeekable
            repeatMode = player.repeatMode
            val metaDuration = player.currentMediaItem?.mediaMetadata?.durationMs?.coerceAtLeast(0L) ?: 0L
            duration = player.duration.takeIf { it > 0L } ?: metaDuration
            seedPos = player.currentPosition.coerceAtLeast(0L)
            errorMessage = player.playerError?.let { err ->
                val key = player.currentMediaItem?.mediaId.orEmpty()
                when {
                    localId(key) != null -> appText(R.string.msg_local_file_missing_or_moved_rescan)
                    previewId(key) != null -> appText(R.string.msg_couldn_t_load_the_yandex_preview)
                    fullId(key) != null -> appText(R.string.msg_couldn_t_load_the_full_track)
                    vkId(key) != null -> appText(R.string.msg_couldn_t_load_the_vk_track)
                    else -> playbackMessage(err)
                }
            }
        }
        val listener = object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) {
                sync(events.contains(Player.EVENT_TIMELINE_CHANGED))
            }
        }
        player.addListener(listener)
        sync(true)
        onDispose { player.removeListener(listener) }
    }

    return remember(
        items, index, playing, buffering, seekable, repeatMode, shuffleEnabled, seedPos, duration,
        sleepEndMs, sleepAfterTrack, sleepRemainingMs, waveActive, waveMode, waveLoading, waveError,
        waveSeedLabel, rescuedFrom, errorMessage, coverLookup
    ) {
        PlayerUiState(
            items = items,
            index = index,
            playing = playing,
            buffering = buffering,
            seekable = seekable,
            repeatMode = repeatMode,
            shuffleEnabled = shuffleEnabled,
            seedPos = seedPos,
            duration = duration,
            sleepEndMs = sleepEndMs,
            sleepAfterTrack = sleepAfterTrack,
            sleepRemainingMs = sleepRemainingMs,
            waveActive = waveActive,
            waveMode = waveMode,
            waveLoading = waveLoading,
            waveError = waveError,
            waveSeedLabel = waveSeedLabel,
            rescuedFrom = rescuedFrom,
            errorMessage = errorMessage,
            coverLookup = coverLookup
        )
    }
}

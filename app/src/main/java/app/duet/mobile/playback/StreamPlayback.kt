package app.duet.mobile.playback

import app.duet.mobile.appText
import app.duet.mobile.R

import android.content.Context
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import app.duet.mobile.core.CoverCache
import app.duet.mobile.core.NetworkMonitor
import app.duet.mobile.core.Source
import app.duet.mobile.downloads.DownloadManager
import app.duet.mobile.downloads.DuetStorage
import app.duet.mobile.local.LocalAudioManager
import app.duet.mobile.queue.AudioFormat
import app.duet.mobile.queue.QueueSource
import app.duet.mobile.queue.fullId
import app.duet.mobile.queue.itemService
import app.duet.mobile.queue.localId
import app.duet.mobile.queue.previewId
import app.duet.mobile.queue.vkId
import app.duet.mobile.settings.AppSettingsStore
import app.duet.mobile.settings.effectiveOfflineMode
import app.duet.mobile.sources.SessionExpiredError
import app.duet.mobile.sources.Sources
import app.duet.mobile.sources.yandex.YandexMusic
import java.io.IOException

private const val OCCURRENCE = "app.duet.mobile.QUEUE_OCCURRENCE"

internal val MediaItem.queueOccurrence: Long?
    get() = requestMetadata.extras?.takeIf { it.containsKey(OCCURRENCE) }?.getLong(OCCURRENCE)

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
fun QueueSource.asMediaItem(): MediaItem = MediaItem.Builder()
    .setRequestMetadata(MediaItem.RequestMetadata.Builder().setExtras(android.os.Bundle().apply {
        putLong(OCCURRENCE, occurrence ?: kotlin.random.Random.nextLong())
    }).build())
    .setMediaId(key)
    .setUri(address)
    .setMimeType(when (format) {
        AudioFormat.MP3 -> MimeTypes.AUDIO_MPEG
        AudioFormat.HLS -> MimeTypes.APPLICATION_M3U8
        AudioFormat.AUTO -> null
    })
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .apply {
                if (durationMs > 0L) setDurationMs(durationMs)
                coverUrl?.takeIf(CoverCache::isSupportedCoverUri)
                    ?.let { DuetStorage.normalizeFileUri(it) ?: it }
                    ?.let { setArtworkUri(it.toUri()) }
            }
            .build()
    )
    .apply {
        if (previewId(key) != null)
            setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setEndPositionMs(30_000).build())
    }
    .build()

internal data class StreamTrackMeta(
    val title: String,
    val artist: String,
    val durationMs: Long
)

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
fun audioSources(context: Context): MediaSource.Factory = audioSourcesWithCatalog(context).first

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun audioSourcesWithCatalog(
    context: Context,
    metadataLookup: (String) -> StreamTrackMeta? = { null }
): Pair<MediaSource.Factory, StreamCatalog> {
    val http = DefaultHttpDataSource.Factory()
        .setConnectTimeoutMs(10000)
        .setReadTimeoutMs(15000)
        .setAllowCrossProtocolRedirects(false)
    val sources = DefaultDataSource.Factory(context, http)
    val catalog = StreamCatalog(deviceUri = { key ->
        val id = localId(key)
        if (id != null) {
            LocalAudioManager.resolveLocalUriBlocking(id) ?: throw IOException(appText(R.string.msg_local_file_not_found))
        } else if (fullId(key) != null || vkId(key) != null) {
            val settings = AppSettingsStore.state.value
            val offline = offlineNow()
            val saved = if (settings.preferDownloadedAudio || offline || !NetworkMonitor.status.value.isOnline) {
                DownloadManager.resolveOfflineUriBlocking(key)
            } else null
            if (offline && saved == null) throw IOException(appText(R.string.msg_track_not_downloaded_for_offline_listening))
            saved
        } else null
    }, fallbackDeviceUri = { key ->
        if (fullId(key) != null || vkId(key) != null) DownloadManager.resolveOfflineUriBlocking(key) else null
    }) { key ->
        previewId(key)?.let { YandexMusic.url(it, preview = true) }
            ?: fullId(key)?.let { id -> resolveWithOptionalRescue(key, Source.YANDEX, id, metadataLookup) }
            ?: vkId(key)?.let { id -> resolveWithOptionalRescue(key, Source.VK, id, metadataLookup) }
            ?: NetworkDemo.url(key)
    }
    val resolver = ResolvingDataSource.Factory(sources) { request ->
        if (request.uri.scheme == "duet")
            request.withUri(catalog.onOpen(request.uri.toString()).toUri())
        else request
    }
    return FormatAwareFactory(DefaultMediaSourceFactory(resolver), sources, catalog) to catalog
}

private fun offlineNow(): Boolean {
    val settings = AppSettingsStore.state.value
    return effectiveOfflineMode(settings.offlineMode, settings.autoOfflineOnNoNetwork, NetworkMonitor.status.value.isOnline)
}

private fun resolveWithOptionalRescue(
    mediaKey: String,
    service: Source,
    nativeId: String,
    metadataLookup: (String) -> StreamTrackMeta?
): String {
    val settings = AppSettingsStore.state.value
    if (offlineNow()) throw IOException(appText(R.string.msg_offline_mode_is_on))
    return try {
        Sources.resolveStream(service, nativeId)
    } catch (e: SessionExpiredError) {
        throw e
    } catch (primaryError: IOException) {
        if (!settings.autoRescueUnavailable) throw primaryError
        val meta = metadataLookup(mediaKey) ?: throw primaryError
        Sources.resolveRescueStreamBlocking(
            mediaKey = mediaKey,
            originalService = service,
            title = meta.title,
            artist = meta.artist,
            durationMs = meta.durationMs
        ) ?: throw primaryError
    }
}

internal fun Player.startPlaylist(items: List<MediaItem>, start: Int) {
    setMediaItems(items, start, 0L)
    prepare()
    play()
}

/** Run on the service player so media locators never need to round-trip through the controller. */
internal fun Player.dropServices(disconnected: Set<Source>) {
    if (disconnected.isEmpty() || mediaItemCount == 0) return
    val current = currentMediaItemIndex
    val remaining = ArrayList<MediaItem>()
    var start = 0
    var lostCurrent = false
    for (i in 0 until mediaItemCount) {
        val item = getMediaItemAt(i)
        if (itemService(item.mediaId) in disconnected) {
            if (i == current) lostCurrent = true
        } else {
            if (i < current) start++
            remaining.add(item)
        }
    }
    if (remaining.size == mediaItemCount) return
    if (remaining.isEmpty()) {
        stop()
        clearMediaItems()
        return
    }
    if (lostCurrent) pause()
    setMediaItems(remaining, start.coerceAtMost(remaining.lastIndex), if (lostCurrent) 0L else currentPosition)
}

fun playbackMessage(error: PlaybackException): String = when (error.errorCode) {
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> appText(R.string.msg_can_t_reach_the_source_check)
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> appText(R.string.msg_server_timed_out_try_again)
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> appText(R.string.msg_no_audio_received_try_again)
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> appText(R.string.msg_file_not_found_select_it_again)
    PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> appText(R.string.msg_file_access_denied_select_it_again)
    else -> appText(R.string.msg_couldn_t_play_track_code, error.errorCode)
}

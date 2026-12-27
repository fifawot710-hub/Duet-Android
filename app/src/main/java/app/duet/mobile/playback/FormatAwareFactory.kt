package app.duet.mobile.playback

import android.os.Handler
import android.os.Looper
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.Allocator
import app.duet.mobile.downloads.DownloadManager
import app.duet.mobile.queue.AudioFormat
import app.duet.mobile.queue.fullId
import app.duet.mobile.queue.vkId
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.android.asCoroutineDispatcher

/** Media3 selects the parser before opening a DataSource. For an opaque VK key
 * defer that decision until the player actually prepares this one entry. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class FormatAwareFactory(
    private val regular: MediaSource.Factory,
    private val transport: DataSource.Factory,
    private val catalog: StreamCatalog
) : MediaSource.Factory by regular {
    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val config = mediaItem.localConfiguration
        if (config == null || config.uri.scheme != "duet") return regular.createMediaSource(mediaItem)
        val isVkDeferred = vkId(mediaItem.mediaId) != null && config.mimeType == null
        val isDownloadedYandex = fullId(mediaItem.mediaId) != null && DownloadManager.isMediaDownloaded(mediaItem.mediaId)
        if (!isVkDeferred && !isDownloadedYandex) return regular.createMediaSource(mediaItem)
        return DeferredStream(mediaItem, transport, catalog)
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class DeferredStream(
    private val item: MediaItem,
    private val transport: DataSource.Factory,
    private val catalog: StreamCatalog
) : CompositeMediaSource<Unit>() {
    private var loading: Job? = null
    private var child: MediaSource? = null
    private var failure: IOException? = null

    override fun getMediaItem() = item

    override fun prepareSourceInternal(mediaTransferListener: TransferListener?) {
        super.prepareSourceInternal(mediaTransferListener)
        val dispatcher = Handler(checkNotNull(Looper.myLooper())).asCoroutineDispatcher()
        loading = CoroutineScope(dispatcher).launch {
            try {
                val url = withContext(Dispatchers.IO) { catalog.onOpen("duet://${item.mediaId}") }
                val isLocalUri = url.startsWith("content://") || url.startsWith("file:")
                val mime = when {
                    isLocalUri -> null
                    streamFormat(url) == AudioFormat.HLS -> MimeTypes.APPLICATION_M3U8
                    else -> MimeTypes.AUDIO_MPEG
                }
                // Keep the permanent key in the timeline, never a temporary playback URL.
                val resolver = ResolvingDataSource.Factory(transport) { request ->
                    if (request.uri == item.localConfiguration?.uri) request.withUri(url.toUri())
                    else request // e.g. relative HLS segments already resolved by the playlist loader
                }
                val source = DefaultMediaSourceFactory(resolver)
                    .createMediaSource(item.buildUpon().setMimeType(mime).build())
                child = source
                prepareChildSource(Unit, source)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = app.duet.mobile.core.StreamFailure(
                    app.duet.mobile.core.StreamStage.PREPARE, "Unable to prepare audio", cause = e)
            }
        }
    }

    override fun onChildSourceInfoRefreshed(id: Unit, mediaSource: MediaSource, timeline: Timeline) {
        refreshSourceInfo(timeline)
    }

    override fun maybeThrowSourceInfoRefreshError() {
        failure?.let { throw it }
        super.maybeThrowSourceInfoRefreshError()
    }

    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long) =
        checkNotNull(child).createPeriod(id, allocator, startPositionUs)

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        checkNotNull(child).releasePeriod(mediaPeriod)
    }

    override fun releaseSourceInternal() {
        loading?.cancel()
        loading = null
        super.releaseSourceInternal()
        child = null
        failure = null
    }
}

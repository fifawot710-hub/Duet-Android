package app.duet.mobile.playback

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController

internal const val START_SHUFFLED = "app.duet.mobile.START_SHUFFLED"

// Session commands can overtake setMediaItems. Bind the mode to this particular
// replacement, never to the previous contents or to a later toggle.
internal fun MediaController.launchQueue(items: List<MediaItem>, start: Int, shuffled: Boolean) {
    if (!isConnected || items.isEmpty()) return
    sendCustomCommand(PlaybackCommands.STOP_WAVE, Bundle.EMPTY)
    val first = items.first()
    val request = first.requestMetadata
    val extras = Bundle(request.extras ?: Bundle.EMPTY).apply {
        putBoolean(START_SHUFFLED, shuffled && items.size > 1)
    }
    val marked = items.toMutableList()
    marked[0] = first.buildUpon()
        .setRequestMetadata(request.buildUpon().setExtras(extras).build()).build()
    startPlaylist(marked, start.coerceIn(0, items.lastIndex))
}

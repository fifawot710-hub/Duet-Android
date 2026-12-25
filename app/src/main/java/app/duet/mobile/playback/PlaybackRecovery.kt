package app.duet.mobile.playback

import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import app.duet.mobile.playback.RecoveryPolicy.Action
import app.duet.mobile.queue.itemService

/** Runs on the player's application thread. Never restart playback after a pause or new selection. */
internal class PlaybackRecovery(
    private val player: Player,
    private val online: () -> Boolean,
    private val invalidate: (String) -> Unit
) : Player.Listener {
    private val handler = Handler(player.applicationLooper)
    private val policy = RecoveryPolicy()
    private var advancingTo: Int? = null
    private val key get() = player.currentMediaItem?.mediaId.orEmpty()

    fun reset() {
        cancelPending()
        policy.clear()
    }

    private fun cancelPending() {
        handler.removeCallbacksAndMessages(null)
        advancingTo = null
        policy.resetRun()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady) cancelPending()
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK && newPosition.mediaItemIndex != advancingTo)
            cancelPending()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK && advancingTo == player.currentMediaItemIndex) {
            advancingTo = null
            return
        }
        cancelPending()
        val id = mediaItem?.mediaId ?: return
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && itemService(id) != null &&
            policy.blocked(id, SystemClock.elapsedRealtime())) {
            // Explicit selections are not filtered. Do not edit the user's queue.
            if (player.playWhenReady && online()) advance()
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (!isPlaying) return
        val id = key
        val index = player.currentMediaItemIndex
        // A brief READY event before a decoder error is not successful playback.
        handler.postDelayed({
            if (player.isPlaying && key == id && player.currentMediaItemIndex == index)
                policy.playing(id)
        }, 3000)
    }

    override fun onPlayerError(error: PlaybackException) {
        val id = key
        if (!player.playWhenReady || itemService(id) == null) return
        // Only item/stream failures. Do not march through the queue for a broken audio output.
        if (error.errorCode !in 2000..3999 && error.errorCode != PlaybackException.ERROR_CODE_DECODING_FAILED) return
        val index = player.currentMediaItemIndex
        handler.removeCallbacksAndMessages(null)
        // ExoPlayer finishes entering IDLE after dispatching the error.
        handler.postDelayed({
            if (!player.playWhenReady || player.playerError !== error || key != id ||
                player.currentMediaItemIndex != index) return@postDelayed
            when (policy.failure(id, online(), SystemClock.elapsedRealtime())) {
                Action.RETRY -> {
                    invalidate(id)
                    player.prepare()
                }
                Action.SKIP -> advance()
                Action.STOP -> player.pause()
            }
        }, 450)
    }

    private fun advance() {
        val now = SystemClock.elapsedRealtime()
        for (index in player.currentMediaItemIndex + 1 until player.mediaItemCount) {
            val id = player.getMediaItemAt(index).mediaId
            if (!policy.blocked(id, now)) {
                advancingTo = index
                player.seekToDefaultPosition(index)
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                return
            }
        }
        player.pause()
    }
}

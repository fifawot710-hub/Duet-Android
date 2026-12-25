package app.duet.mobile

import android.content.ComponentName
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.platform.app.InstrumentationRegistry
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.playback.NetworkDemo
import app.duet.mobile.playback.asMediaItem
import app.duet.mobile.queue.previewSource
import java.util.concurrent.TimeUnit
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Explicit opt-in for public audio examples or one fixed public Yandex sample. */
class NetworkPlaybackTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private fun main(f: () -> Unit) = instrumentation.runOnMainSync(f)
    private fun waitFor(player: Player, label:String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 23000
        var state = "unknown"
        while (SystemClock.elapsedRealtime() < deadline) {
            var ready = false
            var error: String? = null
            main {
                error = player.playerError?.errorCodeName
                state = "track=${player.currentMediaItemIndex} state=${player.playbackState} position=${player.currentPosition} duration=${player.duration}"
                ready = condition()
            }
            check(error == null) { "$label failed $error $state" }
            if (ready) { Log.i("DuetNet","$label $state"); return }
            SystemClock.sleep(175)
        }
        error("Timeout on $label: $state")
    }

    @Test fun streamAndSwitch() {
        val mode = InstrumentationRegistry.getArguments().getString("streamTest")
        assumeTrue(mode=="yes" || mode=="preview")
        val token = SessionToken(context, ComponentName(context,PlaybackService::class.java))
        val player = MediaController.Builder(context,token).setApplicationLooper(context.mainLooper)
            .buildAsync().get(10,TimeUnit.SECONDS)
        var wasAuto = false
        var oldVolume = 1f
        var ownsQueue = false
        val listener=object: Player.Listener {
            override fun onMediaItemTransition(item:androidx.media3.common.MediaItem?,reason:Int) {
                if(reason==Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && item?.mediaId=="sample/apple") wasAuto=true
            }
        }
        try {
            main {
                if (!player.isPlaying && player.mediaItemCount==0 && player.isCommandAvailable(Player.COMMAND_SET_VOLUME)) {
                    oldVolume=player.volume
                    player.volume=0f
                    ownsQueue=true
                }
            }
            check(ownsQueue)
            waitFor(player,"mute"){ player.volume==0f }
            if (mode == "preview") {
                val track = Track(Source.YANDEX,"75049876","Капли","Дора",198680)
                main {
                    player.setMediaItem(track.previewSource().asMediaItem())
                    player.prepare()
                    player.play()
                }
                waitFor(player,"Yandex-preview") {
                    player.volume == 0f && player.currentMediaItem?.mediaId == "preview/75049876" &&
                        player.isPlaying && player.duration in 27000L..30000L && player.currentPosition > 1200
                }
                main { player.pause() }
                waitFor(player,"Yandex-pause") { !player.isPlaying && !player.playWhenReady }
                main { player.seekTo(28000); player.play() }
                waitFor(player,"Yandex-end") { player.volume == 0f &&
                    player.playbackState == Player.STATE_ENDED && player.currentPosition in 28000L..30100L }
                return
            }
            main {
                player.addListener(listener)
                player.setMediaItems(NetworkDemo.items.map { it.asMediaItem() })
                player.prepare()
                player.play()
            }
            waitFor(player,"MP3") { player.volume==0f && player.currentMediaItemIndex==0 &&
                player.isPlaying && player.currentPosition>500 && player.duration>2500 }
            main { player.pause() }
            waitFor(player,"pause") { !player.isPlaying && !player.playWhenReady }
            main { player.seekTo(player.duration-1800);player.play() }
            waitFor(player,"HLS-auto") { wasAuto && player.volume==0f && player.currentMediaItemIndex==1 &&
                player.isPlaying && player.currentPosition>800 }
            main { player.pause() }
            waitFor(player,"HLS-pause") { !player.isPlaying && !player.playWhenReady }
        } finally {
            main {
                player.removeListener(listener)
                if(ownsQueue) {
                    player.stop()
                    player.clearMediaItems()
                    player.volume=oldVolume
                }
                player.release()
            }
        }
    }
}

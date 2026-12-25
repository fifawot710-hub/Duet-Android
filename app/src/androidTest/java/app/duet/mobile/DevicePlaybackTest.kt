package app.duet.mobile

import android.content.ComponentName
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.platform.app.InstrumentationRegistry
import app.duet.mobile.playback.Samples
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class DevicePlaybackTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private fun main(f: () -> Unit) = instrumentation.runOnMainSync(f)

    @Test fun mutedQueueContinuesWithoutActivity() {
        val items = Samples.queue(context)
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        lateinit var player: MediaController
        val future = MediaController.Builder(context,token)
            .setApplicationLooper(context.mainLooper).buildAsync()
        player = future.get(10, TimeUnit.SECONDS)
        try {
            main {
                check(!player.isPlaying)
                check(player.isCommandAvailable(Player.COMMAND_SET_VOLUME))
                player.volume = 0f
            }
            SystemClock.sleep(400)
            main {
                check(player.volume == 0f)
                player.setMediaItems(items, 0, 10500L)
                player.prepare()
                player.play()
            }
            SystemClock.sleep(4500)
            var next = false
            main {
                next = player.playerError == null && player.isPlaying && player.currentMediaItemIndex == 1 &&
                    player.currentPosition in 50..11000 && player.volume == 0f
                player.pause()
            }
            assertTrue("No automatic transition to sample B", next)
            SystemClock.sleep(300)
            main { check(!player.isPlaying) }
        } finally {
            main {
                player.stop()
                player.clearMediaItems()
                player.release()
            }
        }
    }
}

package app.duet.mobile

import android.content.ComponentName
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.platform.app.InstrumentationRegistry
import app.duet.mobile.playback.PlaybackCommands
import app.duet.mobile.playback.Samples
import app.duet.mobile.playback.launchQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class ShuffleLaunchTest {
    @Test fun replaceFromLibraryAndToggle() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        // This scenario replaces a queue. Only run it on the disposable lab package.
        org.junit.Assume.assumeTrue(context.packageName == "app.duet.mobile.shufflelab")
        fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val player = MediaController.Builder(context,token).setApplicationLooper(context.mainLooper)
            .buildAsync().get(15, TimeUnit.SECONDS)
        // The service can reapply its own volume settings on a transition.
        // Use actual PCM silence rather than relying on a temporary volume change.
        val silent = java.io.File(context.cacheDir, "shuffle-silence.wav")
        val data = java.nio.ByteBuffer.allocate(44 + 480000).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(data.capacity()-8).put("WAVEfmt ".toByteArray())
        data.putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
        data.put("data".toByteArray()).putInt(data.capacity()-44)
        silent.writeBytes(data.array())
        val sound = Samples.item(android.net.Uri.fromFile(silent),0,"Lab","Lab")
        val source = List(3322) { sound.buildUpon().setMediaId("local/test$it").build() }
        val ids = source.map { it.mediaId }
        fun toggle() = main { player.sendCustomCommand(PlaybackCommands.TOGGLE_SHUFFLE,Bundle.EMPTY) }
        fun verify(tag: String, expected: List<String>, shuffled: Boolean, current: String? = null): List<String> {
            var order = emptyList<String>()
            var position = -1
            var enabled = false
            val until = SystemClock.elapsedRealtime() + 12000
            do {
                SystemClock.sleep(300)
                main {
                    position = player.currentMediaItemIndex
                    enabled = player.sessionExtras.getBoolean(PlaybackCommands.EXTRA_SHUFFLE_ENABLED)
                    order = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
                }
                if (order.size == expected.size && enabled == shuffled &&
                    (if (shuffled) position == 0 && order != expected else order == expected) &&
                    (current == null || order.getOrNull(position) == current)) break
            } while (SystemClock.elapsedRealtime() < until)
            val info = "$tag index=$position size=" + order.size + " enabled=$enabled unchanged=" + (order == expected)
            android.util.Log.i("ShuffleLab", info)
            assertEquals(info, shuffled, enabled)
            assertTrue(info, expected.sorted() == order.sorted())
            if (shuffled) {
                assertEquals(info,0,position)
                assertNotEquals(info,expected,order)
            } else assertEquals(info,expected,order)
            if (current != null) assertEquals(info,current,order[position])
            return order
        }
        try {
            main {
                check(player.isCommandAvailable(androidx.media3.common.Player.COMMAND_CHANGE_MEDIA_ITEMS))
                check(player.availableSessionCommands.contains(PlaybackCommands.TOGGLE_SHUFFLE))
                player.launchQueue(source,3306,false)
            }
            verify("normal",ids,false,ids[3306])
            main { player.launchQueue(source,0,true) }
            val first = verify("library",ids,true)
            main { player.launchQueue(source,0,true) }
            SystemClock.sleep(1300)
            val second = verify("again",ids,true)
            assertTrue(first != second)
            main {
                check(player.isPlaying && player.playerError == null)
                check(player.currentMediaItem?.mediaId == second.first())
            }
            toggle()
            verify("off",ids,false,second.first())
            toggle()
            verify("on",ids,true,second.first())
            val smaller = source.takeLast(53).reversed()
            val smallIds = smaller.map { it.mediaId }
            main { player.launchQueue(smaller,0,true) }
            val third = verify("different",smallIds,true)
            toggle()
            verify("restore",smallIds,false,third.first())
            main { player.launchQueue(smaller,0,true); player.launchQueue(source,150,false) }
            verify("rapid",ids,false,ids[150])
            main { player.launchQueue(smaller,0,true); player.launchQueue(source,0,true) }
            verify("rapid shuffle",ids,true)
            main { player.launchQueue(source.take(1),0,true) }
            verify("single",ids.take(1),false,ids.first())
        } finally {
            main { player.stop(); player.clearMediaItems(); player.release() }
        }
    }
}

package app.duet.mobile

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.media3.common.MediaItem
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.platform.app.InstrumentationRegistry
import app.duet.mobile.playback.PlaybackCommands
import app.duet.mobile.playback.Samples
import app.duet.mobile.playback.launchQueue
import app.duet.mobile.playback.asMediaItem
import app.duet.mobile.queue.QueueSource
import app.duet.mobile.queue.AudioFormat
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class ShuffleLaunchTest {
    private fun silentItem(context: Context): MediaItem {
        // The service can reapply its own volume settings on a transition.
        // Use actual PCM silence rather than relying on a temporary volume change.
        val silent = java.io.File(context.cacheDir, "shuffle-silence.wav")
        val data = java.nio.ByteBuffer.allocate(44 + 480000).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(data.capacity()-8).put("WAVEfmt ".toByteArray())
        data.putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
        data.put("data".toByteArray()).putInt(data.capacity()-44)
        silent.writeBytes(data.array())
        return Samples.item(android.net.Uri.fromFile(silent),0,"Lab","Lab")
    }

    @Test fun transientFocusLossPausesBothPlaybackAndIntent() {
        val lab = InstrumentationRegistry.getInstrumentation()
        val context = lab.targetContext
        org.junit.Assume.assumeTrue(context.packageName == "app.duet.mobile.shufflelab")
        val activity = lab.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val player = MediaController.Builder(context, token).setApplicationLooper(context.mainLooper)
            .buildAsync().get(15, TimeUnit.SECONDS)
        fun main(block: () -> Unit) = lab.runOnMainSync(block)
        fun waitFor(label: String, condition: () -> Boolean) {
            val until = SystemClock.elapsedRealtime() + 12000
            do {
                var ready = false
                main { ready = condition() }
                if (ready) return
                SystemClock.sleep(100)
            } while (SystemClock.elapsedRealtime() < until)
            fail(label)
        }
        try {
            val sound = silentItem(context)
            val manager = context.getSystemService(AudioManager::class.java)
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setOnAudioFocusChangeListener { }.build()
            main { player.launchQueue(listOf(sound), 0, false) }
            waitFor("Start playback") { player.isPlaying && player.currentPosition > 300L }
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, manager.requestAudioFocus(request))
            var paused = 0L
            try {
                waitFor("Commit pause") { !player.isPlaying && !player.playWhenReady }
                main { paused = player.currentPosition }
                SystemClock.sleep(1000)
                main { assertTrue(kotlin.math.abs(player.currentPosition - paused) < 100) }
            } finally {
                manager.abandonAudioFocusRequest(request)
            }
            SystemClock.sleep(400)
            main {
                assertFalse(player.playWhenReady)
                player.play()
            }
            waitFor("Resume from paused position") { player.isPlaying && player.currentPosition > paused + 250 }
        } finally {
            main {
                player.stop()
                player.clearMediaItems()
                player.release()
                activity.finish()
            }
        }
    }

    @Test fun replaceFromLibraryAndToggle() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        // This scenario replaces a queue. Only run it on the disposable lab package.
        org.junit.Assume.assumeTrue(context.packageName == "app.duet.mobile.shufflelab")
        fun main(block: () -> Unit) = instrumentation.runOnMainSync(block)
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val player = MediaController.Builder(context,token).setApplicationLooper(context.mainLooper)
            .buildAsync().get(15, TimeUnit.SECONDS)
        val sound = silentItem(context)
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
            val repeated = listOf("b", "a", "a", "c").mapIndexed { i, key ->
                QueueSource("local/$key", "Row $i", "Lab", AudioFormat.AUTO).asMediaItem()
                    .buildUpon().setUri(requireNotNull(sound.localConfiguration).uri).build()
            }
            val repeatedIds = repeated.map { it.mediaId }
            main { player.launchQueue(repeated, 2, false) }
            verify("repeat start", repeatedIds, false, "local/a")
            toggle()
            verify("repeat on", repeatedIds, true, "local/a")
            toggle()
            verify("repeat off", repeatedIds, false, "local/a")
            main {
                assertEquals(2, player.currentMediaItemIndex)
                assertEquals("Row 2", player.currentMediaItem?.mediaMetadata?.title)
            }
            main { player.launchQueue(source.take(1),0,true) }
            verify("single",ids.take(1),false,ids.first())
        } finally {
            main { player.stop(); player.clearMediaItems(); player.release() }
        }
    }
}

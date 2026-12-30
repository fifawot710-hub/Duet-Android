package app.duet.mobile.playback

import app.duet.mobile.appText
import app.duet.mobile.R

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

// Four short original arpeggios. No network, permissions or copied music.
object Samples {
    val names get() = listOf(appText(R.string.msg_sunrise), appText(R.string.msg_drifting), appText(R.string.msg_reflection), appText(R.string.msg_evening))
    const val seconds = 12
    fun item(uri: Uri, index: Int, title: String, artist: String) = MediaItem.Builder()
        .setUri(uri).setMediaId(index.toString())
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist).build()).build()

    @Synchronized fun queue(context: Context): List<MediaItem> =
        names.mapIndexed { i, name ->
            val file = File(context.cacheDir, "duet-sample-$i.wav")
            if (file.length() != 44L + RATE * seconds * 2) {
                val temp = File(context.cacheDir, "duet-sample-$i.tmp")
                temp.writeBytes(synth(i))
                check(temp.renameTo(file))
            }
            item(Uri.fromFile(file), i, name, appText(R.string.msg_duet_test) + if (i%2 == 0) appText(R.string.msg_sample_a) else appText(R.string.msg_sample_b))
        }

    private const val RATE = 22050
    private fun synth(index: Int): ByteArray {
        val n = RATE * seconds
        val b = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVEfmt ".toByteArray())
        b.putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE*2)
        b.putShort(2).putShort(16).put("data".toByteArray()).putInt(n*2)
        val tones = listOf(0,7,12,16,19,16,12,7)
        val roots = listOf(0,-5,2,-3)
        for (i in 0 until n) {
            val t = i.toDouble()/RATE
            val note = (t / 0.375).toInt()
            val u = t - note * 0.375
            val pitch = roots[(note/8 + index)%4] + tones[(note+index*2)%8]
            val phase = 2*PI*220*2.0.pow(pitch/12.0)*u
            val env = min(1.0, min(u,0.375-u)*100) * exp(-6*u)
            val signal = sin(phase) + 0.17*sin(phase*2) + 0.21*sin(phase/2)
            b.putShort((signal * 4200 * env).toInt().toShort())
        }
        return b.array()
    }
}

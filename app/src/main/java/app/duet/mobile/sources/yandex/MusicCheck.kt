package app.duet.mobile.sources.yandex

import app.duet.mobile.appText
import app.duet.mobile.R

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class MusicReport(val result: Offer?, val lines: String)

/** Separate OAuth success from Music account recognition, metadata and playback permission. */
internal suspend fun checkMusic(
    account: () -> Boolean,
    metadata: () -> Boolean,
    audio: () -> Offer,
    guest: () -> Offer
): MusicReport {
    val rows = mutableListOf<String>()
    var rateLimited = false
    suspend fun step(title: String, request: () -> String) {
        currentCoroutineContext().ensureActive()
        if (rateLimited) return
        val text = try {
            request()
        } catch (e: CancellationException) {
            throw e
        } catch (e: YandexFailure) {
            rateLimited = e.status == 429
            val hint = if (rateLimited) appText(R.string.msg_rate_limit) else e.hint
            "HTTP ${e.status}" + if (hint.isEmpty()) "" else " · $hint"
        } catch (_: IOException) {
            appText(R.string.msg_network_error)
        } catch (_: Exception) {
            appText(R.string.msg_unexpected_response)
        }
        rows.add("$title: $text")
    }

    fun describe(offer: Offer) = when (offer) {
        Offer.FULL -> appText(R.string.msg_full_mp3)
        Offer.PREVIEW -> appText(R.string.msg_preview)
        Offer.OTHER -> appText(R.string.msg_other_format)
        Offer.NONE -> appText(R.string.msg_no_mp3_available)
    }
    var result: Offer? = null
    step(appText(R.string.msg_music_account)) { if (account()) appText(R.string.msg_recognized) else appText(R.string.msg_not_recognized) }
    step(appText(R.string.msg_track_details)) { if (metadata()) appText(R.string.msg_available) else appText(R.string.msg_no_match) }
    step(appText(R.string.msg_audio_when_signed_in)) { describe(audio().also { result = it }) }
    if (result != Offer.FULL) step(appText(R.string.msg_audio_when_signed_out)) { describe(guest()) }
    return MusicReport(result,rows.joinToString("\n"))
}

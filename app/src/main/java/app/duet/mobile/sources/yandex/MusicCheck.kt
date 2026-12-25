package app.duet.mobile.sources.yandex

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
            val hint = if (rateLimited) "лимит запросов" else e.hint
            "HTTP ${e.status}" + if (hint.isEmpty()) "" else " · $hint"
        } catch (_: IOException) {
            "ошибка сети"
        } catch (_: Exception) {
            "неожиданный ответ"
        }
        rows.add("$title: $text")
    }

    fun describe(offer: Offer) = when (offer) {
        Offer.FULL -> "полный MP3"
        Offer.PREVIEW -> "фрагмент"
        Offer.OTHER -> "другой формат"
        Offer.NONE -> "нет доступного MP3"
    }
    var result: Offer? = null
    step("Аккаунт Музыки") { if (account()) "распознан" else "не распознан" }
    step("Описание песни") { if (metadata()) "доступно" else "нет совпадения" }
    step("Аудио с входом") { describe(audio().also { result = it }) }
    if (result != Offer.FULL) step("Аудио без входа") { describe(guest()) }
    return MusicReport(result,rows.joinToString("\n"))
}

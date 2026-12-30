package app.duet.mobile

import app.duet.mobile.sources.yandex.Offer
import app.duet.mobile.sources.yandex.YandexFailure
import app.duet.mobile.sources.yandex.checkMusic
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MusicCheckTest : app.duet.mobile.LocalizedTest() {
    @Test fun audioRefusedDoesNotEraseSuccessOrUseGuestToAuthorize() = runBlocking {
        val report = checkMusic({true},{true},{throw YandexFailure(403,"forbidden")},{Offer.PREVIEW})
        assertNull(report.result)
        assertEquals("Аккаунт Музыки: распознан\nОписание песни: доступно\nАудио с входом: HTTP 403 · forbidden\nАудио без входа: фрагмент",report.lines)
    }
    @Test fun fullOfferRequiresNoGuestCall() = runBlocking {
        val report = checkMusic({throw YandexFailure(403)},{throw IOException()},{Offer.FULL},{fail(); Offer.NONE})
        assertEquals(Offer.FULL,report.result)
        assertTrue(report.lines.startsWith("Аккаунт Музыки: HTTP 403\nОписание песни: ошибка сети"))
    }
    @Test fun rateLimitStopsAllSubsequentCalls() = runBlocking {
        val report = checkMusic({throw YandexFailure(429)},{fail();false},{fail();Offer.NONE},{fail();Offer.NONE})
        assertNull(report.result)
        assertEquals("Аккаунт Музыки: HTTP 429 · лимит запросов",report.lines)
    }
    @Test fun guestAndAuthorizedOffersRemainIndependent() = runBlocking {
        val report = checkMusic({false},{true},{Offer.PREVIEW},{Offer.FULL})
        assertEquals(Offer.PREVIEW, report.result)
        assertTrue(report.lines.contains("Аккаунт Музыки: не распознан"))
    }
}

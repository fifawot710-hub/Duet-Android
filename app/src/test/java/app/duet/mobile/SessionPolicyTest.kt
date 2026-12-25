package app.duet.mobile

import app.duet.mobile.core.sessionHeaders
import org.junit.Assert.*
import org.junit.Test

/** Only checks routing decisions. Does not send requests. */
class SessionPolicyTest {
    private val headers = mapOf("aUTHorization" to "fixture", "Cookie" to "fixture", "Accept" to "test")

    @Test fun noSessionOnExternalMediaOrigin() {
        for (host in listOf("cdn.example.invalid", "api.music.yandex.net.example.invalid", "login.vk.ru.example.invalid")) {
            assertEquals(setOf("Accept"), sessionHeaders("https://$host/media", headers).keys)
        }
    }

    @Test fun serviceSecretsStaySeparate() {
        assertEquals(setOf("aUTHorization", "Accept"),
            sessionHeaders("https://api.music.yandex.net/", headers).keys)
        assertEquals(setOf("Cookie", "Accept"),
            sessionHeaders("https://login.vk.ru/", headers).keys)
    }

    @Test fun rejectUntrustedOriginsBeforeNetwork() {
        for (address in listOf("http://example.invalid", "file:///test", "https://example.invalid:1234/",
            "https://sample@example.invalid/", "https://not valid.invalid/")) {
            val error = assertThrows(IllegalArgumentException::class.java) { sessionHeaders(address, headers) }
            assertFalse(error.message.orEmpty().contains(address))
        }
    }
}

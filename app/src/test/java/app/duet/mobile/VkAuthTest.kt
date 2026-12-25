package app.duet.mobile

import app.duet.mobile.sources.vk.extractVkCookies
import app.duet.mobile.sources.vk.vkCookiePresence
import app.duet.mobile.sources.vk.vkSignedIn
import org.junit.Assert.*
import org.junit.Test

class VkAuthTest {
    @Test fun signedInDetectsFeedAndIgnoresLoginAndVkId() {
        assertTrue(vkSignedIn("https://m.vk.ru/feed"))
        assertTrue(vkSignedIn("https://vk.ru/audio"))
        assertTrue(vkSignedIn("https://vk.com/feed"))
        assertFalse(vkSignedIn("https://m.vk.ru/login"))
        assertFalse(vkSignedIn("https://vk.com/login"))
        assertFalse(vkSignedIn("https://id.vk.ru/auth?app_id=1"))
        assertFalse(vkSignedIn("https://id.vk.com/auth?app_id=1"))
        assertFalse(vkSignedIn("https://login.vk.ru/?act=connect_authorize"))
    }

    @Test fun extractsCookiesSplitAcrossLoginAndMainDomain() {
        val jar = mapOf(
            "https://login.vk.ru/" to "p=login-p-value; other=1",
            "https://vk.ru/" to "remixsid=main-sid-value; remixlang=0"
        )
        val cookies = extractVkCookies { jar[it] }
        assertNotNull(cookies)
        assertEquals("login-p-value", cookies!!.p)
        assertEquals("main-sid-value", cookies.remixsid)
    }

    @Test fun prefersRuPairAndFallsBackToComOrMixed() {
        val both = mapOf(
            "https://login.vk.ru/" to "p=ru-p",
            "https://m.vk.ru/" to "remixsid=ru-sid",
            "https://login.vk.com/" to "p=com-p",
            "https://vk.com/" to "remixsid=com-sid"
        )
        val ru = extractVkCookies { both[it] }!!
        assertEquals("ru-p", ru.p)
        assertEquals("ru-sid", ru.remixsid)

        val mixed = mapOf(
            "https://login.vk.ru/" to "p=ru-p",
            "https://vk.com/" to "remixsid=com-sid"
        )
        val m = extractVkCookies { mixed[it] }!!
        assertEquals("ru-p", m.p)
        assertEquals("com-sid", m.remixsid)
    }

    @Test fun reportsCookiePresenceWhenOnlyOneCookieExists() {
        val onlySid = mapOf("https://vk.ru/" to "remixsid=sid-only")
        assertNull(extractVkCookies { onlySid[it] })
        assertEquals(false to true, vkCookiePresence { onlySid[it] })

        val onlyP = mapOf("https://login.vk.ru/" to "p=p-only")
        assertNull(extractVkCookies { onlyP[it] })
        assertEquals(true to false, vkCookiePresence { onlyP[it] })
    }
}

package app.duet.mobile.sources.vk

import android.webkit.CookieManager

internal const val VK_LOGIN_PAGE = "https://m.vk.ru/login"

private val VK_PAGE = Regex("^https://(m\\.)?vk\\.(com|ru)/")
private val VK_STILL_SIGNING_IN = Regex("/login|/join|/auth|id\\.vk\\.(com|ru)|login\\.vk\\.(com|ru)")

private val VK_RU_COOKIE_URLS = listOf("https://login.vk.ru/", "https://vk.ru/", "https://m.vk.ru/")
private val VK_COM_COOKIE_URLS = listOf("https://login.vk.com/", "https://vk.com/", "https://m.vk.com/")

/**
 * A page only a signed-in visit reaches: VK has left its login and sign-up
 * pages. The window watches every navigation for one.
 */
internal fun vkSignedIn(url: String): Boolean =
    VK_PAGE.containsMatchIn(url) && !VK_STILL_SIGNING_IN.containsMatchIn(url)

internal class VkCookies(val p: String, val remixsid: String)

internal fun parseCookieHeader(header: String?): Map<String, String> =
    header.orEmpty().split(';')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .associate { it.substringBefore('=').trim() to it.substringAfter('=', "").trim() }

/**
 * Pull `p` (kept on `login.vk.*`) and `remixsid` (kept on `vk.*` / `m.vk.*`)
 * across VK's subdomains. Prefers a pair from `.ru`, then `.com`, then mixed.
 */
internal fun extractVkCookies(readCookie: (String) -> String?): VkCookies? {
    fun findIn(urls: List<String>): VkCookies? {
        var p: String? = null
        var remixsid: String? = null
        for (url in urls) {
            val jar = parseCookieHeader(readCookie(url))
            if (p == null) p = jar["p"]?.takeIf { it.isNotEmpty() }
            if (remixsid == null) remixsid = jar["remixsid"]?.takeIf { it.isNotEmpty() }
            if (p != null && remixsid != null) return VkCookies(p, remixsid)
        }
        return null
    }
    return findIn(VK_RU_COOKIE_URLS)
        ?: findIn(VK_COM_COOKIE_URLS)
        ?: findIn(VK_RU_COOKIE_URLS + VK_COM_COOKIE_URLS)
}

/** Diagnostic presence flags only (never exposes cookie values): (hasP, hasRemixsid). */
internal fun vkCookiePresence(readCookie: (String) -> String?): Pair<Boolean, Boolean> {
    var hasP = false
    var hasSid = false
    for (url in VK_RU_COOKIE_URLS + VK_COM_COOKIE_URLS) {
        val jar = parseCookieHeader(readCookie(url))
        if (!jar["p"].isNullOrEmpty()) hasP = true
        if (!jar["remixsid"].isNullOrEmpty()) hasSid = true
    }
    return hasP to hasSid
}

/**
 * The session cookies of the VK web login, from the jar every WebView of the
 * app shares. Null until both are there: the login has not finished yet.
 */
internal fun getAuthCookies(): VkCookies? {
    val manager = CookieManager.getInstance()
    return extractVkCookies(manager::getCookie)
}

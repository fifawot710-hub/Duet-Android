package app.duet.mobile.sources.yandex

import java.net.URLDecoder

/**
 * Sign-in for Яндекс.Музыка.
 *
 * The user authenticates on Yandex's own OAuth page — we never see the
 * password. What comes back is an OAuth access token, which the Music API
 * accepts directly.
 *
 * The client id is the Yandex Music application's own. Yandex does not expose
 * music scopes to third-party applications, so there is no id we could register
 * that would work instead.
 *
 * The window itself is `SignInPage`: the token arrives in the URL fragment of a
 * redirect, and every navigation of the page is inspected for it, because which
 * URL Yandex redirects to is not contractual.
 */
private const val CLIENT_ID = "23cabbbdc6cd418abb4b39c32c41195d"
internal val YANDEX_AUTHORIZE_URL = "https://oauth.yandex.ru/authorize?response_type=token&client_id=$CLIENT_ID"

/** Pull `access_token` out of a URL fragment or query string. */
internal fun extractToken(url: String): String? =
    Regex("[#&?]access_token=([^&]+)").find(url)?.groupValues?.get(1)?.let { encoded ->
        // decodeURIComponent: `+` is a plus, not a space.
        runCatching { URLDecoder.decode(encoded.replace("+", "%2B"), "UTF-8") }.getOrDefault(encoded)
    }

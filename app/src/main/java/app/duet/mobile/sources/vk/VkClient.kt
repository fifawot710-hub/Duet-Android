package app.duet.mobile.sources.vk

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.core.Source
import app.duet.mobile.core.encodeForm
import app.duet.mobile.core.http
import app.duet.mobile.core.text
import app.duet.mobile.sources.SessionExpiredError
import java.io.IOException
import org.json.JSONException
import org.json.JSONObject

/**
 * The part of the VK audio client the sources use. A web session — the `p`
 * and `remixsid` cookies — is swapped for a short-lived token at
 * `login.vk.ru/?act=web_token`, and subsequent requests keep credentials in
 * the POST body, not the URL.
 *
 * Web tokens are IP-bound by VK: switching VPN or Wi-Fi/mobile data causes
 * `api.vk.ru` to return error code 5 even though the cookies are still valid.
 * We force-refresh the web token once and retry before declaring the session expired.
 */
internal class VkClient(
    val p: String,
    val remixsid: String,
    private val send: (url: String, method: String, headers: Map<String, String>, body: String?) -> Pair<Int, String> = ::http,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
    private val parseToken: (String) -> TokenReply = ::defaultParseToken,
    private val parseApi: (String, String) -> ApiOutcome = ::defaultParseApi
) {
    private val id = "6287487"
    private val version = "5.282"
    private val userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"
    private val authCookie = "p=$p; remixsid=$remixsid"
    private val refreshLock = Any()

    /** The token and the second it expires at; negative until the first swap, so the first call always swaps. */
    @Volatile private var token = "" to -1L
    @Volatile private var lastRefreshError: String? = null
    @Volatile private var lastRefreshExpired: Boolean = false

    internal sealed class TokenReply {
        class Granted(val accessToken: String, val expires: Long) : TokenReply()
        class Rejected(val info: String, val expired: Boolean) : TokenReply()
    }

    internal sealed class ApiOutcome {
        class Ok(val data: JSONObject) : ApiOutcome()
        class AuthRejected(val reason: String) : ApiOutcome()
    }

    /** Call a VK method and hand back the answer; retries once with a fresh web token on IP/token rejection. */
    fun request(method: String, params: String = ""): JSONObject {
        val (initialToken, refreshedOnStart) = acquireToken(force = false, staleToken = null)
        when (val first = callApi(method, params, initialToken)) {
            is ApiOutcome.Ok -> return first.data
            is ApiOutcome.AuthRejected -> {
                if (refreshedOnStart) throw SessionExpiredError(Source.VK)
                val (freshToken, _) = acquireToken(force = true, staleToken = initialToken)
                return when (val retry = callApi(method, params, freshToken)) {
                    is ApiOutcome.Ok -> retry.data
                    is ApiOutcome.AuthRejected -> throw SessionExpiredError(Source.VK)
                }
            }
        }
    }

    private fun callApi(method: String, params: String, accessToken: String): ApiOutcome {
        val query = encodeForm("v" to version, "lang" to "ru", "client_id" to id)
        val form = encodeForm("access_token" to accessToken)
        val (status, text) = send(
            "https://api.vk.ru/method/$method?$query", "POST",
            mapOf("content-type" to "application/x-www-form-urlencoded", "user-agent" to userAgent),
            if (params.isEmpty()) form else "$params&$form"
        )
        if (status == 401 || status == 403) return ApiOutcome.AuthRejected("VK HTTP $status")
        if (status !in 200..299) throw IOException("VK HTTP $status")
        return parseApi(method, text)
    }

    /** Returns (accessToken, didRefreshNow). Serialized so parallel pages do not stampede login.vk.ru. */
    private fun acquireToken(force: Boolean, staleToken: String?): Pair<String, Boolean> = synchronized(refreshLock) {
        val now = nowSeconds()
        val current = token
        val freshEnough = current.first.isNotEmpty() && current.second - now >= REFRESH_AHEAD
        if (!force && freshEnough) return@synchronized current.first to false
        if (force && freshEnough && staleToken != null && current.first != staleToken) {
            // Another concurrent request already replaced the IP-bound token.
            return@synchronized current.first to true
        }
        if (force) token = "" to -1L
        refreshLocked()
        val updated = token.first
        if (updated.isEmpty()) {
            if (lastRefreshExpired) throw SessionExpiredError(Source.VK)
            throw IOException(lastRefreshError ?: appText(R.string.msg_vk_couldn_t_get_web_token))
        }
        updated to true
    }

    /**
     * Swap the cookies for a fresh token. Distinguishes explicit session refusal
     * from transient network or server errors.
     */
    private fun refreshLocked() {
        try {
            val (status, text) = send(
                "https://login.vk.ru/?act=web_token", "POST",
                mapOf(
                    "user-agent" to userAgent,
                    "content-type" to "application/x-www-form-urlencoded",
                    "origin" to "https://vk.ru",
                    "referer" to "https://vk.ru/",
                    "cookie" to authCookie
                ),
                encodeForm("version" to "1", "app_id" to id)
            )
            if (status == 401 || status == 403) {
                lastRefreshExpired = true
                lastRefreshError = appText(R.string.msg_vk_session_expired)
                return
            }
            if (status !in 200..299) {
                lastRefreshExpired = false
                throw IOException("VK web_token HTTP $status")
            }
            when (val reply = parseToken(text)) {
                is TokenReply.Granted -> {
                    if (reply.accessToken.isEmpty()) throw IOException(appText(R.string.msg_vk_didn_t_return_an_access))
                    token = reply.accessToken to reply.expires
                    lastRefreshError = null
                    lastRefreshExpired = false
                }
                is TokenReply.Rejected -> {
                    lastRefreshExpired = reply.expired
                    lastRefreshError = appText(R.string.msg_vk_didn_t_issue_a_token, reply.info.ifEmpty { appText(R.string.msg_session_error) })
                }
            }
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: Exception) {
            lastRefreshExpired = false
            lastRefreshError = appText(R.string.msg_vk_couldn_t_refresh_session)
        }
    }

    private companion object {
        /** Seconds before expiry at which a token is swapped rather than used. */
        const val REFRESH_AHEAD = 600L

        fun defaultParseToken(text: String): TokenReply {
            val data = JSONObject(text)
            if (data.text("type") == "error") {
                val info = data.text("error_info").ifEmpty { data.text("error_description") }
                val lower = info.lowercase()
                val expired = lower.contains("unauthorized") ||
                    lower.contains("auth") ||
                    lower.contains("session") ||
                    lower.contains("cookie") ||
                    lower.contains("token")
                return TokenReply.Rejected(info, expired)
            }
            val granted = data.getJSONObject("data")
            return TokenReply.Granted(granted.text("access_token"), granted.optLong("expires"))
        }

        fun defaultParseApi(method: String, text: String): ApiOutcome {
            val data = try {
                JSONObject(text)
            } catch (e: JSONException) {
                throw IOException("Failed to request $method", e)
            }
            if (data.has("error")) {
                val err = data.optJSONObject("error")
                val code = err?.optInt("error_code", -1) ?: -1
                val msg = err?.text("error_msg")?.ifEmpty { null } ?: "Failed to request $method"
                if (code == 5) return ApiOutcome.AuthRejected(msg)
                throw IOException(msg)
            }
            return ApiOutcome.Ok(data)
        }
    }
}

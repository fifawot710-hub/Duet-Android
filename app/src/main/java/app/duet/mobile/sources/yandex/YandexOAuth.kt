package app.duet.mobile.sources.yandex

import app.duet.mobile.appText
import app.duet.mobile.R

import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

// Public identifier of this Duet registration, not a client secret.
private const val CLIENT_ID = "a5b1294df056438dab5613382fc36d86"
private val base64Url = Base64.getUrlEncoder().withoutPadding()

private fun form(vararg fields: Pair<String, String>) = fields.joinToString("&") { (k,v) ->
    k + "=" + URLEncoder.encode(v, "UTF-8")
}

internal fun challenge(verifier: String): String =
    base64Url.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

/** A fresh instance for each browser launch. Never saved to disk or placed into UI state. */
internal class YandexOAuth(val withMajor: Boolean = false) {
    private val rights = if (withMajor) listOf(MUSIC, MAJOR) else listOf(MUSIC)
    val mode = if (withMajor) appText(R.string.msg_music_major) else appText(R.string.msg_music)
    private val verifier = base64Url.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })
    val url = "https://oauth.yandex.ru/authorize?" + form(
        "response_type" to "code", "client_id" to CLIENT_ID,
        "redirect_uri" to "https://oauth.yandex.ru/verification_code",
        "scope" to rights.joinToString(" "), "force_confirm" to "yes",
        "code_challenge" to challenge(verifier), "code_challenge_method" to "S256"
    )

    fun scopeResult(scope: String?): String {
        // Yandex may omit scope when it granted all the requested rights.
        if (scope == null) return appText(R.string.msg_requested, mode)
        val issued = scope.trim().split(Regex("\\s+"))
        return when {
            MUSIC !in issued -> appText(R.string.msg_requested_missing_basic_permission, mode)
            withMajor && MAJOR !in issued -> appText(R.string.msg_requested_major_not_granted, mode)
            else -> appText(R.string.msg_permissions, mode)
        }
    }

    fun requestBody(code: String): String {
        require(validCode(code))
        return form("grant_type" to "authorization_code", "client_id" to CLIENT_ID,
            "code" to code, "code_verifier" to verifier)
    }

    companion object {
        private const val MUSIC = "music:api-public"
        private const val MAJOR = "music:major-public-api"
        fun validCode(value: String) = value.matches(Regex("[a-zA-Z0-9_-]{4,128}"))
    }
}

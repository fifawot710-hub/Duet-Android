package app.duet.mobile.sources.yandex

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.BuildConfig
import app.duet.mobile.security.storage
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import org.json.JSONObject

internal class YandexFailure(val status: Int, val hint: String = "") : IOException("Yandex request failed: $status")

// No account details or raw server text go to the UI or logs.
internal fun refusalHint(body: String): String {
    val root = runCatching { JSONObject(body) }.getOrNull() ?: return ""
    val error = root.optJSONObject("error") ?: root
    val name = error.optString("name", root.optString("error")).lowercase()
    val message = error.optString("message", root.optString("error_description")).lowercase()
    val reason = "$name $message"
    return when {
        "scope" in reason -> appText(R.string.msg_app_permissions)
        "invalid_token" in reason || "expired_token" in reason -> appText(R.string.msg_sign_in_key_rejected)
        "invalid_client" in reason || "unauthorized_client" in reason -> appText(R.string.msg_client_rejected)
        "subscription" in reason || "подписк" in reason -> appText(R.string.msg_subscription)
        "geo-block" in reason || "not available in your country" in reason -> appText(R.string.msg_region)
        "captcha" in reason -> appText(R.string.msg_yandex_verification)
        "permission" in reason -> appText(R.string.msg_permission_denied)
        name in setOf("forbidden","access-denied","access_denied","unauthorized","not-allowed",
            "not-found","invalid_grant","bad-request","not-authorized","access-control","unavailable") -> name
        else -> ""
    }
}

internal class LoginGrant(val token: String, val scopeResult: String)

internal object YandexHttp {
    fun exchange(attempt: YandexOAuth, code: String): LoginGrant {
        val result = request(URI("https://oauth.yandex.ru/token"), body = attempt.requestBody(code))
        val token = result.getString("access_token")
        require(token.isNotBlank() && token != "null" && token.all { it.code in 33..126 })
        val scope = if (result.isNull("scope")) null else result.optString("scope")
        return LoginGrant(token,attempt.scopeResult(scope))
    }

    fun signedIn(token: String): Boolean {
        val account = request(URI("https://api.music.yandex.net/account/status"), token)
            .getJSONObject("result").optJSONObject("account")
        return (account?.optLong("uid",0L) ?: 0L) > 0L
    }

    fun trackVisible(token: String): Boolean =
        request(URI("https://api.music.yandex.net/tracks/75049876"), token)
            .getJSONArray("result").optJSONObject(0)?.optString("id") == "75049876"

    fun offers(id: String, token: String?) : org.json.JSONArray {
        require(id.matches(Regex("[0-9]{1,18}")))
        return request(URI("https://api.music.yandex.net/tracks/$id/download-info"), token = token)
            .getJSONArray("result")
    }

    fun descriptor(uri: URI): JSONObject {
        require(uri.scheme == "https" && uri.host == "storage.mds.yandex.net" &&
            uri.port == -1 && uri.rawUserInfo == null && uri.rawFragment == null &&
            uri.rawPath.startsWith("/file-download-info/") && uri.rawQuery != null)
        return request(URI("$uri&format=json"))
    }

    // Only the fixed Music endpoints above ever receive the OAuth header.
    private fun request(uri: URI, token: String? = null, body: String? = null): JSONObject {
        val connection = uri.toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 8000
            connection.readTimeout = 10000
            connection.setRequestProperty("Accept","application/json")
            if (token != null) {
                require(uri.scheme == "https" && uri.host == "api.music.yandex.net")
                connection.setRequestProperty("Authorization","OAuth $token")
                connection.setRequestProperty("X-Yandex-Music-Client","DuetAndroid/${BuildConfig.VERSION_NAME}")
            }
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type","application/x-www-form-urlencoded")
                val bytes = body.toByteArray()
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            if (status != 200) {
                val hint = runCatching {
                    connection.errorStream?.bufferedReader()?.use { reader ->
                        val chars = CharArray(4096)
                        var count = 0
                        while (count < chars.size) {
                            val n = reader.read(chars,count,chars.size-count)
                            if (n <= 0) break
                            count += n
                        }
                        refusalHint(String(chars,0,count))
                    }
                }.getOrNull()
                throw YandexFailure(status,hint.orEmpty())
            }
            val bytes = ByteArray(65537)
            var size = 0
            connection.inputStream.use { stream ->
                while (size < bytes.size) {
                    val n = stream.read(bytes, size, bytes.size - size)
                    if (n < 0) break
                    size += n
                }
            }
            require(size < bytes.size)
            return JSONObject(String(bytes, 0, size, Charsets.UTF_8))
        } finally {
            connection.disconnect()
        }
    }
}

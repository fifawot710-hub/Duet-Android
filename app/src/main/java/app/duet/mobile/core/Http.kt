package app.duet.mobile.core

import app.duet.mobile.appText
import app.duet.mobile.R

import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

/** Do not forward player credentials to media hosts chosen by a remote response. */
internal fun sessionHeaders(url: String, headers: Map<String, String>): Map<String, String> {
    val uri = try {
        URI(url)
    } catch (_: java.net.URISyntaxException) {
        throw IllegalArgumentException("Invalid service address")
    }
    require(uri.scheme == "https" && uri.host != null && uri.rawUserInfo == null && uri.port in listOf(-1, 443))
    return headers.filterKeys { name ->
        when (name.lowercase()) {
            "authorization" -> uri.host.equals("api.music.yandex.net", ignoreCase = true)
            "cookie" -> uri.host.equals("login.vk.ru", ignoreCase = true)
            else -> true
        }
    }
}

/** Service API requests are never automatically replayed on another origin. */
internal fun http(
    url: String, method: String = "GET", headers: Map<String, String> = emptyMap(), body: String? = null
): Pair<Int, String> {
    val outgoing = sessionHeaders(url, headers)
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.requestMethod = method
        for ((name, value) in outgoing) connection.setRequestProperty(name, value)
        if (body != null) {
            connection.doOutput = true
            val bytes = body.toByteArray()
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
        }
        val status = connection.responseCode
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.use { it.readBounded(if (status in 200..299) 16 * 1024 * 1024 else 256 * 1024).toString(Charsets.UTF_8) }.orEmpty()
        return status to text
    } finally {
        connection.disconnect()
    }
}

/** `application/x-www-form-urlencoded`, the way URLSearchParams serialises it. */
internal fun encodeForm(vararg fields: Pair<String, String>): String =
    fields.joinToString("&") { (name, value) -> "$name=${URLEncoder.encode(value, "UTF-8")}" }

internal fun encodeForm(fields: Map<String, String>): String = encodeForm(*fields.toList().toTypedArray())

/** A field read as text; missing and null both read as empty, so a changed shape degrades instead of throwing. */
internal fun JSONObject.text(name: String): String = when (val value = opt(name)) {
    null, JSONObject.NULL -> ""
    else -> value.toString()
}

internal fun JSONArray?.orEmpty(): JSONArray = this ?: JSONArray()

/** The answer's `result` is an object where one is hoped for, whatever else came. */
internal fun Any?.asObject(): JSONObject = this as? JSONObject ?: JSONObject()

/** The answer's `result` as a list of rows; anything else a row may hold is skipped by `objects`. */
internal fun Any?.asArray(): JSONArray = this as? JSONArray ?: JSONArray()

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

/** Limit actual decoded bytes, including chunked responses with no advertised length. */
internal fun java.io.InputStream.readBounded(limit: Int, cancelled: () -> Boolean = { false }): ByteArray {
    val result = java.io.ByteArrayOutputStream(minOf(limit, 16384))
    val buf = ByteArray(16384)
    while (true) {
        if (cancelled()) throw kotlinx.coroutines.CancellationException()
        val n = read(buf)
        if (n < 0) return result.toByteArray()
        if (n > limit - result.size()) throw java.io.IOException(appText(R.string.msg_response_too_large))
        result.write(buf, 0, n)
    }
}

internal fun requireCompleteBody(expected: Long, actual: Long) {
    if (actual <= 0 || (expected >= 0 && expected != actual)) {
        throw java.io.IOException(appText(R.string.msg_file_size_doesn_t_match_the))
    }
}

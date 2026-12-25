package app.duet.mobile.sources.yandex

import app.duet.mobile.security.storage
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal enum class Offer { FULL, PREVIEW, OTHER, NONE }

internal object YandexMusic {
    // Process memory only. Never copy to preferences, metadata, logs, or the queue.
    @Volatile private var session: String? = null
    val connected get() = session != null
    fun disconnect() { session = null }
    fun enable(token: String) { session = token }

    private fun candidates(items: JSONArray, preview: Boolean): List<JSONObject> =
        (0 until items.length()).mapNotNull { items.optJSONObject(it) }.filter {
            it.opt("preview") == preview && it.optString("codec") == "mp3" &&
                it.optString("downloadInfoUrl").isNotBlank()
        }.sortedByDescending { it.optInt("bitrateInKbps") }

    fun classify(items: JSONArray): Offer = when {
        candidates(items,false).isNotEmpty() -> Offer.FULL
        (0 until items.length()).any { items.optJSONObject(it)?.opt("preview") == false } -> Offer.OTHER
        candidates(items,true).isNotEmpty() -> Offer.PREVIEW
        else -> Offer.NONE
    }

    fun url(id: String, preview: Boolean): String {
        val token = if (preview) null else session ?: throw IOException("Sign-in required")
        try {
            val available = YandexHttp.offers(id,token)
            val chosen = candidates(available,preview).firstOrNull() ?: throw IOException()
            val info = URI(chosen.getString("downloadInfoUrl"))
            val result = mediaUrl(YandexHttp.descriptor(info))
            if (!preview && session != token) throw IOException()
            return result
        } catch (_: Exception) {
            // HTTP and JSON errors can include the entire temporary URL.
            throw IOException("Yandex stream unavailable")
        }
    }

    private fun mediaUrl(info: JSONObject): String {
        val path = info.getString("path")
        val ts = info.getString("ts")
        val s = info.getString("s")
        val host = info.getString("host")
        require(host == "mds.storage.yandex.net" && path.matches(Regex("/rmusic/[a-zA-Z0-9._/-]+")) &&
            ".." !in path && ts.matches(Regex("[a-fA-F0-9]{1,32}")) && s.matches(Regex("[a-fA-F0-9]{64}")))
        // Format the descriptor issued by the server, as in Duet desktop / MarshalX download_info.py.
        val input = "XGRlBW9FXlekgbPrRHuSiA" + path.drop(1) + s
        val checksum = MessageDigest.getInstance("MD5").digest(input.toByteArray()).toHexString()
        return "https://$host/get-mp3/$checksum/$ts$path"
    }
}

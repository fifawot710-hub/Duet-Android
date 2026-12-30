package app.duet.mobile.core

import app.duet.mobile.appText
import app.duet.mobile.R

import java.net.URI

enum class Source(private val labelId: Int, val home: String, private vararg val sites: String) {
    YANDEX(R.string.msg_yandex, "https://music.yandex.ru/collection", "yandex.ru", "yandex.com", "ya.ru"),
    VK(R.string.msg_vk, "https://vk.ru/audio", "vk.com", "vk.ru"),
    LOCAL(R.string.msg_file, "");

    val label: String get() = appText(labelId)

    val isOnlineService: Boolean get() = this != LOCAL

    val players: List<String> get() = when (this) {
        YANDEX -> listOf("ru.yandex.music")
        VK -> listOf("re.sova.five", "com.vkontakte.android")
        LOCAL -> emptyList()
    }

    val login: String get() = when (this) {
        YANDEX -> "https://passport.yandex.ru/auth?retpath=https%3A%2F%2Fid.yandex.ru%2F"
        VK -> "https://m.vk.ru/login"
        LOCAL -> ""
    }

    val profile: String get() = when (this) {
        YANDEX -> "https://id.yandex.ru/"
        VK -> "https://m.vk.ru/feed"
        LOCAL -> ""
    }

    fun permits(url: String): Boolean = if (!isOnlineService) false else runCatching {
        val uri = URI(url)
        val host = uri.host?.lowercase() ?: return false
        uri.scheme == "https" && uri.port in listOf(-1, 443) && uri.rawUserInfo == null &&
            sites.any { host == it || host.endsWith(".$it") }
    }.getOrDefault(false)

    fun trackLink(id: String): String = when (this) {
        YANDEX -> {
            require(Regex("[0-9]+").matches(id))
            "https://music.yandex.ru/track/$id"
        }
        VK -> {
            require(Regex("-?[0-9]+_[0-9]+").matches(id))
            "https://vk.com/audio$id"
        }
        LOCAL -> {
            require(id.isNotBlank())
            "local:$id"
        }
    }

    companion object {
        val ONLINE_SERVICES: List<Source> = listOf(YANDEX, VK)
    }
}

// Never pass a dynamic URL, error text or a user's subdomain to the log.
internal fun siteGroup(host: String?) = when (host?.lowercase()) {
    "vk.com", "m.vk.com", "vk.ru", "m.vk.ru" -> "vk"
    "id.vk.com", "id.vk.ru", "login.vk.com", "login.vk.ru" -> "vk-id"
    "st.vk.com", "st.vk.ru" -> "vk-static"
    "id.yandex.ru", "passport.yandex.ru" -> "ya-id"
    "music.yandex.ru" -> "ya-music"
    "yastatic.net", "yastatic-net.ru" -> "ya-static"
    else -> "other"
}

internal fun networkIssue(description: String) = when {
    "ERR_ABORTED" in description -> "cancel"
    "ERR_BLOCKED" in description -> "blocked"
    "ERR_NAME_NOT_RESOLVED" in description -> "dns"
    "ERR_CONNECTION_RESET" in description -> "reset"
    "ERR_CONNECTION_CLOSED" in description -> "closed"
    "ERR_TIMED_OUT" in description -> "timeout"
    "ERR_FAILED" in description -> "failed"
    else -> "unknown"
}

data class Track(
    val source: Source, val id: String, val title: String, val artist: String, val duration: Long,
    val albumId: String? = null, val available: Boolean = true, val coverUrl: String? = null,
    val localUri: String? = null
) {
    val key = source.name + ":" + id
    val link = source.trackLink(id)
    // On Yandex Music 2026.12.2 play=true starts track 1 of the album even
    // when the link highlights another track. Leave confirmation to the user.
    val playerLink: String get() = when {
        source == Source.LOCAL -> localUri ?: link
        source == Source.VK -> link
        albumId != null && albumId.matches(Regex("[1-9][0-9]*")) ->
            "https://music.yandex.ru/album/$albumId/track/$id"
        else -> link
    }
    val terms = normalize("$artist $title")
    val yandexQuery: String? get() =
        if (source != Source.YANDEX || title.isBlank()) null
        else "$artist $title".trim().replace(Regex("\\s+")," ")
}

fun normalize(text: String) = text.lowercase().replace('ё', 'е').trim()

fun <T> weave(first: List<T>, second: List<T>): List<T> = buildList(first.size + second.size) {
    for (i in 0 until maxOf(first.size, second.size)) {
        if (i < first.size) add(first[i])
        if (i < second.size) add(second[i])
    }
}

fun List<Track>.matching(source: Source?, query: String): List<Track> {
    val words = normalize(query).split(Regex("\\s+")).filter(String::isNotBlank)
    if (source == null && words.isEmpty()) return this
    return filter { t -> (source == null || t.source == source) && words.all { it in t.terms } }
}

fun clock(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return "${seconds / 60}:" + (seconds % 60).toString().padStart(2, '0')
}

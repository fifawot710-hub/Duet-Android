package app.duet.mobile.core

import app.duet.mobile.appText
import app.duet.mobile.R

internal data class PlaylistItem(
    val source: Source,
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val trackCount: Int = 0,
    val coverUrl: String? = null,
    val isLocalDuetPlaylist: Boolean = false
) {
    val key: String get() = if (isLocalDuetPlaylist) "DUET:pl:$id" else "${source.name}:pl:$id"
}

internal data class AlbumItem(
    val source: Source,
    val id: String,
    val title: String,
    val artist: String,
    val year: Int? = null,
    val coverUrl: String? = null
) {
    val key: String get() = "${source.name}:alb:$id"
}

internal data class ArtistItem(
    val source: Source,
    val id: String,
    val name: String,
    val coverUrl: String? = null
) {
    val key: String get() = "${source.name}:art:$id"
}

internal data class GlobalSearchResult(
    val tracks: List<Track> = emptyList(),
    val playlists: List<PlaylistItem> = emptyList(),
    val albums: List<AlbumItem> = emptyList(),
    val artists: List<ArtistItem> = emptyList(),
    val errors: Map<Source, String> = emptyMap()
) {
    val isEmpty: Boolean
        get() = tracks.isEmpty() && playlists.isEmpty() && albums.isEmpty() && artists.isEmpty()
}

internal enum class SearchCategory(private val labelId: Int) {
    ALL(R.string.msg_all_578),
    TRACKS(R.string.msg_tracks),
    PLAYLISTS(R.string.msg_playlists),
    ALBUMS(R.string.msg_albums),
    ARTISTS(R.string.msg_artists);

    val label: String get() = appText(labelId)
}

internal fun GlobalSearchResult.filteredByService(service: Source?): GlobalSearchResult {
    if (service == null) return this
    return GlobalSearchResult(
        tracks = tracks.filter { it.source == service },
        playlists = playlists.filter { it.source == service },
        albums = albums.filter { it.source == service },
        artists = artists.filter { it.source == service },
        errors = errors.filterKeys { it == service }
    )
}

internal sealed class CollectionDetail {
    data class Playlist(val item: PlaylistItem) : CollectionDetail()
    data class Album(val item: AlbumItem) : CollectionDetail()
    data class Artist(val item: ArtistItem) : CollectionDetail()

    val source: Source
        get() = when (this) {
            is Playlist -> item.source
            is Album -> item.source
            is Artist -> item.source
        }

    val title: String
        get() = when (this) {
            is Playlist -> item.title
            is Album -> item.title
            is Artist -> item.name
        }

    val coverUrl: String?
        get() = when (this) {
            is Playlist -> item.coverUrl
            is Album -> item.coverUrl
            is Artist -> item.coverUrl
        }
}

internal enum class WaveMode(private val labelId: Int) {
    ALL(R.string.msg_combined),
    YANDEX(R.string.msg_yandex),
    VK(R.string.msg_vk);

    val label: String get() = appText(labelId)

    fun services(connected: Set<Source>): List<Source> = when (this) {
        ALL -> listOf(Source.YANDEX, Source.VK).filter { it in connected }
        YANDEX -> if (Source.YANDEX in connected) listOf(Source.YANDEX) else emptyList()
        VK -> if (Source.VK in connected) listOf(Source.VK) else emptyList()
    }

    companion object {
        fun fromName(raw: String?): WaveMode = entries.firstOrNull { it.name == raw } ?: ALL
    }
}

internal data class WaveChoiceOption(val id: String, private val labelId: Int?) {
    val label: String get() = labelId?.let { appText(it) } ?: id
}

internal data class WaveTuningGroup(
    val key: String,
    private val labelId: Int,
    val choices: List<WaveChoiceOption>
) {
    val label: String get() = appText(labelId)
}

internal data class WaveTuning(
    val values: Map<String, String>,
    val groups: List<WaveTuningGroup>
)

internal enum class WaveFeedbackEvent(val wire: String) {
    RADIO_STARTED("radioStarted"),
    TRACK_STARTED("trackStarted"),
    TRACK_FINISHED("trackFinished"),
    SKIP("skip"),
    LIKE("like"),
    DISLIKE("dislike")
}

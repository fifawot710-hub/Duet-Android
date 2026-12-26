package app.duet.mobile.ui

import androidx.compose.runtime.saveable.listSaver
import app.duet.mobile.core.AlbumItem
import app.duet.mobile.core.ArtistItem
import app.duet.mobile.core.CollectionDetail
import app.duet.mobile.core.PlaylistItem
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track

// Save just one navigation target, never the collection, file locations or remote URLs.
internal fun CollectionDetail.toRoute(): List<String> = when (this) {
    is CollectionDetail.Playlist -> listOf("playlist", source.name, item.id, title, item.subtitle.orEmpty(),
        item.trackCount.toString(), item.isLocalDuetPlaylist.toString())
    is CollectionDetail.Artist -> listOf("artist", source.name, item.id, title)
    is CollectionDetail.Album -> listOf("album", source.name, item.id, title, item.artist, item.year?.toString().orEmpty())
}

internal fun restoreRoute(fields: List<String>): CollectionDetail? = runCatching {
    val source = Source.valueOf(fields[1])
    val id = fields[2]
    val title = fields[3]
    when (fields[0]) {
        "playlist" -> CollectionDetail.Playlist(PlaylistItem(source, id, title, fields[4].ifEmpty { null },
            fields[5].toInt(), isLocalDuetPlaylist = fields[6].toBooleanStrict()))
        "artist" -> CollectionDetail.Artist(ArtistItem(source, id, title))
        "album" -> CollectionDetail.Album(AlbumItem(source, id, title, fields[4], fields[5].toIntOrNull()))
        else -> null
    }
}.getOrNull()

internal val detailSaver = listSaver<CollectionDetail?, String>(
    save = { it?.toRoute().orEmpty() }, restore = ::restoreRoute
)

internal val pickerSaver = listSaver<Track?, String>(
    save = { track -> track?.run {
        listOf(source.name, id, title, artist, duration.toString(), albumId.orEmpty(), available.toString())
    }.orEmpty() },
    restore = { fields ->
        runCatching { Track(Source.valueOf(fields[0]), fields[1], fields[2], fields[3], fields[4].toLong(),
            fields[5].ifEmpty { null }, fields[6].toBooleanStrict()) }.getOrNull()
    }
)

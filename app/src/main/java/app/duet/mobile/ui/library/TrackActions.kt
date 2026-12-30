package app.duet.mobile.ui.library

import app.duet.mobile.appText
import app.duet.mobile.R

import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.net.toUri
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track

// A plain search query works reliably in Yandex Music; structured artist/title extras only opened results.
internal fun Track.yandexPlayIntent(): Intent? = yandexQuery?.let { query ->
    Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
        .setPackage(Source.YANDEX.players.single())
        .putExtra(SearchManager.QUERY,query)
}

internal fun Context.openTrack(track: Track) {
    if (!track.source.isOnlineService) return
    val intent = Intent(Intent.ACTION_VIEW, track.playerLink.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
    for (app in track.source.players) {
        try {
            startActivity(intent.setPackage(app))
            return
        } catch (_: ActivityNotFoundException) {
            continue
        } catch (_: SecurityException) {
            continue
        }
    }
    Toast.makeText(this, appText(R.string.msg_no_app_can_open_this_link), Toast.LENGTH_SHORT).show()
}

internal fun Context.shareTrack(track: Track) {
    val label = listOfNotNull(
        track.artist.trim().ifEmpty { null },
        track.title.trim().ifEmpty { null }
    ).joinToString(" — ").ifEmpty { appText(R.string.msg_track_from_duet) }

    val sendIntent = if (track.source == Source.LOCAL && !track.localUri.isNullOrBlank()) {
        Intent(Intent.ACTION_SEND).apply {
            type = "audio/*"
            putExtra(Intent.EXTRA_STREAM, track.localUri.toUri())
            putExtra(Intent.EXTRA_TEXT, label)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } else {
        val body = if (track.source.isOnlineService) "$label\n${track.playerLink}" else label
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, label)
            putExtra(Intent.EXTRA_TEXT, body)
        }
    }
    runCatching {
        startActivity(Intent.createChooser(sendIntent, appText(R.string.msg_share_track)))
    }.onFailure {
        Toast.makeText(this, appText(R.string.msg_couldn_t_open_the_share_menu), Toast.LENGTH_SHORT).show()
    }
}

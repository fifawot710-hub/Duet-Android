package app.duet.mobile.ui.library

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
    val intent = Intent(Intent.ACTION_VIEW,track.playerLink.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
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
    Toast.makeText(this,"Нет приложения для этой ссылки",Toast.LENGTH_SHORT).show()
}

package app.duet.mobile.security

import android.webkit.CookieManager
import android.webkit.WebStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Only the WebView store owned by this app. An empty jar returns false, not an error. */
internal suspend fun clearEmbeddedSession() {
    val jar = CookieManager.getInstance()
    val completed = CompletableDeferred<Unit>()
    jar.removeAllCookies { completed.complete(Unit) }
    if (withTimeoutOrNull(10_000) { completed.await() } == null) throw StorageFailure()
    WebStorage.getInstance().deleteAllData()
    withContext(Dispatchers.IO) { jar.flush() }
    if (jar.hasCookies()) throw StorageFailure()
}

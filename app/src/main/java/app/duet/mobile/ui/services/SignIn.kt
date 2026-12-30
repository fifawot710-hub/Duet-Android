package app.duet.mobile.ui.services

import app.duet.mobile.appText
import app.duet.mobile.R

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.util.Log
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import app.duet.mobile.BuildConfig
import app.duet.mobile.core.Source
import app.duet.mobile.core.siteGroup
import app.duet.mobile.sources.SignIn
import app.duet.mobile.sources.SignedIn
import app.duet.mobile.sources.vk.VK_LOGIN_PAGE
import app.duet.mobile.sources.vk.getAuthCookies
import app.duet.mobile.sources.vk.vkSignedIn
import app.duet.mobile.sources.yandex.YANDEX_AUTHORIZE_URL
import app.duet.mobile.sources.yandex.extractToken
import java.io.IOException

private val REFUSED = Regex("[?#&]error=")
private val WEB_SCHEMES = setOf("https", "about", "blob", "data")

/**
 * The service's own sign-in window — the counterpart of the desktop app's
 * BrowserWindow, which is why the token can be taken off the redirect: an
 * external browser would never hand it back.
 *
 * There is no bridge into the app and nothing is read off the page but the
 * answer the sign-in waits for: Yandex's `access_token`, VK's session cookies.
 */
@Composable
internal fun SignInPage(signIn: SignIn, close: () -> Unit) {
    val window = requireNotNull(LocalActivity.current).window
    val startPage = if (signIn.service == Source.YANDEX) YANDEX_AUTHORIZE_URL else VK_LOGIN_PAGE
    var host by remember { mutableStateOf(startPage.toUri().host.orEmpty()) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var browser by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    fun settle(result: SignedIn?) {
        if (signIn.done.complete(result)) close()
    }

    fun refuse(message: String) {
        if (signIn.done.completeExceptionally(IOException(message))) close()
    }

    // Only the chosen service can complete its own sign-in.
    val inspect = remember(signIn) {
        { url: String ->
            if (signIn.service.permits(url) && !signIn.done.isCompleted) when (signIn.service) {
                Source.YANDEX -> {
                    extractToken(url)?.let { settle(SignedIn.Token(it)) }
                    if (REFUSED.containsMatchIn(url)) refuse(appText(R.string.msg_yandex_rejected_sign_in))
                }
                Source.VK -> if (vkSignedIn(url)) {
                    getAuthCookies()?.let { settle(SignedIn.Cookies(it)) }
                }
                Source.LOCAL -> Unit
            }
            Unit
        }
    }

    BackHandler {
        val view = browser
        if (view != null && view.canGoBack()) view.goBack() else settle(null)
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { settle(null) }) { Icon(Icons.Default.Close, appText(R.string.msg_close)) }
            Text(host, Modifier.weight(1f), maxLines = 1)
            IconButton(onClick = { error = null; browser?.loadUrl(startPage) }) {
                Icon(Icons.Default.Refresh, appText(R.string.msg_back_to_start_page))
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let { Text(it, Modifier.padding(12.dp)) }
        AndroidView(
            factory = { context ->
                FrameLayout(context).also { frame ->
                    val web = WebView(context)
                    frame.addView(
                        web,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                        )
                    )
                    browser = web
                    web.openSignIn(
                        service = signIn.service,
                        page = startPage,
                        inspect = inspect,
                        loading = { url, inProgress ->
                            host = url.toUri().host.orEmpty()
                            busy = inProgress
                            if (inProgress) error = null
                        },
                        onError = { message ->
                            busy = false
                            error = message
                        }
                    )
                }
            },
            modifier = Modifier.fillMaxWidth().weight(1f),
            onRelease = { frame ->
                browser = null
                val web = frame.getChildAt(0) as? WebView
                frame.removeAllViews()
                web?.stopLoading()
                web?.clearHistory()
                web?.clearCache(true)
                web?.destroy()
                if (signIn.done.isCompleted) signIn.released.complete(Unit)
            }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun WebView.openSignIn(
    service: Source,
    page: String,
    inspect: (String) -> Unit,
    loading: (String, Boolean) -> Unit,
    onError: (String) -> Unit
) {
    fun mark(event: String) {
        if (BuildConfig.DEBUG) Log.i("DuetSignIn", "$service $event")
    }
    val cookies = CookieManager.getInstance()
    cookies.setAcceptCookie(true)
    // The service's own pages decide what cookies they need; the desktop window sets no limit either.
    cookies.setAcceptThirdPartyCookies(this, true)
    settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        cacheMode = WebSettings.LOAD_NO_CACHE
        allowFileAccess = false
        allowContentAccess = false
        useWideViewPort = true
        loadWithOverviewMode = true
        builtInZoomControls = true
        displayZoomControls = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    }
    var scriptErrors = 0
    webChromeClient = object : WebChromeClient() {
        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
            if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR && ++scriptErrors <= 3) {
                mark("script-error")
            }
            return true
        }
    }
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val scheme = request.url.scheme
            if (!request.isForMainFrame) return scheme !in WEB_SCHEMES
            val url = request.url.toString()
            if (!service.permits(url)) {
                onError(appText(R.string.msg_links_outside_the_service_are_blocked))
                return true
            }
            inspect(url)
            return false
        }
        override fun onPageStarted(view: WebView, url: String, icon: Bitmap?) {
            if (!service.permits(url)) {
                view.stopLoading()
                onError(appText(R.string.msg_this_url_doesn_t_belong_to))
                return
            }
            loading(url, true)
            mark("started " + siteGroup(url.toUri().host))
            inspect(url)
        }
        override fun onPageCommitVisible(view: WebView, url: String) {
            mark("committed " + siteGroup(url.toUri().host))
        }
        // Fragment-only changes fire neither of the two above.
        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) = inspect(url)
        override fun onPageFinished(view: WebView, url: String) {
            loading(url, false)
            mark("finished " + siteGroup(url.toUri().host))
            inspect(url)
        }
        override fun onReceivedError(view: WebView, request: WebResourceRequest, failure: WebResourceError) {
            if (request.isForMainFrame) {
                mark("network-${failure.errorCode}")
                onError(appText(R.string.msg_loading_error, failure.errorCode))
            }
        }
        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame && response.statusCode >= 400) {
                mark("http-${response.statusCode}")
                onError(appText(R.string.msg_site_response, response.statusCode))
            }
        }
    }
    loadUrl(page)
}

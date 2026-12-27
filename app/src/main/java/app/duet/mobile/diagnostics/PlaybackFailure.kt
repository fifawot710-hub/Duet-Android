package app.duet.mobile.diagnostics

import androidx.media3.datasource.HttpDataSource
import app.duet.mobile.core.StreamFailure
import app.duet.mobile.sources.SessionExpiredError
import java.net.*
import javax.net.ssl.SSLException
import org.json.JSONException

/** Only fixed labels and numeric HTTP statuses. Never log exception messages or data specs. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun playbackFailureDetail(error: Throwable): String {
    val causes = generateSequence(error) { it.cause }.take(12).toList()
    val step = causes.filterIsInstance<StreamFailure>().lastOrNull()
    val auth = causes.filterIsInstance<SessionExpiredError>().firstOrNull()
    val http = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
    val status = (http?.responseCode ?: auth?.status ?: step?.status)?.takeIf { it in 100..599 }
    val stage = when {
        auth != null -> "SESSION"
        causes.any { it is HttpDataSource.HttpDataSourceException } -> "MEDIA"
        else -> step?.stage?.name ?: "PLAYER"
    }
    val reason = when {
        status != null -> "HTTP_$status"
        auth != null -> "NO_SESSION"
        causes.any { it is UnknownHostException } -> "DNS"
        causes.any { it is SocketTimeoutException } -> "TIMEOUT"
        causes.any { it is SSLException } -> "TLS"
        causes.any { it is ConnectException } -> "CONNECT"
        causes.any { it is SocketException } -> "SOCKET"
        causes.any { it is JSONException } -> "BAD_JSON"
        causes.any { it is IllegalArgumentException || it is MalformedURLException } -> "INVALID_INPUT"
        causes.any { it is java.io.EOFException } -> "EOF"
        else -> step?.reason?.name ?: "OTHER"
    }
    return "stage=$stage cause=$reason"
}

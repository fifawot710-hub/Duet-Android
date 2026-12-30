package app.duet.mobile.core

import app.duet.mobile.appText
import app.duet.mobile.R

import java.io.IOException
import java.util.concurrent.CancellationException

internal enum class StreamStage { INFO, DESCRIPTOR, PREPARE }
internal enum class StreamReason {
    EMPTY, NO_FORMAT, RESPONSE, HTTP,
    HOST_MISSING, HOST_INVALID, HOST_DOMAIN, PATH_MISSING, PATH_INVALID,
    TS_MISSING, TS_FORMAT, S_MISSING
}

internal class StreamFailure(
    val stage: StreamStage,
    message: String,
    val reason: StreamReason? = null,
    val status: Int? = null,
    cause: Throwable? = null
) : IOException(message, cause)

internal inline fun <T> streamStep(stage: StreamStage, block: () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: StreamFailure) {
    throw e
} catch (e: app.duet.mobile.sources.SessionExpiredError) {
    throw e
} catch (e: Exception) {
    throw StreamFailure(stage, appText(R.string.msg_couldn_t_prepare_audio), cause = e)
}

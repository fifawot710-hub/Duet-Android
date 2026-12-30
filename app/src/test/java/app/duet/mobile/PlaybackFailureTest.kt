package app.duet.mobile

import app.duet.mobile.core.*
import app.duet.mobile.diagnostics.playbackFailureDetail
import app.duet.mobile.sources.SessionExpiredError
import app.duet.mobile.sources.yandex.jsonDescriptorUrl
import app.duet.mobile.sources.yandex.validMediaDescriptor
import app.duet.mobile.sources.yandex.mediaDescriptorIssue
import java.io.IOException
import java.net.UnknownHostException
import java.net.SocketTimeoutException
import org.junit.Assert.*
import org.junit.Test

class PlaybackFailureTest : app.duet.mobile.LocalizedTest() {
    @Test fun descriptorAcceptsAsciiHexTimestampsOnly() {
        fun accepts(ts: String) = validMediaDescriptor("cache.yandex.net", "/path", ts)
        for (ts in listOf("0", "1234", "12ab", "12AB", "00aB9", "f".repeat(32))) {
            assertTrue(ts, accepts(ts))
        }
        for (ts in listOf("", "f".repeat(33), "0x12", "12g", "12/", "12?", "12#",
            "12 ", "12\n", "аб", "１２", "%2f")) {
            assertFalse(ts, accepts(ts))
        }
    }

    @Test fun descriptorFailuresReportOnlyFieldCategories() {
        fun issue(host: String = "cache.yandex.net", path: String = "/path", ts: String = "00Ab", s: String = "test") =
            mediaDescriptorIssue(host, path, ts, s)
        assertNull(issue())
        assertEquals(StreamReason.HOST_MISSING, issue(host = ""))
        assertEquals(StreamReason.HOST_DOMAIN, issue(host = "cache.yandex.net.invalid"))
        assertEquals(StreamReason.HOST_INVALID, issue(host = "other@cache.yandex.net"))
        assertEquals(StreamReason.PATH_MISSING, issue(path = ""))
        for (path in listOf("//other", "/test?x", "/test#x", "/%2e%2e/path", "/bad path")) {
            assertEquals(StreamReason.PATH_INVALID, issue(path = path))
        }
        assertEquals(StreamReason.TS_MISSING, issue(ts = ""))
        assertEquals(StreamReason.S_MISSING, issue(s = ""))
        val failure = StreamFailure(StreamStage.DESCRIPTOR, "private", issue(ts = "private"))
        assertEquals("stage=DESCRIPTOR cause=TS_FORMAT", playbackFailureDetail(IOException(failure)))
    }

    @Test fun descriptorParameters() {
        val base = "https://example.invalid/path"
        for (suffix in listOf("", "?", "#fragment", "?format=xml", "?format=json")) {
            assertEquals("$base?format=json", jsonDescriptorUrl(base + suffix))
        }
        assertEquals("$base?q=%2B%26&a=1&format=json",
            jsonDescriptorUrl("$base?q=%2B%26&a=1&format=xml#fragment"))
    }

    @Test fun neverReportsRawData() {
        val failure = StreamFailure(StreamStage.INFO, "private", StreamReason.HTTP, 429)
        assertEquals("stage=INFO cause=HTTP_429", playbackFailureDetail(IOException("private", failure)))
        val auth = SessionExpiredError(Source.YANDEX, 403)
        assertSame(auth, assertThrows(SessionExpiredError::class.java) {
            streamStep(StreamStage.INFO) { throw auth }
        })
        assertEquals("stage=SESSION cause=HTTP_403", playbackFailureDetail(auth))
    }

    @Test fun keepsNestedCause() {
        for ((cause, label) in listOf(UnknownHostException("private") to "DNS",
            SocketTimeoutException("private") to "TIMEOUT")) {
            val result = assertThrows(IOException::class.java) {
                streamStep(StreamStage.DESCRIPTOR) { throw cause }
            }
            assertEquals("stage=DESCRIPTOR cause=$label",
                playbackFailureDetail(StreamFailure(StreamStage.PREPARE, "private", cause = result)))
        }
    }
}

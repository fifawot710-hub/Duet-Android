package app.duet.mobile.diagnostics

import app.duet.mobile.core.Source
import org.junit.Assert.*
import org.junit.Test

class DiagnosticsTest : app.duet.mobile.LocalizedTest() {
    @Test fun sanitizerStripsUrlsAuthSecretsAndLongTokens() {
        val raw = "Failed https://secret.cdn.example/track.mp3?token=abc123 access_token=y0_AgAAA1234567890123456789012345678901234 remixsid=deadbeef"
        val clean = sanitizeDiagnosticMessage(raw)
        assertFalse(clean.contains("secret.cdn.example"))
        assertFalse(clean.contains("y0_AgAAA"))
        assertFalse(clean.contains("deadbeef"))
        assertTrue(clean.contains("<url>"))
        assertTrue(clean.contains("access_token=<redacted>"))
        assertTrue(clean.contains("remixsid=<redacted>"))
    }

    @Test fun ringBufferCapsAt100EventsAndClearsCleanly() {
        DiagnosticsLog.clear()
        for (i in 1..120) {
            DiagnosticsLog.record("PLAYER", "event-$i", nowMs = 1_000L + i)
        }
        val list = DiagnosticsLog.events.value
        assertEquals(100, list.size)
        assertEquals("event-21", list.first().message)
        assertEquals("event-120", list.last().message)
        DiagnosticsLog.clear()
        assertTrue(DiagnosticsLog.events.value.isEmpty())
    }

    @Test fun bugReportFormatsReadableSummaryWithoutPrivateData() {
        val report = buildBugReportText(
            BugReportSnapshot(
                appVersion = "0.1.32",
                versionCode = 33,
                buildType = "release",
                deviceLabel = "Test Phone",
                androidVersion = "14 (API 34)",
                yandexConnected = true,
                vkConnected = false,
                libraryTrackCount = 420,
                queueTrackCount = 50,
                r128CacheCount = 310,
                uncensorEnabled = true,
                uncensorCount = 1780,
                coverCacheBytes = 5L * 1024L * 1024L,
                coverLimitMb = 30,
                vkDislikedCount = 3,
                audio = AudioDiagnostics(
                    activeSource = Source.YANDEX,
                    audioSessionId = 42,
                    offloadEnabled = false,
                    effectEngine = "DynamicsProcessing",
                    eqActive = true,
                    normalizeActive = true,
                    r128Lufs = -8.4f,
                    r128TruePeak = -0.3f,
                    appliedGainDb = -5.6f,
                    boostDb = 0f,
                    playerVolume = 0.52f,
                    speed = 1.0f,
                    skipSilence = false,
                    softTransitionSec = 4
                ),
                events = listOf(DiagnosticEvent(1_700_000_000_000L, "AUDIO", "AudioOffload=OFF"))
            )
        )
        assertTrue(report.contains("0.1.32"))
        assertTrue(report.contains("DynamicsProcessing"))
        assertTrue(report.contains("i=-8.4 LUFS"))
        assertTrue(report.contains("Кэш r128: 310"))
        assertTrue(report.contains("[AUDIO] AudioOffload=OFF"))
    }
}

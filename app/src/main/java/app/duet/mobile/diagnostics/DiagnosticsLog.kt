package app.duet.mobile.diagnostics

import app.duet.mobile.appText
import app.duet.mobile.R

import android.os.Build
import app.duet.mobile.BuildConfig
import app.duet.mobile.core.Source
import app.duet.mobile.settings.formatBytes
import app.duet.mobile.settings.formatDb
import app.duet.mobile.settings.formatSpeed
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class DiagnosticEvent(
    val timestampMs: Long,
    val tag: String,
    val message: String
)

internal data class AudioDiagnostics(
    val activeSource: Source? = null,
    val isSample: Boolean = false,
    val audioSessionId: Int = 0,
    val offloadEnabled: Boolean = true,
    val effectEngine: String = appText(R.string.msg_off),
    val eqActive: Boolean = false,
    val normalizeActive: Boolean = false,
    val r128Lufs: Float? = null,
    val r128TruePeak: Float? = null,
    val appliedGainDb: Float = 0f,
    val boostDb: Float = 0f,
    val playerVolume: Float = 1f,
    val speed: Float = 1f,
    val skipSilence: Boolean = false,
    val softTransitionSec: Int = 0
)

internal data class BugReportSnapshot(
    val appVersion: String = BuildConfig.VERSION_NAME,
    val versionCode: Int = BuildConfig.VERSION_CODE,
    val buildType: String = BuildConfig.BUILD_TYPE,
    val deviceLabel: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
    val androidVersion: String = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
    val yandexConnected: Boolean,
    val vkConnected: Boolean,
    val libraryTrackCount: Int,
    val queueTrackCount: Int,
    val r128CacheCount: Int,
    val uncensorEnabled: Boolean,
    val uncensorCount: Int,
    val coverCacheBytes: Long,
    val coverLimitMb: Int,
    val vkDislikedCount: Int,
    val offlineMode: Boolean = false,
    val downloadedCount: Int = 0,
    val localTrackCount: Int = 0,
    val duetPlaylistCount: Int = 0,
    val audio: AudioDiagnostics,
    val events: List<DiagnosticEvent>
)

private val URL_REGEX = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
private val SECRET_PARAM_REGEX = Regex(
    """(?i)(access_token|token|remixsid|cookie|authorization|password|pass|secret)\s*[:=]\s*\S+"""
)
private val LONG_HEX_OR_B64_REGEX = Regex("""[A-Za-z0-9_\-]{36,}""")

/**
 * Strip URLs, auth headers, cookie values, and long opaque tokens so diagnostics
 * can never accidentally leak private credentials or stream links.
 */
internal fun sanitizeDiagnosticMessage(raw: String): String {
    val singleLine = raw.replace('\r', ' ').replace('\n', ' ').trim()
    if (singleLine.isEmpty()) return ""
    return singleLine
        .replace(URL_REGEX, "<url>")
        .replace(SECRET_PARAM_REGEX) { "${it.groupValues[1]}=<redacted>" }
        .replace(LONG_HEX_OR_B64_REGEX, "<token>")
        .take(180)
}

internal fun formatEventTime(timestampMs: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(timestampMs))

internal fun buildBugReportText(snapshot: BugReportSnapshot): String = buildString {
    appendLine(appText(R.string.msg_duet_android_diagnostic_report))
    appendLine(appText(R.string.msg_version_code, snapshot.appVersion, snapshot.versionCode, snapshot.buildType))
    appendLine(appText(R.string.msg_device_android, snapshot.deviceLabel, snapshot.androidVersion))
    appendLine(appText(R.string.msg_services_yandex_vk_offline, if (snapshot.yandexConnected) appText(R.string.msg_yes) else appText(R.string.msg_no), if (snapshot.vkConnected) appText(R.string.msg_yes) else appText(R.string.msg_no), if (snapshot.offlineMode) appText(R.string.msg_on_824) else appText(R.string.msg_off_825)))
    appendLine()
    appendLine(appText(R.string.msg_audio))
    val sourceLabel = when {
        snapshot.audio.isSample -> appText(R.string.msg_sound_test)
        snapshot.audio.activeSource != null -> snapshot.audio.activeSource.label
        else -> appText(R.string.msg_no)
    }
    appendLine(appText(R.string.msg_source_audiosession, sourceLabel, snapshot.audio.audioSessionId))
    appendLine(appText(R.string.msg_audio_offload_effects, if (snapshot.audio.offloadEnabled) "ON" else "OFF", snapshot.audio.effectEngine))
    appendLine(appText(R.string.msg_equalizer_normalization, if (snapshot.audio.eqActive) appText(R.string.msg_on_824) else appText(R.string.msg_off_825), if (snapshot.audio.normalizeActive) appText(R.string.msg_on_824) else appText(R.string.msg_off_825)))
    val r128Line = if (snapshot.audio.r128Lufs != null && snapshot.audio.r128TruePeak != null) {
        String.format(Locale.US, "i=%.1f LUFS, tp=%.1f dBTP", snapshot.audio.r128Lufs, snapshot.audio.r128TruePeak)
    } else appText(R.string.msg_not_measured_608)
    appendLine(appText(R.string.msg_r128_offset_boost_vol, r128Line, formatDb(snapshot.audio.appliedGainDb), formatDb(snapshot.audio.boostDb), String.format(Locale.US, "%.2f", snapshot.audio.playerVolume)))
    appendLine(appText(R.string.msg_speed_skip_silence_fade_s, formatSpeed(snapshot.audio.speed), if (snapshot.audio.skipSilence) appText(R.string.msg_on_824) else appText(R.string.msg_off_825), snapshot.audio.softTransitionSec))
    appendLine()
    appendLine(appText(R.string.msg_storage))
    appendLine(appText(R.string.msg_favorites_room_queue, snapshot.libraryTrackCount, snapshot.queueTrackCount))
    appendLine(appText(R.string.msg_r128_cache_uncensored_tracks, snapshot.r128CacheCount, if (snapshot.uncensorEnabled) appText(R.string.msg_on_824) else appText(R.string.msg_off_825), snapshot.uncensorCount))
    appendLine(appText(R.string.msg_artwork_cache_mb_hidden_on_vk, formatBytes(snapshot.coverCacheBytes), snapshot.coverLimitMb, snapshot.vkDislikedCount))
    appendLine(appText(R.string.msg_offline_downloaded_local_files_playlists, snapshot.downloadedCount, snapshot.localTrackCount, snapshot.duetPlaylistCount))
    appendLine()
    appendLine(appText(R.string.msg_recent_events, snapshot.events.size))
    if (snapshot.events.isEmpty()) {
        appendLine(appText(R.string.msg_no_events))
    } else {
        snapshot.events.takeLast(30).forEach { ev ->
            appendLine("${formatEventTime(ev.timestampMs)} [${ev.tag}] ${ev.message}")
        }
    }
}

/**
 * Process-wide in-memory diagnostics store. Never written to disk, never contains
 * personal track titles, account credentials, cookies, or stream URLs.
 */
internal object DiagnosticsLog {
    private const val MAX_EVENTS = 100
    private val lock = Any()
    private val buffer = ArrayDeque<DiagnosticEvent>(MAX_EVENTS)

    private val _events = MutableStateFlow<List<DiagnosticEvent>>(emptyList())
    val events: StateFlow<List<DiagnosticEvent>> = _events.asStateFlow()

    private val _audio = MutableStateFlow(AudioDiagnostics())
    val audio: StateFlow<AudioDiagnostics> = _audio.asStateFlow()

    fun record(tag: String, rawMessage: String, nowMs: Long = System.currentTimeMillis()) {
        val clean = sanitizeDiagnosticMessage(rawMessage)
        if (clean.isEmpty()) return
        val cleanTag = tag.trim().uppercase(Locale.US).take(12).ifEmpty { "APP" }
        synchronized(lock) {
            if (buffer.size >= MAX_EVENTS) buffer.removeFirst()
            buffer.addLast(DiagnosticEvent(nowMs, cleanTag, clean))
            _events.value = buffer.toList()
        }
    }

    fun updateAudio(snapshot: AudioDiagnostics) {
        if (_audio.value != snapshot) {
            _audio.value = snapshot
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _events.value = emptyList()
        }
    }
}

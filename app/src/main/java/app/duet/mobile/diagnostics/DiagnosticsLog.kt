package app.duet.mobile.diagnostics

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
    val effectEngine: String = "Выкл",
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
    appendLine("=== Дуэт Android · Диагностический отчёт ===")
    appendLine("Версия: ${snapshot.appVersion} (code=${snapshot.versionCode}, ${snapshot.buildType})")
    appendLine("Устройство: ${snapshot.deviceLabel} · Android ${snapshot.androidVersion}")
    appendLine("Сервисы: Яндекс=${if (snapshot.yandexConnected) "да" else "нет"}, VK=${if (snapshot.vkConnected) "да" else "нет"} · Оффлайн=${if (snapshot.offlineMode) "вкл" else "выкл"}")
    appendLine()
    appendLine("[Звук]")
    val sourceLabel = when {
        snapshot.audio.isSample -> "Проба звука"
        snapshot.audio.activeSource != null -> snapshot.audio.activeSource.label
        else -> "нет"
    }
    appendLine("Источник: $sourceLabel · AudioSession=${snapshot.audio.audioSessionId}")
    appendLine("Audio Offload: ${if (snapshot.audio.offloadEnabled) "ON" else "OFF"} · Эффекты: ${snapshot.audio.effectEngine}")
    appendLine("Эквалайзер: ${if (snapshot.audio.eqActive) "вкл" else "выкл"} · Выравнивание: ${if (snapshot.audio.normalizeActive) "вкл" else "выкл"}")
    val r128Line = if (snapshot.audio.r128Lufs != null && snapshot.audio.r128TruePeak != null) {
        String.format(Locale.US, "i=%.1f LUFS, tp=%.1f dBTP", snapshot.audio.r128Lufs, snapshot.audio.r128TruePeak)
    } else "нет замера"
    appendLine("r128: $r128Line · Поправка: ${formatDb(snapshot.audio.appliedGainDb)} (boost=${formatDb(snapshot.audio.boostDb)}, vol=${String.format(Locale.US, "%.2f", snapshot.audio.playerVolume)})")
    appendLine("Скорость: ${formatSpeed(snapshot.audio.speed)} · Пропуск тишины: ${if (snapshot.audio.skipSilence) "вкл" else "выкл"} · Переход: ${snapshot.audio.softTransitionSec} с")
    appendLine()
    appendLine("[Хранилища]")
    appendLine("Избранное (Room): ${snapshot.libraryTrackCount} · Очередь: ${snapshot.queueTrackCount}")
    appendLine("Кэш r128: ${snapshot.r128CacheCount} · Расцензуривание: ${if (snapshot.uncensorEnabled) "вкл" else "выкл"} (${snapshot.uncensorCount})")
    appendLine("Кэш обложек: ${formatBytes(snapshot.coverCacheBytes)} / ${snapshot.coverLimitMb} МБ · Скрыто VK: ${snapshot.vkDislikedCount}")
    appendLine("Оффлайн: скачано ${snapshot.downloadedCount} · локальных файлов ${snapshot.localTrackCount} · своих плейлистов ${snapshot.duetPlaylistCount}")
    appendLine()
    appendLine("[Последние события (${snapshot.events.size})]")
    if (snapshot.events.isEmpty()) {
        appendLine("Событий нет")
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

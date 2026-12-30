package app.duet.mobile.playback

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.core.Source
import kotlin.math.pow

internal data class TrackLoudness(
    val integratedLufs: Float,
    val truePeakDb: Float
)

internal const val DEFAULT_ASSUMED_LUFS = -9.0f
internal const val MAX_NORM_BOOST_DB = 6.0f
internal const val MAX_NORM_CUT_DB = -18.0f

internal val EQ_BAND_LABELS get() = listOf(appText(R.string.msg_60_hz), appText(R.string.msg_230_hz), appText(R.string.msg_910_hz), appText(R.string.msg_3_6_khz), appText(R.string.msg_14_khz))
internal val EQ_BAND_CUTOFFS_HZ = listOf(120f, 460f, 1800f, 7000f, 20_000f)
internal val EQ_BAND_CENTERS_HZ = listOf(60f, 230f, 910f, 3600f, 14_000f)

/**
 * Compute loudness normalization gain in dB without introducing clipping.
 * - Yandex uses real EBU R128 integrated loudness (`i`) and True Peak (`tp`) from the API.
 * - VK uses typical modern mastering baseline (-9 LUFS) + user's VK balance offset (-6..+6 dB).
 */
internal fun computeNormalizationGainDb(
    service: Source?,
    targetLufs: Float,
    yandexR128: TrackLoudness?,
    vkBalanceDb: Float,
    allowBoost: Boolean
): Float {
    val rawGainDb = when (service) {
        Source.YANDEX -> {
            val lufs = yandexR128?.integratedLufs ?: DEFAULT_ASSUMED_LUFS
            val desired = targetLufs - lufs
            val headroom = if (yandexR128 != null) (-1.0f - yandexR128.truePeakDb) else 0f
            minOf(desired, headroom)
        }
        Source.VK -> (targetLufs - DEFAULT_ASSUMED_LUFS) + vkBalanceDb.coerceIn(-6f, 6f)
        Source.LOCAL -> 0f
        null -> 0f
    }
    val maxAllowed = if (allowBoost) MAX_NORM_BOOST_DB else 0f
    return rawGainDb.coerceIn(MAX_NORM_CUT_DB, maxAllowed)
}

internal fun dbToLinearGain(db: Float): Float =
    10.0.pow(db.toDouble() / 20.0).toFloat().coerceIn(0.05f, 2.0f)

/**
 * Compute smooth volume multiplier [0.05..1.0] for single-player soft track transitions
 * (fade-out before track end, fade-in right after an automatic track transition).
 */
internal fun computeSoftFadeMultiplier(
    positionMs: Long,
    durationMs: Long,
    fadeMs: Long,
    fadeInActive: Boolean,
    hasNextTrack: Boolean
): Float {
    if (fadeMs <= 0L || durationMs <= 0L) return 1f
    // Never swallow very short tracks or jingles.
    if (durationMs < fadeMs * 2L + 2_000L) return 1f
    val pos = positionMs.coerceAtLeast(0L)
    if (fadeInActive && pos < fadeMs) {
        return (pos.toFloat() / fadeMs.toFloat()).coerceIn(0.05f, 1f)
    }
    if (hasNextTrack) {
        val remaining = durationMs - pos
        if (remaining in 0L until fadeMs) {
            return (remaining.toFloat() / fadeMs.toFloat()).coerceIn(0.05f, 1f)
        }
    }
    return 1f
}

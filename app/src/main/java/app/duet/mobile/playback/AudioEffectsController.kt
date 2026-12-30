package app.duet.mobile.playback

import app.duet.mobile.appText
import app.duet.mobile.R

import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import app.duet.mobile.diagnostics.DiagnosticsLog

/**
 * Manages native Android audio effects (5-band EQ + soft Limiter + positive loudness boost)
 * attached to ExoPlayer's audioSessionId.
 *
 * When both EQ and positive boost are inactive, effects are released completely so
 * Android hardware Audio Offload saves maximum battery.
 */
internal class AudioEffectsController {
    private var sessionId: Int = 0
    private var dynamics: DynamicsProcessing? = null
    private var legacyEq: Equalizer? = null

    private var eqEnabled: Boolean = false
    private var eqBandsDb: List<Float> = List(5) { 0f }
    private var boostDb: Float = 0f

    val supportsBoost: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    val isEffectActive: Boolean
        get() = eqEnabled || (supportsBoost && boostDb > 0.05f)

    val activeEngineLabel: String
        get() = when {
            dynamics != null -> "DynamicsProcessing"
            legacyEq != null -> "Equalizer (API 26–27)"
            else -> appText(R.string.msg_off)
        }

    fun attachSession(audioSessionId: Int) {
        if (audioSessionId <= 0 || audioSessionId == sessionId) return
        releaseEffects()
        sessionId = audioSessionId
        applyCurrent()
    }

    fun configure(eqEnabled: Boolean, eqBandsDb: List<Float>, boostDb: Float) {
        val normalizedBands = List(5) { idx -> (eqBandsDb.getOrNull(idx) ?: 0f).coerceIn(-10f, 10f) }
        val normalizedBoost = boostDb.coerceIn(0f, MAX_NORM_BOOST_DB)
        val changed = this.eqEnabled != eqEnabled ||
            this.eqBandsDb != normalizedBands ||
            kotlin.math.abs(this.boostDb - normalizedBoost) > 0.02f
        if (!changed && (isEffectActive == (dynamics != null || legacyEq != null))) return
        this.eqEnabled = eqEnabled
        this.eqBandsDb = normalizedBands
        this.boostDb = normalizedBoost
        applyCurrent()
    }

    fun release() {
        releaseEffects()
        sessionId = 0
    }

    private fun applyCurrent() {
        if (!isEffectActive) {
            releaseEffects()
            return
        }
        val sid = sessionId
        if (sid <= 0) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            applyDynamicsProcessing(sid)
        } else {
            applyLegacyEqualizer(sid)
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun applyDynamicsProcessing(sid: Int) {
        runCatching {
            val dp = dynamics ?: createDynamicsProcessing(sid).also { dynamics = it }
            val preEq = DynamicsProcessing.Eq(true, eqEnabled, 5)
            for (i in 0 until 5) {
                val gain = if (eqEnabled) eqBandsDb[i] else 0f
                val band = DynamicsProcessing.EqBand(true, EQ_BAND_CUTOFFS_HZ[i], gain)
                preEq.setBand(i, band)
            }
            dp.setPreEqAllChannelsTo(preEq)
            dp.setInputGainAllChannelsTo(boostDb)
            val limiter = DynamicsProcessing.Limiter(
                /* inUse = */ true,
                /* enabled = */ true,
                /* linkGroup = */ 0,
                /* attackTime = */ 2f,
                /* releaseTime = */ 60f,
                /* ratio = */ 4f,
                /* threshold = */ -1.0f,
                /* postGain = */ 0f
            )
            dp.setLimiterAllChannelsTo(limiter)
            dp.enabled = true
        }.onFailure { err ->
            Log.w("DuetAudioFx", "DynamicsProcessing failed: ${err.message}")
            DiagnosticsLog.record("AUDIO", "DynamicsProcessing error: ${err.javaClass.simpleName}")
            releaseEffects()
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun createDynamicsProcessing(sid: Int): DynamicsProcessing {
        val config = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
            /* channelCount = */ 2,
            /* preEqInUse = */ true,
            /* preEqBandCount = */ 5,
            /* mbcInUse = */ false,
            /* mbcBandCount = */ 0,
            /* postEqInUse = */ false,
            /* postEqBandCount = */ 0,
            /* limiterInUse = */ true
        ).build()
        return DynamicsProcessing(0, sid, config)
    }

    private fun applyLegacyEqualizer(sid: Int) {
        if (!eqEnabled) {
            releaseEffects()
            return
        }
        runCatching {
            val eq = legacyEq ?: Equalizer(0, sid).also { legacyEq = it }
            val count = eq.numberOfBands.toInt().coerceAtLeast(0)
            val range = eq.bandLevelRange
            val minMb = range.getOrNull(0)?.toInt() ?: -1500
            val maxMb = range.getOrNull(1)?.toInt() ?: 1500
            for (b in 0 until count) {
                val centerHz = eq.getCenterFreq(b.toShort()) / 1000f
                val nearest = EQ_BAND_CENTERS_HZ.indices.minByOrNull { kotlin.math.abs(EQ_BAND_CENTERS_HZ[it] - centerHz) } ?: 0
                val targetMb = (eqBandsDb[nearest] * 100f).toInt().coerceIn(minMb, maxMb)
                eq.setBandLevel(b.toShort(), targetMb.toShort())
            }
            eq.enabled = true
        }.onFailure { err ->
            Log.w("DuetAudioFx", "Legacy Equalizer failed: ${err.message}")
            DiagnosticsLog.record("AUDIO", "Legacy Equalizer error: ${err.javaClass.simpleName}")
            releaseEffects()
        }
    }

    private fun releaseEffects() {
        runCatching {
            dynamics?.enabled = false
            dynamics?.release()
        }
        dynamics = null
        runCatching {
            legacyEq?.enabled = false
            legacyEq?.release()
        }
        legacyEq = null
    }
}

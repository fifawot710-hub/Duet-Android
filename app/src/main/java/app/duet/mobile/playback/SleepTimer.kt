package app.duet.mobile.playback

import android.os.Bundle
import androidx.media3.session.SessionCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal object PlaybackCommands {
    const val ACTION_TOGGLE_SHUFFLE = "app.duet.mobile.TOGGLE_SHUFFLE"
    const val ACTION_RESET_SHUFFLE = "app.duet.mobile.RESET_SHUFFLE"
    const val ACTION_SET_SLEEP_TIMER = "app.duet.mobile.SET_SLEEP_TIMER"
    const val ACTION_START_WAVE = "app.duet.mobile.START_WAVE"
    const val ACTION_START_TRACK_WAVE = "app.duet.mobile.START_TRACK_WAVE"
    const val ACTION_STOP_WAVE = "app.duet.mobile.STOP_WAVE"
    const val ACTION_WAVE_TUNING_CHANGED = "app.duet.mobile.WAVE_TUNING_CHANGED"

    const val ARG_SLEEP_MINUTES = "sleep_minutes"
    const val ARG_SLEEP_AFTER_TRACK = "sleep_after_track"
    const val ARG_WAVE_MODE = "wave_mode"
    const val ARG_SEED_SERVICE = "seed_service"
    const val ARG_SEED_ID = "seed_id"
    const val ARG_SEED_TITLE = "seed_title"
    const val ARG_SEED_ARTIST = "seed_artist"
    const val ARG_SEED_DURATION = "seed_duration"
    const val ARG_SEED_COVER = "seed_cover"

    const val EXTRA_SHUFFLE_ENABLED = "shuffle_enabled"
    const val EXTRA_SLEEP_END_MS = "sleep_end_ms"
    const val EXTRA_SLEEP_AFTER_TRACK = "sleep_after_track"
    const val EXTRA_WAVE_ACTIVE = "wave_active"
    const val EXTRA_WAVE_MODE = "wave_mode"
    const val EXTRA_WAVE_LOADING = "wave_loading"
    const val EXTRA_WAVE_ERROR = "wave_error"
    const val EXTRA_WAVE_SEED_LABEL = "wave_seed_label"

    val TOGGLE_SHUFFLE = SessionCommand(ACTION_TOGGLE_SHUFFLE, Bundle.EMPTY)
    val RESET_SHUFFLE = SessionCommand(ACTION_RESET_SHUFFLE, Bundle.EMPTY)
    val SET_SLEEP_TIMER = SessionCommand(ACTION_SET_SLEEP_TIMER, Bundle.EMPTY)
    val START_WAVE = SessionCommand(ACTION_START_WAVE, Bundle.EMPTY)
    val START_TRACK_WAVE = SessionCommand(ACTION_START_TRACK_WAVE, Bundle.EMPTY)
    val STOP_WAVE = SessionCommand(ACTION_STOP_WAVE, Bundle.EMPTY)
    val WAVE_TUNING_CHANGED = SessionCommand(ACTION_WAVE_TUNING_CHANGED, Bundle.EMPTY)

    fun sleepBundle(minutes: Int = 0, afterTrack: Boolean = false): Bundle = Bundle().apply {
        putInt(ARG_SLEEP_MINUTES, minutes)
        putBoolean(ARG_SLEEP_AFTER_TRACK, afterTrack)
    }

    fun waveBundle(modeName: String): Bundle = Bundle().apply {
        putString(ARG_WAVE_MODE, modeName)
    }

    const val ARG_TRACK_WAVE_SOURCE = "track_wave_source"

    fun trackWaveBundle(
        serviceName: String,
        trackId: String,
        title: String,
        artist: String,
        durationMs: Long,
        coverUrl: String?,
        choice: TrackWaveSource
    ): Bundle = Bundle().apply {
        putString(ARG_TRACK_WAVE_SOURCE, choice.name)
        putString(ARG_SEED_SERVICE, serviceName)
        putString(ARG_SEED_ID, trackId)
        putString(ARG_SEED_TITLE, title)
        putString(ARG_SEED_ARTIST, artist)
        putLong(ARG_SEED_DURATION, durationMs)
        if (!coverUrl.isNullOrBlank()) putString(ARG_SEED_COVER, coverUrl)
    }
}

internal data class SleepTimerState(
    val endAtMs: Long = 0L,
    val afterTrack: Boolean = false
) {
    val active: Boolean get() = afterTrack || endAtMs > 0L
}

/**
 * Service-side sleep timer: works reliably with screen off and UI closed.
 * Supports fixed duration (15/30/60 min) or "pause when current track finishes".
 */
internal class SleepTimerController(
    private val scope: CoroutineScope,
    private val onPause: () -> Unit,
    private val onStateChanged: (SleepTimerState) -> Unit,
    private val nowMs: () -> Long = System::currentTimeMillis
) {
    private var timerJob: Job? = null
    var state: SleepTimerState = SleepTimerState()
        private set

    fun setMinutes(minutes: Int) {
        timerJob?.cancel()
        timerJob = null
        if (minutes <= 0) {
            update(SleepTimerState())
            return
        }
        val durationMs = minutes * 60_000L
        val endAt = nowMs() + durationMs
        update(SleepTimerState(endAtMs = endAt, afterTrack = false))
        timerJob = scope.launch {
            delay(durationMs)
            timerJob = null
            update(SleepTimerState())
            onPause()
        }
    }

    fun setAfterTrack() {
        timerJob?.cancel()
        timerJob = null
        update(SleepTimerState(endAtMs = 0L, afterTrack = true))
    }

    fun cancel() {
        timerJob?.cancel()
        timerJob = null
        if (state.active) update(SleepTimerState())
    }

    /** Called when ExoPlayer automatically transitions to the next track or finishes the track. */
    fun onTrackEndedAuto() {
        if (!state.afterTrack) return
        update(SleepTimerState())
        onPause()
    }

    private fun update(next: SleepTimerState) {
        state = next
        onStateChanged(next)
    }
}

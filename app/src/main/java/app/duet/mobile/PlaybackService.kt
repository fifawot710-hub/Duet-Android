package app.duet.mobile

import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.util.Log
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.CommandButton
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import app.duet.mobile.core.CoverCache
import app.duet.mobile.core.NetworkMonitor
import app.duet.mobile.core.Source
import app.duet.mobile.core.Track
import app.duet.mobile.core.WaveMode
import app.duet.mobile.database.LibraryDatabase
import app.duet.mobile.database.PersistedQueueItem
import app.duet.mobile.diagnostics.AudioDiagnostics
import app.duet.mobile.diagnostics.playbackFailureDetail
import app.duet.mobile.diagnostics.DiagnosticsLog
import app.duet.mobile.downloads.DownloadManager
import app.duet.mobile.local.LocalAudioManager
import app.duet.mobile.lyrics.LyricsRepository
import app.duet.mobile.playback.AudioEffectsController
import app.duet.mobile.playback.HistoryTracker
import app.duet.mobile.playback.PlaybackCommands
import app.duet.mobile.playback.START_SHUFFLED
import app.duet.mobile.playback.PlaybackRecovery
import app.duet.mobile.playback.SleepTimerController
import app.duet.mobile.playback.SleepTimerState
import app.duet.mobile.playback.StreamCatalog
import app.duet.mobile.playback.StreamTrackMeta
import app.duet.mobile.playback.TrackRescueRegistry
import app.duet.mobile.playback.WaveEngine
import app.duet.mobile.playback.TrackWaveSource
import app.duet.mobile.playback.WaveStatus
import app.duet.mobile.playback.asMediaItem
import app.duet.mobile.playback.queueOccurrence
import app.duet.mobile.playback.audioSourcesWithCatalog
import app.duet.mobile.playback.computeNormalizationGainDb
import app.duet.mobile.playback.computeSoftFadeMultiplier
import app.duet.mobile.playback.dbToLinearGain
import app.duet.mobile.playback.dropServices
import app.duet.mobile.queue.QueueContent
import app.duet.mobile.queue.QueuePlayerPort
import app.duet.mobile.queue.QueueStateController
import app.duet.mobile.queue.fullId
import app.duet.mobile.queue.itemService
import app.duet.mobile.queue.nextPrefetchIndex
import app.duet.mobile.queue.previewId
import app.duet.mobile.queue.shuffleQueue
import app.duet.mobile.queue.streamSource
import app.duet.mobile.queue.restoreOrder
import app.duet.mobile.queue.vkId
import app.duet.mobile.settings.AppSettings
import app.duet.mobile.settings.AppSettingsStore
import app.duet.mobile.settings.AudioQuality
import app.duet.mobile.settings.effectiveOfflineMode
import app.duet.mobile.sources.SessionExpiredError
import app.duet.mobile.sources.Sources
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var session: MediaSession
    private val cycleRepeat = SessionCommand("app.duet.mobile.CYCLE_REPEAT", Bundle.EMPTY)

    private fun updateMediaButtons() {
        if (!::session.isInitialized) return
        val ui = AppSettingsStore.interfaceSettings.value
        val mask = ui.mediaExtras
        val labels = createConfigurationContext(android.content.res.Configuration(resources.configuration).apply {
            setLocale(ui.language.resolve(resources.configuration.locales[0]))
        })
        val buttons = buildList {
            if (mask and 1 != 0) {
                val shuffled = persistence.isShuffleEnabled
                add(CommandButton.Builder(if (shuffled) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF)
                    .setDisplayName(labels.getString(R.string.theme_shuffle))
                    .setSessionCommand(PlaybackCommands.TOGGLE_SHUFFLE).build())
            }
            if (mask and 2 != 0) {
                val icon = when (session.player.repeatMode) {
                    Player.REPEAT_MODE_ONE -> CommandButton.ICON_REPEAT_ONE
                    Player.REPEAT_MODE_ALL -> CommandButton.ICON_REPEAT_ALL
                    else -> CommandButton.ICON_REPEAT_OFF
                }
                add(CommandButton.Builder(icon).setDisplayName(labels.getString(R.string.theme_repeat))
                    .setSessionCommand(cycleRepeat).build())
            }
        }
        session.setMediaButtonPreferences(buttons)
    }
    private lateinit var recovery: PlaybackRecovery
    private lateinit var persistence: QueueStateController
    private lateinit var sleepTimer: SleepTimerController
    private lateinit var waveEngine: WaveEngine
    private lateinit var historyTracker: HistoryTracker
    private lateinit var catalog: StreamCatalog
    private lateinit var persistenceListener: Player.Listener
    private val serviceScope = MainScope()
    private val audioEffects = AudioEffectsController()
    private val queueMeta = ConcurrentHashMap<String, StreamTrackMeta>()
    private var prefetchJob: Job? = null
    private var waveJob: Job? = null
    private var fadeJob: Job? = null
    private var historyTickJob: Job? = null
    private var loudnessFetchJob: Job? = null
    private var baseTrackVolume: Float = 1f
    private var fadeMultiplier: Float = 1f
    private var fadeInActive: Boolean = false
    private var lastOffloadEnabled: Boolean? = null
    private var lastAudioQuality: AudioQuality? = null
    private var autoplayJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        // The process may start here, without the screens: the sessions have to be attached either way.
        AppSettingsStore.init(applicationContext)
        Sources.init(applicationContext)
        NetworkMonitor.init(applicationContext)
        DownloadManager.init(applicationContext)
        LocalAudioManager.init(applicationContext)
        LyricsRepository.init(applicationContext)
        val (mediaSources, streamCatalog) = audioSourcesWithCatalog(this) { key -> queueMeta[key] }
        catalog = streamCatalog
        val player = ExoPlayer.Builder(this)
            .setUseLazyPreparation(true)
            .setMediaSourceFactory(mediaSources)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(AppSettingsStore.state.value.pauseOnDisconnect)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        applyAudioSettings(player, AppSettingsStore.state.value)
        if (BuildConfig.DEBUG) player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                Log.i("DuetCheck", "playing=$isPlaying index=${player.currentMediaItemIndex}")
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                Log.i("DuetCheck", "transition=${player.currentMediaItemIndex} reason=$reason")
            }
            override fun onPlayerError(error: PlaybackException) {
                Log.e("DuetCheck", error.errorCodeName)
            }
        })
        val network = getSystemService(ConnectivityManager::class.java)
        recovery = PlaybackRecovery(player, online = {
            network?.getNetworkCapabilities(network.activeNetwork)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        }, invalidate = { key ->
            catalog.invalidate(key)
            fullId(key)?.let { Sources.yandex.markUncensorFailed(it) }
            vkId(key)?.let { Sources.vk.discardStreamHint(it) }
        })
        player.addListener(recovery)

        val port = ExoQueuePort(player)
        sleepTimer = SleepTimerController(
            scope = serviceScope,
            onPause = { player.pause() },
            onStateChanged = { publishSessionExtras() }
        )
        waveEngine = WaveEngine(
            connectedServices = {
                Sources.connections.value.filter { it.connected }.map { it.service }.toSet()
            },
            fetchYandex = { afterId ->
                val expected = Sources.yandex.getAccount()
                try {
                    Sources.yandex.wave(afterId)
                } catch (e: SessionExpiredError) {
                    Sources.markExpired(Source.YANDEX, expected)
                    throw e
                }
            },
            fetchVk = {
                val expected = Sources.vk.getAccount()
                try {
                    Sources.vk.wave()
                } catch (e: SessionExpiredError) {
                    Sources.markExpired(Source.VK, expected)
                    throw e
                }
            },
            sendYandexFeedback = { event, trackId, playedSec ->
                Sources.yandex.waveFeedback(event, trackId, playedSec)
            },
            fetchYandexTrackWave = { seedId, afterId ->
                val expected = Sources.yandex.getAccount()
                try {
                    Sources.yandex.trackWave(seedId, afterId)
                } catch (e: SessionExpiredError) {
                    Sources.markExpired(Source.YANDEX, expected)
                    throw e
                }
            },
            fetchVkTrackWave = { seedId, afterId ->
                val expected = Sources.vk.getAccount()
                try {
                    Sources.vk.trackWave(seedId, afterId)
                } catch (e: SessionExpiredError) {
                    Sources.markExpired(Source.VK, expected)
                    throw e
                }
            }
        )
        val db = LibraryDatabase.open(applicationContext)
        val historyDao = db.history()
        // Drain queued writes even if the player service is destroyed immediately after a pause.
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        val historyWrites = CoroutineScope(SupervisorJob() + app.duet.mobile.database.historyDispatcher)
        historyTracker = HistoryTracker(
            isEnabled = { AppSettingsStore.state.value.historyEnabled },
            onCommit = { row ->
                historyWrites.launch {
                    runCatching { historyDao.recordAndTrim(row) }
                        .onFailure { Log.w("DuetHistory", "History insert failed") }
                }
            },
            onProgress = { id, ms ->
                historyWrites.launch {
                    runCatching { historyDao.extendPlay(id, ms) }
                        .onFailure { Log.w("DuetHistory", "History update failed") }
                }
            }
        )
        persistence = QueueStateController(
            store = db.queue(),
            player = port,
            scope = serviceScope,
            onStorageFailure = { Log.w("DuetQueue", "Queue storage write failed") },
            onShuffleChanged = { publishSessionExtras(); updateMediaButtons() },
            isOfflineAvailable = DownloadManager::isMediaDownloaded
        )

        persistenceListener = object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
                    cancelAutoplay()
                    refreshQueueMeta(player)
                    persistence.onTimelineChanged()
                    schedulePrefetch(player)
                }
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                cancelAutoplay()
                val autoEnded = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                // Unlike STATE_READY metadata refreshes, even a same-id transition is a new play.
                historyTracker.onTrackRestarted()
                if (autoEnded || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                    sleepTimer.onTrackEndedAuto()
                }
                val key = mediaItem?.mediaId
                val srcLabel = key?.let(::itemService)?.name ?: if (key != null) "SAMPLE" else "NONE"
                DiagnosticsLog.record("PLAYER", "Transition source=$srcLabel reason=$reason")
                val softSec = AppSettingsStore.state.value.softTransitionSec
                fadeInActive = (autoEnded || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) && softSec > 0
                fadeMultiplier = if (fadeInActive) 0.05f else 1f
                applyAudioSettings(player, AppSettingsStore.state.value)
                syncHistoryTrack(player, mediaItem)
                persistence.onMediaItemTransition()
                schedulePrefetch(player)
                if (waveEngine.status.active) {
                    waveEngine.onPlayingChanged(player.isPlaying)
                    val mediaId = mediaItem?.mediaId
                    serviceScope.launch {
                        waveEngine.onTrackTransition(mediaId, autoEnded)
                    }
                    maybeRefillWave(player)
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                val key = player.currentMediaItem?.mediaId
                val srcLabel = key?.let(::itemService)?.name ?: "OTHER"
                DiagnosticsLog.record("PLAYER", "Error ${error.errorCodeName} source=$srcLabel ${playbackFailureDetail(error)}")
            }
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                DiagnosticsLog.record("AUDIO", "AudioSession=$audioSessionId")
                audioEffects.attachSession(audioSessionId)
                applyAudioSettings(player, AppSettingsStore.state.value)
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    val stopAfterTrack = sleepTimer.state.afterTrack
                    sleepTimer.onTrackEndedAuto()
                    historyTracker.flushCurrent()
                    if (!stopAfterTrack) {
                        maybeTriggerAutoplay(player)
                    }
                } else if (playbackState == Player.STATE_READY) {
                    syncHistoryTrack(player, player.currentMediaItem)
                }
            }
            override fun onRepeatModeChanged(repeatMode: Int) {
                if (repeatMode != Player.REPEAT_MODE_OFF) cancelAutoplay()
                persistence.onRepeatModeChanged(repeatMode)
                updateMediaButtons()
                schedulePrefetch(player)
            }
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    cancelAutoplay()
                    fadeInActive = false
                    fadeMultiplier = 1f
                    player.volume = baseTrackVolume
                    persistence.onPositionSeek()
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                waveEngine.onPlayingChanged(isPlaying)
                if (isPlaying) syncHistoryTrack(player, player.currentMediaItem)
                historyTracker.onPlayingChanged(isPlaying)
                updateHistoryHeartbeat(player)
                persistence.onPlayingChanged(isPlaying)
                updateFadeLoop(player)
                if (isPlaying) schedulePrefetch(player)
            }
            // Transient focus loss can leave playWhenReady true while audio is suppressed.
            // Commit a real pause so session clients stop extrapolating position too.
            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                if (playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS &&
                    player.playWhenReady) player.pause()
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) {
                    cancelAutoplay()
                    historyTracker.onPlayingChanged(false)
                    updateHistoryHeartbeat(player)
                    persistence.onPlayingChanged(false)
                }
            }
        }
        player.addListener(persistenceListener)

        val callback = object : MediaSession.Callback {
            override fun onSetMediaItems(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                mediaItems: List<MediaItem>,
                startIndex: Int,
                startPositionMs: Long
            ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
                val request = mediaItems.firstOrNull()?.requestMetadata
                val extras = request?.extras
                if (controller.uid != applicationInfo.uid || extras?.containsKey(START_SHUFFLED) != true) {
                    return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
                }
                // Consume the launch option once. Neither the live nor the saved
                // playlist should carry a command that can be replayed later.
                val items = mediaItems.toMutableList()
                val clean = Bundle(extras).apply { remove(START_SHUFFLED) }
                items[0] = items[0].buildUpon().setRequestMetadata(
                    request.buildUpon().setExtras(clean.takeUnless { it.isEmpty }).build()
                ).build()
                val original = if (extras.getBoolean(START_SHUFFLED) && items.size > 1) {
                    (snapshotItems(items.size, items::get) as? QueueContent.Persistable)?.items
                } else null
                val result = if (original != null) {
                    val order = shuffleQueue(items, startIndex)
                    MediaSession.MediaItemsWithStartPosition(order, 0, 0L)
                } else MediaSession.MediaItemsWithStartPosition(items, startIndex, startPositionMs)
                // Stop radio as part of this replacement. A separate controller command
                // could arrive after a later request and cancel the wrong station.
                stopWave()
                persistence.beforeQueueReplacement(original.orEmpty())
                return Futures.immediateFuture(result)
            }

            override fun onConnectAsync(
                session: MediaSession,
                controller: MediaSession.ControllerInfo
            ): ListenableFuture<MediaSession.ConnectionResult> {
                // Keep Media3's controller-specific defaults. The old synchronous
                // super.onConnect now returns a marker with no player commands.
                val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                val commands = result.build().availableSessionCommands.buildUpon()
                    .add(cycleRepeat)
                    .add(PlaybackCommands.TOGGLE_SHUFFLE)
                    .add(PlaybackCommands.RESET_SHUFFLE)
                    .add(PlaybackCommands.SET_SLEEP_TIMER)
                    .add(PlaybackCommands.START_WAVE)
                    .add(PlaybackCommands.START_TRACK_WAVE)
                    .add(PlaybackCommands.STOP_WAVE)
                    .add(PlaybackCommands.WAVE_TUNING_CHANGED)
                    .build()
                return Futures.immediateFuture(result.setAvailableSessionCommands(commands).build())
            }

            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle
            ): ListenableFuture<SessionResult> {
                when (customCommand.customAction) {
                    cycleRepeat.customAction -> player.repeatMode = when (player.repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                    PlaybackCommands.ACTION_TOGGLE_SHUFFLE -> toggleShuffle(player, port)
                    PlaybackCommands.ACTION_RESET_SHUFFLE -> persistence.beforeQueueReplacement()
                    PlaybackCommands.ACTION_SET_SLEEP_TIMER -> {
                        val afterTrack = args.getBoolean(PlaybackCommands.ARG_SLEEP_AFTER_TRACK, false)
                        val minutes = args.getInt(PlaybackCommands.ARG_SLEEP_MINUTES, 0)
                        when {
                            afterTrack -> sleepTimer.setAfterTrack()
                            minutes > 0 -> sleepTimer.setMinutes(minutes)
                            else -> sleepTimer.cancel()
                        }
                    }
                    PlaybackCommands.ACTION_START_WAVE -> {
                        val mode = WaveMode.fromName(args.getString(PlaybackCommands.ARG_WAVE_MODE))
                        startWave(player, mode)
                    }
                    PlaybackCommands.ACTION_START_TRACK_WAVE -> {
                        val svc = runCatching {
                            Source.valueOf(args.getString(PlaybackCommands.ARG_SEED_SERVICE).orEmpty())
                        }.getOrNull()
                        val id = args.getString(PlaybackCommands.ARG_SEED_ID).orEmpty()
                        val title = args.getString(PlaybackCommands.ARG_SEED_TITLE).orEmpty()
                        val artist = args.getString(PlaybackCommands.ARG_SEED_ARTIST).orEmpty()
                        val duration = args.getLong(PlaybackCommands.ARG_SEED_DURATION, 0L)
                        val cover = args.getString(PlaybackCommands.ARG_SEED_COVER)
                        if (svc != null && id.isNotBlank()) {
                            runCatching { Track(svc, id, title, artist, duration, coverUrl = cover) }
                                .getOrNull()
                                ?.let { seed ->
                                    val choice = TrackWaveSource.read(args.getString(PlaybackCommands.ARG_TRACK_WAVE_SOURCE))
                                    if (choice != TrackWaveSource.ASK) startTrackWave(player, seed, choice)
                                }
                        }
                    }
                    PlaybackCommands.ACTION_STOP_WAVE -> stopWave()
                    PlaybackCommands.ACTION_WAVE_TUNING_CHANGED -> {
                        refreshWaveAfterTuning(player)
                    }
                }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
        }

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_PLAYER, true)
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivity)
            .setCallback(callback)
            .build()
        publishSessionExtras()

        serviceScope.launch {
            AppSettingsStore.interfaceSettings.map { it.mediaExtras to it.language }.distinctUntilChanged().collect {
                updateMediaButtons()
            }
        }
        serviceScope.launch {
            var before = emptySet<Source>()
            combine(Sources.connections, Sources.initialized, DownloadManager.indexReady) { state, initialized, indexed ->
                state to (initialized && indexed)
            }.collect { (state, initialized) ->
                val now = state.filter { it.connected }.map { it.service }.toSet()
                val disconnected = before - now
                if (disconnected.isNotEmpty()) {
                    cancelAutoplay()
                    recovery.reset()
                    disconnected.forEach {
                        catalog.clearService(it)
                        TrackRescueRegistry.clearForService(it)
                        waveEngine.onServiceDisconnected(it)
                    }
                    disconnected.forEach { persistence.onServiceDisconnected(it) }
                    player.dropServices(disconnected)
                    publishSessionExtras()
                }
                before = now
                val owners = state.mapNotNull { conn ->
                    val owner = conn.account?.libraryOwner
                    if (conn.connected && owner != null) conn.service to owner else null
                }.toMap()
                persistence.onSessionsUpdated(owners, initialized)
            }
        }
        serviceScope.launch {
            Sources.disconnected.collect { service ->
                catalog.clearService(service)
                TrackRescueRegistry.clearForService(service)
                persistence.onServiceDisconnected(service)
            }
        }
        serviceScope.launch {
            AppSettingsStore.state.collect { settings ->
                if (!settings.autoplaySimilar || settings.offlineMode) cancelAutoplay()
                if (lastAudioQuality != null && lastAudioQuality != settings.audioQuality) {
                    catalog.clearService(Source.YANDEX)
                    DiagnosticsLog.record("AUDIO", "Quality=${settings.audioQuality.name}")
                }
                lastAudioQuality = settings.audioQuality
                applyAudioSettings(player, settings)
            }
        }
    }

    private fun applyAudioSettings(player: ExoPlayer, settings: AppSettings) {
        if (kotlin.math.abs(player.playbackParameters.speed - settings.playbackSpeed) > 0.005f) {
            player.setPlaybackSpeed(settings.playbackSpeed)
        }
        if (player.skipSilenceEnabled != settings.skipSilence) {
            player.skipSilenceEnabled = settings.skipSilence
        }
        player.setHandleAudioBecomingNoisy(settings.pauseOnDisconnect)

        val currentKey = player.currentMediaItem?.mediaId
        val activeService = currentKey?.let(::itemService)
        val activeYaId = currentKey?.let { fullId(it) ?: previewId(it) }
        val activeR128 = activeYaId?.let { Sources.loudness.peek(it) }
        val gainDb = if (!settings.normalizeVolume || currentKey == null) {
            loudnessFetchJob?.cancel()
            0f
        } else {
            if (activeService == Source.YANDEX && activeYaId != null && activeR128 == null) {
                loudnessFetchJob?.cancel()
                loudnessFetchJob = serviceScope.launch(Dispatchers.IO) {
                    val fetched = Sources.yandex.ensureLoudness(activeYaId)
                    if (fetched != null) {
                        serviceScope.launch {
                            if (player.currentMediaItem?.mediaId == currentKey) {
                                applyAudioSettings(player, AppSettingsStore.state.value)
                            }
                        }
                    }
                }
            }
            computeNormalizationGainDb(
                service = activeService,
                targetLufs = settings.loudnessTarget.lufs,
                yandexR128 = activeR128,
                vkBalanceDb = settings.vkBalanceDb,
                allowBoost = audioEffects.supportsBoost
            )
        }

        val boostDb = if (gainDb > 0.05f && audioEffects.supportsBoost) gainDb else 0f
        baseTrackVolume = if (gainDb < -0.05f) dbToLinearGain(gainDb).coerceIn(0.05f, 1f) else 1f

        val needSoftwareAudio = settings.eqEnabled ||
            settings.skipSilence ||
            kotlin.math.abs(settings.playbackSpeed - 1.0f) > 0.01f ||
            boostDb > 0.05f
        val offloadEnabled = !needSoftwareAudio
        if (lastOffloadEnabled != offloadEnabled) {
            lastOffloadEnabled = offloadEnabled
            DiagnosticsLog.record("AUDIO", "AudioOffload=${if (offloadEnabled) "ON" else "OFF"}")
            val mode = if (offloadEnabled) {
                TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
            } else {
                TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
            }
            val offload = TrackSelectionParameters.AudioOffloadPreferences.Builder()
                .setAudioOffloadMode(mode)
                .setIsGaplessSupportRequired(false)
                .setIsSpeedChangeSupportRequired(false)
                .build()
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setAudioOffloadPreferences(offload)
                .build()
        }

        if (player.audioSessionId > 0) {
            audioEffects.attachSession(player.audioSessionId)
        }
        audioEffects.configure(
            eqEnabled = settings.eqEnabled,
            eqBandsDb = settings.eqBandsDb,
            boostDb = boostDb
        )

        if (settings.softTransitionSec <= 0) {
            fadeInActive = false
            fadeMultiplier = 1f
        }
        val finalVolume = (baseTrackVolume * fadeMultiplier).coerceIn(0f, 1f)
        player.volume = finalVolume
        DiagnosticsLog.updateAudio(
            AudioDiagnostics(
                activeSource = activeService,
                isSample = currentKey != null && activeService == null,
                audioSessionId = player.audioSessionId,
                offloadEnabled = offloadEnabled,
                effectEngine = audioEffects.activeEngineLabel,
                eqActive = settings.eqEnabled,
                normalizeActive = settings.normalizeVolume,
                r128Lufs = activeR128?.integratedLufs,
                r128TruePeak = activeR128?.truePeakDb,
                appliedGainDb = gainDb,
                boostDb = boostDb,
                playerVolume = finalVolume,
                speed = settings.playbackSpeed,
                skipSilence = settings.skipSilence,
                softTransitionSec = settings.softTransitionSec
            )
        )
        updateFadeLoop(player)
    }

    private fun updateFadeLoop(player: ExoPlayer) {
        val softSec = AppSettingsStore.state.value.softTransitionSec
        if (softSec <= 0 || !player.isPlaying) {
            fadeJob?.cancel()
            fadeJob = null
            if (softSec <= 0 && fadeMultiplier != 1f) {
                fadeInActive = false
                fadeMultiplier = 1f
                player.volume = baseTrackVolume
            }
            return
        }
        if (fadeJob?.isActive == true) return
        fadeJob = serviceScope.launch {
            while (isActive && player.isPlaying) {
                val sec = AppSettingsStore.state.value.softTransitionSec
                if (sec <= 0) break
                val fadeMs = sec * 1000L
                val pos = player.currentPosition
                val dur = player.duration
                if (fadeInActive && pos >= fadeMs) fadeInActive = false
                val hasNext = player.hasNextMediaItem() || player.repeatMode != Player.REPEAT_MODE_OFF
                val nextMult = computeSoftFadeMultiplier(
                    positionMs = pos,
                    durationMs = dur,
                    fadeMs = fadeMs,
                    fadeInActive = fadeInActive,
                    hasNextTrack = hasNext
                )
                if (kotlin.math.abs(nextMult - fadeMultiplier) > 0.01f) {
                    fadeMultiplier = nextMult
                    player.volume = (baseTrackVolume * fadeMultiplier).coerceIn(0f, 1f)
                }
                delay(100L)
            }
        }
    }

    /** Stutter-free shuffle / unshuffle keeping the currently playing track uninterrupted. */
    private fun toggleShuffle(player: Player, port: ExoQueuePort) {
        val count = player.mediaItemCount
        if (count <= 1) return
        val currentIndex = player.currentMediaItemIndex.coerceIn(0, count - 1)
        val liveMedia = List(count, player::getMediaItemAt)
        val persistable = (port.readContent() as? QueueContent.Persistable)?.items

        if (!persistence.isShuffleEnabled) {
            val shuffledMedia = shuffleQueue(liveMedia, currentIndex)
            val originalOrder = persistable.orEmpty()
            persistence.beginShuffleMutation(enabled = true, originalOrder = originalOrder)
            try {
                // Keep the playing item intact so playback does not stutter.
                if (currentIndex + 1 < count) player.removeMediaItems(currentIndex + 1, count)
                if (currentIndex > 0) player.removeMediaItems(0, currentIndex)
                if (shuffledMedia.size > 1) player.addMediaItems(1, shuffledMedia.subList(1, shuffledMedia.size))
            } finally {
                persistence.endShuffleMutationAndPersist()
            }
        } else {
            val originalKeys = persistence.originalItemsForUnshuffle.map { it.identity }
            val (restored, targetIndex) = restoreOrder(originalKeys, liveMedia, currentIndex) {
                "${it.mediaId}:${it.queueOccurrence}"
            }
            persistence.beginShuffleMutation(enabled = false, originalOrder = emptyList())
            try {
                if (currentIndex + 1 < count) player.removeMediaItems(currentIndex + 1, count)
                if (currentIndex > 0) player.removeMediaItems(0, currentIndex)
                if (targetIndex > 0) player.addMediaItems(0, restored.subList(0, targetIndex))
                if (targetIndex + 1 < restored.size) {
                    player.addMediaItems(targetIndex + 1, restored.subList(targetIndex + 1, restored.size))
                }
            } finally {
                persistence.endShuffleMutationAndPersist()
            }
        }
        schedulePrefetch(player)
    }

    private fun schedulePrefetch(player: Player) {
        prefetchJob?.cancel()
        if (!player.playWhenReady && !player.isPlaying) return
        val nextIndex = nextPrefetchIndex(player.currentMediaItemIndex, player.mediaItemCount, player.repeatMode)
            ?: return
        val nextKey = player.getMediaItemAt(nextIndex).mediaId
        val nextService = itemService(nextKey)
        if (nextService == null || nextService == Source.LOCAL) return
        if (DownloadManager.isMediaDownloaded(nextKey)) return
        prefetchJob = serviceScope.launch(Dispatchers.IO) {
            catalog.prefetch(nextKey)
        }
    }

    private fun stopWave() {
        cancelAutoplay()
        waveJob?.cancel()
        waveEngine.stop()
        publishSessionExtras()
    }

    private fun startWave(player: Player, mode: WaveMode) {
        cancelAutoplay()
        waveJob?.cancel()
        waveJob = serviceScope.launch {
            publishSessionExtras(
                overrideWaveLoading = true,
                overrideWaveMode = mode,
                overrideWaveError = null,
                overrideWaveSeedLabel = ""
            )
            try {
                val tracks = waveEngine.start(mode)
                if (!isActive) return@launch
                val items = tracks.map { it.streamSource().asMediaItem() }
                if (items.isNotEmpty()) {
                    persistence.beforeQueueReplacement()
                    player.setMediaItems(items, 0, 0L)
                    player.prepare()
                    player.play()
                    waveEngine.onTrackTransition(items[0].mediaId, autoEnded = false)
                    schedulePrefetch(player)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Error already stored in waveEngine.status
            } finally {
                publishSessionExtras()
            }
        }
    }

    private fun startTrackWave(player: Player, seed: Track, choice: TrackWaveSource) {
        cancelAutoplay()
        waveJob?.cancel()
        val label = listOf(seed.artist.trim(), seed.title.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" — ")
            .ifEmpty { seed.title }
        waveJob = serviceScope.launch {
            publishSessionExtras(overrideWaveLoading = true, overrideWaveError = "")
            // Only the station uses the matching ID. Keep the actual seed and its position.
            val resolvedSeed = choice.resolve(seed, Sources::findTwinInService)
            if (!isActive) return@launch
            if (resolvedSeed == null) {
                val targets = choice.targets(seed.source).joinToString(" / ") {
                    if (it == Source.YANDEX) appText(R.string.stats_ya) else "VK"
                }
                val msg = appText(R.string.wave_no_match, targets)
                publishSessionExtras(overrideWaveLoading = false, overrideWaveError = msg)
                android.widget.Toast.makeText(this@PlaybackService, msg, android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            val mode = if (resolvedSeed.source == Source.YANDEX) WaveMode.YANDEX else WaveMode.VK
            publishSessionExtras(
                overrideWaveLoading = true,
                overrideWaveMode = mode,
                overrideWaveError = null,
                overrideWaveSeedLabel = label
            )
            try {
                val followUp = waveEngine.startTrackWave(resolvedSeed)
                if (!isActive) return@launch
                val seedItem = seed.streamSource().asMediaItem()
                val followUpItems = followUp.map { it.streamSource().asMediaItem() }
                val currentId = player.currentMediaItem?.mediaId
                if (currentId == seedItem.mediaId && player.mediaItemCount > 0) {
                    // Seed track is already active: keep it playing seamlessly and replace upcoming queue.
                    val curIdx = player.currentMediaItemIndex.coerceIn(0, player.mediaItemCount - 1)
                    if (curIdx + 1 < player.mediaItemCount) {
                        player.removeMediaItems(curIdx + 1, player.mediaItemCount)
                    }
                    if (followUpItems.isNotEmpty()) {
                        player.addMediaItems(followUpItems)
                    }
                    persistence.resetShuffle()
                    if (!player.isPlaying) {
                        player.prepare()
                        player.play()
                    }
                    waveEngine.onTrackTransition(seedItem.mediaId, autoEnded = false)
                    schedulePrefetch(player)
                } else {
                    val allItems = listOf(seedItem) + followUpItems
                    persistence.beforeQueueReplacement()
                    player.setMediaItems(allItems, 0, 0L)
                    player.prepare()
                    player.play()
                    waveEngine.onTrackTransition(allItems[0].mediaId, autoEnded = false)
                    schedulePrefetch(player)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Error already stored in waveEngine.status
            } finally {
                publishSessionExtras()
            }
        }
    }

    private fun refreshQueueMeta(player: Player) {
        val count = player.mediaItemCount
        if (count == 0) return
        if (queueMeta.size > 4000) queueMeta.clear()
        for (i in 0 until count) {
            val item = player.getMediaItemAt(i)
            val key = item.mediaId
            if (key.isBlank()) continue
            val title = item.mediaMetadata.title?.toString().orEmpty()
            val artist = item.mediaMetadata.artist?.toString().orEmpty()
            val dur = item.mediaMetadata.durationMs?.coerceAtLeast(0L) ?: 0L
            if (title.isNotEmpty()) {
                queueMeta[key] = StreamTrackMeta(title, artist, dur)
            }
        }
    }

    private fun syncHistoryTrack(player: Player, mediaItem: MediaItem?) {
        if (!::historyTracker.isInitialized) return
        val key = mediaItem?.mediaId
        if (key.isNullOrBlank()) {
            historyTracker.onTrackChanged(null)
            return
        }
        val title = mediaItem.mediaMetadata.title?.toString().orEmpty()
        val artist = mediaItem.mediaMetadata.artist?.toString().orEmpty()
        val metaDur = mediaItem.mediaMetadata.durationMs?.coerceAtLeast(0L) ?: 0L
        val dur = player.duration.takeIf { it > 0L } ?: metaDur
        val cover = mediaItem.mediaMetadata.artworkUri?.toString()?.takeIf(CoverCache::isSupportedCoverUri)
        val origin = when {
            waveEngine.status.active && waveEngine.status.seedTrackKey != null -> "TRACK_WAVE"
            waveEngine.status.active -> "WAVE"
            else -> "LIBRARY"
        }
        val rescuedFrom = TrackRescueRegistry.rescuedFrom(key)
        historyTracker.onTrackChanged(
            HistoryTracker.fromMedia(key, title, artist, dur, cover, origin, rescuedFrom)
        )
    }

    private fun updateHistoryHeartbeat(player: Player) {
        if (!player.isPlaying) {
            historyTickJob?.cancel()
            historyTickJob = null
            return
        }
        if (historyTickJob?.isActive == true) return
        historyTickJob = serviceScope.launch {
            while (isActive && player.isPlaying) {
                delay(5_000L)
                historyTracker.onHeartbeat()
            }
        }
    }

    private fun cancelAutoplay() {
        val pending = autoplayJob ?: return
        autoplayJob = null
        if (pending.isActive) {
            pending.cancel()
            waveEngine.stop()
        }
    }

    private fun autoplayTail(player: Player): AutoplayTail? {
        val settings = AppSettingsStore.state.value
        return autoplayTailIfEligible(
            enabled = settings.autoplaySimilar,
            offline = effectiveOfflineMode(settings.offlineMode, settings.autoOfflineOnNoNetwork, NetworkMonitor.status.value.isOnline),
            ended = player.playbackState == Player.STATE_ENDED, wantsPlay = player.playWhenReady,
            repeating = player.repeatMode != Player.REPEAT_MODE_OFF, sleepAfterTrack = sleepTimer.state.afterTrack,
            count = player.mediaItemCount, index = player.currentMediaItemIndex, id = player.currentMediaItem?.mediaId
        )
    }

    // Decide at the actual end, not at entry to the last track. A failed request must
    // not block a later play of the same recording. No recommendations on restored pause.
    private fun maybeTriggerAutoplay(player: Player) {
        if (autoplayJob?.isActive == true || waveEngine.status.active || waveEngine.status.loading) return
        val tail = autoplayTail(player) ?: return
        val lastItem = player.currentMediaItem ?: return
        val mediaId = tail.id
        val (service, nativeId) = fullId(mediaId)?.let { Source.YANDEX to it }
            ?: vkId(mediaId)?.let { Source.VK to it }
            ?: app.duet.mobile.queue.localId(mediaId)?.let { Source.LOCAL to it }
            ?: return
        val title = lastItem.mediaMetadata.title?.toString().orEmpty()
        val artist = lastItem.mediaMetadata.artist?.toString().orEmpty()
        val dur = lastItem.mediaMetadata.durationMs?.coerceAtLeast(0L) ?: 0L
        val seedTrack = runCatching { Track(service, nativeId, title, artist, dur) }.getOrNull() ?: return

        autoplayJob = serviceScope.launch {
            try {
                val resolvedSeed = if (seedTrack.source == Source.LOCAL) {
                    Sources.findTwinInService(seedTrack, Source.YANDEX)
                        ?: Sources.findTwinInService(seedTrack, Source.VK)
                } else seedTrack
                if (!isActive || autoplayTail(player) != tail) return@launch
                if (resolvedSeed == null || !Sources.source(resolvedSeed.source).isConnected()) {
                    publishSessionExtras(overrideWaveError = appText(R.string.msg_autoplay_needs_a_connected_music_service))
                    return@launch
                }
                val followUp = waveEngine.startTrackWave(resolvedSeed)
                if (!isActive) return@launch
                if (followUp.isEmpty() || autoplayTail(player) != tail) {
                    waveEngine.stop()
                    return@launch
                }
                val items = followUp.map { it.streamSource().asMediaItem() }
                autoplayJob = null // Our own append and seek also trigger the listeners.
                player.addMediaItems(items)
                // Appending can itself change STATE_ENDED; use the validated old length.
                // Do not await network feedback between append and seek.
                player.seekTo(tail.count, 0L)
                player.prepare()
                player.play()
                schedulePrefetch(player)
                publishSessionExtras()
                DiagnosticsLog.record("AUTOPLAY", "Added ${items.size} similar tracks")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isActive) {
                    waveEngine.stop()
                    DiagnosticsLog.record("AUTOPLAY", "Failed: ${e.javaClass.simpleName}")
                    publishSessionExtras(overrideWaveError = appText(R.string.msg_couldn_t_find_similar_tracks))
                }
            } finally {
                if (autoplayJob === coroutineContext[Job]) autoplayJob = null
            }
        }
    }

    private fun maybeRefillWave(player: Player) {
        if (!waveEngine.needsRefill(player.currentMediaItemIndex, player.mediaItemCount)) return
        if (waveJob?.isActive == true) return
        waveJob = serviceScope.launch {
            publishSessionExtras(overrideWaveLoading = true)
            try {
                val more = waveEngine.fetchMore()
                if (isActive && more.isNotEmpty() && waveEngine.status.active) {
                    player.addMediaItems(more.map { it.streamSource().asMediaItem() })
                    schedulePrefetch(player)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep playing remaining items gracefully.
            } finally {
                publishSessionExtras()
            }
        }
    }

    private fun refreshWaveAfterTuning(player: Player) {
        waveEngine.onTuningChanged()
        if (!waveEngine.status.active) return
        if (waveEngine.status.mode == WaveMode.VK) return
        cancelAutoplay()
        waveJob?.cancel()
        waveJob = serviceScope.launch {
            publishSessionExtras(overrideWaveLoading = true)
            try {
                val fresh = waveEngine.fetchMore()
                if (isActive && fresh.isNotEmpty() && waveEngine.status.active) {
                    val cur = player.currentMediaItemIndex
                    val count = player.mediaItemCount
                    if (cur >= 0 && cur + 1 < count) {
                        player.removeMediaItems(cur + 1, count)
                    }
                    player.addMediaItems(fresh.map { it.streamSource().asMediaItem() })
                    schedulePrefetch(player)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep playing current track even if tuning refill failed.
            } finally {
                publishSessionExtras()
            }
        }
    }

    private fun publishSessionExtras(
        overrideWaveLoading: Boolean? = null,
        overrideWaveMode: WaveMode? = null,
        overrideWaveError: String? = null,
        overrideWaveSeedLabel: String? = null
    ) {
        if (!::session.isInitialized) return
        val sleep: SleepTimerState = if (::sleepTimer.isInitialized) sleepTimer.state else SleepTimerState()
        val shuffle = if (::persistence.isInitialized) persistence.isShuffleEnabled else false
        val wave: WaveStatus = if (::waveEngine.isInitialized) waveEngine.status else WaveStatus()
        session.setSessionExtras(Bundle().apply {
            putBoolean(PlaybackCommands.EXTRA_SHUFFLE_ENABLED, shuffle)
            putLong(PlaybackCommands.EXTRA_SLEEP_END_MS, sleep.endAtMs)
            putBoolean(PlaybackCommands.EXTRA_SLEEP_AFTER_TRACK, sleep.afterTrack)
            putBoolean(PlaybackCommands.EXTRA_WAVE_ACTIVE, wave.active)
            putString(PlaybackCommands.EXTRA_WAVE_MODE, (overrideWaveMode ?: wave.mode).name)
            putBoolean(PlaybackCommands.EXTRA_WAVE_LOADING, overrideWaveLoading ?: wave.loading)
            putString(PlaybackCommands.EXTRA_WAVE_ERROR, overrideWaveError ?: wave.error.orEmpty())
            putString(PlaybackCommands.EXTRA_WAVE_SEED_LABEL, overrideWaveSeedLabel ?: wave.seedLabel.orEmpty())
        })
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (::historyTracker.isInitialized) historyTracker.flushCurrent()
        persistence.flushOnStop()
        super.onTaskRemoved(rootIntent)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        if (controllerInfo.uid == applicationInfo.uid || controllerInfo.isTrusted) session else null

    override fun onDestroy() {
        prefetchJob?.cancel()
        waveJob?.cancel()
        fadeJob?.cancel()
        historyTickJob?.cancel()
        loudnessFetchJob?.cancel()
        audioEffects.release()
        sleepTimer.cancel()
        if (::historyTracker.isInitialized) historyTracker.flushCurrent()
        persistence.flushOnStop()
        session.player.removeListener(persistenceListener)
        session.player.removeListener(recovery)
        recovery.reset()
        serviceScope.cancel()
        session.player.release()
        session.release()
        super.onDestroy()
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun snapshotItems(
    count: Int,
    itemAt: (Int) -> MediaItem,
    currentIndex: Int = -1,
    currentDuration: Long = 0L
): QueueContent {
    if (count == 0) return QueueContent.Empty
    val items = ArrayList<PersistedQueueItem>(count)
    for (i in 0 until count) {
        val item = itemAt(i)
        val key = item.mediaId
        if (itemService(key) == null) return QueueContent.NonPersistable
        val metaDuration = item.mediaMetadata.durationMs?.coerceAtLeast(0L) ?: 0L
        val durationMs = if (metaDuration > 0L) metaDuration
            else if (i == currentIndex && currentDuration > 0L) currentDuration
            else 0L
        val coverUrl = item.mediaMetadata.artworkUri?.toString()?.takeIf(CoverCache::isSupportedCoverUri)
        items.add(
            PersistedQueueItem(
                key = key,
                title = item.mediaMetadata.title?.toString().orEmpty(),
                artist = item.mediaMetadata.artist?.toString().orEmpty(),
                durationMs = durationMs,
                occurrence = item.queueOccurrence,
                coverUrl = coverUrl
            )
        )
    }
    return QueueContent.Persistable(items)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class ExoQueuePort(private val player: Player) : QueuePlayerPort {
    override fun readContent(): QueueContent = snapshotItems(
        player.mediaItemCount, player::getMediaItemAt, player.currentMediaItemIndex, player.duration
    )

    override fun currentIndex(): Int = player.currentMediaItemIndex
    override fun currentPositionMs(): Long = player.currentPosition.coerceAtLeast(0L)
    override fun isPlaying(): Boolean = player.isPlaying
    override fun repeatMode(): Int = player.repeatMode

    override fun reconcile(items: List<PersistedQueueItem>, current: Int) {
        if (items.isEmpty()) { player.stop(); player.clearMediaItems(); return }
        val media = items.map { it.toQueueSource().asMediaItem() }
        val old = player.currentMediaItemIndex
        if (player.currentMediaItem?.mediaId != items[current].key) {
            restorePaused(items, current, 0, player.repeatMode)
            return
        }
        // Replace the two ranges around the current item, without restarting it.
        player.replaceMediaItems(old + 1, player.mediaItemCount, media.subList(current + 1, media.size))
        player.replaceMediaItems(0, old, media.subList(0, current))
    }

    override fun restorePaused(
        items: List<PersistedQueueItem>,
        startIndex: Int,
        positionMs: Long,
        repeatMode: Int
    ) {
        val mediaItems = items.map { it.toQueueSource().asMediaItem() }
        player.playWhenReady = false
        player.repeatMode = repeatMode
        player.setMediaItems(mediaItems, startIndex, positionMs)
    }
}

internal data class AutoplayTail(val count: Int, val id: String)

internal fun autoplayTailIfEligible(
    enabled: Boolean, offline: Boolean, ended: Boolean, wantsPlay: Boolean, repeating: Boolean,
    sleepAfterTrack: Boolean, count: Int, index: Int, id: String?
): AutoplayTail? {
    if (!enabled || offline || !ended || !wantsPlay || repeating || sleepAfterTrack) return null
    if (count <= 0 || index != count - 1 || id.isNullOrBlank()) return null
    return AutoplayTail(count, id)
}

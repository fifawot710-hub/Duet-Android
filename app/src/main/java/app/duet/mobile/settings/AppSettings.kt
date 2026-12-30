package app.duet.mobile.settings

import app.duet.mobile.appText
import app.duet.mobile.R
import app.duet.mobile.AppStrings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import app.duet.mobile.core.CoverCache
import app.duet.mobile.core.DuplicatePriority
import app.duet.mobile.playback.TrackWaveSource
import app.duet.mobile.core.LibrarySort
import app.duet.mobile.sources.Sources
import app.duet.mobile.sources.yandex.UncensorCatalog
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

internal enum class NotificationTapAction(private val labelId: Int, private val descriptionId: Int) {
    FULL_PLAYER(R.string.msg_full_player, R.string.msg_open_the_current_track_directly),
    OPEN_APP(R.string.msg_app, R.string.msg_return_to_the_last_open_tab);

    val label: String get() = appText(labelId)
    val description: String get() = appText(descriptionId)

    companion object {
        fun fromName(raw: String?): NotificationTapAction =
            entries.firstOrNull { it.name == raw } ?: FULL_PLAYER
    }
}

internal enum class StartTab(val index: Int, private val labelId: Int) {
    FAVORITES(1, R.string.msg_favorites_524),
    WAVE(0, R.string.msg_wave),
    SEARCH(2, R.string.msg_search),
    SETTINGS(3, R.string.msg_settings_526), PLAYLISTS(4, R.string.msg_playlists), HISTORY(5, R.string.msg_history), DOWNLOADS(6, R.string.msg_downloads);

    val label: String get() = appText(labelId)

    companion object {
        fun fromName(raw: String?): StartTab =
            entries.firstOrNull { it.name == raw || it.index.toString() == raw } ?: FAVORITES
    }
}

internal enum class AutoSyncPolicy(val intervalMs: Long?, private val labelId: Int, private val hintId: Int) {
    EVERY_15_MIN(15 * 60 * 1000L, R.string.msg_15_min, R.string.msg_check_for_changes_every_15_minutes),
    EVERY_HOUR(60 * 60 * 1000L, R.string.msg_1_hour, R.string.msg_check_for_changes_every_hour_in),
    MANUAL_ONLY(null, R.string.msg_manually, R.string.msg_refresh_only_by_swiping_down_or);

    val label: String get() = appText(labelId)
    val hint: String get() = appText(hintId)

    companion object {
        fun fromName(raw: String?): AutoSyncPolicy =
            entries.firstOrNull { it.name == raw } ?: EVERY_15_MIN
    }
}

internal enum class AudioQuality(val targetKbps: Int, private val labelId: Int, private val shortLabelId: Int, private val hintId: Int) {
    ECONOMY(128, R.string.msg_data_saver_up_to_128_kbps, R.string.msg_data_saver, R.string.msg_minimize_data_usage_and_download_size),
    STANDARD(192, R.string.msg_standard_192_kbps, R.string.msg_192_kbps, R.string.msg_balanced_quality_and_data_usage_default),
    HIGH(320, R.string.msg_high_320_kbps, R.string.msg_320_kbps, R.string.msg_highest_mp3_bitrate_available_on_yandex);

    val label: String get() = appText(labelId)
    val shortLabel: String get() = appText(shortLabelId)
    val hint: String get() = appText(hintId)

    companion object {
        fun fromName(raw: String?): AudioQuality =
            entries.firstOrNull { it.name == raw } ?: STANDARD
    }
}

internal enum class LoudnessTarget(val lufs: Float, private val labelId: Int) {
    QUIET(-16f, R.string.msg_quieter_16),
    STANDARD(-14f, R.string.msg_standard_14),
    LOUD(-11f, R.string.msg_louder_11);

    val label: String get() = appText(labelId)

    companion object {
        fun fromName(raw: String?): LoudnessTarget =
            entries.firstOrNull { it.name == raw } ?: STANDARD
    }
}

internal enum class LyricsAutoScroll(val delayMs: Long?, private val labelId: Int, private val hintId: Int) {
    OFF(null, R.string.msg_off, R.string.msg_auto_scroll_off_the_current_line),
    SEC_5(5_000L, R.string.msg_5_s, R.string.msg_return_to_the_current_line_5),
    SEC_10(10_000L, R.string.msg_10_s, R.string.msg_return_to_the_current_line_10),
    SEC_30(30_000L, R.string.msg_30_s, R.string.msg_read_ahead_for_30_seconds_before);

    val label: String get() = appText(labelId)
    val hint: String get() = appText(hintId)

    companion object {
        fun fromName(raw: String?): LyricsAutoScroll =
            entries.firstOrNull { it.name == raw } ?: SEC_10
    }
}

internal enum class EqPreset(private val labelId: Int, val bandsDb: List<Float>) {
    FLAT(R.string.msg_flat, listOf(0f, 0f, 0f, 0f, 0f)),
    BASS(R.string.msg_bass, listOf(5.5f, 3.0f, 0f, 0.5f, 1.5f)),
    ROCK(R.string.msg_rock, listOf(4.0f, 1.5f, -1.0f, 2.5f, 4.0f)),
    POP(R.string.msg_pop, listOf(-1.0f, 2.0f, 4.0f, 2.0f, -1.0f)),
    VOCAL(R.string.msg_vocals, listOf(-2.0f, 0f, 3.5f, 4.0f, 1.0f)),
    ELECTRONIC(R.string.msg_electronic, listOf(5.0f, 2.0f, -1.5f, 2.0f, 4.5f)),
    CUSTOM(R.string.msg_custom, listOf(0f, 0f, 0f, 0f, 0f));

    val label: String get() = appText(labelId)

    companion object {
        fun fromName(raw: String?): EqPreset =
            entries.firstOrNull { it.name == raw } ?: FLAT
    }
}

internal val COVER_CACHE_LIMITS_MB = listOf(30, 60, 100)
internal val SOFT_TRANSITION_OPTIONS_SEC = listOf(0, 2, 4, 6, 8)
internal val PLAYBACK_SPEED_OPTIONS = listOf(0.75f, 0.85f, 1.0f, 1.25f, 1.5f)
internal val MIN_LOCAL_DURATION_OPTIONS_SEC = listOf(0, 15, 30)

internal fun effectiveOfflineMode(
    manualOffline: Boolean,
    autoOfflineOnNoNetwork: Boolean,
    isOnline: Boolean
): Boolean = manualOffline || (autoOfflineOnNoNetwork && !isOnline)

internal fun coverCacheLimitHint(limitMb: Int): String = when (limitMb) {
    30 -> appText(R.string.msg_about_1_000_covers_older_ones)
    60 -> appText(R.string.msg_about_2_000_covers_older_ones)
    100 -> appText(R.string.msg_about_3_300_covers_enough_for)
    else -> appText(R.string.msg_older_covers_are_removed_automatically_when)
}

internal data class AppSettings(
    // App section
    val notificationTapAction: NotificationTapAction = NotificationTapAction.FULL_PLAYER,
    val startTab: StartTab = StartTab.FAVORITES,
    val keepScreenOnInPlayer: Boolean = false,
    val uncensorEnabled: Boolean = true,
    val uncensorUrl: String = UncensorCatalog.DEFAULT_INDEX_URL,
    val autoSyncPolicy: AutoSyncPolicy = AutoSyncPolicy.EVERY_15_MIN,
    val coverCacheLimitMb: Int = 30,
    val recentSearches: List<String> = emptyList(),
    val notificationPermissionAsked: Boolean = false,
    val diagnosticsUnlocked: Boolean = false,
    val historyEnabled: Boolean = true,
    val autoCheckUpdates: Boolean = true,
    val lastUpdateCheckMs: Long = 0L,
    val dismissedUpdateTag: String = "",
    val librarySort: LibrarySort = LibrarySort.ADDED_DESC,
    // Gestures / Swipes (all OFF by default, individually toggleable)
    val swipeListRightPlayNext: Boolean = false,
    val swipeListLeftAddEnd: Boolean = false,
    val swipeCoverNext: Boolean = false,
    val swipeCoverPrev: Boolean = false,
    // Playback section
    val audioQuality: AudioQuality = AudioQuality.STANDARD,
    val normalizeVolume: Boolean = false,
    val loudnessTarget: LoudnessTarget = LoudnessTarget.STANDARD,
    val vkBalanceDb: Float = 0f,
    val eqEnabled: Boolean = false,
    val eqPreset: EqPreset = EqPreset.FLAT,
    val eqBandsDb: List<Float> = EqPreset.FLAT.bandsDb,
    val softTransitionSec: Int = 0,
    val playbackSpeed: Float = 1.0f,
    val skipSilence: Boolean = false,
    val pauseOnDisconnect: Boolean = true,
    val autoRescueUnavailable: Boolean = false,
    val hideDuplicates: Boolean = false,
    val duplicatePriority: DuplicatePriority = DuplicatePriority.YANDEX_FIRST,
    val trackWaveSource: TrackWaveSource = TrackWaveSource.SAME,
    val autoplaySimilar: Boolean = false,
    val lyricsAutoScroll: LyricsAutoScroll = LyricsAutoScroll.SEC_10,
    val lyricsKeepScreenOn: Boolean = true,
    // Offline & Local music section
    val offlineMode: Boolean = false,
    val autoOfflineOnNoNetwork: Boolean = false,
    val downloadWifiOnly: Boolean = true,
    val preferDownloadedAudio: Boolean = true,
    val minLocalDurationSec: Int = 15
)



internal fun validateHttpsJsonUrl(raw: String): String? {
    val clean = raw.trim()
    if (clean.isEmpty() || clean.contains(' ') || !clean.startsWith("https://", ignoreCase = true)) return null
    return runCatching {
        val uri = URI(clean)
        if (uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null &&
            uri.port in listOf(-1, 443)
        ) clean else null
    }.getOrNull()
}

internal fun formatBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe < 1024L -> appText(R.string.msg_bytes, safe)
        safe < 1024L * 1024L -> appText(R.string.msg_kilobytes, safe / 1024L)
        safe < 1024L * 1024L * 1024L -> String.format(AppStrings.locale, appText(R.string.msg_megabytes), safe / (1024.0 * 1024.0))
        else -> String.format(AppStrings.locale, appText(R.string.msg_gigabytes), safe / (1024.0 * 1024.0 * 1024.0))
    }
}

internal fun formatDb(db: Float): String {
    val rounded = kotlin.math.round(db * 2f) / 2f
    val sign = if (rounded > 0f) "+" else ""
    return if (rounded == rounded.toInt().toFloat()) {
        appText(R.string.msg_db, sign, rounded.toInt())
    } else {
        appText(R.string.msg_db, sign, String.format(AppStrings.locale, "%.1f", rounded))
    }
}

internal fun formatSpeed(speed: Float): String = when {
    kotlin.math.abs(speed - 1.0f) < 0.01f -> "1×"
    kotlin.math.abs(speed - 1.5f) < 0.01f -> "1.5×"
    else -> String.format(Locale.US, "%.2f×", speed)
}

internal fun encodeRecentSearches(queries: List<String>): String =
    queries.map { it.replace('\n', ' ').trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase(Locale.ROOT) }
        .take(8)
        .joinToString("\n")

internal fun decodeRecentSearches(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    return raw.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase(Locale.ROOT) }
        .take(8)
        .toList()
}

internal fun encodeEqBands(bands: List<Float>): String =
    List(5) { idx -> (bands.getOrNull(idx) ?: 0f).coerceIn(-10f, 10f) }
        .joinToString(",") { String.format(Locale.US, "%.1f", it) }

internal fun decodeEqBands(raw: String?, fallback: List<Float> = EqPreset.FLAT.bandsDb): List<Float> {
    if (raw.isNullOrBlank()) return fallback
    val parts = raw.split(',')
    if (parts.size != 5) return fallback
    val parsed = parts.map { it.trim().toFloatOrNull()?.takeIf(Float::isFinite)?.coerceIn(-10f, 10f) }
    return if (parsed.any { it == null }) fallback else parsed.filterNotNull()
}

internal fun editEqBand(preset: EqPreset, stored: String?, index: Int, db: Float): String {
    val bands = if (preset == EqPreset.CUSTOM) decodeEqBands(stored) else preset.bandsDb
    val current = bands.toMutableList()
    current[index] = kotlin.math.round(db.coerceIn(-10f, 10f) * 2f) / 2f
    return encodeEqBands(current)
}

internal object AppSettingsStore {
    private val KEY_NOTIFICATION_TAP = stringPreferencesKey("notification_tap_action")
    private val KEY_START_TAB = stringPreferencesKey("start_tab")
    private val KEY_KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on_player")
    private val KEY_UNCENSOR_ENABLED = booleanPreferencesKey("uncensor_enabled")
    private val KEY_UNCENSOR_URL = stringPreferencesKey("uncensor_url")
    private val KEY_AUTO_SYNC = stringPreferencesKey("auto_sync_policy")
    private val KEY_COVER_LIMIT_MB = intPreferencesKey("cover_cache_limit_mb")
    private val KEY_RECENT_SEARCHES = stringPreferencesKey("recent_searches")
    private val KEY_NOTIF_PERM_ASKED = booleanPreferencesKey("notification_permission_asked")
    private val KEY_DIAGNOSTICS_UNLOCKED = booleanPreferencesKey("diagnostics_unlocked")
    private val KEY_HISTORY_ENABLED = booleanPreferencesKey("history_enabled")
    private val KEY_AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
    private val KEY_LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
    private val KEY_DISMISSED_UPDATE_TAG = stringPreferencesKey("dismissed_update_tag")
    private val KEY_LIBRARY_SORT = stringPreferencesKey("library_sort")

    private val KEY_SWIPE_LIST_RIGHT = booleanPreferencesKey("swipe_list_right_play_next")
    private val KEY_SWIPE_LIST_LEFT = booleanPreferencesKey("swipe_list_left_add_end")
    private val KEY_SWIPE_COVER_NEXT = booleanPreferencesKey("swipe_cover_next")
    private val KEY_SWIPE_COVER_PREV = booleanPreferencesKey("swipe_cover_prev")

    private val KEY_AUDIO_QUALITY = stringPreferencesKey("audio_quality")
    private val KEY_NORMALIZE_VOLUME = booleanPreferencesKey("normalize_volume")
    private val KEY_LOUDNESS_TARGET = stringPreferencesKey("loudness_target")
    private val KEY_VK_BALANCE_DB = floatPreferencesKey("vk_balance_db")
    private val KEY_EQ_ENABLED = booleanPreferencesKey("eq_enabled")
    private val KEY_EQ_PRESET = stringPreferencesKey("eq_preset")
    private val KEY_EQ_BANDS = stringPreferencesKey("eq_bands")
    private val KEY_SOFT_TRANSITION_SEC = intPreferencesKey("soft_transition_sec")
    private val KEY_PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
    private val KEY_SKIP_SILENCE = booleanPreferencesKey("skip_silence")
    private val KEY_PAUSE_ON_DISCONNECT = booleanPreferencesKey("pause_on_disconnect")
    private val KEY_AUTO_RESCUE_UNAVAILABLE = booleanPreferencesKey("auto_rescue_unavailable")
    private val KEY_HIDE_DUPLICATES = booleanPreferencesKey("hide_duplicates")
    private val KEY_DUPLICATE_PRIORITY = stringPreferencesKey("duplicate_priority")
    private val KEY_TRACK_WAVE_SOURCE = stringPreferencesKey("track_wave_source")
    private val KEY_AUTOPLAY_SIMILAR = booleanPreferencesKey("autoplay_similar")
    private val KEY_LYRICS_AUTO_SCROLL = stringPreferencesKey("lyrics_auto_scroll")
    private val KEY_LYRICS_KEEP_SCREEN_ON = booleanPreferencesKey("lyrics_keep_screen_on")

    private val KEY_OFFLINE_MODE = booleanPreferencesKey("offline_mode")
    private val KEY_AUTO_OFFLINE_NO_NET = booleanPreferencesKey("auto_offline_no_network")
    private val KEY_DOWNLOAD_WIFI_ONLY = booleanPreferencesKey("download_wifi_only")
    private val KEY_PREFER_DOWNLOADED = booleanPreferencesKey("prefer_downloaded_audio")
    private val KEY_MIN_LOCAL_DURATION_SEC = intPreferencesKey("min_local_duration_sec")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var dataStore: DataStore<Preferences>? = null
    private class PendingChange(
        val block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit,
        val onSaved: (() -> Unit)?
    )
    private val writes = Channel<PendingChange>(Channel.UNLIMITED)
    private val errors = Channel<String>(Channel.CONFLATED)
    val storageErrors = errors.receiveAsFlow()
    private var appContext: Context? = null

    private val _state = MutableStateFlow(AppSettings())
    val state: StateFlow<AppSettings> = _state.asStateFlow()
    // Theme changes must not notify the audio service or restart network work.
    private val _interface = MutableStateFlow(InterfaceSettings())
    val interfaceSettings = _interface.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (dataStore != null) return
        val app = context.applicationContext
        appContext = app
        AppStrings.init(app)
        val ds = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = scope,
            produceFile = { app.preferencesDataStoreFile("duet_settings") }
        )
        dataStore = ds
        scope.launch {
            for (change in writes) {
                try {
                    ds.edit { change.block(it) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    errors.trySend(appText(R.string.msg_couldn_t_save_setting_check_free))
                    continue
                }
                change.onSaved?.let { saved -> scope.launch(Dispatchers.Main) { saved() } }
            }
        }
        scope.launch {
            ds.data
                .retryWhen { cause, attempt ->
                    if (cause is kotlinx.coroutines.CancellationException) throw cause
                    if (attempt == 0L) errors.trySend(appText(R.string.msg_couldn_t_read_settings_retrying))
                    kotlinx.coroutines.delay(1000L * (attempt + 1).coerceAtMost(15))
                    true
                }
                .collect { prefs ->
                    val eqPreset = EqPreset.fromName(prefs[KEY_EQ_PRESET])
                    val eqBands = if (eqPreset == EqPreset.CUSTOM) {
                        decodeEqBands(prefs[KEY_EQ_BANDS], EqPreset.FLAT.bandsDb)
                    } else {
                        eqPreset.bandsDb
                    }
                    AppStrings.update(AppearancePrefs.language(prefs))
                    _interface.value = InterfaceSettings(
                        design = ThemeHistory.read(prefs),
                        themes = ThemeShelf.read(prefs),
                        mediaExtras = prefs[ThemeShelf.actions] ?: 0,
                        localFont = prefs[ThemeShelf.font],
                        localImage = prefs[ThemeShelf.image],
                        screens = ScreenPrefs.read(prefs),
                        previous = ThemeHistory.previous(prefs),
                        appearance = AppearancePrefs.read(prefs),
                        previewLook = AppearancePrefs.preview(prefs),
                        language = AppearancePrefs.language(prefs)
                    )
                    val parsed = AppSettings(
                        notificationTapAction = NotificationTapAction.fromName(prefs[KEY_NOTIFICATION_TAP]),
                        startTab = StartTab.fromName(prefs[KEY_START_TAB]),
                        keepScreenOnInPlayer = prefs[KEY_KEEP_SCREEN_ON] ?: false,
                        uncensorEnabled = prefs[KEY_UNCENSOR_ENABLED] ?: true,
                        uncensorUrl = validateHttpsJsonUrl(prefs[KEY_UNCENSOR_URL].orEmpty())
                            ?: UncensorCatalog.DEFAULT_INDEX_URL,
                        autoSyncPolicy = AutoSyncPolicy.fromName(prefs[KEY_AUTO_SYNC]),
                        coverCacheLimitMb = prefs[KEY_COVER_LIMIT_MB]
                            ?.takeIf { it in COVER_CACHE_LIMITS_MB } ?: 30,
                        recentSearches = decodeRecentSearches(prefs[KEY_RECENT_SEARCHES]),
                        notificationPermissionAsked = prefs[KEY_NOTIF_PERM_ASKED] ?: false,
                        diagnosticsUnlocked = prefs[KEY_DIAGNOSTICS_UNLOCKED] ?: false,
                        historyEnabled = prefs[KEY_HISTORY_ENABLED] ?: true,
                        autoCheckUpdates = prefs[KEY_AUTO_CHECK_UPDATES] ?: true,
                        lastUpdateCheckMs = (prefs[KEY_LAST_UPDATE_CHECK_MS] ?: 0L).coerceAtLeast(0L),
                        dismissedUpdateTag = prefs[KEY_DISMISSED_UPDATE_TAG].orEmpty(),
                        librarySort = LibrarySort.fromName(prefs[KEY_LIBRARY_SORT]),
                        swipeListRightPlayNext = prefs[KEY_SWIPE_LIST_RIGHT] ?: false,
                        swipeListLeftAddEnd = prefs[KEY_SWIPE_LIST_LEFT] ?: false,
                        swipeCoverNext = prefs[KEY_SWIPE_COVER_NEXT] ?: false,
                        swipeCoverPrev = prefs[KEY_SWIPE_COVER_PREV] ?: false,
                        audioQuality = AudioQuality.fromName(prefs[KEY_AUDIO_QUALITY]),
                        normalizeVolume = prefs[KEY_NORMALIZE_VOLUME] ?: false,
                        loudnessTarget = LoudnessTarget.fromName(prefs[KEY_LOUDNESS_TARGET]),
                        vkBalanceDb = (prefs[KEY_VK_BALANCE_DB] ?: 0f).coerceIn(-6f, 6f),
                        eqEnabled = prefs[KEY_EQ_ENABLED] ?: false,
                        eqPreset = eqPreset,
                        eqBandsDb = eqBands,
                        softTransitionSec = prefs[KEY_SOFT_TRANSITION_SEC]
                            ?.takeIf { it in SOFT_TRANSITION_OPTIONS_SEC } ?: 0,
                        playbackSpeed = prefs[KEY_PLAYBACK_SPEED]
                            ?.takeIf { it in PLAYBACK_SPEED_OPTIONS } ?: 1.0f,
                        skipSilence = prefs[KEY_SKIP_SILENCE] ?: false,
                        pauseOnDisconnect = prefs[KEY_PAUSE_ON_DISCONNECT] ?: true,
                        autoRescueUnavailable = prefs[KEY_AUTO_RESCUE_UNAVAILABLE] ?: false,
                        hideDuplicates = prefs[KEY_HIDE_DUPLICATES] ?: false,
                        duplicatePriority = DuplicatePriority.fromName(prefs[KEY_DUPLICATE_PRIORITY]),
                        trackWaveSource = TrackWaveSource.read(prefs[KEY_TRACK_WAVE_SOURCE]),
                        autoplaySimilar = prefs[KEY_AUTOPLAY_SIMILAR] ?: false,
                        lyricsAutoScroll = LyricsAutoScroll.fromName(prefs[KEY_LYRICS_AUTO_SCROLL]),
                        lyricsKeepScreenOn = prefs[KEY_LYRICS_KEEP_SCREEN_ON] ?: true,
                        offlineMode = prefs[KEY_OFFLINE_MODE] ?: false,
                        autoOfflineOnNoNetwork = prefs[KEY_AUTO_OFFLINE_NO_NET] ?: false,
                        downloadWifiOnly = prefs[KEY_DOWNLOAD_WIFI_ONLY] ?: true,
                        preferDownloadedAudio = prefs[KEY_PREFER_DOWNLOADED] ?: true,
                        minLocalDurationSec = prefs[KEY_MIN_LOCAL_DURATION_SEC]
                            ?.takeIf { it in MIN_LOCAL_DURATION_OPTIONS_SEC } ?: 15
                    )
                    val behaviorChanged = !_loaded.value || parsed != _state.value
                    _state.value = parsed
                    _loaded.value = true
                    if (behaviorChanged) applySideEffects(parsed)
                }
        }
    }

    private fun applySideEffects(settings: AppSettings) {
        appContext?.let { CoverCache.setMaxDiskMb(it, settings.coverCacheLimitMb) }
        Sources.applyUncensorSettings(enabled = settings.uncensorEnabled, url = settings.uncensorUrl)
    }

    fun setNotificationTapAction(action: NotificationTapAction) = update { it[KEY_NOTIFICATION_TAP] = action.name }
    fun setStartTab(tab: StartTab) = update { it[KEY_START_TAB] = tab.name }
    fun setKeepScreenOnInPlayer(enabled: Boolean) = update { it[KEY_KEEP_SCREEN_ON] = enabled }
    fun setUncensorEnabled(enabled: Boolean) = update { it[KEY_UNCENSOR_ENABLED] = enabled }

    fun setUncensorUrl(rawUrl: String, onSaved: (() -> Unit)? = null): Boolean {
        val valid = validateHttpsJsonUrl(rawUrl) ?: return false
        update(onSaved) { it[KEY_UNCENSOR_URL] = valid }
        return true
    }

    fun setAutoSyncPolicy(policy: AutoSyncPolicy) = update { it[KEY_AUTO_SYNC] = policy.name }

    fun setCoverCacheLimitMb(limitMb: Int) {
        val normalized = if (limitMb in COVER_CACHE_LIMITS_MB) limitMb else 30
        update { it[KEY_COVER_LIMIT_MB] = normalized }
    }

    fun saveRecentSearches(queries: List<String>) = update { it[KEY_RECENT_SEARCHES] = encodeRecentSearches(queries) }
    fun clearRecentSearches(onSaved: (() -> Unit)? = null) = update(onSaved) { it.remove(KEY_RECENT_SEARCHES) }
    fun markNotificationPermissionAsked() = update { it[KEY_NOTIF_PERM_ASKED] = true }
    fun setDiagnosticsUnlocked(unlocked: Boolean, onSaved: (() -> Unit)? = null) = update(onSaved) { it[KEY_DIAGNOSTICS_UNLOCKED] = unlocked }
    fun setHistoryEnabled(enabled: Boolean) = update { it[KEY_HISTORY_ENABLED] = enabled }
    fun setAutoCheckUpdates(enabled: Boolean) = update { it[KEY_AUTO_CHECK_UPDATES] = enabled }
    fun setLastUpdateCheckMs(ms: Long) = update { it[KEY_LAST_UPDATE_CHECK_MS] = ms.coerceAtLeast(0L) }
    fun setDismissedUpdateTag(tag: String) = update { it[KEY_DISMISSED_UPDATE_TAG] = tag }
    fun setLibrarySort(sort: LibrarySort) = update { it[KEY_LIBRARY_SORT] = sort.name }
    fun setSwipeListRightPlayNext(enabled: Boolean) = update { it[KEY_SWIPE_LIST_RIGHT] = enabled }
    fun setSwipeListLeftAddEnd(enabled: Boolean) = update { it[KEY_SWIPE_LIST_LEFT] = enabled }
    fun setSwipeCoverNext(enabled: Boolean) = update { it[KEY_SWIPE_COVER_NEXT] = enabled }
    fun setSwipeCoverPrev(enabled: Boolean) = update { it[KEY_SWIPE_COVER_PREV] = enabled }

    fun setAudioQuality(quality: AudioQuality) = update { it[KEY_AUDIO_QUALITY] = quality.name }
    fun setNormalizeVolume(enabled: Boolean) = update { it[KEY_NORMALIZE_VOLUME] = enabled }
    fun setLoudnessTarget(target: LoudnessTarget) = update { it[KEY_LOUDNESS_TARGET] = target.name }

    fun setVkBalanceDb(db: Float) {
        val snapped = (kotlin.math.round(db.coerceIn(-6f, 6f) * 2f) / 2f)
        update { it[KEY_VK_BALANCE_DB] = snapped }
    }

    fun setEqEnabled(enabled: Boolean) = update { it[KEY_EQ_ENABLED] = enabled }

    fun setEqPreset(preset: EqPreset) = update { prefs ->
        prefs[KEY_EQ_PRESET] = preset.name
        if (preset != EqPreset.CUSTOM) {
            prefs[KEY_EQ_BANDS] = encodeEqBands(preset.bandsDb)
        }
    }

    fun setEqBandDb(bandIndex: Int, db: Float) {
        if (bandIndex !in 0 until 5) return
        if (!db.isFinite()) return
        update { prefs ->
            val preset = EqPreset.fromName(prefs[KEY_EQ_PRESET])
            prefs[KEY_EQ_BANDS] = editEqBand(preset, prefs[KEY_EQ_BANDS], bandIndex, db)
            prefs[KEY_EQ_PRESET] = EqPreset.CUSTOM.name
        }
    }

    fun setSoftTransitionSec(seconds: Int) {
        val normalized = if (seconds in SOFT_TRANSITION_OPTIONS_SEC) seconds else 0
        update { it[KEY_SOFT_TRANSITION_SEC] = normalized }
    }

    fun setPlaybackSpeed(speed: Float) {
        val normalized = PLAYBACK_SPEED_OPTIONS.minByOrNull { kotlin.math.abs(it - speed) } ?: 1.0f
        update { it[KEY_PLAYBACK_SPEED] = normalized }
    }

    fun setSkipSilence(enabled: Boolean) = update { it[KEY_SKIP_SILENCE] = enabled }
    fun setPauseOnDisconnect(enabled: Boolean) = update { it[KEY_PAUSE_ON_DISCONNECT] = enabled }
    fun setAutoRescueUnavailable(enabled: Boolean) = update { it[KEY_AUTO_RESCUE_UNAVAILABLE] = enabled }
    fun setHideDuplicates(enabled: Boolean) = update { it[KEY_HIDE_DUPLICATES] = enabled }
    fun setDuplicatePriority(priority: DuplicatePriority) = update { it[KEY_DUPLICATE_PRIORITY] = priority.name }
    fun setTrackWaveSource(choice: TrackWaveSource) = update { it[KEY_TRACK_WAVE_SOURCE] = choice.name }
    fun setAutoplaySimilar(enabled: Boolean) = update { it[KEY_AUTOPLAY_SIMILAR] = enabled }
    fun setLyricsAutoScroll(mode: LyricsAutoScroll) = update { it[KEY_LYRICS_AUTO_SCROLL] = mode.name }
    fun setLyricsKeepScreenOn(enabled: Boolean) = update { it[KEY_LYRICS_KEEP_SCREEN_ON] = enabled }

    fun setOfflineMode(enabled: Boolean) = update { it[KEY_OFFLINE_MODE] = enabled }
    fun setAutoOfflineOnNoNetwork(enabled: Boolean) = update { it[KEY_AUTO_OFFLINE_NO_NET] = enabled }
    fun setDownloadWifiOnly(enabled: Boolean) = update { it[KEY_DOWNLOAD_WIFI_ONLY] = enabled }
    fun setPreferDownloadedAudio(enabled: Boolean) = update { it[KEY_PREFER_DOWNLOADED] = enabled }
    fun setMinLocalDurationSec(seconds: Int) {
        val normalized = if (seconds in MIN_LOCAL_DURATION_OPTIONS_SEC) seconds else 15
        update { it[KEY_MIN_LOCAL_DURATION_SEC] = normalized }
    }

    fun resetAppSection(onSaved: (() -> Unit)? = null) = update(onSaved, ::resetAppPreferences)

    // Reset preferences, never user data, privacy choices or update decisions.
    internal fun resetAppPreferences(prefs: androidx.datastore.preferences.core.MutablePreferences) {
        prefs.remove(KEY_NOTIFICATION_TAP)
        prefs.remove(KEY_START_TAB)
        prefs.remove(KEY_KEEP_SCREEN_ON)
        prefs.remove(KEY_UNCENSOR_ENABLED)
        prefs.remove(KEY_UNCENSOR_URL)
        prefs.remove(KEY_AUTO_SYNC)
        prefs.remove(KEY_COVER_LIMIT_MB)
        prefs.remove(KEY_SWIPE_LIST_RIGHT)
        prefs.remove(KEY_SWIPE_LIST_LEFT)
        prefs.remove(KEY_SWIPE_COVER_NEXT)
        prefs.remove(KEY_SWIPE_COVER_PREV)
    }

    fun resetPlaybackSection(onSaved: (() -> Unit)? = null) = update(onSaved) { prefs ->
        prefs.remove(KEY_AUDIO_QUALITY)
        prefs.remove(KEY_NORMALIZE_VOLUME)
        prefs.remove(KEY_LOUDNESS_TARGET)
        prefs.remove(KEY_VK_BALANCE_DB)
        prefs.remove(KEY_EQ_ENABLED)
        prefs.remove(KEY_EQ_PRESET)
        prefs.remove(KEY_EQ_BANDS)
        prefs.remove(KEY_SOFT_TRANSITION_SEC)
        prefs.remove(KEY_PLAYBACK_SPEED)
        prefs.remove(KEY_SKIP_SILENCE)
        prefs.remove(KEY_PAUSE_ON_DISCONNECT)
        prefs.remove(KEY_AUTO_RESCUE_UNAVAILABLE)
        prefs.remove(KEY_HIDE_DUPLICATES)
        prefs.remove(KEY_DUPLICATE_PRIORITY)
        prefs.remove(KEY_TRACK_WAVE_SOURCE)
        prefs.remove(KEY_AUTOPLAY_SIMILAR)
        prefs.remove(KEY_LYRICS_AUTO_SCROLL)
        prefs.remove(KEY_LYRICS_KEEP_SCREEN_ON)
    }

    // Resolve the previous preset inside the serialized write, including rapid taps.
    fun quickPreset(look: Look) = update { val old = ThemeHistory.read(it); ThemeHistory.commit(it, old, old.quickBase(look)) }
    fun restoreDesign(expected: ThemeDraft, previous: ThemeDraft) = update {
        val colors = it[ThemeShelf.previousColors]?.let(VisualTheme::parse)
        if (colors == null) ThemeHistory.commit(it, expected, previous)
        else {
            check(ThemeHistory.read(it) == expected)
            ThemeShelf.apply(it, VisualTheme.from(expected, ScreenPrefs.read(it)), colors)
        }
    }
    fun chooseAccent(rgb: Int) = update {
        val old = VisualTheme.from(ThemeHistory.read(it), ScreenPrefs.read(it))
        ThemeShelf.apply(it, old, VisualTheme(old.draft.accent(rgb)))
    }
    suspend fun applyVisual(old: VisualTheme, next: VisualTheme) {
        checkNotNull(dataStore).edit { ThemeShelf.apply(it, old, next) }
    }
    suspend fun changeShelf(original: Map<String,VisualTheme>, old: String?, name: String?, value: VisualTheme?) {
        checkNotNull(dataStore).edit { ThemeShelf.change(it, original, old, name, value) }
    }
    fun toggleExtra(bit: Int) = update {
        it[ThemeShelf.actions] = ((it[ThemeShelf.actions] ?: 0) xor bit) and 3
    }
    suspend fun privateStyle(font: Boolean, old: String?, next: String?) {
        checkNotNull(dataStore).edit {
            val key = if (font) ThemeShelf.font else ThemeShelf.image
            check(it[key] == old)
            if (next == null) it.remove(key) else it[key] = next
        }
    }
    suspend fun applyDesign(expected: ThemeDraft, next: ThemeDraft) {
        checkNotNull(dataStore).edit { ThemeHistory.commit(it, expected, next) }
    }
    suspend fun applyStudio(expected: StudioDraft, draft: StudioDraft) {
        checkNotNull(dataStore).edit { p ->
            check(StudioDraft.from(ScreenPrefs.read(p)) == expected)
            val raw = draft.layout.encode()
            require(Studio.decode(raw) == draft.layout)
            p[Studio.key] = raw
            p[ControlSet.TRANSPORT.key] = draft.transport.encode()
            p[ControlSet.TOOLS.key] = draft.tools.encode()
        }
    }

    fun screen(o: ScreenOpt, value: Int) = update {
        if (o == ScreenOpt.DYNAMIC) it.remove(ThemeShelf.previousColors)
        it[ScreenPrefs.key(o)] = value.coerceIn(o.min,o.max)
    }
    fun controls(set: ControlSet, order: ControlOrder) = update {
        val safe = set.read(order.encode())
        it[set.key] = safe.encode()
        if (set == ControlSet.TABS && StartTab.fromName(it[KEY_START_TAB]).index !in safe.shown)
            it[KEY_START_TAB] = StartTab.entries.first { tab -> tab.index == safe.active.first() }.name
    }
    fun freeze(rgb: Int?) = update {
        it.remove(ThemeShelf.previousColors)
        if (rgb == null) it.remove(ScreenPrefs.freeze) else it[ScreenPrefs.freeze] = rgb and 0xffffff
    }
    fun resetScreen(group: Int) = update { p ->
        ScreenOpt.entries.filter { it.group == group }.forEach { p.remove(ScreenPrefs.key(it)) }
        when (group) {
            1 -> { p.remove(ControlSet.TABS.key); p.remove(KEY_START_TAB) }
            2 -> p.remove(ControlSet.MINI.key)
            3 -> { p.remove(ScreenPrefs.freeze); p.remove(ThemeShelf.previousColors) }
            6 -> {
                p.remove(ControlSet.TOOLS.key)
                p.remove(ControlSet.TRANSPORT.key)
            }
            else -> Unit
        }
    }
    fun setLanguage(value: AppLanguage) = update { AppearancePrefs.setLanguage(it, value) }
    fun setAppearance(value: Appearance) = update { AppearancePrefs.write(it, value) }

    private fun update(onSaved: (() -> Unit)? = null, block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        if (dataStore == null || writes.trySend(PendingChange(block, onSaved)).isFailure) {
            errors.trySend(appText(R.string.msg_settings_unavailable_try_again))
        }
    }
}

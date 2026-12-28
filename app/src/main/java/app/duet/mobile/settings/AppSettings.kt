package app.duet.mobile.settings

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

internal enum class NotificationTapAction(val label: String, val description: String) {
    FULL_PLAYER("Большой плеер", "Сразу открывать экран текущего трека"),
    OPEN_APP("Приложение", "Возвращаться на последнюю открытую вкладку");

    companion object {
        fun fromName(raw: String?): NotificationTapAction =
            entries.firstOrNull { it.name == raw } ?: FULL_PLAYER
    }
}

internal enum class StartTab(val index: Int, val label: String) {
    FAVORITES(1, "Избранное"),
    WAVE(0, "Волна"),
    SEARCH(2, "Поиск"),
    SETTINGS(3, "Настройки"), PLAYLISTS(4, "Плейлисты"), HISTORY(5, "История"), DOWNLOADS(6, "Загрузки");

    companion object {
        fun fromName(raw: String?): StartTab =
            entries.firstOrNull { it.name == raw || it.index.toString() == raw } ?: FAVORITES
    }
}

internal enum class AutoSyncPolicy(val intervalMs: Long?, val label: String, val hint: String) {
    EVERY_15_MIN(15 * 60 * 1000L, "15 мин", "Тихо проверять изменения раз в 15 минут"),
    EVERY_HOUR(60 * 60 * 1000L, "1 час", "Тихо проверять изменения раз в час"),
    MANUAL_ONLY(null, "Вручную", "Обновлять только свайпом вниз или кнопкой");

    companion object {
        fun fromName(raw: String?): AutoSyncPolicy =
            entries.firstOrNull { it.name == raw } ?: EVERY_15_MIN
    }
}

internal enum class AudioQuality(val targetKbps: Int, val label: String, val shortLabel: String, val hint: String) {
    ECONOMY(128, "Экономия (до 128 кбит/с)", "Экономия", "Минимум трафика и веса файлов при загрузке"),
    STANDARD(192, "Базовый (192 кбит/с)", "192 кбит/с", "Сбалансированное качество и трафик — по умолчанию"),
    HIGH(320, "Высокий (320 кбит/с)", "320 кбит/с", "Максимальный доступный битрейт MP3 Яндекса");

    companion object {
        fun fromName(raw: String?): AudioQuality =
            entries.firstOrNull { it.name == raw } ?: STANDARD
    }
}

internal enum class LoudnessTarget(val lufs: Float, val label: String) {
    QUIET(-16f, "Тише (-16)"),
    STANDARD(-14f, "Стандарт (-14)"),
    LOUD(-11f, "Громче (-11)");

    companion object {
        fun fromName(raw: String?): LoudnessTarget =
            entries.firstOrNull { it.name == raw } ?: STANDARD
    }
}

internal enum class LyricsAutoScroll(val delayMs: Long?, val label: String, val hint: String) {
    OFF(null, "Выкл", "Текст не прокручивается сам — активная строка подсвечивается, вернуться можно кнопкой"),
    SEC_5(5_000L, "5 с", "Быстрый возврат к текущей строке через 5 секунд после прокрутки"),
    SEC_10(10_000L, "10 с", "Возврат к текущей строке через 10 секунд после прокрутки — по умолчанию"),
    SEC_30(30_000L, "30 с", "Спокойно читайте текст вперёд — возврат к текущей строке через 30 секунд");

    companion object {
        fun fromName(raw: String?): LyricsAutoScroll =
            entries.firstOrNull { it.name == raw } ?: SEC_10
    }
}

internal enum class EqPreset(val label: String, val bandsDb: List<Float>) {
    FLAT("Ровный", listOf(0f, 0f, 0f, 0f, 0f)),
    BASS("Бас", listOf(5.5f, 3.0f, 0f, 0.5f, 1.5f)),
    ROCK("Рок", listOf(4.0f, 1.5f, -1.0f, 2.5f, 4.0f)),
    POP("Поп", listOf(-1.0f, 2.0f, 4.0f, 2.0f, -1.0f)),
    VOCAL("Вокал", listOf(-2.0f, 0f, 3.5f, 4.0f, 1.0f)),
    ELECTRONIC("Электроника", listOf(5.0f, 2.0f, -1.5f, 2.0f, 4.5f)),
    CUSTOM("Свой", listOf(0f, 0f, 0f, 0f, 0f));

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
    30 -> "Примерно до 1 000 обложек · старые удаляются сами"
    60 -> "Примерно до 2 000 обложек · старые удаляются сами"
    100 -> "Примерно до 3 300 обложек · хватит на большую коллекцию"
    else -> "Старые обложки удаляются автоматически при заполнении"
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

private val RU_LOCALE: Locale = Locale.forLanguageTag("ru")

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
        safe < 1024L -> "$safe Б"
        safe < 1024L * 1024L -> "${safe / 1024L} КБ"
        safe < 1024L * 1024L * 1024L -> String.format(RU_LOCALE, "%.1f МБ", safe / (1024.0 * 1024.0))
        else -> String.format(RU_LOCALE, "%.2f ГБ", safe / (1024.0 * 1024.0 * 1024.0))
    }
}

internal fun formatDb(db: Float): String {
    val rounded = kotlin.math.round(db * 2f) / 2f
    val sign = if (rounded > 0f) "+" else ""
    return if (rounded == rounded.toInt().toFloat()) {
        "$sign${rounded.toInt()} дБ"
    } else {
        "$sign${String.format(RU_LOCALE, "%.1f", rounded)} дБ"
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
    private val writes = Channel<(androidx.datastore.preferences.core.MutablePreferences) -> Unit>(Channel.UNLIMITED)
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
        val ds = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = scope,
            produceFile = { app.preferencesDataStoreFile("duet_settings") }
        )
        dataStore = ds
        scope.launch {
            for (change in writes) {
                try {
                    ds.edit { change(it) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    errors.trySend("Не удалось сохранить настройку. Проверьте свободное место и повторите.")
                }
            }
        }
        scope.launch {
            ds.data
                .retryWhen { cause, attempt ->
                    if (cause is kotlinx.coroutines.CancellationException) throw cause
                    if (attempt == 0L) errors.trySend("Не удалось прочитать настройки. Повторяем попытку.")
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

    fun setUncensorUrl(rawUrl: String): Boolean {
        val valid = validateHttpsJsonUrl(rawUrl) ?: return false
        update { it[KEY_UNCENSOR_URL] = valid }
        return true
    }

    fun setAutoSyncPolicy(policy: AutoSyncPolicy) = update { it[KEY_AUTO_SYNC] = policy.name }

    fun setCoverCacheLimitMb(limitMb: Int) {
        val normalized = if (limitMb in COVER_CACHE_LIMITS_MB) limitMb else 30
        update { it[KEY_COVER_LIMIT_MB] = normalized }
    }

    fun saveRecentSearches(queries: List<String>) = update { it[KEY_RECENT_SEARCHES] = encodeRecentSearches(queries) }
    fun clearRecentSearches() = update { it.remove(KEY_RECENT_SEARCHES) }
    fun markNotificationPermissionAsked() = update { it[KEY_NOTIF_PERM_ASKED] = true }
    fun setDiagnosticsUnlocked(unlocked: Boolean) = update { it[KEY_DIAGNOSTICS_UNLOCKED] = unlocked }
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

    fun resetAppSection() = update { prefs ->
        prefs.remove(KEY_NOTIFICATION_TAP)
        prefs.remove(KEY_START_TAB)
        prefs.remove(KEY_KEEP_SCREEN_ON)
        prefs.remove(KEY_UNCENSOR_ENABLED)
        prefs.remove(KEY_UNCENSOR_URL)
        prefs.remove(KEY_AUTO_SYNC)
        prefs.remove(KEY_COVER_LIMIT_MB)
        prefs.remove(KEY_RECENT_SEARCHES)
        prefs.remove(KEY_HISTORY_ENABLED)
        prefs.remove(KEY_AUTO_CHECK_UPDATES)
        prefs.remove(KEY_DISMISSED_UPDATE_TAG)
        prefs.remove(KEY_SWIPE_LIST_RIGHT)
        prefs.remove(KEY_SWIPE_LIST_LEFT)
        prefs.remove(KEY_SWIPE_COVER_NEXT)
        prefs.remove(KEY_SWIPE_COVER_PREV)
    }

    fun resetPlaybackSection() = update { prefs ->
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

    private fun update(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        if (dataStore == null || writes.trySend(block).isFailure) {
            errors.trySend("Настройки пока недоступны. Повторите попытку.")
        }
    }
}

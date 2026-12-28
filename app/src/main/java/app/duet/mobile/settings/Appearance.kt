package app.duet.mobile.settings

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.util.Locale

internal enum class AppLanguage(val tag: String) {
    SYSTEM(""), RUSSIAN("ru"), ENGLISH("en");

    fun resolve(system: Locale): Locale = if (this == SYSTEM) system else Locale.forLanguageTag(tag)
}

internal enum class Look { SYSTEM, LIGHT, DARK, MIDNIGHT, CLASSIC;
    fun resolve(systemDark: Boolean): Look = when {
        this != SYSTEM -> this
        systemDark -> DARK
        else -> LIGHT
    }
}

internal data class InterfaceSettings(
    val themes: Map<String,VisualTheme> = emptyMap(),
    val mediaExtras: Int = 0,
    val localFont: String? = null,
    val localImage: String? = null,
    val screens: ScreenPrefs = ScreenPrefs(),
    val design: ThemeDraft = ThemeDraft(),
    val previous: ThemeDraft? = null,
    val appearance: Appearance = Appearance(),
    val previewLook: Look? = null,
    val language: AppLanguage = AppLanguage.SYSTEM
)

internal data class Appearance(
    val base: Look = Look.SYSTEM,
    val player: Look? = null,
    val lyrics: Look? = null
) {
    fun resolve(systemDark: Boolean, override: Look? = null) = (override ?: base).resolve(systemDark)
}

// Same serialized DataStore writer as playback preferences, disjoint keys.
// Missing overrides mean inheritance; SYSTEM is a deliberate override, not inheritance.
internal object AppearancePrefs {
    private val version = intPreferencesKey("appearance_format")
    private val base = stringPreferencesKey("appearance_base")
    private val player = stringPreferencesKey("appearance_player")
    private val lyrics = stringPreferencesKey("appearance_lyrics")
    private val language = stringPreferencesKey("app_language")
    private val preview = stringPreferencesKey("appearance_preview")

    private fun look(value: String?) = Look.entries.find { it.name == value }

    fun read(p: Preferences): Appearance {
        if (p[version] != 1) return Appearance()
        return Appearance(look(p[base]) ?: Look.SYSTEM, look(p[player]), look(p[lyrics]))
    }

    fun write(p: MutablePreferences, value: Appearance) {
        check(p[version] == null || p[version] == 1)
        p[version] = 1
        p[base] = value.base.name
        if (value.player == null) p.remove(player) else p[player] = value.player.name
        if (value.lyrics == null) p.remove(lyrics) else p[lyrics] = value.lyrics.name
    }

    fun language(p: Preferences) = AppLanguage.entries.find { it.tag == p[language] } ?: AppLanguage.SYSTEM
    fun setLanguage(p: MutablePreferences, value: AppLanguage) { p[language] = value.tag }

    // An alpha preview is not an applied theme, including after a future upgrade.
    fun preview(p: Preferences) = look(p[preview])
    fun setPreview(p: MutablePreferences, value: Look) { p[preview] = value.name }
}

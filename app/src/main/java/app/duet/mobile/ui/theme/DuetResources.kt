package app.duet.mobile.ui.theme

import android.content.res.Configuration
import android.os.LocaleList
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import app.duet.mobile.settings.AppLanguage

// Override UI strings without replacing the Activity, its controller or the app's network locale.
@Composable
internal fun DuetResources(language: AppLanguage, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val current = LocalConfiguration.current
    val system = LocalResources.current
    val resources = remember(context, current, system, language) {
        if (language == AppLanguage.SYSTEM) system
        else {
            val config = Configuration(current)
            config.setLocales(LocaleList(language.resolve(current.locales[0])))
            context.createConfigurationContext(config).resources
        }
    }
    CompositionLocalProvider(LocalResources provides resources, content = content)
}

package app.duet.mobile

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.duet.mobile.settings.AppLanguage
import java.util.Locale

// Shared by Compose, event callbacks, the audio service and background work.
// Never change Locale.getDefault(), network requests or the Activity configuration.
internal interface MessageCatalog {
    val locale: Locale
    fun text(@StringRes id: Int, args: Array<out Any?>): String
    fun count(@PluralsRes id: Int, value: Int): String
}

private class AndroidCatalog(private val resources: Resources) : MessageCatalog {
    override val locale: Locale = resources.configuration.locales[0]
    override fun text(id: Int, args: Array<out Any?>): String =
        if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args)
    override fun count(id: Int, value: Int) = resources.getQuantityString(id, value, value)
}

internal object AppStrings {
    private lateinit var app: android.app.Application
    private var selected = AppLanguage.SYSTEM
    var catalog by mutableStateOf<MessageCatalog?>(null)
    val locale: Locale get() = requireNotNull(catalog).locale

    @Synchronized
    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext as android.app.Application
        update(selected)
        app.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) = refresh()
            @Deprecated("Required by ComponentCallbacks on older Android versions")
            override fun onLowMemory() = Unit
        })
    }

    @Synchronized private fun refresh() = update(selected)

    @Synchronized
    fun update(language: AppLanguage) {
        selected = language
        val system = app.resources.configuration
        val target = language.resolve(system.locales[0])
        if (target == catalog?.locale) return
        val config = Configuration(system).apply { setLocales(LocaleList(target)) }
        catalog = AndroidCatalog(app.createConfigurationContext(config).resources)
    }
}

internal fun appText(@StringRes id: Int, vararg args: Any?): String =
    requireNotNull(AppStrings.catalog).text(id, args)

internal fun appCount(@PluralsRes id: Int, count: Int): String =
    requireNotNull(AppStrings.catalog).count(id, count)

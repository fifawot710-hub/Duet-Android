package app.duet.mobile.ui.settings

import android.content.*
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import app.duet.mobile.settings.*
import app.duet.mobile.ui.theme.*
import kotlinx.coroutines.*
import java.io.*
import java.util.UUID

internal fun Context.bounded(uri: Uri, max: Int): ByteArray {
    require(uri.scheme == "content")
    val output = ByteArrayOutputStream()
    requireNotNull(contentResolver.openInputStream(uri)).use { input ->
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            require(n > 0 && output.size() + n <= max)
            output.write(buf,0,n)
        }
    }
    return output.toByteArray()
}

private fun Context.assetFile(id: String): File {
    require(UUID.fromString(id).toString() == id)
    return File(filesDir,"style-$id")
}

private fun loadFont(f: File): Typeface {
    require(f.length() in 12L..4194304L)
    val tag = DataInputStream(f.inputStream()).use { it.readInt() }
    require(tag == 65536 || tag == 0x4f54544f)
    val face = requireNotNull(Typeface.Builder(f).build())
    val pen = Paint().apply { typeface = face }
    require(listOf("Я","ё","А","a","0").all { pen.hasGlyph(it) })
    return face
}

private fun loadImage(f: File): Bitmap {
    require(f.length() in 1L..12582912L)
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path,opts)
    require(opts.outMimeType in setOf("image/jpeg","image/png","image/webp"))
    require(opts.outWidth in 1..12000 && opts.outHeight in 1..12000 &&
        opts.outWidth.toLong()*opts.outHeight <= 50000000)
    while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize.coerceAtLeast(1) > 1600)
        opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1)*2
    opts.inJustDecodeBounds = false
    return requireNotNull(BitmapFactory.decodeFile(f.path,opts))
}

internal suspend fun Context.replaceAsset(font: Boolean, old: String?, uri: Uri?) = withContext(Dispatchers.IO) {
    val id = uri?.let { UUID.randomUUID().toString() }
    val target = id?.let { assetFile(it) }
    try {
        if (target != null) {
            val bytes = bounded(requireNotNull(uri), if (font) 4194304 else 12582912)
            target.outputStream().use { it.write(bytes); it.fd.sync() }
            if (font) loadFont(target) else loadImage(target).recycle()
        }
        ensureActive()
        withContext(NonCancellable) {
            AppSettingsStore.privateStyle(font, old, id)
        }
    } catch (e: Exception) {
        target?.delete()
        throw e
    }
    if (old != null) assetFile(old).delete()
}

internal val LocalFace = staticCompositionLocalOf<FontFamily?> { null }
internal val LocalBackdrop = staticCompositionLocalOf<Bitmap?> { null }

@Composable
internal fun PrivateStyle(ui: InterfaceSettings, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val face by produceState<Typeface?>(null, ui.localFont) {
        value = null
        value = withContext(Dispatchers.IO) {
            ui.localFont?.let { runCatching { loadFont(context.assetFile(it)) }.getOrNull() }
        }
    }
    val image by produceState<Bitmap?>(null, ui.localImage) {
        value = null
        value = withContext(Dispatchers.IO) {
            ui.localImage?.let { runCatching { loadImage(context.assetFile(it)) }.getOrNull() }
        }
    }
    val family = remember(face) { face?.let { FontFamily(it) } }
    CompositionLocalProvider(LocalFace provides family, LocalBackdrop provides image, content = content)
}

@Composable
internal fun PrivateBackground() {
    val image = LocalBackdrop.current ?: return
    if (design[Param.MODE] == 3) return
    val c = LocalDuetColors.current
    // Bound the contrast even over all-white or all-black pixels.
    val alpha = remember(c) {
        (18 downTo 1).firstOrNull { n ->
            listOf(0f,1f).all { endpoint ->
                val t = n/100f
                val bg = c.background
                val mix = androidx.compose.ui.graphics.Color(bg.red*(1-t)+endpoint*t,
                    bg.green*(1-t)+endpoint*t,bg.blue*(1-t)+endpoint*t)
                listOf(c.text,c.muted,c.link,c.accent).all { contrastOf(it,mix) >= 4.5f }
            }
        }?.div(100f) ?: 0f
    }
    if (alpha > 0f) Image(image.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop,alpha=alpha)
}

internal val launchers = listOf("Default","Mint","Rose")
private fun Context.alias(name: String) = ComponentName(packageName, "app.duet.mobile.Launch$name")
internal fun Context.currentIcon() = launchers.firstOrNull {
    when (packageManager.getComponentEnabledSetting(alias(it))) {
        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> it == launchers.first()
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        else -> false
    }
} ?: launchers.first()

internal fun Context.changeIcon(name: String) {
    require(name in launchers)
    // Keep MainActivity and pending intents intact. Enable first so there is always a launcher.
    fun set(id: String, on: Boolean) = packageManager.setComponentEnabledSetting(alias(id),
        if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        PackageManager.DONT_KILL_APP)
    set(name,true)
    launchers.filterNot { it == name }.forEach { set(it,false) }
}

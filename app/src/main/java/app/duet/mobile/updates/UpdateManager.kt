package app.duet.mobile.updates

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import app.duet.mobile.BuildConfig
import app.duet.mobile.core.http
import app.duet.mobile.settings.AppSettingsStore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val notes: String,
    val htmlUrl: String,
    val apkName: String?,
    val apkDownloadUrl: String?,
    val apkSizeBytes: Long
)

internal sealed class UpdateUiState {
    data object Idle : UpdateUiState()
    data object Checking : UpdateUiState()
    data class UpToDate(val checkedAtMs: Long) : UpdateUiState()
    data class Available(val release: ReleaseInfo) : UpdateUiState()
    data class Downloading(
        val release: ReleaseInfo,
        val bytesRead: Long,
        val totalBytes: Long
    ) : UpdateUiState() {
        val progress: Float?
            get() = if (totalBytes > 0L) (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null
    }
    data class ReadyToInstall(val release: ReleaseInfo, val apkFile: File) : UpdateUiState()
    data class Error(val message: String, val notFound: Boolean = false) : UpdateUiState()
}

private val TRUSTED_APK_HOSTS = setOf(
    "github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
    "github-releases.githubusercontent.com"
)

private const val MAX_APK_BYTES = 100L * 1024L * 1024L
private const val MAX_REDIRECTS = 5

/**
 * Compare dotted semantic version strings such as `1.0`, `v1.1`, `0.1.33`, `1.10-beta`.
 * Returns positive if [a] > [b], negative if [a] < [b], zero if equal.
 */
internal fun compareVersions(a: String, b: String): Int {
    val pa = parseVersionParts(a)
    val pb = parseVersionParts(b)
    val len = maxOf(pa.size, pb.size)
    for (i in 0 until len) {
        val va = pa.getOrElse(i) { 0 }
        val vb = pb.getOrElse(i) { 0 }
        if (va != vb) return va.compareTo(vb)
    }
    return 0
}

private fun parseVersionParts(raw: String): List<Int> {
    val clean = raw.trim()
        .removePrefix("v")
        .removePrefix("V")
        .substringBefore('-')
        .substringBefore('+')
    return clean.split('.').map { part ->
        part.takeWhile(Char::isDigit).toIntOrNull() ?: 0
    }
}

/** Allow APK downloads strictly over HTTPS from official GitHub release hosts. */
internal fun isTrustedGitHubApkUrl(rawUrl: String): Boolean {
    val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
    val host = uri.host?.lowercase() ?: return false
    return uri.scheme.equals("https", ignoreCase = true) &&
        uri.port in listOf(-1, 443) &&
        uri.rawUserInfo == null &&
        uri.rawFragment == null &&
        (host in TRUSTED_APK_HOSTS || host.endsWith(".githubusercontent.com"))
}

internal data class ReleaseAssetCandidate(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long
)

/** Parse GitHub `/releases/latest` payload; returns [ReleaseInfo] only if newer than [currentVersion]. */
internal fun parseLatestRelease(json: String, currentVersion: String): ReleaseInfo? {
    val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
    val assets = root.optJSONArray("assets")
    val list = ArrayList<ReleaseAssetCandidate>()
    if (assets != null) {
        for (i in 0 until assets.length()) {
            val item = assets.optJSONObject(i) ?: continue
            list.add(
                ReleaseAssetCandidate(
                    name = item.optString("name", ""),
                    downloadUrl = item.optString("browser_download_url", ""),
                    sizeBytes = item.optLong("size", 0L).coerceAtLeast(0L)
                )
            )
        }
    }
    return evaluateRelease(
        tagName = root.optString("tag_name", ""),
        title = root.optString("name", ""),
        notes = root.optString("body", ""),
        htmlUrl = root.optString("html_url", UpdateManager.RELEASES_WEB_URL),
        isDraft = root.optBoolean("draft", false),
        assets = list,
        currentVersion = currentVersion
    )
}

internal fun evaluateRelease(
    tagName: String,
    title: String,
    notes: String,
    htmlUrl: String,
    isDraft: Boolean,
    assets: List<ReleaseAssetCandidate>,
    currentVersion: String
): ReleaseInfo? {
    if (isDraft) return null
    val tag = tagName.trim()
    if (tag.isEmpty()) return null
    val version = tag.removePrefix("v").removePrefix("V").trim()
    if (compareVersions(version, currentVersion) <= 0) return null

    val safeTitle = title.trim().ifEmpty { "Дуэт $version" }
    val safeNotes = notes.trim()
    val safeHtmlUrl = htmlUrl.takeIf { it.startsWith("https://github.com/") }
        ?: UpdateManager.RELEASES_WEB_URL

    val candidates = assets.filter {
        it.name.endsWith(".apk", ignoreCase = true) && isTrustedGitHubApkUrl(it.downloadUrl)
    }
    val preferred = candidates.firstOrNull {
        it.name.startsWith("DuetAndroid-", ignoreCase = true) && it.name.endsWith("-release.apk", ignoreCase = true)
    } ?: candidates.firstOrNull {
        it.name.endsWith("-release.apk", ignoreCase = true)
    } ?: candidates.firstOrNull()

    return ReleaseInfo(
        tagName = tag,
        versionName = version,
        title = safeTitle,
        notes = safeNotes,
        htmlUrl = safeHtmlUrl,
        apkName = preferred?.name?.ifEmpty { null },
        apkDownloadUrl = preferred?.downloadUrl?.ifEmpty { null },
        apkSizeBytes = preferred?.sizeBytes ?: 0L
    )
}

internal object UpdateManager {
    const val RELEASES_API_URL = "https://api.github.com/repos/fifawot710-hub/Duet-Android/releases/latest"
    const val RELEASES_WEB_URL = "https://github.com/fifawot710-hub/Duet-Android/releases/latest"
    const val AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private var checkJob: Job? = null
    private var downloadJob: Job? = null

    fun checkIfDue() {
        val settings = AppSettingsStore.state.value
        if (!settings.autoCheckUpdates) return
        val now = System.currentTimeMillis()
        if (now - settings.lastUpdateCheckMs < AUTO_CHECK_INTERVAL_MS) return
        if (_state.value is UpdateUiState.Downloading || _state.value is UpdateUiState.ReadyToInstall) return
        checkNow(manual = false)
    }

    fun checkNow(manual: Boolean) {
        if (checkJob?.isActive == true) return
        if (_state.value is UpdateUiState.Downloading) return
        checkJob = scope.launch {
            if (manual) _state.value = UpdateUiState.Checking
            try {
                val (status, body) = withContext(Dispatchers.IO) {
                    http(
                        url = RELEASES_API_URL,
                        headers = mapOf(
                            "Accept" to "application/vnd.github+json",
                            "User-Agent" to "DuetAndroid/${BuildConfig.VERSION_NAME}"
                        )
                    )
                }
                val now = System.currentTimeMillis()
                AppSettingsStore.setLastUpdateCheckMs(now)
                when {
                    status == 200 -> {
                        val release = parseLatestRelease(body, BuildConfig.VERSION_NAME)
                        if (release != null) {
                            _state.value = UpdateUiState.Available(release)
                        } else if (manual) {
                            _state.value = UpdateUiState.UpToDate(now)
                        } else {
                            _state.value = UpdateUiState.Idle
                        }
                    }
                    status == 404 -> {
                        if (manual) {
                            _state.value = UpdateUiState.Error(
                                message = "Релизы пока недоступны (если репозиторий приватный — станет доступно после открытия).",
                                notFound = true
                            )
                        } else {
                            _state.value = UpdateUiState.Idle
                        }
                    }
                    status == 403 || status == 429 -> {
                        if (manual) {
                            _state.value = UpdateUiState.Error("GitHub временно ограничил запросы. Попробуйте позже.")
                        }
                    }
                    else -> {
                        if (manual) {
                            _state.value = UpdateUiState.Error("GitHub ответил кодом $status.")
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (manual) {
                    _state.value = UpdateUiState.Error("Не удалось проверить обновления. Проверьте интернет.")
                }
            }
        }
    }

    fun downloadAndInstall(context: Context, release: ReleaseInfo, onMessage: (String) -> Unit) {
        val url = release.apkDownloadUrl
        if (url.isNullOrBlank() || !isTrustedGitHubApkUrl(url)) {
            openReleasePage(context, release.htmlUrl, onMessage)
            return
        }
        if (downloadJob?.isActive == true) return
        val appContext = context.applicationContext
        downloadJob = scope.launch {
            _state.value = UpdateUiState.Downloading(release, 0L, release.apkSizeBytes)
            try {
                val apkFile = withContext(Dispatchers.IO) {
                    downloadApkFile(appContext, release, url) { read, total ->
                        _state.value = UpdateUiState.Downloading(release, read, total)
                    }
                }
                _state.value = UpdateUiState.ReadyToInstall(release, apkFile)
                launchInstaller(context, apkFile, onMessage)
            } catch (e: CancellationException) {
                _state.value = UpdateUiState.Available(release)
                throw e
            } catch (e: Exception) {
                _state.value = UpdateUiState.Error(e.message ?: "Не удалось скачать обновление")
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
    }

    fun launchInstaller(context: Context, apkFile: File, onMessage: (String) -> Unit) {
        if (!apkFile.isFile) {
            onMessage("Файл обновления не найден — скачайте снова")
            _state.value = UpdateUiState.Idle
            return
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            onMessage("Разрешите установку приложений для Дуэта и нажмите «Установить» ещё раз")
            runCatching {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    "package:${context.packageName}".toUri()
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(permIntent)
            }
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            onMessage("Не удалось открыть установщик Android")
        }
    }

    fun openReleasePage(context: Context, url: String = RELEASES_WEB_URL, onMessage: (String) -> Unit) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, url.toUri())
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.onFailure {
            onMessage("Не удалось открыть страницу релиза")
        }
    }

    private fun downloadApkFile(
        context: Context,
        release: ReleaseInfo,
        startUrl: String,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        // Keep only the latest downloaded APK inside cacheDir/updates.
        dir.listFiles()?.forEach { old -> old.delete() }

        val safeName = (release.apkName ?: "DuetAndroid-${release.versionName}-release.apk")
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val partFile = File(dir, "$safeName.part")
        val finalFile = File(dir, safeName)

        var currentUrl = startUrl
        var connection: HttpURLConnection? = null
        try {
            var redirects = 0
            while (true) {
                if (!isTrustedGitHubApkUrl(currentUrl)) {
                    throw IOException("Недоверенный адрес загрузки обновления")
                }
                val conn = URI(currentUrl).toURL().openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("User-Agent", "DuetAndroid/${BuildConfig.VERSION_NAME}")
                val code = conn.responseCode
                if (code in 301..308 && code != 304) {
                    val loc = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (loc.isNullOrBlank() || ++redirects > MAX_REDIRECTS) {
                        throw IOException("Слишком много перенаправлений при загрузке")
                    }
                    currentUrl = URI(currentUrl).resolve(loc).toString()
                    continue
                }
                if (code !in 200..299) {
                    conn.disconnect()
                    throw IOException("Ошибка загрузки обновления (HTTP $code)")
                }
                connection = conn
                break
            }

            val conn = requireNotNull(connection)
            val contentLength = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
            if (contentLength > MAX_APK_BYTES) {
                throw IOException("Файл обновления превышает допустимый размер")
            }

            var bytesRead = 0L
            var lastEmit = 0L
            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        if (!scope.isActive) throw CancellationException("Cancelled")
                        val n = input.read(buffer)
                        if (n < 0) break
                        bytesRead += n
                        if (bytesRead > MAX_APK_BYTES) {
                            throw IOException("Файл обновления превышает допустимый размер")
                        }
                        output.write(buffer, 0, n)
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 120L) {
                            lastEmit = now
                            onProgress(bytesRead, contentLength)
                        }
                    }
                }
            }
            if (bytesRead < 100_000L) {
                partFile.delete()
                throw IOException("Загружен повреждённый файл обновления")
            }
            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            onProgress(bytesRead, contentLength.coerceAtLeast(bytesRead))
            return finalFile
        } finally {
            connection?.disconnect()
            if (partFile.exists()) partFile.delete()
        }
    }
}

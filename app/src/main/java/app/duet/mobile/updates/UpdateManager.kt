package app.duet.mobile.updates

import app.duet.mobile.appText
import app.duet.mobile.R

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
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
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    val apkSizeBytes: Long,
    val digest: String? = null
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
    // Build metadata and our local flavor do not affect ordering. Prereleases do.
    fun suffix(raw: String) = raw.trim().removePrefix("v").removePrefix("V")
        .substringBefore('+').removeSuffix("-local").dropWhile { it.isDigit() || it == '.' }
        .trimStart('-').lowercase()
    val sa = suffix(a)
    val sb = suffix(b)
    if (sa.isEmpty() || sb.isEmpty()) return sa.isEmpty().compareTo(sb.isEmpty())
    return sa.compareTo(sb)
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
        host in TRUSTED_APK_HOSTS
}

internal data class ReleaseAssetCandidate(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val digest: String? = null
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
                    sizeBytes = item.optLong("size", 0L).coerceAtLeast(0L),
                    digest = item.optString("digest", "").takeIf { it.isNotBlank() }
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

    val safeTitle = title.trim().ifEmpty { appText(R.string.msg_duet, version) }
    val safeNotes = notes.trim()
    val safeHtmlUrl = htmlUrl.takeIf { it.startsWith("https://github.com/") }
        ?: UpdateManager.RELEASES_WEB_URL

    val preferred = assets.singleOrNull { isOfficialAsset(tag, it.name, it.downloadUrl) }

    return ReleaseInfo(
        tagName = tag,
        versionName = version,
        title = safeTitle,
        notes = safeNotes,
        htmlUrl = safeHtmlUrl,
        apkName = preferred?.name?.ifEmpty { null },
        apkDownloadUrl = preferred?.downloadUrl?.ifEmpty { null },
        apkSizeBytes = preferred?.sizeBytes ?: 0L,
        digest = preferred?.digest
    )
}

internal fun isOfficialAsset(tag: String, name: String, url: String): Boolean {
    if (!Regex("v?[0-9]+([.][0-9]+)+").matches(tag)) return false
    return name == "DuetAndroid-${tag.removePrefix("v")}-release.apk" &&
        url == "https://github.com/fifawot710-hub/Duet-Android/releases/download/$tag/$name"
}

internal fun matchesAsset(file: File, expectedSize: Long, digest: String?): Boolean {
    if (expectedSize !in 1..MAX_APK_BYTES || file.length() != expectedSize ||
        digest == null || !Regex("sha256:[0-9a-fA-F]{64}").matches(digest)) return false
    val sha = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            sha.update(buffer, 0, n)
        }
    }
    val actual = sha.digest().joinToString("") { "%02x".format(it) }
    return actual.equals(digest.substringAfter(':'), ignoreCase = true)
}

internal data class ApkIdentity(
    val packageName: String, val code: Long, val version: String?, val signers: Set<String>
)

internal fun acceptableUpdate(installed: ApkIdentity, candidate: ApkIdentity, version: String): Boolean =
    installed.packageName == candidate.packageName && candidate.code > installed.code &&
        candidate.version == version && installed.signers.isNotEmpty() && installed.signers == candidate.signers

@Suppress("DEPRECATION")
private fun PackageInfo.identity(): ApkIdentity {
    val current = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures
    val code = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
    return ApkIdentity(packageName, code, versionName, current.orEmpty().map { it.toCharsString() }.toSet())
}

@Suppress("DEPRECATION")
private fun verifyUpdate(context: Context, file: File, release: ReleaseInfo) {
    if (!matchesAsset(file, release.apkSizeBytes, release.digest)) throw IOException(appText(R.string.msg_update_size_or_sha_256_mismatch))
    val pm = context.packageManager
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val installed = pm.getPackageInfo(context.packageName, flags).identity()
    val candidate = pm.getPackageArchiveInfo(file.absolutePath, flags)?.identity()
    if (candidate == null || !acceptableUpdate(installed, candidate, release.versionName)) {
        throw IOException(appText(R.string.msg_update_app_id_version_or_signature))
    }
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
    @Volatile private var activeConnection: HttpURLConnection? = null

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
                                message = appText(R.string.msg_releases_are_unavailable_a_private_repository),
                                notFound = true
                            )
                        } else {
                            _state.value = UpdateUiState.Idle
                        }
                    }
                    status == 403 || status == 429 -> {
                        if (manual) {
                            _state.value = UpdateUiState.Error(appText(R.string.msg_github_temporarily_limited_requests_try_again))
                        }
                    }
                    else -> {
                        if (manual) {
                            _state.value = UpdateUiState.Error(appText(R.string.msg_github_returned_code, status))
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (manual) {
                    _state.value = UpdateUiState.Error(appText(R.string.msg_couldn_t_check_for_updates_check))
                }
            }
        }
    }

    fun downloadAndInstall(context: Context, release: ReleaseInfo, onMessage: (String) -> Unit) {
        val url = release.apkDownloadUrl
        if (url.isNullOrBlank() || !isOfficialAsset(release.tagName, release.apkName.orEmpty(), url)) {
            openReleasePage(context, release.htmlUrl, onMessage)
            return
        }
        if (downloadJob?.isCompleted == false) return
        if (release.digest.isNullOrBlank() || release.apkSizeBytes !in 100_000L..MAX_APK_BYTES) {
            _state.value = UpdateUiState.Error(appText(R.string.msg_missing_update_verification_data))
            return
        }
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
                openVerifiedInstaller(context, apkFile, onMessage)
            } catch (e: CancellationException) {
                _state.value = UpdateUiState.Available(release)
                throw e
            } catch (e: Exception) {
                _state.value = if (isActive) UpdateUiState.Error(appText(R.string.msg_couldn_t_download_or_verify_update))
                    else UpdateUiState.Available(release)
            }
        }
    }

    fun cancelDownload() {
        if (_state.value !is UpdateUiState.Downloading) return
        downloadJob?.cancel()
        activeConnection?.let { connection -> scope.launch(Dispatchers.IO) { connection.disconnect() } }
    }

    fun launchInstaller(context: Context, apkFile: File, onMessage: (String) -> Unit) {
        val ready = _state.value as? UpdateUiState.ReadyToInstall ?: return
        if (ready.apkFile != apkFile || downloadJob?.isCompleted == false) return
        downloadJob = scope.launch {
            try {
                withContext(Dispatchers.IO) { verifyUpdate(context, apkFile, ready.release) }
                if (_state.value === ready) openVerifiedInstaller(context, apkFile, onMessage)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (_state.value === ready) _state.value = UpdateUiState.Error(appText(R.string.msg_couldn_t_verify_update))
            }
        }
    }

    private fun openVerifiedInstaller(context: Context, apkFile: File, onMessage: (String) -> Unit) {
        if (!apkFile.isFile) {
            onMessage(appText(R.string.msg_update_file_not_found_download_again))
            _state.value = UpdateUiState.Idle
            return
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            onMessage(appText(R.string.msg_allow_duet_to_install_apps_then))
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
            onMessage(appText(R.string.msg_couldn_t_open_android_installer))
        }
    }

    fun openReleasePage(context: Context, url: String = RELEASES_WEB_URL, onMessage: (String) -> Unit) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, url.toUri())
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.onFailure {
            onMessage(appText(R.string.msg_couldn_t_open_release_page))
        }
    }

    private suspend fun downloadApkFile(
        context: Context,
        release: ReleaseInfo,
        startUrl: String,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): File {
        val worker = currentCoroutineContext()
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
                worker.ensureActive()
                if (!isTrustedGitHubApkUrl(currentUrl)) {
                    throw IOException(appText(R.string.msg_untrusted_update_url))
                }
                val conn = URI(currentUrl).toURL().openConnection() as HttpURLConnection
                activeConnection = conn
                connection = conn
                worker.ensureActive()
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("User-Agent", "DuetAndroid/${BuildConfig.VERSION_NAME}")
                val code = conn.responseCode
                if (code in 301..308 && code != 304) {
                    val loc = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (loc.isNullOrBlank() || ++redirects > MAX_REDIRECTS) {
                        throw IOException(appText(R.string.msg_too_many_download_redirects))
                    }
                    currentUrl = URI(currentUrl).resolve(loc).toString()
                    continue
                }
                if (code != 200) {
                    conn.disconnect()
                    throw IOException(appText(R.string.msg_update_download_failed_http, code))
                }
                break
            }

            val conn = requireNotNull(connection)
            val contentLength = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
            if (contentLength != release.apkSizeBytes || contentLength > MAX_APK_BYTES) {
                throw IOException(appText(R.string.msg_update_size_mismatch))
            }

            var bytesRead = 0L
            var lastEmit = 0L
            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        worker.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        bytesRead += n
                        if (bytesRead > contentLength) {
                            throw IOException(appText(R.string.msg_update_exceeds_size_limit))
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
            worker.ensureActive()
            if (bytesRead != contentLength || !partFile.renameTo(finalFile)) {
                throw IOException(appText(R.string.msg_update_file_incomplete))
            }
            try {
                verifyUpdate(context, finalFile, release)
                worker.ensureActive()
            } catch (e: Exception) {
                finalFile.delete()
                throw e
            }
            return finalFile
        } finally {
            activeConnection = null
            connection?.disconnect()
            if (partFile.exists()) partFile.delete()
        }
    }
}

package app.duet.mobile.security

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files

/** A one-way boundary: future website logins must never become player sessions. */
internal class SessionUpgrade(
    directory: File,
    private val legacy: File,
    private val yandex: Secrets,
    private val vk: Secrets
) {
    private val marker = File(directory, "sessions-v1.ready")

    fun pending() = storage { !Files.exists(marker.toPath()) }

    fun migrate(oldYandex: () -> String?, oldVk: () -> List<String>?) = storage {
        if (pending()) {
            check(Files.notExists(marker.toPath()))
            // A crash may leave one or both verified records but no marker.
            if (yandex.read() == null) oldYandex()?.let { yandex.write(listOf(it)) }
            if (vk.read() == null) oldVk()?.let { vk.write(it) }
            FileOutputStream(marker).use { it.fd.sync() }
        }
        check(marker.isFile)
        // If deletion failed last time, retry it, never import stale data.
        Files.deleteIfExists(legacy.toPath())
        Unit
    }
}

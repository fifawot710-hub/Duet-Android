package app.duet.mobile.security

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Local disliked-track list for VK (since VK's web API has no server-side audio dislike method).
 * Pure JDK binary persistence so JVM unit tests run without Android stubs; atomic write, capped at 2000 items.
 */
internal class VkDislikedStore(
    directory: File,
    private val maxEntries: Int = 2000
) {
    private val file = File(directory, "vk-disliked.bin")
    private val lock = Any()
    @Volatile private var cached: LinkedHashSet<String>? = null

    fun contains(nativeId: String): Boolean = snapshot().contains(nativeId)

    fun count(): Int = synchronized(lock) { loadLocked().size }

    fun snapshot(): Set<String> = synchronized(lock) {
        loadLocked().toSet()
    }

    fun add(nativeId: String) = addAll(listOf(nativeId)) { true }

    fun addAll(ids: List<String>, active: () -> Boolean) = synchronized(lock) {
        // Check under the same lock as logout/clear so delayed work cannot repopulate the file.
        if (!active()) return@synchronized
        val updated = (ids.map { it.trim() }.filter { it.isNotEmpty() } + loadLocked())
            .distinct().take(maxEntries).toCollection(LinkedHashSet())
        writeLocked(updated)
        cached = updated
    }

    fun clear(): Boolean = synchronized(lock) {
        runCatching {
            java.nio.file.Files.deleteIfExists(File(file.parentFile, "${file.name}.tmp").toPath())
            java.nio.file.Files.deleteIfExists(file.toPath())
            cached = LinkedHashSet()
        }.isSuccess
    }

    private fun loadLocked(): LinkedHashSet<String> {
        cached?.let { return it }
        val loaded = readDisk()
        cached = loaded
        return loaded
    }

    private fun readDisk(): LinkedHashSet<String> {
        if (!file.isFile) return LinkedHashSet()
        return runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
                val version = input.readInt()
                if (version != FORMAT_VERSION) return@use LinkedHashSet()
                val count = input.readInt()
                if (count < 0 || count > maxEntries * 2) return@use LinkedHashSet()
                val out = LinkedHashSet<String>(minOf(count, maxEntries))
                repeat(count) {
                    val item = input.readUTF()
                    if (item.isNotBlank() && out.size < maxEntries) out.add(item)
                }
                out
            }
        }.getOrElse {
            runCatching { file.delete() }
            LinkedHashSet()
        }
    }

    private fun writeLocked(items: Collection<String>) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        DataOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { out ->
            out.writeInt(FORMAT_VERSION)
            out.writeInt(items.size)
            for (item in items) out.writeUTF(item)
            out.flush()
        }
        java.nio.file.Files.move(tmp.toPath(), file.toPath(),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }

    private companion object {
        const val FORMAT_VERSION = 1
    }
}

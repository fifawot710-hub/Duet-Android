package app.duet.mobile.playback

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight disk-persisted cache of EBU R128 loudness values (`i` in LUFS, `tp` in dBTP)
 * returned by the Yandex Music API. Requires zero Room schema migrations and zero extra CPU.
 */
internal class LoudnessCatalog(
    cacheDirectory: File,
    private val maxEntries: Int = 8_000
) {
    private val file = File(cacheDirectory, "loudness-r128.bin")
    private val ioLock = Any()
    private val map = ConcurrentHashMap<String, TrackLoudness>()
    private val loaded = AtomicBoolean(false)
    private val dirty = AtomicBoolean(false)

    fun loadFromDisk() {
        if (!loaded.compareAndSet(false, true)) return
        synchronized(ioLock) {
            if (!file.isFile) return
            runCatching {
                DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
                    val ver = input.readInt()
                    if (ver != FORMAT_VERSION) return@use
                    val count = input.readInt().coerceIn(0, maxEntries)
                    repeat(count) {
                        val id = input.readUTF()
                        val lufs = input.readFloat()
                        val tp = input.readFloat()
                        if (id.isNotBlank() && lufs.isFinite() && tp.isFinite()) {
                            map.putIfAbsent(id, TrackLoudness(lufs, tp))
                        }
                    }
                }
            }.onFailure {
                runCatching { file.delete() }
            }
        }
    }

    fun peek(yandexTrackId: String): TrackLoudness? = map[yandexTrackId]

    fun get(yandexTrackId: String): TrackLoudness? {
        if (!loaded.get()) loadFromDisk()
        return map[yandexTrackId]
    }

    fun put(yandexTrackId: String, loudness: TrackLoudness) {
        if (yandexTrackId.isBlank() || !loudness.integratedLufs.isFinite() || !loudness.truePeakDb.isFinite()) return
        val prev = map.put(yandexTrackId, loudness)
        if (prev != loudness) dirty.set(true)
    }

    fun putAll(entries: Map<String, TrackLoudness>) {
        if (entries.isEmpty()) return
        var changed = false
        for ((id, loudness) in entries) {
            if (id.isBlank() || !loudness.integratedLufs.isFinite() || !loudness.truePeakDb.isFinite()) continue
            if (map.put(id, loudness) != loudness) changed = true
        }
        if (changed) dirty.set(true)
    }

    fun flushIfDirty() {
        if (!dirty.compareAndSet(true, false)) return
        synchronized(ioLock) {
            runCatching {
                file.parentFile?.mkdirs()
                val snapshot = map.entries.take(maxEntries)
                val tmp = File(file.parentFile, "${file.name}.tmp")
                DataOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { out ->
                    out.writeInt(FORMAT_VERSION)
                    out.writeInt(snapshot.size)
                    for ((id, l) in snapshot) {
                        out.writeUTF(id)
                        out.writeFloat(l.integratedLufs)
                        out.writeFloat(l.truePeakDb)
                    }
                    out.flush()
                }
                try {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: Exception) {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
    }

    fun size(): Int = map.size

    private companion object {
        const val FORMAT_VERSION = 1
    }
}

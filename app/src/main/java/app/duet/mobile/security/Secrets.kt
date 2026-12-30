package app.duet.mobile.security

import app.duet.mobile.appText
import app.duet.mobile.R

import app.duet.mobile.core.Source
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** No service responses, paths, or exception messages in the UI or logs. */
internal class StorageFailure : IOException(appText(R.string.msg_couldn_t_verify_secure_storage_try))

internal inline fun <T> storage(block: () -> T): T = try {
    block()
} catch (e: java.util.concurrent.CancellationException) {
    throw e
} catch (_: Exception) {
    throw StorageFailure()
}

internal interface SessionKey {
    fun get(create: Boolean): SecretKey
    fun delete()
}

/** Never let a stale standalone display hint decide which library belongs to this session. */
internal class StoredSession(val values: List<String>, val owner: AccountHint?)

/** One file and one Keystore alias per service. The caller runs disk work on IO. */
internal class Secrets(
    private val directory: File,
    private val service: Source,
    private val key: SessionKey
) {
    private val file = File(directory, "session-${service.name}.bin")
    private val pending = File(directory, file.name + ".pending")
    private val context = "app.duet.mobile/session/v1/${service.name}".toByteArray()
    private val count = if (service == Source.YANDEX) 1 else 2

    fun read(): List<String>? = readSession()?.values

    @Synchronized fun readSession(): StoredSession? = storage {
        Files.deleteIfExists(pending.toPath())
        if (Files.notExists(file.toPath())) null else decode(file)
    }

    @Synchronized fun write(values: List<String>, owner: AccountHint? = null) = storage {
        require(owner == null || (owner.accountId.isNotBlank() && owner.displayName.isNotBlank()))
        require(values.size == count && values.all { it.isNotBlank() })
        val plain = java.io.ByteArrayOutputStream().let { bytes ->
            DataOutputStream(bytes).use { out ->
                values.forEach(out::writeUTF)
                owner?.let { out.writeUTF(it.accountId); out.writeUTF(it.displayName) }
            }
            bytes.toByteArray()
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val encrypted = try {
            // The provider generates a fresh IV for each write.
            cipher.init(Cipher.ENCRYPT_MODE, key.get(create = true))
            cipher.updateAAD(context)
            cipher.doFinal(plain)
        } finally {
            plain.fill(0)
        }
        check(cipher.iv.size == IV_SIZE)
        try {
            FileOutputStream(pending).use { out ->
                out.write(VERSION)
                out.write(cipher.iv)
                out.write(encrypted)
                out.fd.sync()
            }
            // Never replace a good session with an unreadable one.
            check(decode(pending).let { it.values == values && it.owner == owner })
            Files.move(pending.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            check(decode(file).let { it.values == values && it.owner == owner })
        } finally {
            Files.deleteIfExists(pending.toPath())
        }
    }

    private fun decode(input: File): StoredSession {
        require(input.length() in (1L + IV_SIZE + 16)..MAX_BYTES)
        val record = input.readBytes()
        require(record.first().toInt() == VERSION)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key.get(create = false), GCMParameterSpec(128, record, 1, IV_SIZE))
        cipher.updateAAD(context)
        val offset = 1 + IV_SIZE
        val plain = cipher.doFinal(record, offset, record.size - offset)
        return try {
            DataInputStream(plain.inputStream()).use { stream ->
                val result = List(count) { stream.readUTF() }
                // Pre-1.3 sessions have no authenticated identity. Verify once online before binding.
                val owner = if (stream.available() == 0) null else AccountHint(stream.readUTF(), stream.readUTF())
                require(owner == null || (owner.accountId.isNotBlank() && owner.displayName.isNotBlank()))
                require(stream.read() == -1 && result.all { it.isNotBlank() })
                StoredSession(result, owner)
            }
        } finally {
            plain.fill(0)
        }
    }

    @Synchronized fun clear() = storage {
        try {
            Files.deleteIfExists(file.toPath())
            Files.deleteIfExists(pending.toPath())
        } finally {
            key.delete()
        }
        check(Files.notExists(file.toPath()))
    }

    private companion object {
        const val VERSION = 1
        const val IV_SIZE = 12
        const val MAX_BYTES = 160 * 1024L
    }
}

package app.duet.mobile.security

import app.duet.mobile.core.Source
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

internal data class AccountHint(val accountId: String, val displayName: String)

/**
 * Non-secret last-verified account identity stored in noBackupFilesDir alongside the
 * encrypted session file. Used only after `Secrets.read()` succeeds so Room library
 * and queue can render immediately without blocking on a network round-trip.
 */
internal class AccountHintStore(directory: File, service: Source) {
    private val file = File(directory, "account-${service.name}.bin")
    private val pending = File(directory, file.name + ".pending")

    @Synchronized fun read(): AccountHint? = runCatching {
        Files.deleteIfExists(pending.toPath())
        if (Files.notExists(file.toPath())) return null
        val bytes = file.readBytes()
        if (bytes.size > MAX_BYTES) return null
        DataInputStream(bytes.inputStream()).use { stream ->
            if (stream.readByte().toInt() != VERSION) return null
            val id = stream.readUTF()
            val name = stream.readUTF()
            if (stream.read() != -1 || id.isBlank() || name.isBlank()) return null
            AccountHint(id, name)
        }
    }.getOrNull()

    @Synchronized fun write(hint: AccountHint) {
        if (hint.accountId.isBlank() || hint.displayName.isBlank()) return
        runCatching {
            val payload = ByteArrayOutputStream().let { bytes ->
                DataOutputStream(bytes).use { out ->
                    out.writeByte(VERSION)
                    out.writeUTF(hint.accountId)
                    out.writeUTF(hint.displayName)
                }
                bytes.toByteArray()
            }
            try {
                FileOutputStream(pending).use { out ->
                    out.write(payload)
                    out.fd.sync()
                }
                Files.move(pending.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(pending.toPath())
            }
        }
    }

    @Synchronized fun clear() {
        runCatching { Files.deleteIfExists(pending.toPath()) }
        runCatching { Files.deleteIfExists(file.toPath()) }
    }

    private companion object {
        const val VERSION = 1
        const val MAX_BYTES = 16 * 1024
    }
}

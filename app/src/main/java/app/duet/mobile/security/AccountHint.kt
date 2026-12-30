package app.duet.mobile.security

import app.duet.mobile.core.Source
import java.io.File
import java.nio.file.Files

internal data class AccountHint(val accountId: String, val displayName: String)

/** Cleanup only: old files were not bound to a session and must never select a library. */
internal class AccountHintStore(directory: File, service: Source) {
    private val file = File(directory, "account-${service.name}.bin")
    private val pending = File(directory, file.name + ".pending")

    @Synchronized fun clear() {
        runCatching { Files.deleteIfExists(pending.toPath()) }
        runCatching { Files.deleteIfExists(file.toPath()) }
    }
}

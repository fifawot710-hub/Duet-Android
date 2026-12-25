package app.duet.mobile.playback

/** Per playback service, not persisted. A user's explicit choice always bypasses the cooldown. */
internal class RecoveryPolicy {
    enum class Action { RETRY, SKIP, STOP }
    private var retried: String? = null
    private var failures = 0
    private val blockedUntil = mutableMapOf<String, Long>()

    fun failure(key: String, online: Boolean, now: Long): Action {
        if (!online) {
            resetRun()
            return Action.STOP
        }
        if (retried != key) {
            retried = key
            return Action.RETRY
        }
        retried = null
        blockedUntil.entries.removeAll { it.value <= now }
        blockedUntil[key] = now + 15 * 60_000L
        failures++
        return if (failures >= 3) Action.STOP else Action.SKIP
    }

    fun blocked(key: String, now: Long): Boolean = (blockedUntil[key] ?: 0L) > now

    fun playing(key: String) {
        failures = 0
        blockedUntil.remove(key)
        // Do not renew the retry budget every time buffering ends on this same item.
    }

    fun resetRun() {
        retried = null
        failures = 0
    }

    fun clear() {
        resetRun()
        blockedUntil.clear()
    }
}

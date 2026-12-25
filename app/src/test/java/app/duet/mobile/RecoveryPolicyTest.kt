package app.duet.mobile

import app.duet.mobile.playback.RecoveryPolicy
import app.duet.mobile.playback.RecoveryPolicy.Action.*
import org.junit.Assert.*
import org.junit.Test

class RecoveryPolicyTest {
    private val policy = RecoveryPolicy()
    private fun fail(id: String) = policy.failure(id, true, 1000)
    private fun twice(id: String): RecoveryPolicy.Action {
        assertEquals(RETRY, fail(id))
        return fail(id)
    }

    @Test fun oneRetryPerTrackThenStopAfterThreeAcrossServices() {
        assertEquals(SKIP, twice("vk/1_1"))
        assertEquals(SKIP, twice("yandex/2"))
        assertEquals(STOP, twice("vk/1_3"))
    }

    @Test fun goodTrackBreaksStreakWithoutUnlimitedRetries() {
        twice("a")
        twice("b")
        assertEquals(RETRY, fail("c"))
        policy.playing("c")
        assertEquals(SKIP, fail("c"))
    }

    @Test fun offlineNeverBlacklistsOrAdvances() {
        assertEquals(STOP, policy.failure("a", false, 1))
        assertEquals(RETRY, fail("a"))
        assertEquals(STOP, policy.failure("a", false, 2))
        assertFalse(policy.blocked("a", 3))
        assertEquals(RETRY, fail("a"))
    }

    @Test fun cooldownExpiresAndCanBeOverriddenBySuccessfulSelection() {
        twice("a")
        policy.resetRun()
        assertTrue(policy.blocked("a", 900999))
        assertFalse(policy.blocked("a", 901000))
        twice("b")
        policy.playing("b")
        assertFalse(policy.blocked("b", 2000))
    }

    @Test fun logoutClearsCooldownAndManualSeekResetsRun() {
        twice("a")
        twice("b")
        policy.resetRun()
        assertEquals(SKIP, twice("c"))
        assertTrue(policy.blocked("c", 1001))
        policy.clear()
        assertFalse(policy.blocked("c", 1001))
    }
}

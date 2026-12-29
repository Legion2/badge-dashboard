package io.github.legion2.badge_dashboard.data

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class ConnectAttemptsTest {
    private val time = TestTimeSource()
    private val attempts = ConnectAttempts(time)

    @Test
    fun anAttemptIsNotCancelledByTheNextOne() {
        assertTrue(attempts.mayConnect("badge"))
        time += 50.milliseconds
        assertFalse(attempts.mayConnect("badge"))
        assertTrue(attempts.mayConnect("other badge"))
        time += 5.seconds
        assertTrue(attempts.mayConnect("badge"))
    }

    @Test
    fun aLostConnectionIsRestoredRightAway() {
        assertTrue(attempts.mayConnect("badge"))
        attempts.connected("badge")
        assertTrue(attempts.mayConnect("badge"))
    }
}

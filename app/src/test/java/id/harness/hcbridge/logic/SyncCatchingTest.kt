package id.harness.hcbridge.logic

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

class SyncCatchingTest {
    @Test fun normalValuesAndFailuresRemainResults() {
        assertEquals(42, syncCatching { 42 }.getOrThrow())
        val error = IllegalStateException("network")
        assertSame(error, syncCatching { throw error }.exceptionOrNull())
    }

    @Test fun cancellationPropagatesInsteadOfBecomingFailure() {
        val cancelled = CancellationException("cancelled")
        try {
            syncCatching { throw cancelled }
            fail("cancelled worker must not report a sync failure")
        } catch (e: CancellationException) {
            assertSame(cancelled, e)
        }
    }
}

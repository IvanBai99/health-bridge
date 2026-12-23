package id.harness.hcbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ConsumerSyncCopyTest {
    @Test fun fixedCopyDoesNotExposeRawErrors() {
        val raw = "error: account-secret-token"
        val result = ConsumerSyncCopy.overall(raw, true, true, 0)
        assertEquals("Some data needs attention", result.second)
        assertFalse(result.toString().contains("secret"))
    }

    @Test fun absentReportsAreNotSuccess() {
        assertEquals("Not reported", ConsumerSyncCopy.metric("", "").second)
        assertEquals("Ready to sync", ConsumerSyncCopy.overall("", true, true, 0).second)
        assertEquals("Sign in to Xiaomi", ConsumerSyncCopy.overall("ok", false, true, 0).second)
    }

    @Test fun overlapAndAuthHaveActionableStatuses() {
        assertEquals("Other source preserved", ConsumerSyncCopy.metric("skipped", "legacy_bridge_present").second)
        assertEquals("Permission needed", ConsumerSyncCopy.metric("error", "permission").second)
        assertEquals("Check Health Connect permissions", ConsumerSyncCopy.overall("ok", true, true, 1).second)
    }
}

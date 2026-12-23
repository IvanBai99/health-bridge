package id.harness.hcbridge.logic

import org.junit.Assert.*
import org.junit.Test

class ActivityOriginPolicyTest {
    private val own = "id.harness.hcbridge.local.v2"
    private val phone = "com.oppo.health"
    @Test fun emptyAndOwnOnlyAllowIdempotentUpdate() {
        assertTrue(ActivityOriginPolicy.assess(emptySet(), own, false).write)
        assertEquals(ActivityOriginPolicy.Decision.OWN_ONLY, ActivityOriginPolicy.assess(setOf(own), own, false))
    }
    @Test fun otherSourceRequiresOptIn() {
        assertEquals(ActivityOriginPolicy.Decision.OTHER, ActivityOriginPolicy.assess(setOf(phone, own), own, false))
        assertEquals(ActivityOriginPolicy.Decision.PREFERRED, ActivityOriginPolicy.assess(setOf(phone, own), own, true))
    }
    @Test fun xiaomiAndBothLegacyOriginsAlwaysBlockNewWrites() {
        for (preferred in listOf(false, true)) {
            assertEquals(ActivityOriginPolicy.Decision.OFFICIAL, ActivityOriginPolicy.assess(setOf("com.mi.health", phone), own, preferred))
            for (legacy in listOf("id.harness.hcbridge", "id.harness.hcbridge.local")) {
                assertEquals(ActivityOriginPolicy.Decision.LEGACY, ActivityOriginPolicy.assess(setOf(legacy, own), own, preferred))
            }
        }
    }
    @Test fun incompleteOriginReadFailsClosed() {
        assertFalse(ActivityOriginPolicy.assess(emptySet(), own, true, complete = false).write)
        assertFalse(ActivityOriginPolicy.assess(setOf(""), own, true).write)
    }
    @Test fun ownRecordVersionAdvancesAndLegacyMetadataIsNotAnUpsertId() {
        assertEquals(1L, ActivityOriginPolicy.nextVersion(0L))
        assertEquals(13L, ActivityOriginPolicy.nextVersion(12L))
        assertTrue(ActivityOriginPolicy.recognizedId("hc-cloud-steps-3600", "steps", 3600L))
        assertTrue(ActivityOriginPolicy.recognizedId("hc-cloud-dist-3600", "distance", 3600L))
        assertFalse(ActivityOriginPolicy.recognizedId(null, "steps", 3600L))
        assertFalse(ActivityOriginPolicy.recognizedId("hc-cloud-steps-3600", "steps", 3601L))
        assertEquals(3600L, ActivityOriginPolicy.hourStart(3920L))
        assertEquals(7200L, ActivityOriginPolicy.hourEnd(3920L))
        assertEquals(7200L, ActivityOriginPolicy.hourEnd(7200L))
    }
    @Test(expected = IllegalArgumentException::class) fun versionOverflowRejected() { ActivityOriginPolicy.nextVersion(Long.MAX_VALUE) }
}

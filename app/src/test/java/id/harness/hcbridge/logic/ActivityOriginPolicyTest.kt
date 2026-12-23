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
    @Test fun legacyRecordDoesNotBlockLaterHours() {
        val old = ActivityOriginPolicy.OriginSpan(0, 3600L, "id.harness.hcbridge.local", "old")
        assertEquals(ActivityOriginPolicy.Decision.LEGACY, ActivityOriginPolicy.assessBucket(listOf(old), 0, 3600, "steps", own, false))
        assertEquals(ActivityOriginPolicy.Decision.NONE, ActivityOriginPolicy.assessBucket(listOf(old), 3600, 7200, "steps", own, false))
        assertEquals(ActivityOriginPolicy.Decision.PREFERRED, ActivityOriginPolicy.assessBucket(listOf(old), 0, 3600, "steps", own, true))
    }
    @Test fun preferredStillBlocksOfficialAndUnidentifiedOwnOverlaps() {
        val official = ActivityOriginPolicy.OriginSpan(0, 86400, "com.mi.health", null)
        val legacyOwn = ActivityOriginPolicy.OriginSpan(0, 3600, own, "hc-cloud-steps-day-0")
        assertEquals(ActivityOriginPolicy.Decision.OFFICIAL, ActivityOriginPolicy.assessBucket(listOf(official), 3600, 7200, "steps", own, true))
        assertEquals(ActivityOriginPolicy.Decision.LEGACY, ActivityOriginPolicy.assessBucket(listOf(legacyOwn), 0, 3600, "steps", own, true))
    }
    @Test fun caloriesAreVersionedAndUpdateWithinTheSameHour() {
        val saved = ActivityOriginPolicy.OriginSpan(3600, 4200, own, "hc-cloud-active-kcal-3600")
        assertTrue(ActivityOriginPolicy.recognizedId(saved.clientId, "active_calories", saved.from))
        assertEquals(ActivityOriginPolicy.Decision.OWN_ONLY, ActivityOriginPolicy.assessBucket(listOf(saved), 3600, 4500, "active_calories", own, false))
        assertTrue(ActivityOriginPolicy.needsUpsert(listOf(12.0 to 4200L), 18.0, 4500))
        assertTrue(ActivityOriginPolicy.needsUpsert(listOf(12.0 to 4200L), 12.0, 4500))
        assertFalse(ActivityOriginPolicy.needsUpsert(listOf(18.0 to 4500L), 18.0, 4500))
        assertEquals(2L, ActivityOriginPolicy.nextVersion(1L))
        assertEquals(ActivityOriginPolicy.Decision.NONE, ActivityOriginPolicy.assessBucket(listOf(saved), 7200, 10800, "active_calories", own, false))
    }
    @Test fun conservativeCaloriesDoNotDuplicateOverlappingOtherSource() {
        val source = ActivityOriginPolicy.OriginSpan(3600, 4000, phone, null)
        assertEquals(ActivityOriginPolicy.Decision.OTHER, ActivityOriginPolicy.assessBucket(listOf(source), 3600, 4200, "active_calories", own, false))
        assertEquals(ActivityOriginPolicy.Decision.NONE, ActivityOriginPolicy.assessBucket(listOf(source), 7200, 10800, "active_calories", own, false))
    }
}

package id.harness.hcbridge.logic

import org.junit.Assert.*
import org.junit.Test

class MetricLedgerTest {
    @Test fun statusSeparatesNoDataNoNewSkippedAndAcceptedWrites() {
        val ledger = MetricLedger()
        ledger.observe("sleep", 0, 0); ledger.finish("sleep", reason = "no_valid_samples")
        ledger.observe("heart_rate", 287, 1000); ledger.finish("heart_rate", reason = "no_new_samples")
        ledger.observe("steps", 3, 999); ledger.activityDay("steps", ActivityOriginPolicy.Decision.OTHER, false)
        ledger.finish("steps", skipped = 3, reason = "other_source_present")
        ledger.observe("spo2", 5, 996); ledger.finish("spo2", upserted = 4)
        val json = ledger.json()
        assertEquals("no_data", json.getJSONObject("sleep").getString("state"))
        assertEquals("no_new", json.getJSONObject("heart_rate").getString("state"))
        assertEquals(1000L, json.getJSONObject("heart_rate").getLong("observed_ts"))
        assertEquals("skipped", json.getJSONObject("steps").getString("state"))
        assertEquals(1, json.getJSONObject("steps").getInt("other_days"))
        assertEquals(4, json.getJSONObject("spo2").getInt("upserted"))
        assertEquals("not_run", json.getJSONObject("distance").getString("state"))
        assertFalse(ledger.anyFailed())
    }
    @Test fun multiSliceProgressAccumulatesWithoutLeakingErrorText() {
        val ledger = MetricLedger()
        ledger.observe("steps", 5, 1000); ledger.activityDay("steps", ActivityOriginPolicy.Decision.PREFERRED, true); ledger.finish("steps", 2)
        ledger.observe("steps", 7, 2000); ledger.fail("steps", "secret-looking unknown exception")
        val json = ledger.json().getJSONObject("steps")
        assertEquals(12, json.getInt("fetched"))
        assertEquals(2000L, json.getLong("observed_ts"))
        assertEquals(2, json.getInt("upserted"))
        assertEquals("partial", json.getString("state"))
        assertTrue(ledger.anyFailed())
        assertEquals(listOf("steps"), ledger.failedKeys())
        assertEquals("unexpected", json.getString("reason"))
        assertEquals("xiaomi_cloud_preferred", json.getString("mode"))
        assertFalse(json.toString().contains("secret-looking"))
    }
    @Test fun partialHoursCountEachDateOnceAndExposeCalorieSource() {
        val ledger = MetricLedger()
        ledger.observe("active_calories", 10, 2000)
        ledger.activityDay("active_calories", setOf(ActivityOriginPolicy.Decision.LEGACY, ActivityOriginPolicy.Decision.OTHER, ActivityOriginPolicy.Decision.OWN_ONLY), false)
        ledger.finish("active_calories", upserted = 2, skipped = 3)
        val json = ledger.json().getJSONObject("active_calories")
        assertEquals("partial", json.getString("state"))
        assertEquals(1, json.getInt("skipped_days"))
        assertEquals(1, json.getInt("legacy_days"))
        assertEquals(1, json.getInt("other_days"))
    }
}

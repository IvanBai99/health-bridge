package id.harness.hcbridge

import org.junit.Test
import org.junit.Assert.*

class ConsumerMetricsTest {
    @Test fun allFifteenStableKeys() {
        assertEquals(15, ConsumerMetrics.keys.size)
        assertEquals(ConsumerMetrics.keys.size, ConsumerMetrics.keys.toSet().size)
        assertTrue(ConsumerMetrics.keys.containsAll(listOf("respiratory_rate","hrv","bone_mass","basal_metabolic_rate","lean_body_mass","body_water_mass","height")))
        assertFalse(ConsumerMetrics.keys.contains("total_kcal"))
        assertFalse(ConsumerMetrics.keys.contains("exercise"))
    }
    @Test fun absentAndZeroAreDistinct() {
        assertEquals("—",ConsumerMetrics.format("steps",null))
        assertEquals("—",ConsumerMetrics.format("distance",Double.NaN))
        assertNotEquals("—",ConsumerMetrics.format("steps",0.0))
        val s=Snapshot(metricReadings=mapOf("steps" to ConsumerMetrics.Reading(0.0,state="ok")))
        assertEquals("0",ConsumerMetrics.value("steps",s))
        assertEquals("—",ConsumerMetrics.value("weight",s))
    }
    @Test fun aliasesAndGroupsAreStable() {
        assertEquals("heart_rate",ConsumerMetrics.normal("hr"))
        assertEquals("weight",ConsumerMetrics.normal("body"))
        assertEquals(ConsumerMetrics.category("weight"),ConsumerMetrics.category("bone_mass"))
        assertEquals(ConsumerMetrics.category("sleep"),ConsumerMetrics.category("hrv"))
        assertNotEquals(ConsumerMetrics.category("distance"),ConsumerMetrics.category("hrv"))
    }
}

package id.harness.hcbridge

import org.junit.Assert.*
import org.junit.Test

class PresentationPrefsTest {
    @Test fun allFifteenKeysAndDefaults() {
        assertEquals(15, PresentationPrefs.keys.toSet().size)
        assertEquals(listOf("steps", "sleep", "heart_rate", "spo2"), PresentationPrefs.defaults(PresentationPrefs.Page.OVERVIEW))
        assertEquals(PresentationPrefs.keys, PresentationPrefs.defaults(PresentationPrefs.Page.DATA))
    }
    @Test fun orderAndIntentionalEmptyArePreserved() {
        assertEquals(emptyList<String>(), PresentationPrefs.normalize(emptyList()))
        assertEquals(listOf("sleep", "steps"), PresentationPrefs.normalize(listOf("sleep", "invalid", "steps", "sleep")))
    }
    @Test fun oldSortExpandsAndKeepsAllMetrics() {
        val keys = PresentationPrefs.migrateLegacyOrder(listOf("body", "sleep", "hr", "steps", "spo2"))
        assertEquals("weight", keys.first())
        assertEquals(PresentationPrefs.keys.toSet(), keys.toSet())
        assertTrue(keys.indexOf("sleep") < keys.indexOf("heart_rate"))
    }
}

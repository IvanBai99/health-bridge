package id.harness.hcbridge.logic

import org.junit.Assert.assertEquals
import org.junit.Test

class HeartRateBucketsTest {
    @Test fun partialWindowRetainsPriorSamplesAndUpdatesMatchingTimestamp() {
        assertEquals(listOf(910L to 70L, 920L to 75L, 930L to 72L),
            HeartRateBuckets.merge(listOf(910L to 70L, 920L to 71L), listOf(920L to 75L, 930L to 72L)))
    }
    @Test fun mergeSortsAndDeduplicates() {
        assertEquals(listOf(900L to 61L, 1200L to 68L), HeartRateBuckets.merge(emptyList(), listOf(1200L to 68L, 900L to 59L, 900L to 61L)))
        assertEquals(900L, HeartRateBuckets.bucket(1799L))
        assertEquals(1800L, HeartRateBuckets.bucket(1800L))
    }
}

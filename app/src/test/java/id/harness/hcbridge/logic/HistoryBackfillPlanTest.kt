package id.harness.hcbridge.logic

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class HistoryBackfillPlanTest {
    private val zone = ZoneId.of("America/New_York")
    private val start = LocalDate.of(2026, 3, 1)
    private val today = LocalDate.of(2026, 12, 23)
    private fun plan(days: Long = 61) = HistoryBackfillPlan.create(start, start.plusDays(days - 1), zone, today)

    @Test fun localDateSliceHasDstAndNoOverlap() {
        val p = plan()
        val s = p.nextSlice()!!
        assertEquals(start.plusDays(30), s.endExclusiveDate)
        assertEquals((30 * 24 - 1) * 3600L, s.toExclusive - s.from)
        val p2 = p.completeSlice(s, setOf(start), completeDaysThroughExclusive = today)
        assertEquals(30, p2.doneDays)
        assertEquals(s.toExclusive, p2.nextSlice()!!.from)
        assertEquals(29, p2.missingHeartDates.size)
        assertTrue(p2.missingSleepDates.isEmpty())
    }

    @Test fun failureAndPauseKeepCheckpointAndIgnoreStaleSlice() {
        val p = plan()
        val slice = p.nextSlice()!!
        val failure = p.failSlice(slice, "private value")
        assertEquals(HistoryBackfillStatus.FAILED, failure.status)
        assertEquals("unexpected", failure.errorReason)
        assertEquals(0, failure.doneDays)
        assertEquals(slice, failure.resume().nextSlice())
        val paused = p.pause()
        assertNull(paused.nextSlice())
        val completedWhilePaused = paused.completeSlice(slice, emptySet(), completeDaysThroughExclusive = today)
        assertEquals(HistoryBackfillStatus.PAUSED, completedWhilePaused.status)
        assertEquals(30, completedWhilePaused.doneDays)
        assertEquals(completedWhilePaused, completedWhilePaused.completeSlice(slice, emptySet(), completeDaysThroughExclusive = today))
    }

    @Test fun lastSliceCompletesAndTracksOnlyFullyElapsedDates() {
        val p = HistoryBackfillPlan.create(today.minusDays(1), today, zone, today)
        val result = p.completeSlice(p.nextSlice()!!, emptySet(), emptySet(), true, today)
        assertEquals(HistoryBackfillStatus.COMPLETE, result.status)
        assertEquals(2, result.doneDays)
        assertEquals(setOf(today.minusDays(1)), result.missingHeartDates)
        assertEquals(setOf(today.minusDays(1)), result.missingSleepDates)
        assertNull(result.nextSlice())
    }

    @Test fun rejectInvalidOrFutureRange() {
        for ((a, b) in listOf(start to start.minusDays(1), today to today.plusDays(1), today.minusDays(365) to today)) {
            try {
                HistoryBackfillPlan.create(a, b, zone, today)
                fail("invalid range passed")
            } catch (_: IllegalArgumentException) {}
        }
        assertEquals(365, HistoryBackfillPlan.create(today.minusDays(364), today, zone, today).totalDays)
    }
}

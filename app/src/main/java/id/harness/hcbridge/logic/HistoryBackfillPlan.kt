package id.harness.hcbridge.logic

import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID

enum class HistoryBackfillStatus { RUNNING, PAUSED, FAILED, COMPLETE }

data class HistoryBackfillSlice(
    val planId: String,
    val startDate: LocalDate,
    val endExclusiveDate: LocalDate,
    val from: Long,
    val toExclusive: Long
)

data class HistoryBackfillPlan(
    val id: String,
    val startDate: LocalDate,
    val endInclusive: LocalDate,
    val nextDate: LocalDate,
    val zoneId: ZoneId,
    val status: HistoryBackfillStatus,
    val missingHeartDates: Set<LocalDate> = emptySet(),
    val missingSleepDates: Set<LocalDate> = emptySet(),
    val errorReason: String = ""
) {
    val totalDays: Int get() = ChronoUnit.DAYS.between(startDate, endInclusive.plusDays(1)).toInt()
    val doneDays: Int get() = ChronoUnit.DAYS.between(startDate, nextDate).toInt()

    init {
        require(totalDays in 1..MAX_DAYS && doneDays in 0..totalDays)
        require((doneDays == totalDays) == (status == HistoryBackfillStatus.COMPLETE))
        require(missingHeartDates.all { it >= startDate && it < nextDate })
        require(missingSleepDates.all { it >= startDate && it < nextDate })
    }

    fun nextSlice(): HistoryBackfillSlice? {
        if (status != HistoryBackfillStatus.RUNNING) return null
        return expectedSlice()
    }

    private fun expectedSlice(): HistoryBackfillSlice {
        val end = minOf(nextDate.plusDays(SLICE_DAYS), endInclusive.plusDays(1))
        return HistoryBackfillSlice(
            id, nextDate, end,
            nextDate.atStartOfDay(zoneId).toEpochSecond(),
            end.atStartOfDay(zoneId).toEpochSecond()
        )
    }

    fun pause(): HistoryBackfillPlan =
        if (status == HistoryBackfillStatus.RUNNING) copy(status = HistoryBackfillStatus.PAUSED) else this

    fun resume(): HistoryBackfillPlan =
        if (status in setOf(HistoryBackfillStatus.PAUSED, HistoryBackfillStatus.FAILED))
            copy(status = HistoryBackfillStatus.RUNNING, errorReason = "") else this

    /** Only acknowledge the exact pending slice. A worker finishing after pause can commit its successful work. */
    fun completeSlice(
        slice: HistoryBackfillSlice,
        observedHeartDates: Set<LocalDate>,
        observedSleepDates: Set<LocalDate> = emptySet(),
        sleepObserved: Boolean = false,
        completeDaysThroughExclusive: LocalDate = LocalDate.now(zoneId)
    ): HistoryBackfillPlan {
        if (status !in setOf(HistoryBackfillStatus.RUNNING, HistoryBackfillStatus.PAUSED) ||
            slice != expectedSlice()) return this
        val queriedDates = generateSequence(slice.startDate) { it.plusDays(1) }
            .takeWhile { it < slice.endExclusiveDate && it < completeDaysThroughExclusive }.toSet()
        val complete = slice.endExclusiveDate == endInclusive.plusDays(1)
        return copy(
            nextDate = slice.endExclusiveDate,
            status = if (complete) HistoryBackfillStatus.COMPLETE else status,
            missingHeartDates = missingHeartDates + (queriedDates - observedHeartDates),
            missingSleepDates = if (sleepObserved) missingSleepDates + (queriedDates - observedSleepDates) else missingSleepDates,
            errorReason = ""
        )
    }

    /** No cursor advance after failed or cancelled queries; store only a fixed code. */
    fun failSlice(slice: HistoryBackfillSlice, reason: String): HistoryBackfillPlan {
        if (status !in setOf(HistoryBackfillStatus.RUNNING, HistoryBackfillStatus.PAUSED) ||
            slice != expectedSlice()) return this
        return copy(
            status = if (status == HistoryBackfillStatus.PAUSED) status else HistoryBackfillStatus.FAILED,
            errorReason = sanitizeReason(reason)
        )
    }

    companion object {
        const val MAX_DAYS = 365
        const val SLICE_DAYS = 30L
        private val reasons = setOf("network", "auth", "permission", "unexpected", "partial", "cancelled", "storage", "source_read_incomplete")
        fun sanitizeReason(reason: String): String = if (reason in reasons) reason else "unexpected"

        fun create(
            start: LocalDate,
            endInclusive: LocalDate,
            zone: ZoneId,
            today: LocalDate = LocalDate.now(zone)
        ): HistoryBackfillPlan {
            require(start <= endInclusive) { "开始日期不能晚于结束日期" }
            require(endInclusive <= today) { "结束日期不能晚于今天" }
            require(ChronoUnit.DAYS.between(start, endInclusive) < MAX_DAYS) { "最多选择 365 天" }
            return HistoryBackfillPlan(
                UUID.randomUUID().toString(), start, endInclusive, start, zone,
                HistoryBackfillStatus.RUNNING
            )
        }
    }
}

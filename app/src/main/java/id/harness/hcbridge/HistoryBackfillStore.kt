package id.harness.hcbridge

import android.content.Context
import id.harness.hcbridge.logic.HistoryBackfillPlan
import id.harness.hcbridge.logic.HistoryBackfillSlice
import id.harness.hcbridge.logic.HistoryBackfillStatus
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/** Private, durable cursor. Contains dates/counters only; no account identifiers or raw health data. */
object HistoryBackfillStore {
    private const val NAME = "health_bridge_history_backfill"
    private const val KEY = "plan"

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun load(ctx: Context): HistoryBackfillPlan? {
        val raw = prefs(ctx).getString(KEY, null) ?: return null
        return runCatching { decode(JSONObject(raw)) }.getOrNull()
    }

    @Synchronized
    fun start(
        ctx: Context,
        start: LocalDate,
        endInclusive: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
        replace: Boolean = false
    ): HistoryBackfillPlan {
        val old = load(ctx)
        require(old == null || old.status == HistoryBackfillStatus.COMPLETE ||
            (replace && old.status in setOf(HistoryBackfillStatus.PAUSED, HistoryBackfillStatus.FAILED))) {
            "已有未完成回补，请继续或明确替换"
        }
        return save(ctx, HistoryBackfillPlan.create(start, endInclusive, zone))
    }

    @Synchronized
    fun pause(ctx: Context): HistoryBackfillPlan? = load(ctx)?.let { save(ctx, it.pause()) }

    @Synchronized
    fun resume(ctx: Context): HistoryBackfillPlan? = load(ctx)?.let { save(ctx, it.resume()) }

    @Synchronized
    fun nextSlice(ctx: Context): HistoryBackfillSlice? = load(ctx)?.nextSlice()

    @Synchronized
    fun completeSlice(
        ctx: Context,
        slice: HistoryBackfillSlice,
        observedHeartDates: Set<LocalDate>,
        observedSleepDates: Set<LocalDate> = emptySet(),
        sleepObserved: Boolean = false
    ): HistoryBackfillPlan? = load(ctx)?.let {
        save(ctx, it.completeSlice(slice, observedHeartDates, observedSleepDates, sleepObserved))
    }

    @Synchronized
    fun failSlice(ctx: Context, slice: HistoryBackfillSlice, reason: String): HistoryBackfillPlan? =
        load(ctx)?.let { save(ctx, it.failSlice(slice, reason)) }

    private fun save(ctx: Context, plan: HistoryBackfillPlan): HistoryBackfillPlan {
        check(prefs(ctx).edit().putString(KEY, encode(plan).toString()).commit()) { "历史回补进度保存失败" }
        return plan
    }

    private fun encode(p: HistoryBackfillPlan) = JSONObject()
        .put("id", p.id).put("start", p.startDate.toString()).put("end", p.endInclusive.toString())
        .put("next", p.nextDate.toString()).put("zone", p.zoneId.id).put("status", p.status.name)
        .put("heart_empty_dates", JSONArray(p.missingHeartDates.sorted().map { it.toString() }))
        .put("sleep_empty_dates", JSONArray(p.missingSleepDates.sorted().map { it.toString() }))
        .put("reason", if (p.errorReason.isEmpty()) "" else HistoryBackfillPlan.sanitizeReason(p.errorReason))

    private fun decode(j: JSONObject): HistoryBackfillPlan {
        fun dates(name: String): Set<LocalDate> = j.getJSONArray(name).let { a ->
            (0 until a.length()).map { LocalDate.parse(a.getString(it)) }.toSet()
        }
        return HistoryBackfillPlan(
            j.getString("id"), LocalDate.parse(j.getString("start")), LocalDate.parse(j.getString("end")),
            LocalDate.parse(j.getString("next")), ZoneId.of(j.getString("zone")),
            HistoryBackfillStatus.valueOf(j.getString("status")), dates("heart_empty_dates"),
            dates("sleep_empty_dates"), j.optString("reason").let {
                if (it.isEmpty()) "" else HistoryBackfillPlan.sanitizeReason(it)
            }
        )
    }
}

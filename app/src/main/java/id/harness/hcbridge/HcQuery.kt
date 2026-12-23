package id.harness.hcbridge

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import id.harness.hcbridge.logic.SleepMerge
import id.harness.hcbridge.logic.SleepTimelineMath
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.round

/** Shared bounded Health Connect reads and sleep-session reconciliation. */
object HcQuery {

    private val TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun r1(v: Double) = round(v * 10.0) / 10.0

    /** 解析 YYYY-MM-DD 或完整时间；失败返回 null */
    fun parseInstant(s: String?, endOfDay: Boolean = false): Instant? {
        if (s.isNullOrBlank()) return null
        return runCatching { Instant.parse(s) }.getOrNull()
            ?: runCatching {
                val d = LocalDate.parse(s)
                (if (endOfDay) d.plusDays(1).atStartOfDay(zone) else d.atStartOfDay(zone)).toInstant()
            }.getOrNull()
    }

    private fun range(start: String?, end: String?, defaultDays: Long): Pair<Instant, Instant> {
        val to = parseInstant(end, endOfDay = true) ?: Instant.now()
        val from = parseInstant(start) ?: to.minus(defaultDays, ChronoUnit.DAYS)
        return from to to
    }


    /** 只取一页（默认 1 条）：用来拿"最早/最新一条"，不把整表读进内存。 */
    internal suspend inline fun <reified T : androidx.health.connect.client.records.Record> pageOf(
        client: HealthConnectClient, from: Instant, to: Instant,
        pageSize: Int = 1, ascending: Boolean = true
    ): List<T> = runCatching {
        client.readRecords(
            ReadRecordsRequest(
                recordType = T::class,
                timeRangeFilter = TimeRangeFilter.between(from, to),
                ascendingOrder = ascending,
                pageSize = pageSize
            )
        ).records
    }.getOrDefault(emptyList())

    // ------------------------------------------------------------ 通用分页读

    internal suspend inline fun <reified T : androidx.health.connect.client.records.Record> readAll(
        client: HealthConnectClient, from: Instant, to: Instant, cap: Int = 5000
    ): List<T> {
        val out = ArrayList<T>()
        var token: String? = null
        do {
            val page = client.readRecords(
                ReadRecordsRequest(
                    recordType = T::class,
                    timeRangeFilter = TimeRangeFilter.between(from, to),
                    ascendingOrder = true,
                    pageSize = 1000,
                    pageToken = token
                )
            )
            out.addAll(page.records)
            token = page.pageToken
        } while (!token.isNullOrEmpty() && out.size < cap)
        return out
    }

    // ------------------------------------------------------------ 工具实现

    suspend fun sleep(
        client: HealthConnectClient,
        start: String?,
        end: String?,
        includeNaps: Boolean = true,
        dedupe: Boolean = true
    ): JSONObject {
        val (from, to) = range(start, end, 7)
        val recs = readAll<SleepSessionRecord>(client, from, to)
        val sessions = recs.map {
            SleepMerge.Session(
                it.startTime.epochSecond, it.endTime.epochSecond,
                origin = it.metadata.dataOrigin.packageName,
                recordId = it.metadata.id,
                title = it.title ?: ""
            )
        }
        val kept = if (dedupe) SleepMerge.dedupeOverlaps(sessions) else sessions
        val arr = JSONArray()
        val rawById = recs.associateBy { it.metadata.id }
        for (s in kept.sortedBy { it.start }) {
            val mins = s.duration / 60.0
            val record = rawById[s.recordId]
            val classified=SleepTimelineMath.normalize(s.start,s.end,record?.stages.orEmpty().map{
                SleepTimelineMath.Segment(it.startTime.epochSecond,it.endTime.epochSecond, SleepTimelineMath.fromStage(it.stage))
            })
            val asleep=SleepTimelineMath.measuredSeconds(SleepTimelineMath.Session(s.recordId,s.start,s.end,s.origin,classified))?.div(60.0)
            if (!includeNaps && mins < 120) continue
            arr.put(
                JSONObject()
                    .put("start", TS.format(LocalDateTime.ofInstant(Instant.ofEpochSecond(s.start), zone)))
                    .put("end", TS.format(LocalDateTime.ofInstant(Instant.ofEpochSecond(s.end), zone)))
                    .put("minutes", r1(mins))
                    .put("asleep_minutes", asleep?.let { r1(it) } ?: JSONObject.NULL)
                    .put("title", s.title)
                    .put("origin", s.origin)
            )
        }
        return JSONObject()
            .put("count", arr.length())
            .put("raw_count", sessions.size)
            .put("duplicates", sessions.size - kept.size)
            .put("sessions", arr)
    }

}

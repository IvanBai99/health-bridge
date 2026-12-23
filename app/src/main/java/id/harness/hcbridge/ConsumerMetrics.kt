package id.harness.hcbridge

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.*
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.*
import java.time.format.DateTimeFormatter
import id.harness.hcbridge.logic.SleepMath
import kotlinx.coroutines.CancellationException

/** Consumer data vocabulary. Values originate in Health Connect, not estimated or fetched from the cloud UI. */
object ConsumerMetrics {
    data class Spec(val zh: String, val en: String, val zhUnit: String, val enUnit: String, val group: Int, val decimals: Int = 0)
    private val specs = linkedMapOf(
        "steps" to Spec("步数","Steps","步","steps",0),
        "distance" to Spec("距离","Distance","公里","km",0,2),
        "active_calories" to Spec("活动热量","Active calories","千卡","kcal",0),
        "sleep" to Spec("睡眠","Sleep","","",1),
        "heart_rate" to Spec("心率","Heart rate","次/分","bpm",1),
        "spo2" to Spec("血氧","Blood oxygen","%","%",1,1),
        "respiratory_rate" to Spec("呼吸率","Respiratory rate","次/分","breaths/min",1,1),
        "hrv" to Spec("心率变异性","Heart rate variability","毫秒","ms",1,1),
        "weight" to Spec("体重","Weight","公斤","kg",2,1),
        "body_fat" to Spec("体脂率","Body fat","%","%",2,1),
        "basal_metabolic_rate" to Spec("基础代谢","Basal metabolism","千卡/天","kcal/day",2),
        "bone_mass" to Spec("骨量","Bone mass","公斤","kg",2,2),
        "lean_body_mass" to Spec("去脂体重","Lean body mass","公斤","kg",2,1),
        "body_water_mass" to Spec("体水分","Body water mass","公斤","kg",2,1),
        "height" to Spec("身高","Height","厘米","cm",2,1)
    )
    val keys: List<String> = specs.keys.toList()
    data class Reading(val value: Double? = null, val points: List<Pair<Long,Double>> = emptyList(), val at: Long? = null,
                       val state: String = "empty", val origin: String? = null, val note: String? = null)
    fun normal(key: String) = when(key) { "hr" -> "heart_rate"; "body" -> "weight"; else -> key }
    private fun spec(key: String) = specs[normal(key)] ?: specs.getValue("heart_rate")
    fun title(key: String) = spec(key).let { AppLanguage.t(it.zh,it.en) }
    fun unit(key: String) = spec(key).let { AppLanguage.t(it.zhUnit,it.enUnit) }
    fun category(key: String) = when(spec(key).group) { 0 -> AppLanguage.t("活动","Activity"); 1 -> AppLanguage.t("生理","Vitals"); else -> AppLanguage.t("体成分","Body composition") }
    fun value(key: String, s: Snapshot): String = format(key,s.metricReadings[normal(key)]?.value)
    fun format(key: String, value: Double?): String {
        if(value == null || !value.isFinite()) return "—"
        if(normal(key) == "sleep") {
            val m = value.toLong()
            return AppLanguage.t("${m/60}小时${m%60}分","${m/60}h ${m%60}m")
        }
        return java.lang.String.format(java.util.Locale.getDefault(), "%,.${spec(key).decimals}f",value)
    }
    fun points(key: String,s: Snapshot) = s.metricReadings[normal(key)]?.points.orEmpty()
    fun subtitle(key: String,s: Snapshot): String = description(key,s.metricReadings[normal(key)])
    fun description(key: String,r: Reading?): String = when(r?.state) {
        "permission" -> AppLanguage.t("需要授权","Permission needed")
        "error" -> AppLanguage.t("暂时无法读取","Unable to read")
        "ok" -> r.note ?: r.at?.let { DateTimeFormatter.ofPattern("MM-dd HH:mm").format(Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault())) }
            ?: AppLanguage.t("来自 Health Connect","From Health Connect")
        else -> AppLanguage.t("暂无数据","No data yet")
    }
    private val zone get() = ZoneId.systemDefault()
    private fun ok(v:Double?, p:List<Pair<Long,Double>> = emptyList(), at:Long? = null, origin:String? = null, note:String? = null) =
        Reading(v?.takeIf{it.isFinite()},p.filter{it.second.isFinite()}.sortedBy{it.first},at,if(v?.isFinite()==true) "ok" else "empty",origin,note)
    private suspend fun guarded(block:suspend ()->Reading):Reading = try { block() } catch (e:CancellationException) { throw e }
        catch(_:SecurityException) { Reading(state="permission") } catch(_:Exception) { Reading(state="error") }

    /** Strict recent reads: no fabricated zeros, no raw-count sums for activity; system priorities honored. */
    suspend fun query(client:HealthConnectClient,key:String, date:LocalDate = LocalDate.now(zone), days:Int=1, overview:Boolean=false):Reading = guarded {
        val start = date.minusDays((days-1).toLong()).atStartOfDay(zone).toInstant()
        val end = minOf(date.plusDays(1).atStartOfDay(zone).toInstant(),Instant.now())
        val k = normal(key)
        if(end <= start) return@guarded Reading()
        when(k) {
            "steps","distance","active_calories" -> {
                suspend fun total(a:Instant,b:Instant):Double? {
                    val filter=TimeRangeFilter.between(a,b)
                    return when(k) {
                        "steps" -> client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL),filter)).get(StepsRecord.COUNT_TOTAL)?.toDouble()
                        "distance" -> client.aggregate(AggregateRequest(setOf(DistanceRecord.DISTANCE_TOTAL),filter)).get(DistanceRecord.DISTANCE_TOTAL)?.inKilometers
                        else -> client.aggregate(AggregateRequest(setOf(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL),filter)).get(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL)?.inKilocalories
                    }
                }
                val value=total(start,end)
                val p=mutableListOf<Pair<Long,Double>>()
                if(days==1) {
                    // One grouped aggregate, not 24 separate provider calls. If unavailable, still show the verified day total.
                    try {
                        val metrics=when(k){
                            "steps" -> setOf(StepsRecord.COUNT_TOTAL)
                            "distance" -> setOf(DistanceRecord.DISTANCE_TOTAL)
                            else -> setOf(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL)
                        }
                        val buckets=client.aggregateGroupByDuration(AggregateGroupByDurationRequest(metrics,TimeRangeFilter.between(start,end),Duration.ofHours(1)))
                        for(b in buckets) {
                            val number=when(k) {
                                "steps"->b.result.get(StepsRecord.COUNT_TOTAL)?.toDouble()
                                "distance"->b.result.get(DistanceRecord.DISTANCE_TOTAL)?.inKilometers
                                else->b.result.get(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL)?.inKilocalories
                            }
                            number?.let{p.add(b.startTime.epochSecond to it)}
                        }
                    }catch(e:CancellationException){throw e}catch(_:Exception){ if(!overview) {
                        var a=start
                        while(a<end){val b=minOf(a.plusSeconds(3600),end);total(a,b)?.let{p.add(a.epochSecond to it)};a=b}
                    }}
                } else if(!overview){
                    var a=start
                    while(a<end){val b=minOf(a.atZone(zone).plusDays(1).toInstant(),end);total(a,b)?.let{p.add(a.epochSecond to it)};a=b}
                }
                ok(value,p,note=if(days==1) AppLanguage.t("当日合计 · 系统来源优先级","Day total · system source priority") else AppLanguage.t("区间合计 · 系统来源优先级","Period total · system source priority"))
            }
            "heart_rate" -> {
                val from=if(overview) end.minusSeconds(86400) else start
                val samples=HcQuery.readAll<HeartRateRecord>(client,from,end, cap=10000)
                    .flatMap{r->r.samples.filter{it.time>=from&&it.time<end}.map{Triple(it.time.epochSecond,it.beatsPerMinute.toDouble(),r.metadata.dataOrigin.packageName)}}.sortedBy{it.first}
                val latest=samples.lastOrNull()
                ok(latest?.second,samples.map{it.first to it.second},latest?.first,latest?.third)
            }
            "sleep" -> {
                val from=if(overview) end.minusSeconds(8*86400) else start.minusSeconds(86400)
                val j=HcQuery.sleep(client,from.toString(),end.toString()).getJSONArray("sessions")
                val rows=(0 until j.length()).map{j.getJSONObject(it)}
                val selected=if(overview) rows else rows.filter{it.optString("end").take(10)>=date.minusDays((days-1).toLong()).toString()}
                val main=SleepMath.latestMainIndex(selected.map{SleepMath.NightSession(it.optString("end"),it.optDouble("minutes"))})?.let{selected[it]}
                fun valOf(o:org.json.JSONObject)=o.optDouble("asleep_minutes").takeIf{it.isFinite()}?:o.optDouble("minutes")
                fun time(o:org.json.JSONObject)=runCatching{LocalDateTime.parse(o.getString("end"),DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")).atZone(zone).toEpochSecond()}.getOrNull()
                val p=selected.groupBy{it.optString("end").take(10)}.values.mapNotNull{day->day.maxByOrNull{it.optDouble("minutes")}?.let{ o-> time(o)?.let{it to valOf(o)} }}
                ok(main?.let{valOf(it)},p,main?.let{time(it)},main?.optString("origin"),
                    main?.let { it.optString("end").take(10)+" · "+if(it.optDouble("asleep_minutes").isFinite()) AppLanguage.t("实际睡眠","Asleep") else AppLanguage.t("会话时长","Session duration") })
            }
            "spo2" -> instantRecords<OxygenSaturationRecord>(client,start,end,overview, {it.time},{it.percentage.value})
            "respiratory_rate" -> instantRecords<RespiratoryRateRecord>(client,start,end,overview,{it.time},{it.rate})
            "hrv" -> instantRecords<HeartRateVariabilityRmssdRecord>(client,start,end,overview,{it.time},{it.heartRateVariabilityMillis})
            "weight" -> instantRecords<WeightRecord>(client,start,end,overview,{it.time},{it.weight.inKilograms})
            "body_fat" -> instantRecords<BodyFatRecord>(client,start,end,overview,{it.time},{it.percentage.value})
            "basal_metabolic_rate" -> instantRecords<BasalMetabolicRateRecord>(client,start,end,overview,{it.time},{it.basalMetabolicRate.inKilocaloriesPerDay})
            "bone_mass" -> instantRecords<BoneMassRecord>(client,start,end,overview,{it.time},{it.mass.inKilograms})
            "lean_body_mass" -> instantRecords<LeanBodyMassRecord>(client,start,end,overview,{it.time},{it.mass.inKilograms})
            "body_water_mass" -> instantRecords<BodyWaterMassRecord>(client,start,end,overview,{it.time},{it.mass.inKilograms})
            "height" -> instantRecords<HeightRecord>(client,start,end,overview,{it.time},{it.height.inMeters*100})
            else -> Reading()
        }
    }
    private suspend inline fun <reified T:Record> instantRecords(client:HealthConnectClient,start:Instant,end:Instant,overview:Boolean,
        crossinline time:(T)->Instant, crossinline value:(T)->Double):Reading {
        val history = if(overview) client.permissionController.getGrantedPermissions().contains(
            "android.permission.health.READ_HEALTH_DATA_HISTORY") else false
        val isBody = T::class in setOf<kotlin.reflect.KClass<out Record>>(WeightRecord::class,BodyFatRecord::class,BasalMetabolicRateRecord::class,
            BoneMassRecord::class,LeanBodyMassRecord::class,BodyWaterMassRecord::class,HeightRecord::class)
        val from=if(overview) end.minusSeconds(if(T::class == OxygenSaturationRecord::class) 86400 else if(isBody && history) 1825*86400L else 30*86400L) else start
        val rows=if(overview && T::class != OxygenSaturationRecord::class) client.readRecords(
            ReadRecordsRequest(T::class,TimeRangeFilter.between(from,end),ascendingOrder=false,pageSize=1)).records
        else HcQuery.readAll<T>(client,from,end,cap=10000)
        val valid=rows.filter{time(it)>=from&&time(it)<end&&value(it).isFinite()}.sortedBy{time(it)}
        val p=valid.map{time(it).epochSecond to value(it)}
        val last=valid.lastOrNull()
        return ok(last?.let{value(it)},p,last?.let{time(it).epochSecond},last?.metadata?.dataOrigin?.packageName)
    }
}

package id.harness.hcbridge.logic

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Pure model: retain actual time boundaries; conflicting or missing classification cannot be guessed. */
object SleepTimelineMath {
    enum class Kind { AWAKE, REM, LIGHT, DEEP, SLEEPING, OUT_OF_BED, UNKNOWN, GAP }
    data class Segment(val start:Long,val end:Long,val kind:Kind)
    data class Session(val id:String,val start:Long,val end:Long,val origin:String,val segments:List<Segment>) {
        val seconds get()=(end-start).coerceAtLeast(0)
    }
    fun fromStage(stage:Int)=when(stage){
        1->Kind.AWAKE;2->Kind.SLEEPING;3->Kind.OUT_OF_BED;4->Kind.LIGHT;5->Kind.DEEP;6->Kind.REM;else->Kind.UNKNOWN
    }
    fun normalize(start:Long,end:Long,raw:List<Segment>):List<Segment>{
        if(end<=start)return emptyList()
        val valid=raw.map{it.copy(start=maxOf(it.start,start),end=minOf(it.end,end))}.filter{it.start<it.end}
        val bounds=(valid.flatMap{listOf(it.start,it.end)}+listOf(start,end)).distinct().sorted()
        val result=mutableListOf<Segment>()
        for((a,b) in bounds.zipWithNext()){
            val kinds=valid.filter{it.start<=a&&it.end>=b}.map{it.kind}.distinct()
            val kind=when(kinds.size){0->Kind.GAP;1->kinds.single();else->Kind.UNKNOWN}
            val last=result.lastOrNull()
            if(last?.kind==kind&&last.end==a)result[result.lastIndex]=last.copy(end=b)
            else result.add(Segment(a,b,kind))
        }
        return result
    }
    fun totals(s:Session):Map<Kind,Long> = s.segments.groupBy{it.kind}.mapValues{(_,v)->v.sumOf{it.end-it.start}}
    fun measuredSeconds(s:Session):Long? {
        val t=totals(s)
        val known=t.filterKeys{it!=Kind.GAP&&it!=Kind.UNKNOWN}.values.sum()
        if(known==0L)return null
        return listOf(Kind.REM,Kind.LIGHT,Kind.DEEP,Kind.SLEEPING).sumOf{t[it]?:0L}
    }
    fun wakeDate(s:Session,zone:ZoneId)=Instant.ofEpochSecond(s.end).atZone(zone).toLocalDate()
    fun latestMain(sessions:List<Session>,zone:ZoneId):Session? {
        val last=sessions.maxOfOrNull{wakeDate(it,zone)}?:return null
        return sessions.filter{wakeDate(it,zone)==last}.maxWithOrNull(compareBy<Session>{it.seconds}.thenBy{it.end})
    }
    /** Wall-clock offset from midnight on the wake date; prior evening is negative. */
    fun wallMinute(epoch:Long,date:LocalDate,zone:ZoneId):Long =
        ChronoUnit.MINUTES.between(date.atStartOfDay(),LocalDateTime.ofInstant(Instant.ofEpochSecond(epoch),zone))
    /** For a DST fallback with a reversed wall-clock display, preserve actual duration visibly. */
    fun wallInterval(s:Session,zone:ZoneId):Pair<Long,Long>{
        val d=wakeDate(s,zone)
        val a=wallMinute(s.start,d,zone)
        val b=wallMinute(s.end,d,zone)
        return a to if(b>a)b else a+(s.seconds/60).coerceAtLeast(1)
    }
}

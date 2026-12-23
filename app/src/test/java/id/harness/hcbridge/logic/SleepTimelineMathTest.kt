package id.harness.hcbridge.logic

import id.harness.hcbridge.logic.SleepTimelineMath as M
import id.harness.hcbridge.logic.SleepTimelineMath.Kind.*
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class SleepTimelineMathTest {
    @Test fun retainGapsClipBoundariesAndMergeDuplicates(){
        val raw=listOf(M.Segment(-10,20,LIGHT),M.Segment(10,30,LIGHT),M.Segment(50,70,DEEP),M.Segment(70,110,AWAKE))
        val normalized=M.normalize(0,100,raw)
        assertEquals(listOf(M.Segment(0,30,LIGHT),M.Segment(30,50,GAP),M.Segment(50,70,DEEP),M.Segment(70,100,AWAKE)),normalized)
        val s=M.Session("a",0,100,"a",normalized)
        assertEquals(50L,M.measuredSeconds(s))
        assertEquals(100L,M.totals(s).values.sum())
    }
    @Test fun overlappingDifferentStagesRemainUnknownAndNotAsleep(){
        val segments=M.normalize(0,100,listOf(M.Segment(0,80,LIGHT),M.Segment(20,100,AWAKE)))
        assertEquals(listOf(M.Segment(0,20,LIGHT),M.Segment(20,80,UNKNOWN),M.Segment(80,100,AWAKE)),segments)
        assertEquals(20L,M.measuredSeconds(M.Session("a",0,100,"a",segments)))
        assertNull(M.measuredSeconds(M.Session("z",0,100,"a",M.normalize(0,100,emptyList()))))
    }
    @Test fun wakeDayControlsMainAndIntervalsCrossMidnight(){
        val zone=ZoneId.of("Asia/Shanghai")
        fun at(s:String)=LocalDateTime.parse(s).atZone(zone).toEpochSecond()
        val a=M.Session("earlier",at("2026-12-21T20:00"),at("2026-12-22T12:00"),"a",emptyList())
        val b=M.Session("latest",at("2026-12-22T23:00"),at("2026-12-23T07:00"),"b",emptyList())
        val c=M.Session("nap",at("2026-12-23T13:00"),at("2026-12-23T13:30"),"c",emptyList())
        assertEquals(b,M.latestMain(listOf(a,b,c),zone))
        assertEquals(-60L to 420L,M.wallInterval(b,zone))
    }
}

package id.harness.hcbridge

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.SleepSessionRecord
import id.harness.hcbridge.logic.SleepMerge
import id.harness.hcbridge.logic.SleepTimelineMath as M
import java.time.*

object SleepTimelineData {
    suspend fun read(client:HealthConnectClient,first:LocalDate,last:LocalDate,zone:ZoneId):List<M.Session>{
        val from=first.minusDays(2).atStartOfDay(zone).toInstant()
        val to=minOf(last.plusDays(1).atStartOfDay(zone).toInstant(),Instant.now())
        if(to<=from)return emptyList()
        val records=HcQuery.readAll<SleepSessionRecord>(client,from,to,cap=2000).filter{
            val wake=it.endTime.atZone(zone).toLocalDate()
            it.endTime>it.startTime && it.endTime<=to && wake>=first && wake<=last
        }
        val kept=SleepMerge.dedupeOverlaps(records.map {
            SleepMerge.Session(it.startTime.epochSecond,it.endTime.epochSecond,
                origin=it.metadata.dataOrigin.packageName,recordId=it.metadata.id)
        }).map{it.recordId}.toSet()
        return records.filter{it.metadata.id in kept}.map{
            val start=it.startTime.epochSecond;val end=it.endTime.epochSecond
            M.Session(it.metadata.id,start,end,it.metadata.dataOrigin.packageName,M.normalize(start,end,
                it.stages.map{s->M.Segment(s.startTime.epochSecond,s.endTime.epochSecond,M.fromStage(s.stage))}))
        }.sortedBy{it.start}
    }
}

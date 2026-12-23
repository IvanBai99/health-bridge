package id.harness.hcbridge

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import id.harness.hcbridge.logic.HcPermissions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate

/**
 * Consumer presentation snapshot. Only the requested visible metrics are read; bridge-only and
 * settings use status-only snapshots. The worker never depends on this cache.
 * Cached health readings and the current sync report are independent and stay in process memory.
 */
data class Snapshot(
    val hcOk:Boolean=false,
    val missingPerms:Int=0,
    val coreMissing:Int=0,
    val hasCreds:Boolean=false,
    val status:JSONObject?=null,
    val metricReadings:Map<String,ConsumerMetrics.Reading> = emptyMap(),
    val at:Long=0L,
    val date:LocalDate=LocalDate.now()
){
    val fails:Int get()=status?.optInt("fails",0)?:0
    companion object{
        const val STEP_GOAL=8000L
        private const val TTL=45_000L
        private data class Cached(val snapshot:Snapshot,val time:Long,val mtime:Long,val granted:Set<String>)
        @Volatile private var cache:Cached?=null
        @Volatile private var invalidation=0L

        fun cached():Snapshot?=cache?.snapshot
        fun invalidate(){invalidation=System.nanoTime();cache=null}

        /** Each tile uses its own permission and nullable value, not a false zero or another type's authorization. */
        suspend fun load(ctx:Context, keys:List<String> = ConsumerMetrics.keys,date:LocalDate=LocalDate.now()):Snapshot=withContext(Dispatchers.IO){
            val start=System.currentTimeMillis()
            val generation=invalidation
            val mtime=SyncStatus.lastModified(ctx)
            val hcOk=runCatching { HealthConnectClient.getSdkStatus(ctx)==HealthConnectClient.SDK_AVAILABLE }.getOrDefault(false)
            val client=if(hcOk)runCatching{HealthConnectClient.getOrCreate(ctx)}.getOrNull()else null
            val granted=client?.let {
                try{it.permissionController.getGrantedPermissions()}catch(e:CancellationException){throw e}catch(_:Exception){emptySet()}
            }.orEmpty()
            val state=SyncStatus.read(ctx)?:prefsStatus(ctx)
            val prior=cache?.takeIf{it.mtime==mtime&&start-it.time<TTL&&it.snapshot.date==date}
            val sameAccess=prior?.let{it.snapshot.hcOk==hcOk&&it.granted==granted}==true
            val readings=linkedMapOf<String,ConsumerMetrics.Reading>()
            if(sameAccess)readings.putAll(prior!!.snapshot.metricReadings)
            if(client!=null){
                val requested=keys.filter{it in ConsumerMetrics.keys}.distinct().filterNot{it in readings}
                coroutineScope{
                    for(batch in requested.chunked(3)){
                        val jobs=batch.map{key->key to async{ConsumerMetrics.query(client,key,date,overview=date==LocalDate.now())}}
                        for((key,job) in jobs)readings[key]=job.await()
                    }
                }
            }else readings.clear()
            val snap=Snapshot(hcOk=hcOk,missingPerms=HcPermissions.missing(granted).size,
                coreMissing=HcPermissions.missing(granted,HcPermissions.core).size,hasCreds=Prefs.hasCreds(ctx),
                status=state,metricReadings=readings,at=start,date=date)
            // A background sync may invalidate us while queries are in flight. Never put stale results back.
            if(generation==invalidation&&mtime==SyncStatus.lastModified(ctx)){
                cache=Cached(snap,if(sameAccess)prior!!.time else start,mtime,granted)
            }
            snap
        }

        private fun prefsStatus(ctx:Context):JSONObject?{
            val last=Prefs.lastTs(ctx)
            if(last<=0L)return null
            return JSONObject().put("state",Prefs.status(ctx)).put("count",0)
                .put("max_ts",last).put("last_ts",last).put("fails",Prefs.fails(ctx))
        }
    }
}

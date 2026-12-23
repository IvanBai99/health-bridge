package id.harness.hcbridge

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import id.harness.hcbridge.logic.ActivityOriginPolicy
import id.harness.hcbridge.logic.MetricLedger
import id.harness.hcbridge.logic.HcPermissions
import id.harness.hcbridge.logic.HistoryBackfillStatus
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.DistanceRecord
import java.time.Instant
import java.time.LocalDate
import id.harness.hcbridge.logic.NetFailure
import id.harness.hcbridge.logic.SleepMerge
import id.harness.hcbridge.logic.SleepStages
import id.harness.hcbridge.logic.UpstreamFreshness
import id.harness.hcbridge.logic.syncCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * 后台自愈同步：WorkManager 每 15 分钟一次（persisted，重启后仍在）。
 *
 * 15 分钟是 Android 周期任务下限；再快没意义 —— 瓶颈在小米云的上传节奏
 * （实测：云里最新采样比当前时间落后 ≈ 1 小时）。
 *
 * 与旧链路（Termux 脚本 → am start Activity）相比，少两跳：
 *   - 不依赖 Termux 进程存活
 *   - 不触发后台启动 Activity 限制
 * 账号凭据存在 app 私有 SharedPreferences，**每次同步把服务端轮换的 passToken 回写**，
 * 所以只要同步在跑，token 就不会放坏。
 */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    /** 本轮的上游判定（`upstream` 字段），写状态文件时自动跟上 */
    private var upstreamExtra: JSONObject? = null
    private var runStartedMs = 0L
    private var runStartedWallTs = 0L
    private val metrics = MetricLedger()

    companion object {
        const val TAG = "HCBridge"
        const val WORK_NAME = "hc-sync-periodic"
        private const val CHANNEL = "hc-sync"
        private const val NOTIF_ID = 4712
        private const val MAX_BACKFILL_DAYS = 30L
        /** 距上次成功写入不到这么久就跳过整轮（省电；周期任务本身已 ≥15 分钟） */
        private const val RECENT_SYNC_SKIP_S = 600L

        /** 睡眠空夜体检：只看最近多少天（云端宽窗口能查回去） */
        private const val DAYS = 30

        /** 所有模式串行写入，避免状态、凭据轮换或 HC 写入互相覆盖。 */
        private val syncMutex = Mutex()

        /** 睡眠记录元数据版本（见 Prefs.sleepMetaVersion） */
        private const val SLEEP_META_V = 3

        /** 上游告警通知的最小间隔（秒）：6 小时 */
        private const val UPSTREAM_NOTIFY_GAP_S = 6 * 3600L

        /** “部分权限缺失”告警的最小间隔（秒）：6 小时 */
        private const val PERM_NOTIFY_GAP_S = 6 * 3600L

        /** 空夜体检间隔（秒）：6 小时一次就够，不必每 15 分钟扫 */
        private const val GAP_CHECK_INTERVAL_S = 6 * 3600L

        fun schedule(context: Context) {
            val manager = WorkManager.getInstance(context)
            if (Prefs.autoSyncPaused(context)) {
                manager.cancelUniqueWork(WORK_NAME)
                manager.cancelUniqueWork("hc-upstream-retry")
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<SyncWorker>(Prefs.interval(context).toLong(), TimeUnit.MINUTES)
                .setInputData(androidx.work.workDataOf("automatic" to true))
                .setConstraints(constraints)
                .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
                .build()
            manager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        /**
         * 手动"立即同步"。
         *
         * force=true：跳过"距上次写入 <10 分钟就省电跳过"的判定——用户主动点了按钮，
         * 就该真的去拉一次云端（2026-10-21 实测：刚同步完再点，日志只有"跳过"，看着像按钮坏了）。
         */
        fun runNow(context: Context, force: Boolean = true) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(androidx.work.workDataOf("force" to force))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 2, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("hc-sync-now", ExistingWorkPolicy.KEEP, req)
        }

        /** Legacy range buttons start a durable date plan; unfinished plans are not overwritten. */
        fun runBackfill(context: Context, days: Int) {
            val today = LocalDate.now()
            val old = HistoryBackfillStore.load(context)
            if (old == null || old.status == HistoryBackfillStatus.COMPLETE) {
                HistoryBackfillStore.start(context, today.minusDays(days.coerceIn(1,365).toLong() - 1), today)
            } else HistoryBackfillStore.resume(context)
            runHistory(context)
        }
        fun runHistory(context: Context) {
            val plan = HistoryBackfillStore.load(context) ?: return
            if (plan.status != HistoryBackfillStatus.RUNNING) return
            enqueueHistory(context, plan.id, ExistingWorkPolicy.KEEP)
        }
        fun pauseHistory(context: Context) {
            HistoryBackfillStore.pause(context)
            WorkManager.getInstance(context).cancelUniqueWork("hc-backfill")
        }
        private fun enqueueHistory(context: Context, planId: String, policy: ExistingWorkPolicy) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(androidx.work.workDataOf("historyId" to planId, "force" to true))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 2, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("hc-backfill", policy, req)
        }

        /**
         * 一次性把云端体重/体脂补进 HC（指定天数，默认 1825 天）。
         * 单独入口：体重是稀疏数据（5 年 28 次），按天切片经常 0 条，需要能显式跑 + 看见错误。
         */
        fun runWeightImport(context: Context, days: Int = 1825) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(androidx.work.workDataOf("weightImportDays" to days))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("hc-weight-import", ExistingWorkPolicy.REPLACE, req)
        }

        /** 一次性把「夜间呼吸率 + HRV」补进 HC（小米 sleep payload 有值，HC 有对应 record）。 */
        fun runSleepExtrasImport(context: Context, days: Int = 365) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(androidx.work.workDataOf("sleepExtrasDays" to days))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("hc-sleep-extras", ExistingWorkPolicy.REPLACE, req)
        }

        /** 一次性清理步数/活动卡路里的历史重复（小米写过的那天我们不再留自己那份） */
        fun runActivityCleanup(context: Context, days: Int = 365) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(androidx.work.workDataOf("cleanupActivityDays" to days))
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("hc-activity-cleanup", ExistingWorkPolicy.REPLACE, req)
        }

        /** 立即跑一次「睡眠空夜体检」（不受 6 小时间隔限制；结果写日志 + 状态文件） */
        fun runSleepGapCheck(context: Context, days: Int = 30) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(androidx.work.workDataOf("sleepGapNow" to true, "sleepGapDays" to days))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("hc-sleep-gap", ExistingWorkPolicy.REPLACE, req)
        }

        /**
         * 手动「唤醒上游」：不先看判定，立刻催一次小米运动健康 + 补拉云端。
         * 面板按钮 / 通知里的「唤醒」 / CMD_KICK / MCP `hc_kick` 都走这里。
         */
        fun runKick(context: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(androidx.work.workDataOf("kickNow" to true))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("hc-upstream-kick", ExistingWorkPolicy.KEEP, req)
        }

        /** 催完等几分钟再补拉一次（连手环 + 上传不是秒级的）。 */
        private fun retrySoon(context: Context, minutes: Long) {
            if (Prefs.autoSyncPaused(context)) return
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(androidx.work.workDataOf("force" to true, "automatic" to true))
                .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 2, TimeUnit.MINUTES)
                .setInitialDelay(minutes, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("hc-upstream-retry", ExistingWorkPolicy.KEEP, req)
        }

        /**
         * 一次性清理历史重复睡眠：own（本应用）与别的来源重叠的记录删掉。
         * 不需要网络与小米账号，只读/删 HC，所以不挂网络约束。
         */
        fun runSleepCleanup(context: Context, days: Int = 365) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(androidx.work.workDataOf("cleanupSleepDays" to days))
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("hc-sleep-cleanup", ExistingWorkPolicy.REPLACE, req)
        }
    }

    override suspend fun doWork(): Result = syncMutex.withLock { doWorkLocked() }

    private suspend fun doWorkLocked(): Result {
        runStartedMs = SystemClock.elapsedRealtime()
        runStartedWallTs = System.currentTimeMillis() / 1000
        val ctx = applicationContext
        val historyId = inputData.getString("historyId")
        val historySlice = historyId?.let { HistoryBackfillStore.nextSlice(ctx)?.takeIf { slice -> slice.planId == it } }
        if (historyId != null && historySlice == null) return Result.success()
        val automatic = inputData.getBoolean("automatic", false)
        if (automatic && Prefs.autoSyncPaused(ctx)) return Result.success()
        if (automatic) Prefs.setLastAutoAttempt(ctx, System.currentTimeMillis() / 1000)
        val prefs = Prefs.get(ctx)

        AppLog.log(ctx, "sync", "开始（上次写入 ${Prefs.lastTs(ctx)}，间隔 ${Prefs.interval(ctx)}min）")
        val creds = Prefs.creds(ctx)
        if (creds == null) {
            historySlice?.let { HistoryBackfillStore.failSlice(ctx, it, "auth") }
            AppLog.log(ctx, "sync", "失败：未配置账号")
            // 早退也要落状态：否则面板只剩一句“云端未取到”，看不出是没登录（新装后就会撞上）
            writeStatusFile("no-account", 0, Prefs.lastTs(ctx))
            notify("HC Bridge 未配置账号", "请在应用内用小米账号扫码登录", LoginActivity::class.java)
            return Result.failure()
        }

        val status = HealthConnectClient.getSdkStatus(ctx)
        if (status != HealthConnectClient.SDK_AVAILABLE) {
            historySlice?.let { HistoryBackfillStore.failSlice(ctx, it, "permission") }
            return retryOrFail("Health Connect 不可用（$status）")
        }
        val client = HealthConnectClient.getOrCreate(ctx)

        // 权限自检（HC 会在长期不用时回收权限，Android 15 也会自动回收闲置的运行时权限）
        val granted = syncCatching { client.permissionController.getGrantedPermissions() }.getOrElse { emptySet() }
        val need = HcPermissions.core
        if (!granted.containsAll(need)) {
            historySlice?.let { HistoryBackfillStore.failSlice(ctx, it, "permission") }
            val msg = "HC 心率读写权限被回收（granted=${need.count { it in granted }}/${need.size}）"
            Prefs.setStatus(ctx, msg)
            AppLog.log(ctx, "sync", "失败：$msg")
            SyncHistory.add(ctx, "no_permission", 0, 0, "", msg)
            // 通知点进去就能恢复（FixActivity 里一次点击请求权限）
            notify("HC 权限需要恢复", "$msg —— 点这里恢复（一次授权，随后自动续跑）", FixActivity::class.java)
            writeStatusFile(msg, 0, Prefs.lastTs(ctx))
            return retryOrFail(msg)
        }
        // 其它类型（睡眠/步数/血氧/体成分…）缺权限时心率还能跑，但那几类的写入会被 HC 静默拒绝
        // —— 2026-10-28 实测：WRITE_SLEEP 被回收，日志只有 `sleepErr=HealthConnectException`，
        //    外面看还是 ok-no-new。所以这里必须把它当“待处理”报出来，不能吞。
        val missOther = HcPermissions.missing(granted)
        if (missOther.isNotEmpty()) {
            val desc = HcPermissions.describe(missOther)
            val nowS = System.currentTimeMillis() / 1000
            Prefs.setStatus(ctx, "权限缺 ${missOther.size} 项：$desc（这几类会写不进 HC）")
            AppLog.log(ctx, "perm", "HC 权限缺 ${missOther.size} 项：$desc")
            SyncHistory.add(ctx, "partial_permission", 0, 0, "", desc)
            if (nowS - Prefs.permNotifiedAt(ctx) > PERM_NOTIFY_GAP_S) {
                Prefs.setPermNotifiedAt(ctx, nowS)
                notify(
                    "HC 权限缺 ${missOther.size} 项",
                    "$desc —— 缺的这几类数据写不进去（睡眠/步数/血氧等）。点这里一次授权，随后自动补写",
                    FixActivity::class.java
                )
            }
        }

        // 0b) 一次性清理步数/活动卡路里的历史重复
        val cleanActivityDays = inputData.getInt("cleanupActivityDays", 0)
        if (cleanActivityDays > 0) {
            return try {
                val (ds, dk, dd) = HcWriter.cleanupDuplicateActivity(
                    client, cleanActivityDays.toLong(), ctx.packageName
                )
                val s = "activity-cleanup：删步数 $ds 条 / 卡路里 $dk 条（重复天 ${dd}）"
                Prefs.setStatus(ctx, s)
                AppLog.log(ctx, "activity-cleanup", s)
                SyncHistory.add(ctx, "activity_cleanup", ds + dk, 0, "${cleanActivityDays}d")
                writeStatusFile(
                    "ok-activity-cleanup", ds + dk, Prefs.lastTs(ctx),
                    JSONObject().put("steps", ds).put("kcal", dk).put("dup_days", dd)
                )
                Result.success()
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                Log.w(TAG, "活动去重失败", e)
                AppLog.log(ctx, "activity-cleanup", "异常：${e.message}")
                retryOrFail(e.message ?: "activity-cleanup failed")
            }
        }

        // 0) 一次性清理历史重复睡眠（不碰小米云，只要 HC 睡眠读写权限）
        val cleanupDays = inputData.getInt("cleanupSleepDays", 0)
        if (cleanupDays > 0) {
            val needSleep = listOf(
                "android.permission.health.READ_SLEEP",
                "android.permission.health.WRITE_SLEEP"
            )
            if (!granted.containsAll(needSleep)) {
                val msg = "睡眠去重需要 HC 睡眠读写权限（granted=${needSleep.count { it in granted }}/2）"
                Prefs.setStatus(ctx, msg)
                AppLog.log(ctx, "sleep-cleanup", "失败：$msg")
                writeStatusFile("sleep-cleanup-failed", 0, Prefs.lastTs(ctx))
                notify("HC 睡眠权限需要恢复", "$msg —— 点这里恢复", FixActivity::class.java)
                return retryOrFail(msg)
            }
            return try {
                val r = HcWriter.cleanupSleepDuplicates(client, cleanupDays.toLong(), ctx.packageName)
                val s = "sleep-cleanup：删除 ${r.deleted} 条重复睡眠（窗口 ${cleanupDays}d）"
                Prefs.setStatus(ctx, s)
                AppLog.log(ctx, "sleep-cleanup", s)
                SyncHistory.add(ctx, "sleep_cleanup", 0, r.deleted, "${cleanupDays}d")
                writeStatusFile(
                    "ok-sleep-cleanup", r.deleted, Prefs.lastTs(ctx),
                    JSONObject().put("deleted", r.deleted).put("window_days", cleanupDays)
                )
                clearNotification()
                Result.success()
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                Log.w(TAG, "睡眠去重失败", e)
                AppLog.log(ctx, "sleep-cleanup", "异常：${e.message}")
                writeStatusFile("error: sleep-cleanup ${e.message}", 0, Prefs.lastTs(ctx))
                retryOrFail(e.message ?: "sleep-cleanup failed")
            }
        }

        val forceGap = inputData.getBoolean("sleepGapNow", false)
        val gapDays = inputData.getInt("sleepGapDays", DAYS)
        val now = System.currentTimeMillis() / 1000
        val last = Prefs.lastTs(ctx)
        val backfillDays = inputData.getInt("days", 0)
        val kickNow = inputData.getBoolean("kickNow", false)
        val force = inputData.getBoolean("force", false) || kickNow
        if (!force && !forceGap && backfillDays == 0 && last > 0 && (now - last) < RECENT_SYNC_SKIP_S && Prefs.fails(ctx) == 0) {
            AppLog.log(ctx, "sync", "跳过：距上次写入仅 ${now - last}s（省电）")
            return Result.success()
        }
        val from = if (backfillDays > 0) {
            now - backfillDays.toLong() * 86400
        } else {
            // 至少回溯 2 天：小米云对窄窗口（几小时）会返回空，宽窗口才稳定
            val gapFrom = if (last > 0) last - 60 else now - 2 * 86400
            minOf(gapFrom, now - 2 * 86400)
        }

        return try {
            // 1) 登录（拿轮换后的 passToken / ssecurity / cookie）
            val session = CloudApi.login(creds.first, creds.second)
            if (session.passToken != creds.second) {
                Prefs.savePassToken(ctx, session.passToken)
                Log.i(TAG, "passToken 已轮换并回写")
            }

            // 1a) 一次性导入云端体重/体脂（稀疏数据：5 年只有 28 次体称，必须显式跑 + 看得见结果）
            val weightImportDays = inputData.getInt("weightImportDays", 0)
            if (weightImportDays > 0) {
                val zone = java.time.ZoneId.systemDefault()
                val wFrom = now - weightImportDays.toLong() * 86400
                // 小米云对单次查询的时间跨度有上限（实测 >1 年只回最近一年），必须切窗
                val raw = ArrayList<Pair<Long, JSONObject>>()
                var wc = wFrom
                while (wc < now) {
                    val we = minOf(wc + 180L * 86400, now)
                    raw += CloudApi.fetchValues(session, "weight", wc, we)
                    wc = we + 1
                    kotlinx.coroutines.delay(200)
                }
                val samples = raw.mapNotNull { (t, v) ->
                    val kg = v.optDouble("weight", 0.0).takeIf { it > 0 }
                        ?: (v.optDouble("fat_free_body", 0.0) + v.optDouble("fat_mass", 0.0)).takeIf { it > 0 }
                        ?: 0.0
                    if (kg in 20.0..300.0) t to kg else null
                }
                val fat = raw.mapNotNull { (t, v) ->
                    val pct = v.optDouble("body_fat_rate", 0.0)
                    if (pct in 1.0..70.0) t to pct else null
                }
                // 顺便用 (kg, bmi) 反推身高，供 BMI 口径使用（HC 一般没有 HeightRecord）
                if (Prefs.heightM(ctx) == null) {
                    val hs = raw.mapNotNull { (_, v) ->
                        val kg = v.optDouble("weight", 0.0)
                        val bmi = v.optDouble("bmi", 0.0)
                        if (kg > 20 && bmi > 10) Math.sqrt(kg / bmi) else null
                    }.filter { it in 1.0..2.5 }.sorted()
                    if (hs.isNotEmpty()) Prefs.setHeightM(ctx, hs[hs.size / 2])
                }
                val n = HcWriter.insertWeights(client, samples, zone)
                val nf = HcWriter.insertBodyFat(client, fat, zone)
                // 体成分其余维度（HC 支持但一直空着）：基础代谢/骨量/去脂体重/体水分/身高
                val hM = Prefs.heightM(ctx)
                val extras = raw.mapNotNull { (t, v) ->
                    fun pos(k: String) = v.optDouble(k, 0.0).takeIf { it > 0 }
                    HcWriter.BodyExtra(
                        t = t,
                        basalKcalPerDay = pos("basal_metabolism"),
                        boneKg = pos("bone_mass"),
                        leanKg = pos("fat_free_body"),
                        waterKg = pos("body_moisture_mass"),
                        heightM = hM
                    )
                }
                val ex = HcWriter.insertBodyExtras(client, extras, zone)
                val summary = "weight-import：云端 ${raw.size} 条 → 体重 $n / 体脂 $nf / " +
                    "体成分 ${ex.filterValues { it > 0 }}（窗口 ${weightImportDays}d）"
                Prefs.setStatus(ctx, summary)
                AppLog.log(ctx, "weight-import", summary)
                SyncHistory.add(ctx, "weight_import", n + nf, 0, "${weightImportDays}d")
                writeStatusFile("ok-weight-import", n + nf, Prefs.lastTs(ctx),
                    JSONObject().put("cloud", raw.size).put("weight", n).put("body_fat", nf))
                return Result.success()
            }

            // 1a2) 一次性导入「夜间呼吸率 + HRV」（睡眠 payload 的 avg_breath / avg_hrv）
            val sleepExtrasDays = inputData.getInt("sleepExtrasDays", 0)
            if (sleepExtrasDays > 0) {
                val zone = java.time.ZoneId.systemDefault()
                var cursor = now - sleepExtrasDays.toLong() * 86400
                var rr = 0
                var hrv = 0
                var nights = 0
                while (cursor < now) {
                    val sliceEnd = minOf(cursor + 180L * 86400, now)
                    val raw = CloudApi.fetchValues(session, "sleep", cursor, sliceEnd)
                    nights += raw.size
                    val rrS = raw.mapNotNull { (_, v) ->
                        val t = v.optLong("device_wake_up_time", 0).takeIf { it > 0 } ?: v.optLong("bedtime", 0)
                        val r = v.optDouble("avg_breath", 0.0)
                        if (t > 0 && r > 0) t to r else null
                    }
                    val hrvS = raw.mapNotNull { (_, v) ->
                        val t = v.optLong("device_wake_up_time", 0).takeIf { it > 0 } ?: v.optLong("bedtime", 0)
                        val h = v.optDouble("avg_hrv", 0.0).takeIf { it > 0 } ?: v.optDouble("hrv_median", 0.0)
                        if (t > 0 && h > 0) t to h else null
                    }
                    rr += HcWriter.insertRespiratoryRate(client, rrS, zone)
                    hrv += HcWriter.insertHrv(client, hrvS, zone)
                    cursor = sliceEnd + 1
                    kotlinx.coroutines.delay(300)
                }
                val summary = "sleep-extras：云端 $nights 晚 → 呼吸率 $rr / HRV $hrv（窗口 ${sleepExtrasDays}d）"
                Prefs.setStatus(ctx, summary)
                AppLog.log(ctx, "sleep-extras", summary)
                SyncHistory.add(ctx, "sleep_extras", rr + hrv, 0, "${sleepExtrasDays}d")
                writeStatusFile("ok-sleep-extras", rr + hrv, Prefs.lastTs(ctx),
                    JSONObject().put("nights", nights).put("resp_rate", rr).put("hrv", hrv))
                return Result.success()
            }

            // One persisted slice per Worker: commit only after core HR/sleep read+write succeeds.
            if (historySlice != null) {
                val plan = HistoryBackfillStore.load(ctx) ?: return Result.success()
                if (plan.id != historySlice.planId || plan.status != HistoryBackfillStatus.RUNNING) return Result.success()
                val sliceEnd = minOf(historySlice.toExclusive - 1, now)
                val from = historySlice.from
                val zone = plan.zoneId
                val raw = syncCatching { CloudApi.fetchHeartRate(session, from, sliceEnd) }
                    .onFailure { metrics.fail("heart_rate", metricError(it)) }.getOrThrow()
                metrics.observe("heart_rate", raw.size, raw.lastOrNull()?.first ?: 0L)
                val (n, r) = HcWriter.insertHeartRateChunked(client, raw, zone = zone, ownPackage = ctx.packageName)
                metrics.finish("heart_rate", r, reason = if (raw.isEmpty()) "no_valid_samples" else if (r == 0) "already_present" else "")
                val sleepObservation = SleepObservation()
                val other = syncOtherTypes(client, session, from, sliceEnd, observation = sleepObservation, zoneOverride = zone)
                if (other.isNotEmpty()) AppLog.log(ctx, "backfill", other)
                if (metrics.anyFailed() || !sleepObservation.observed) {
                    AppLog.log(ctx, "backfill", "本片未完成：${metrics.failedKeys().joinToString(",")}; 保留原游标")
                    HistoryBackfillStore.failSlice(ctx, historySlice, "partial")
                    writeStatusFile("history-partial", r, raw.lastOrNull()?.first ?: 0L)
                    return Result.failure()
                }
                val heartDates = raw.map { LocalDate.ofInstant(Instant.ofEpochSecond(it.first), zone) }.toSet()
                val updated = HistoryBackfillStore.completeSlice(ctx, historySlice, heartDates,
                    sleepObservation.dates, sleepObservation.observed) ?: return Result.failure()
                if (updated.id != historySlice.planId || updated.nextDate < historySlice.endExclusiveDate) return Result.failure()
                val latest = raw.lastOrNull()?.first ?: 0L
                Prefs.setLastTs(ctx, maxOf(Prefs.lastTs(ctx), latest))
                Prefs.setFails(ctx, 0)
                val summary = "历史回补 ${updated.doneDays}/${updated.totalDays} 天"
                Prefs.setStatus(ctx, summary)
                SyncHistory.add(ctx, "backfill", n, r, summary)
                writeStatusFile(if (updated.status == HistoryBackfillStatus.COMPLETE) "ok-backfill" else "backfilling",
                    r, latest, JSONObject().put("observed_hr_ts", latest))
                if (updated.status == HistoryBackfillStatus.RUNNING) enqueueHistory(ctx, updated.id, ExistingWorkPolicy.APPEND_OR_REPLACE)
                clearNotification()
                return Result.success()
            }

            // 唤醒请求走同一条心率同步路径；不再跳过主指标。
            // 2) 日常增量：拉心率
            val raw = syncCatching { CloudApi.fetchHeartRate(session, from, now) }.onFailure { metrics.fail("heart_rate", metricError(it)) }.getOrThrow()
            val observedHrTs = raw.lastOrNull()?.first ?: 0L
            metrics.observe("heart_rate", raw.size, observedHrTs)
            val fresh = raw.filter { it.first > last }
            if (fresh.isEmpty()) {
                metrics.finish("heart_rate", reason = if (raw.isEmpty()) "no_valid_samples" else "no_new_samples")
                Prefs.setFails(ctx, 0)
                Prefs.setStatus(ctx, "ok: 无新采样（窗口拉回 ${raw.size} 条）")
                AppLog.log(ctx, "sync", "无新采样（拉回 ${raw.size} 条，last=${last}）")
                val seen = HashMap<String, Long>()
                seen["heart_rate"] = observedHrTs
                seen["rows"] = raw.size.toLong()
                val other = syncOtherTypes(client, session, from, now, forceGap, gapDays, seen)
                if (other.isNotEmpty()) AppLog.log(ctx, "sync", "其它类型：$other")
                val up = upstreamPass(client, seen, force = kickNow)
                SyncHistory.add(ctx, "no_new", 0, 0, "窗口 ${raw.size} 条；$up")
                writeStatusFile(
                    "ok-no-new", 0, observedHrTs,
                    JSONObject().put("from", from).put("to", now).put("fetched", raw.size)
                        .put("observed_hr_ts", observedHrTs)
                )
                clearNotification()
                return Result.success()
            }
            // 3) 写 HC —— 写**整个窗口**而不是只写新样本：
            //    record 的 clientRecordId 是按 15 分钟桶算的，HC 对同 id 是“替换”；
            //    若只盖新样本，会把同一个桶里较早的样本顶掉（实测总量会慢慢变少）。
            val (n, recs) = HcWriter.insertHeartRate(client, raw, ownPackage = ctx.packageName)
            metrics.finish("heart_rate", upserted = recs, reason = if (recs == 0) "already_present" else "")
            val maxT = fresh.last().first
            Prefs.setLastTs(ctx, maxOf(last, maxT))
            Prefs.setFails(ctx, 0)
            Prefs.setStatus(ctx, "ok: 写入 $n 采样 / $recs 记录（新 ${fresh.size}）")
            val seen = HashMap<String, Long>()
            seen["heart_rate"] = observedHrTs
            seen["rows"] = raw.size.toLong()
            val other = syncOtherTypes(client, session, from, now, forceGap, gapDays, seen)
            val up = upstreamPass(client, seen, force = kickNow)
            AppLog.log(ctx, "sync", "成功：桶 $n 采样 / $recs 记录（新增 ${fresh.size}），max_t=$maxT；$other；$up")
            SyncHistory.add(ctx, "ok", fresh.size, recs, "max_t=$maxT")
            writeStatusFile("ok", fresh.size, observedHrTs, JSONObject().put("inserted_samples", n)
                .put("observed_hr_ts", observedHrTs))
            clearNotification()
            Log.i(TAG, "同步完成：桶 $n 采样 / $recs 记录（新增 ${fresh.size}），max_t=$maxT")
            Result.success()
        } catch (e: CloudApi.AuthException) {
            historySlice?.let { HistoryBackfillStore.failSlice(ctx, it, "auth") }
            metrics.failPending("auth")
            // 账号侧失效：不重试（重试也没用），直接报警提示重新导入
            Prefs.setStatus(ctx, "auth: ${e.message}")
            AppLog.log(ctx, "sync", "登录态失效：${e.message}")
            SyncHistory.add(ctx, "auth_failed", 0, 0, "", e.message ?: "")
            notify(
                "小米账号需要重新登录",
                "登录态失效：${e.message}。点这里显示二维码，扫码即恢复（不用终端）",
                LoginActivity::class.java
            )
            writeStatusFile("auth-failed", 0, last)
            Result.failure()
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            historySlice?.let { HistoryBackfillStore.failSlice(ctx, it, metricError(e)) }
            metrics.failPending(metricError(e))
            // 环境问题（夜里掉网 / DNS 不解析 / 超时）不算失败：不累加 fails、不发通知、等下个周期。
            // 2026-10-29 实机：23:57→05:28 连续 5 轮 DNS 失败曾把 fails 顶到 5 并报警，纯噪音。
            if (NetFailure.isTransient(e)) {
                val why = NetFailure.reason(e)
                AppLog.log(ctx, "sync", "$why（本轮跳过，等下个周期）")
                SyncHistory.add(ctx, "net_wait", 0, 0, why)
                Prefs.setStatus(ctx, "net: $why")
                writeStatusFile("net-wait", 0, last)
                return if (historySlice == null && runAttemptCount < 2 && !Prefs.autoSyncPaused(ctx)) Result.retry() else Result.success()
            }
            Log.w(TAG, "同步失败", e)
            AppLog.log(ctx, "sync", "异常：${e.message}")
            SyncHistory.add(ctx, "error", 0, 0, "", e.message ?: "")
            Prefs.setStatus(ctx, "error: ${e.message}")
            val result = if (historySlice != null) Result.failure() else retryOrFail(e.message ?: e.toString())
            writeStatusFile("error: ${e.message}", 0, last)
            result
        }
    }

    /** 健康时不挂告警：清掉旧通知 */
    private fun clearNotification() {
        syncCatching {
            applicationContext.getSystemService(NotificationManager::class.java)
                ?.cancel(NOTIF_ID)
        }
    }

    /**
     * 把云端的 睡眠 / 血氧 / 步数缺口 也搬进 HC。
     * 步数和距离按原始来源判断，默认不与其它来源混写；自有记录允许继续幂等更新。
     */
    private suspend fun syncOtherTypes(
        client: HealthConnectClient,
        session: CloudApi.Session,
        from: Long,
        to: Long,
        forceGap: Boolean = false,
        gapDays: Int = DAYS,
        seen: MutableMap<String, Long>? = null,
        observation: SleepObservation? = null,
        zoneOverride: ZoneId? = null
    ): String {
        val zone = zoneOverride ?: java.time.ZoneId.systemDefault()
        var msg = ""
        // 睡眠
        syncCatching {
            val raw = CloudApi.fetchValues(session, "sleep", from, to)
            track(seen, "sleep", raw)
            metrics.observe("sleep", raw.size, raw.maxOfOrNull { it.first } ?: 0L)
            val sessions = raw.mapNotNull { (_, v) ->
                val bed = v.optLong("bedtime", 0)
                val wake = v.optLong("device_wake_up_time", 0).takeIf { it > 0 }
                    ?: (bed + v.optLong("sleep_duration", 0) * 60)
                if (bed > 0 && wake > bed) {
                    // 带上分期：没分期的睡眠 Google Health 会判“数据不足”（只写起止的话）
                    SleepMerge.Session(
                        bed, wake, title = "小米睡眠",
                        stages = SleepStages.fromXiaomiItems(v.optJSONArray("items"), bed, wake)
                    )
                } else null
            }
            observation?.let { it.observed = true; it.dates = sessions.map { s -> SleepMerge.wakeDate(s.end, zone) }.toSet() }
            val n = HcWriter.reconcileSleep(client, sessions, zone, applicationContext.packageName)
            metrics.finish("sleep", n.inserted, n.skippedForeign + n.unchanged, if (sessions.isEmpty()) "no_valid_samples" else if (n.skippedForeign + n.unchanged > 0) "already_present" else "")
            // 夜间呼吸率与 HRV：HC 有对应 record 类型，小米云端也有值，以前没写
            syncCatching {
                val rr = raw.mapNotNull { (_, v) ->
                    val t = v.optLong("device_wake_up_time", 0).takeIf { it > 0 }
                        ?: v.optLong("bedtime", 0)
                    val r = v.optDouble("avg_breath", 0.0)
                    if (t > 0 && r > 0) t to r else null
                }
                val hrv = raw.mapNotNull { (_, v) ->
                    val t = v.optLong("device_wake_up_time", 0).takeIf { it > 0 }
                        ?: v.optLong("bedtime", 0)
                    val h = v.optDouble("avg_hrv", 0.0).takeIf { it > 0 }
                        ?: v.optDouble("hrv_median", 0.0)
                    if (t > 0 && h > 0) t to h else null
                }
                metrics.observe("respiratory_rate", rr.size, rr.maxOfOrNull { it.first } ?: 0L)
                syncCatching {
                    val nrr = HcWriter.insertRespiratoryRate(client, rr, zone)
                    metrics.finish("respiratory_rate", nrr, (rr.size - nrr).coerceAtLeast(0), if (rr.isEmpty()) "no_valid_samples" else if (nrr < rr.size) "already_present" else "")
                    if (nrr > 0) msg += "respRate=$nrr "
                }.onFailure { metrics.fail("respiratory_rate", metricError(it)); msg += "respRateErr=${metricError(it)} " }
                metrics.observe("hrv", hrv.size, hrv.maxOfOrNull { it.first } ?: 0L)
                syncCatching {
                    val nh = HcWriter.insertHrv(client, hrv, zone)
                    metrics.finish("hrv", nh, (hrv.size - nh).coerceAtLeast(0), if (hrv.isEmpty()) "no_valid_samples" else if (nh < hrv.size) "already_present" else "")
                    if (nh > 0) msg += "hrv=$nh "
                }.onFailure { metrics.fail("hrv", metricError(it)); msg += "hrvErr=${metricError(it)} " }
            }.onFailure { metrics.fail("respiratory_rate", metricError(it)); metrics.fail("hrv", metricError(it)); msg += "sleepExtrasErr=${metricError(it)} " }
            if (n.inserted > 0 || n.deleted > 0 || n.skippedForeign > 0 || n.rewriteStages > 0) {
                msg += "sleep=+${n.inserted}/-${n.deleted}" +
                    (if (n.rewriteStages > 0) "(补分期${n.rewriteStages})" else "") +
                    (if (n.skippedForeign > 0) "(小米已有${n.skippedForeign})" else "") + " "
            }        }.onFailure { metrics.fail("sleep", metricError(it)); if (msg.length < 100) msg += "sleepErr=${metricError(it)} " }
        // 血氧
        syncCatching {
            val raw = CloudApi.fetchValues(session, "spo2", from, to)
            track(seen, "spo2", raw)
            metrics.observe("spo2", raw.size, raw.maxOfOrNull { it.first } ?: 0L)
            val samples = raw.mapNotNull { (t, v) ->
                val pct = v.optDouble("spo2", -1.0)
                if (pct in 50.0..100.0) t to pct else null
            }
            val n = HcWriter.insertSpo2(client, samples, zone, applicationContext.packageName)
            metrics.finish("spo2", n, reason = if (samples.isEmpty()) "no_valid_samples" else if (n == 0) "already_present" else "")
            if (n > 0) msg += "spo2=$n "
        }.onFailure { metrics.fail("spo2", metricError(it)); if (msg.length < 100) msg += "spo2Err=${metricError(it)} " }
        // 步数与距离独立判来源，避免距离权限影响步数；只向自己的来源幂等写入。
        syncCatching {
            val activityFrom = ActivityOriginPolicy.hourStart(from)
            val activityTo = minOf(ActivityOriginPolicy.hourEnd(to), System.currentTimeMillis() / 1000)
            val raw = CloudApi.fetchValues(session, "steps", activityFrom, activityTo)
            track(seen, "steps", raw)
            for (key in listOf("steps", "distance")) {
                val positive = raw.filter { (_, v) -> if (key == "steps") v.optLong("steps", 0) > 0 else v.optDouble("distance", 0.0) > 0 }
                metrics.observe(key, positive.size, positive.maxOfOrNull { it.first } ?: 0L)
                syncCatching { syncActivityMetric(client, positive, zone, key, activityTo) }
                    .onSuccess { if (it > 0) msg += "$key=$it " }
                    .onFailure { metrics.fail(key, metricError(it)); if (msg.length < 100) msg += "${key}Err=${metricError(it)} " }
            }
        }.onFailure { metrics.fail("steps", metricError(it)); metrics.fail("distance", metricError(it)); if (msg.length < 100) msg += "stepsErr=${metricError(it)} " }
        // 体重（小米 app 不往 HC 写体重，云端有体称记录；同 ts 已有的跳过）
        syncCatching {
            val raw = CloudApi.fetchValues(session, "weight", from, to)
            track(seen, "weight", raw)
            val samples = raw.mapNotNull { (t, v) ->
                val kg = v.optDouble("weight", 0.0).takeIf { it > 0 }
                    ?: (v.optDouble("fat_free_body", 0.0) + v.optDouble("fat_mass", 0.0))
                        .takeIf { it > 0 } ?: 0.0
                if (kg in 20.0..300.0) t to kg else null
            }
            metrics.observe("weight", samples.size, samples.maxOfOrNull { it.first } ?: 0L)
            syncCatching {
                val n = HcWriter.insertWeights(client, samples, zone)
                metrics.finish("weight", n, (samples.size - n).coerceAtLeast(0), if (samples.isEmpty()) "no_valid_samples" else if (n < samples.size) "already_present" else "")
                msg += "weight=$n/${samples.size} "
            }.onFailure { metrics.fail("weight", metricError(it)); msg += "weightErr=${metricError(it)} " }
            val fat = raw.mapNotNull { (t, v) ->
                val pct = v.optDouble("body_fat_rate", 0.0)
                if (pct in 1.0..70.0) t to pct else null
            }
            metrics.observe("body_fat", fat.size, fat.maxOfOrNull { it.first } ?: 0L)
            syncCatching {
                val nf = HcWriter.insertBodyFat(client, fat, zone)
                metrics.finish("body_fat", nf, (fat.size - nf).coerceAtLeast(0), if (fat.isEmpty()) "no_valid_samples" else if (nf < fat.size) "already_present" else "")
                msg += "bodyFat=$nf/${fat.size} "
            }.onFailure { metrics.fail("body_fat", metricError(it)); msg += "bodyFatErr=${metricError(it)} " }
            val extras = raw.map { (t, v) ->
                fun pos(k: String) = v.optDouble(k, 0.0).takeIf { it > 0 }
                HcWriter.BodyExtra(t, pos("basal_metabolism"), pos("bone_mass"),
                    pos("fat_free_body"), pos("body_moisture_mass"), Prefs.heightM(applicationContext))
            }.filter { it.basalKcalPerDay != null || it.boneKg != null || it.leanKg != null || it.waterKg != null || it.heightM != null }
            metrics.observe("body_extras", extras.size, extras.maxOfOrNull { it.t } ?: 0L)
            syncCatching {
                val ex = HcWriter.insertBodyExtras(client, extras, zone)
                val accepted = ex.values.filter { it > 0 }.sum()
                metrics.finish("body_extras", accepted, reason = if (extras.isEmpty()) "no_valid_samples" else if (accepted == 0) "already_present" else "")
                if (ex.values.any { it < 0 }) { metrics.fail("body_extras", "unexpected"); msg += "bodyExtrasErr " }
                if (accepted > 0) msg += "bodyExtras=$accepted "
            }.onFailure { metrics.fail("body_extras", metricError(it)); msg += "bodyExtrasErr=${metricError(it)} " }
        }.onFailure { metrics.fail("weight", metricError(it)); metrics.fail("body_fat", metricError(it)); metrics.fail("body_extras", metricError(it)); msg += "weightErr=${metricError(it)} " }
        // Activity calories: full hour windows and the same per-source, per-hour upsert as steps.
        syncCatching {
            val activityFrom = ActivityOriginPolicy.hourStart(from)
            val activityTo = minOf(ActivityOriginPolicy.hourEnd(to), System.currentTimeMillis() / 1000)
            val raw = CloudApi.fetchValues(session, "calories", activityFrom, activityTo)
            track(seen, "calories", raw)
            val positive = raw.filter { (_, v) -> v.optDouble("calories", 0.0).let { it.isFinite() && it > 0 } }
            metrics.observe("active_calories", positive.size, positive.maxOfOrNull { it.first } ?: 0L)
            val n = syncActivityMetric(client, positive, zone, "active_calories", activityTo)
            if (n > 0) msg += "activeKcal=$n "
        }.onFailure { metrics.fail("active_calories", metricError(it)); if (msg.length < 100) msg += "activeKcalErr=${metricError(it)} " }
        // 睡眠空夜体检（不分来源：小米那份被删了也能自愈，详见 fillSleepGaps）
        if (observation == null) syncCatching { fillSleepGaps(client, session, forceGap, gapDays) }.onSuccess { if (it.isNotEmpty()) msg += "$it " }
            .onFailure { metrics.fail("sleep", metricError(it)); if (msg.length < 100) msg += "sleepGapErr=${metricError(it)} " }
        return msg.trim()
    }

    private class SleepObservation(var observed: Boolean = false, var dates: Set<LocalDate> = emptySet())

    private fun metricError(error: Throwable): String = when {
        error is CloudApi.AuthException -> "auth"
        error is SecurityException -> "permission"
        NetFailure.isTransient(error) -> "network"
        else -> "unexpected"
    }

    private data class ActivityOrigin(val from: Instant, val to: Instant, val pkg: String, val clientId: String?, val version: Long, val value: Double)

    private suspend fun syncActivityMetric(
        client: HealthConnectClient, raw: List<Pair<Long, JSONObject>>, zone: ZoneId, key: String, observedThrough: Long
    ): Int {
        val ctx = applicationContext
        // The existing preference is expressly for steps/distance, not calorie records.
        val preferred = key != "active_calories" && Prefs.preferXiaomiCloudSteps(ctx)
        if (raw.isEmpty()) { metrics.finish(key, reason = "no_valid_samples"); return 0 }
        val buckets = raw.filter { it.first < observedThrough }.groupBy { ActivityOriginPolicy.hourStart(it.first) }
        if (buckets.isEmpty()) { metrics.finish(key, reason = "no_valid_samples"); return 0 }
        val start = Instant.ofEpochSecond(buckets.keys.minOrNull()!!)
        val end = Instant.ofEpochSecond(minOf(buckets.keys.maxOrNull()!! + 3600, observedThrough))
        if (start.epochSecond < System.currentTimeMillis() / 1000 - 30L * 86400) {
            val granted = client.permissionController.getGrantedPermissions()
            if (HcPermissions.HISTORY !in granted) { metrics.fail(key, "source_read_incomplete"); return 0 }
        }
        val cap = 50000
        // Query a full day before the first bucket so earlier-starting legacy daily records are visible.
        val readStart = start.minusSeconds(86400)
        val existing = when (key) {
            "steps" -> {
                val records = HcQuery.readAll<StepsRecord>(client, readStart, end, cap)
                if (records.size >= cap) { metrics.fail(key, "source_read_incomplete"); return 0 }
                records.filter { it.count > 0 }.map { ActivityOrigin(it.startTime, it.endTime, it.metadata.dataOrigin.packageName, it.metadata.clientRecordId, it.metadata.clientRecordVersion, it.count.toDouble()) }
            }
            "distance" -> {
                val records = HcQuery.readAll<DistanceRecord>(client, readStart, end, cap)
                if (records.size >= cap) { metrics.fail(key, "source_read_incomplete"); return 0 }
                records.filter { it.distance.inMeters > 0 }.map { ActivityOrigin(it.startTime, it.endTime, it.metadata.dataOrigin.packageName, it.metadata.clientRecordId, it.metadata.clientRecordVersion, it.distance.inMeters) }
            }
            "active_calories" -> {
                val records = HcQuery.readAll<androidx.health.connect.client.records.ActiveCaloriesBurnedRecord>(client, readStart, end, cap)
                if (records.size >= cap) { metrics.fail(key, "source_read_incomplete"); return 0 }
                records.filter { it.energy.inKilocalories > 0.0 }.map { ActivityOrigin(it.startTime, it.endTime, it.metadata.dataOrigin.packageName, it.metadata.clientRecordId, it.metadata.clientRecordVersion, it.energy.inKilocalories) }
            }
            else -> error("unknown activity metric")
        }
        val spans = existing.map { ActivityOriginPolicy.OriginSpan(it.from.epochSecond, it.to.epochSecond, it.pkg, it.clientId) }
        val ownByHour = existing.filter { it.pkg == ctx.packageName && ActivityOriginPolicy.recognizedId(it.clientId, key, it.from.epochSecond) }.groupBy { it.from.epochSecond }
        val hourly = ArrayList<Triple<Long, Long, Double>>()
        val kcals = ArrayList<Pair<Long, Double>>()
        val dayDecisions = LinkedHashMap<LocalDate, MutableSet<ActivityOriginPolicy.Decision>>()
        var skipped = 0
        var reason = ""
        for ((hour, samples) in buckets.toSortedMap()) {
            val bucketEnd = minOf(hour + 3600, observedThrough)
            val decision = ActivityOriginPolicy.assessBucket(spans, hour, bucketEnd, key, ctx.packageName, preferred)
            dayDecisions.getOrPut(LocalDate.ofInstant(Instant.ofEpochSecond(hour), zone)) { linkedSetOf() }.add(decision)
            if (!decision.write) { skipped += samples.size; reason = decision.reason; continue }
            val steps = if (key == "steps") samples.sumOf { it.second.optLong("steps", 0).coerceAtLeast(0) } else 0L
            val amount = when (key) {
                "distance" -> samples.sumOf { it.second.optDouble("distance", 0.0).takeIf { v -> v.isFinite() && v > 0 } ?: 0.0 }
                "active_calories" -> samples.sumOf { it.second.optDouble("calories", 0.0).takeIf { v -> v.isFinite() && v > 0 } ?: 0.0 }
                else -> 0.0
            }
            val value = if (key == "steps") steps.toDouble() else amount
            if (value <= 0 || !value.isFinite()) continue
            val previous = ownByHour[hour].orEmpty()
            if (!ActivityOriginPolicy.needsUpsert(previous.map { it.value to it.to.epochSecond }, value, bucketEnd)) {
                skipped += samples.size
                if (reason.isEmpty()) reason = "already_present"
                continue
            }
            if (key == "active_calories") kcals += hour to amount else hourly += Triple(hour, steps, amount)
        }
        for (decisions in dayDecisions.values) metrics.activityDay(key, decisions, preferred)
        if (hourly.isEmpty() && kcals.isEmpty()) { metrics.finish(key, skipped = skipped, reason = reason); return 0 }
        val maxOwnVersion = existing.filter { it.pkg == ctx.packageName }.maxOfOrNull { it.version } ?: 0L
        val version = ActivityOriginPolicy.nextVersion(maxOwnVersion)
        val accepted = if (key == "active_calories") HcWriter.insertActiveCalories(client, kcals, zone, version, observedThrough)
            else {
                val count = HcWriter.insertSteps(client, hourly, zone, version, observedThrough)
                if (key == "steps") count else hourly.size
            }
        metrics.finish(key, accepted, skipped, reason)
        return accepted
    }

    /**
     * 记「这一轮各类型最新到哪、一共拉回多少条」—— 上游新鲜度判定要用，
     * 但不需要再向云端问一遍：[syncOtherTypes] 刚把这些数据拉回来，顺手记下就行。
     */
    private fun track(seen: MutableMap<String, Long>?, key: String, raw: List<Pair<Long, JSONObject>>) {
        val s = seen ?: return
        s["rows"] = (s["rows"] ?: 0L) + raw.size
        val max = raw.maxOfOrNull { it.first } ?: return
        s[key] = maxOf(s[key] ?: 0L, max)
    }

    /**
     * **上游主动同步**：小米运动健康没同步时，桥不再只是报 `ok-no-new`。
     *
     * 1. 用这一轮拉回的时间戳 + HC 里“昨晚有没有睡眠”判上游是否卡住（[UpstreamFreshness]）；
     * 2. 卡住了就静默催它（[UpstreamKick]：bind 它的设备服务 / 发屏幕变化广播），记下每招成没成；
     * 3. 结束本轮，安排延迟的完整云端重查（包含心率），不阻塞等待上游上传；
     * 4. 判定 + 催的结果写进状态文件（`upstream` 字段）与 app 日志；6 小时一次上限发通知，
     *    通知点一下直接开小米运动健康，带一个「唤醒」按钮（催不了就让人一指点开）。
     */
    private suspend fun upstreamPass(
        client: HealthConnectClient,
        seen: Map<String, Long>,
        force: Boolean
    ): String {
        val ctx = applicationContext
        val zone = java.time.ZoneId.systemDefault()
        val nowS = System.currentTimeMillis() / 1000
        val hour = java.time.LocalTime.now(zone).hour
        val today = java.time.LocalDate.now(zone)

        // 昨晚在不在库里：只扫最近 3 天（便宜）；读不到就当作“有”，宁可不催也不误催
        val covered = syncCatching {
            HcWriter.sleepingSessions(client, nowS - 3 * 86400, nowS)
                .any { SleepMerge.wakeDate(it.end, zone) == today }
        }.getOrDefault(true)

        val probe = UpstreamFreshness.Probe(
            nowS = nowS,
            hour = hour,
            lastHrTs = seen["heart_rate"]?.takeIf { it > 0 } ?: Prefs.lastTs(ctx),
            lastStepsTs = seen["steps"] ?: 0L,
            lastSpo2Ts = seen["spo2"] ?: 0L,
            lastNightCovered = covered,
            cloudRows = (seen["rows"] ?: 0L).toInt()
        )
        val verdict = UpstreamFreshness.assess(probe, Prefs.lastKickTs(ctx))

        // 本地版无 NAS 回补；唤醒不占用 Worker 等待上传，稍后完整重查（包含心率）。
        var kickSummary = ""
        if (verdict.needKick || force) {
            val res = UpstreamKick.kick(ctx)
            kickSummary = res.summary()
            Prefs.setUpstreamKick(ctx, nowS, kickSummary)
            AppLog.log(ctx, "upstream", "判定：${verdict.note}；已催（$kickSummary）；等待云端上传，5 分钟后完整补拉")
            retrySoon(ctx, 5)
        }
        val finalVerdict = if (kickSummary.isNotEmpty()) UpstreamFreshness.assess(probe, nowS) else verdict

        val json = JSONObject()
            .put("hour", hour)
            .put("stale", org.json.JSONArray(finalVerdict.stale))
            .put("verdict", finalVerdict.note)
            .put("last_hr_ts", probe.lastHrTs)
            .put("last_steps_ts", probe.lastStepsTs)
            .put("last_spo2_ts", probe.lastSpo2Ts)
            .put("last_night_covered", covered)
            .put("cloud_rows", probe.cloudRows.toLong())
            .put("kicks_today", Prefs.kicksToday(ctx))
            .put("last_kick_ts", Prefs.lastKickTs(ctx))
        if (kickSummary.isNotEmpty()) json.put("kick", kickSummary)
        json.put("awaiting_upload", kickSummary.isNotEmpty())
        Prefs.setUpstreamJson(ctx, json.toString())
        upstreamExtra = json

        if (verdict.needKick && !force && UpstreamFreshness.notifyWorthy(finalVerdict.stale) &&
            nowS - Prefs.upstreamNotifiedAt(ctx) > UPSTREAM_NOTIFY_GAP_S
        ) {
            Prefs.setUpstreamNotifiedAt(ctx, nowS)
            notifyUpstream(finalVerdict.stale, probe, kickSummary)
        }

        return if (kickSummary.isNotEmpty()) {
            "upstream=${finalVerdict.stale.joinToString("/")}(已催;${kickSummary})"
        } else if (finalVerdict.fresh) {
            "upstream=fresh"
        } else {
            "upstream=${finalVerdict.stale.joinToString("/")}(等待上传)"
        }
    }

    /** 「上游没同步」的通知：点一下开小米运动健康，另带一个「唤醒」按钮（再催一次）。 */
    private fun notifyUpstream(
        stale: List<String>,
        probe: UpstreamFreshness.Probe,
        kickSummary: String
    ) {
        val ctx = applicationContext
        val mgr = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (mgr.getNotificationChannel(CHANNEL) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL, "HC 同步", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val what = stale.joinToString("、") { k ->
            when (k) {
                UpstreamFreshness.SLEEP -> "睡眠没落库"
                UpstreamFreshness.CLOUD_EMPTY -> "云端整段没数据"
                UpstreamFreshness.HEART_RATE ->
                    "心率停在 ${UpstreamFreshness.ageText(probe.nowS - probe.lastHrTs)}前"
                UpstreamFreshness.STEPS ->
                    "步数停在 ${UpstreamFreshness.ageText(probe.nowS - probe.lastStepsTs)}前"
                UpstreamFreshness.SPO2 ->
                    "血氧停在 ${UpstreamFreshness.ageText(probe.nowS - probe.lastSpo2Ts)}前"
                else -> UpstreamFreshness.label(k)
            }
        }
        val body = buildString {
            append("桥已主动催过小米运动健康（")
            append(if (kickSummary.isEmpty()) "无记录" else kickSummary)
            append("），还是：$what。\n点这里打开小米运动健康；也可在 HC Bridge 概览页唤醒。")
        }
        val open = UpstreamKick.miLaunchIntent(ctx)
            ?: android.content.Intent(ctx, MainActivity::class.java)
        val pi = android.app.PendingIntent.getActivity(
            ctx, 2, open,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = android.app.Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("小米运动健康没同步（$what）")
            .setContentText(body.lineSequence().first())
            .setStyle(android.app.Notification.BigTextStyle().bigText(body))
            .setContentIntent(pi)
            .setAutoCancel(true)
        syncCatching { mgr.notify(NOTIF_ID, builder.build()) }
        AppLog.log(ctx, "upstream", "发提醒：$what")
    }

    /**
     * 睡眠**空夜自愈**：扫 HC 最近 [DAYS] 天，只看“这一晚有没有记录”而不看是谁写的。
     *
     * 为什么需要：机内为了不重复，只保留一份（小米写过的我们就不写）。那万小米那份被它自己删了、
     * 或小米停写，就会真的变成一个空夜。这个体检每 [GAP_CHECK_INTERVAL_S] 跑一次，
     * 缺的夜从云端补 —— 于是“库里有且只有一份”与“hc-bridge 自己数据完整”可以同时成立。
     */
    private suspend fun fillSleepGaps(
        client: HealthConnectClient,
        session: CloudApi.Session,
        force: Boolean = false,
        days: Int = DAYS
    ): String {
        val now = System.currentTimeMillis() / 1000
        val lastCheck = Prefs.sleepGapCheckedAt(applicationContext)
        if (!force && lastCheck > 0 && now - lastCheck < GAP_CHECK_INTERVAL_S) return ""
        val zone = java.time.ZoneId.systemDefault()
        val existing = HcWriter.sleepingSessions(client, now - (days.toLong() + 2) * 86400, now)
        val missing = SleepMerge.missingNights(existing, zone, java.time.LocalDate.now(zone), days)
        // 另一类需要处理：**本应用写的、但没有分期的**那几晚（Google Health 会判“睡眠数据不足”）。
        // 小米写的那份我们不碰（删不了），但自己的可以删旧写新把分期补上。
        val lackingStages = existing
            .filter { it.origin == applicationContext.packageName && it.stages.isEmpty() }
            .map { SleepMerge.wakeDate(it.end, zone) }
            .distinct()
        // 第三类：元数据还是旧写法（device/title 跟小米不一样，Google 页面只显示时长不显示指标）。
        // 一次性重写一遍，跟小米的元数据对齐。
        val wantMeta = Prefs.sleepMetaVersion(applicationContext) < SLEEP_META_V
        val metaNights = if (wantMeta) {
            existing.filter { it.origin == applicationContext.packageName }
                .map { SleepMerge.wakeDate(it.end, zone) }.distinct()
        } else emptyList()
        val todo = (missing + lackingStages + metaNights).distinct().sorted()
        Prefs.setSleepGapCheckedAt(applicationContext, now)
        AppLog.log(
            applicationContext, "sleep-gap",
            "体检 ${days}d：库内 ${existing.size} 段，空夜 ${missing.size} 个，缺分期 ${lackingStages.size} 晚" +
                (if (wantMeta) "，元数据旧写法 ${metaNights.size} 晚" else "")
        )
        if (todo.isEmpty()) return "sleepGaps=0"
        // 只拉要处理的那几天（云端要宽窗口，前后各放一天）
        val from = todo.first().minusDays(1).atStartOfDay(zone).toEpochSecond()
        val to = minOf(now, todo.last().plusDays(2).atStartOfDay(zone).toEpochSecond())
        val raw = CloudApi.fetchValues(session, "sleep", from, to)
        val wanted = todo.toSet()
        val sessions = raw.mapNotNull { (_, v) ->
            val bed = v.optLong("bedtime", 0)
            val wake = v.optLong("device_wake_up_time", 0).takeIf { it > 0 }
                ?: (bed + v.optLong("sleep_duration", 0) * 60)
            if (bed > 0 && wake > bed) {
                SleepMerge.Session(
                    bed, wake, title = "小米睡眠",
                    stages = SleepStages.fromXiaomiItems(v.optJSONArray("items"), bed, wake)
                )
            } else null
        }.filter { SleepMerge.wakeDate(it.end, zone) in wanted }
        if (sessions.isEmpty()) {
            AppLog.log(applicationContext, "sleep-gap", "小米云无记录；本地版不向第三方查询")
            return "sleepGaps=${missing.size}（小米云无记录）"
        }
        val res = HcWriter.reconcileSleep(client, sessions, zone, applicationContext.packageName)
        if (wantMeta) Prefs.setSleepMetaVersion(applicationContext, SLEEP_META_V)
        AppLog.log(
            applicationContext, "sleep-gap",
            "空夜 ${missing.size} 个 → 补写 ${res.inserted} 条；缺分期 ${lackingStages.size} 晚 → 重写 ${res.rewriteStages} 条" +
                (if (wantMeta) "；元数据对齐 ${metaNights.size} 晚" else "")
        )
        return "sleepGaps=${missing.size}(补${res.inserted})" +
            (if (lackingStages.isNotEmpty()) " stages=+${res.rewriteStages}" else "")
    }

    private fun retryOrFail(msg: String): Result {
        val fails = Prefs.fails(applicationContext) + 1
        Prefs.setFails(applicationContext, fails)
        if (fails >= 3) {
            notify("HC 心率同步连续失败 $fails 次", msg)
        }
        return if (runAttemptCount < 2) Result.retry() else Result.failure()
    }

    private fun notify(title: String, body: String, target: Class<*>? = null) {
        val mgr = applicationContext.getSystemService(NotificationManager::class.java) ?: return
        if (mgr.getNotificationChannel(CHANNEL) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(CHANNEL, "HC 同步", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val builder = android.app.Notification.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(android.app.Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
        if (target != null) {
            val pi = android.app.PendingIntent.getActivity(
                applicationContext, 1,
                android.content.Intent(applicationContext, target)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.setContentIntent(pi)
        }
        syncCatching { mgr.notify(NOTIF_ID, builder.build()) }
    }

    /** 把状态写给 Termux/人看（实现搬到 SyncStatus，主/副机共用同一个文件） */
    private fun writeStatusFile(state: String, count: Int, maxT: Long, extra: JSONObject? = null) {
        val merged = extra ?: JSONObject()
        upstreamExtra?.let { merged.put("upstream", it) }
        merged.put("metrics", metrics.json())
        HistoryBackfillStore.load(applicationContext)?.let { p ->
            merged.put("history", JSONObject().put("state", p.status.name).put("done_days", p.doneDays)
                .put("total_days", p.totalDays).put("start_date", p.startDate.toString())
                .put("end_date", p.endInclusive.toString()).put("next_date", p.nextDate.toString())
                .put("reason", p.errorReason))
        }
        val ctx = applicationContext
        val paused = Prefs.autoSyncPaused(ctx)
        val autoLast = Prefs.lastAutoAttempt(ctx)
        merged.put("auto_sync_paused", paused)
        merged.put("last_attempt_ts", runStartedWallTs)
        merged.put("next_auto_sync_earliest_ts", if (paused || autoLast == 0L) 0L else autoLast + Prefs.interval(ctx) * 60L)
        if (runStartedMs > 0) {
            val duration = SystemClock.elapsedRealtime() - runStartedMs
            merged.put("duration_ms", duration)
            AppLog.log(applicationContext, "sync", "本轮耗时 ${duration}ms")
        }
        SyncStatus.write(applicationContext, state, count, maxT, merged)
    }
}

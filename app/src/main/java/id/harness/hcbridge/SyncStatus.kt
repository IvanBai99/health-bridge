package id.harness.hcbridge

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object SyncStatus {

    private const val TAG = "HCBridge"
    const val FILE_NAME = "app-sync-status.json"

    private fun privateFile(ctx: Context) = File(ctx.filesDir, FILE_NAME)

    fun write(ctx: Context, state: String, count: Int, maxTs: Long, extra: JSONObject? = null) {
        val json = JSONObject()
            .put("state", state)
            .put("count", count)
            .put("max_ts", maxTs)
            .put("last_ts", Prefs.lastTs(ctx))
            .put("fails", Prefs.fails(ctx))
            .put("at_ts", System.currentTimeMillis() / 1000)
            .put("at", DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .format(LocalDateTime.now(ZoneId.systemDefault())))
        extra?.let { for (k in it.keys()) json.put(k, it.get(k)) }
        // 导出版本/构建时间/安装时间（当地时间）：排查时先确认跑的是不是刚构建的包
        runCatching { json.put("app", BuildInfo.statusJson(ctx)) }
        val text = json.toString(2)

        // 1) app 私有副本：UI 的唯一可靠来源，不受分区存储/MediaStore 影响
        runCatching {
            val dst = privateFile(ctx)
            val tmp = File(ctx.filesDir, "$FILE_NAME.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(dst)) {
                dst.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        }.onFailure { Log.w(TAG, "写私有状态失败", it) }

        Snapshot.invalidate()
    }

    /** UI reads only the application-private copy. */
    fun read(ctx: Context): JSONObject? = runCatching {
        val f = privateFile(ctx)
        if (f.isFile) JSONObject(f.readText(Charsets.UTF_8)) else null
    }.getOrNull()

    /** 私有副本 mtime：快照缓存用它判断状态是否变化。 */
    fun lastModified(ctx: Context): Long =
        runCatching { privateFile(ctx).lastModified() }.getOrDefault(0L)
}

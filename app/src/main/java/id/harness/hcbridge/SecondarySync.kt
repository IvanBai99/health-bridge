package id.harness.hcbridge
import android.content.Context
/** Local-only build never contacts NAS or uses a secondary device. */
object SecondarySync {
    suspend fun run(ctx: Context): Pair<Int, String> = 0 to "本地版已禁用远端同步"
    suspend fun pullWindow(ctx: Context, fromTs: Long, toTs: Long): Pair<Int, String> = 0 to "本地版已禁用远端回补"
}

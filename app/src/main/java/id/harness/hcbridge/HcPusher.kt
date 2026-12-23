package id.harness.hcbridge
import android.content.Context
/** Local-only build does not upload Health Connect records. */
object HcPusher {
    suspend fun push(ctx: Context, days: Long = 30): Pair<Int, String> = 0 to "本地版已禁用远端推送"
}

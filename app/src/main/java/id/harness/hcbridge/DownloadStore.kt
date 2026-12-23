package id.harness.hcbridge
import android.content.Context
import android.net.Uri
/** Local-only build never reads or publishes health/log data in shared Downloads. */
object DownloadStore {
    const val REL_DIR = "Download/hc-bridge/"
    data class PutResult(val ok: Boolean, val canonical: Boolean, val actual: String? = null)
    fun rows(ctx: Context, name: String): List<Uri> = emptyList()
    fun put(ctx: Context, name: String, mime: String, text: String): PutResult = PutResult(false, false)
    fun getText(ctx: Context, name: String): String? = null
}

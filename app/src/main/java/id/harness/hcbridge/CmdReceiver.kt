package id.harness.hcbridge
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
/** Local-only build: external command receiver is not registered and never acts. */
class CmdReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit
}

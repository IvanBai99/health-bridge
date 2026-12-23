package id.harness.hcbridge
import android.app.Service
import android.content.Intent
import android.os.IBinder
import id.harness.hcbridge.auth.Endpoints
/** Not registered in the local-only app; even a direct in-process start does not listen. */
class McpService : Service() {
    companion object {
        const val PORT = Endpoints.PORT
        const val RUNNING = false
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        stopSelf()
        return START_NOT_STICKY
    }
    override fun onBind(intent: Intent?): IBinder? = null
}

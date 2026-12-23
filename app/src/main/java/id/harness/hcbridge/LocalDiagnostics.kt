package id.harness.hcbridge

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.health.connect.client.HealthConnectClient
import id.harness.hcbridge.logic.DiagnosticReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Read-only device-local checks; never contacts a remote endpoint or exports credentials. */
object LocalDiagnostics {
    suspend fun collect(context: Context): String = withContext(Dispatchers.IO) {
        val ctx = context.applicationContext
        val sdk = attempt { HealthConnectClient.getSdkStatus(ctx) }
        val hc = when (sdk) {
            HealthConnectClient.SDK_AVAILABLE -> DiagnosticReport.Hc.AVAILABLE
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> DiagnosticReport.Hc.UPDATE_REQUIRED
            HealthConnectClient.SDK_UNAVAILABLE -> DiagnosticReport.Hc.UNAVAILABLE
            else -> DiagnosticReport.Hc.UNKNOWN
        }
        val permissions = if (hc == DiagnosticReport.Hc.AVAILABLE) {
            attempt { HealthConnectClient.getOrCreate(ctx).permissionController.getGrantedPermissions() }
        } else null
        val network = attempt {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
                ?: return@attempt DiagnosticReport.Network.UNKNOWN
            val active = cm.activeNetwork ?: return@attempt DiagnosticReport.Network.OFFLINE
            val capabilities = cm.getNetworkCapabilities(active)
                ?: return@attempt DiagnosticReport.Network.UNKNOWN
            when {
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ->
                    DiagnosticReport.Network.VALIDATED
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ->
                    DiagnosticReport.Network.UNVALIDATED
                else -> DiagnosticReport.Network.OFFLINE
            }
        } ?: DiagnosticReport.Network.UNKNOWN

        DiagnosticReport.render(
            version = BuildConfig.VERSION_NAME,
            hc = hc,
            permissions = permissions,
            network = network,
            // Only the existing boolean check: this report never receives or renders the pair.
            configured = attempt { Prefs.hasCreds(ctx) },
            status = attempt { SyncStatus.read(ctx) },
            now = System.currentTimeMillis() / 1000L
        )
    }

    private inline fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}

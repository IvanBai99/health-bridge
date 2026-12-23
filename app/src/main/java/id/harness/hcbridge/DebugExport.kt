package id.harness.hcbridge

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import id.harness.hcbridge.logic.DebugExportFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Explicit local-only export; never uploads, and never copies raw logs or credentials. */
object DebugExport {
    data class Report(val name: String, val text: String)

    suspend fun prepare(context: Context): Report = withContext(Dispatchers.IO) {
        val ctx = context.applicationContext
        val name = "HealthBridge-debug-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".txt"
        val now = System.currentTimeMillis() / 1000
        val body = buildString {
            appendLine("Health Bridge sanitized debugging report v1")
            appendLine("app_version=${BuildConfig.VERSION_NAME}; version_code=${BuildConfig.VERSION_CODE}; sdk=${Build.VERSION.SDK_INT}")
            appendLine("manufacturer=${DebugExportFormatter.deviceLabel(Build.MANUFACTURER)}; model=${DebugExportFormatter.deviceLabel(Build.MODEL)}; android=${DebugExportFormatter.deviceLabel(Build.VERSION.RELEASE)}")
            appendLine("export_epoch=$now; interval_min=${Prefs.interval(ctx)}; auto_sync_paused=${Prefs.autoSyncPaused(ctx)}")
            appendLine("No passwords, tokens, account identifiers, QR codes, raw measurement values or raw exception messages.")
            appendLine()
            appendLine(LocalDiagnostics.collect(ctx))
            appendLine()
            append(DebugExportFormatter.render(SyncStatus.read(ctx), SyncHistory.all(ctx), AppLog.tail(ctx, 300), now))
        }
        Report(name, body)
    }

    /** Android 10+ scoped storage. Only delete the newly created incomplete export on error. */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    suspend fun saveToDownloads(context: Context, report: Report): String = withContext(Dispatchers.IO) {
        require(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, report.name)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/HealthBridge")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Unable to create local file")
        try {
            resolver.openOutputStream(uri)?.use { it.write(report.text.toByteArray(Charsets.UTF_8)) }
                ?: error("Unable to open local file")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            "Downloads/HealthBridge/${report.name}"
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    /** Android 9 fallback: system create-document picker; no broad storage permission. */
    suspend fun saveToUri(context: Context, uri: Uri, report: Report) = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(uri)?.use { it.write(report.text.toByteArray(Charsets.UTF_8)) }
            ?: error("Unable to open selected file")
    }
}

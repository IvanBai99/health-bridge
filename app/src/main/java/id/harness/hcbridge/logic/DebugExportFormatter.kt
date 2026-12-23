package id.harness.hcbridge.logic

import org.json.JSONObject

/** Explicit five-tap gesture. Monotonic time; no long-lived hidden switches. */
internal class FiveTapGate(private val windowMs: Long = 4000L) {
    private var first = -1L
    private var count = 0
    fun tap(nowMs: Long): Boolean {
        if (first < 0 || nowMs < first || nowMs - first > windowMs) {
            first = nowMs
            count = 0
        }
        count++
        if (count >= 5) {
            reset()
            return true
        }
        return false
    }
    fun reset() { first = -1L; count = 0 }
}

/** Strict allowlist rather than raw log export or blanket redaction. */
internal object DebugExportFormatter {
    private val metricNames = listOf("heart_rate", "sleep", "spo2", "steps", "distance",
        "active_calories", "weight", "body_fat", "respiratory_rate", "hrv", "body_extras")
    private val states = setOf("updated", "no_new", "skipped", "error", "no_data", "partial", "not_run")
    private val reasons = setOf("not_run", "official_source_present", "legacy_bridge_present",
        "other_source_present", "multiple_sources_preferred", "already_present", "no_valid_samples",
        "no_new_samples", "source_read_incomplete", "permission", "network", "auth", "unexpected",
        "partial", "cancelled", "storage")
    private val historyResults = setOf("no_permission", "partial_permission", "activity_cleanup", "sleep_cleanup",
        "weight_import", "sleep_extras", "backfill", "no_new", "ok", "auth_failed", "net_wait", "error")
    private val tags = setOf("sync", "upstream", "perm", "sleep-gap", "backfill", "weight-import",
        "sleep-extras", "activity-cleanup", "sleep-cleanup", "login", "ui", "status")
    private val logLine = Regex("^([0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2}) \\[([a-z-]{1,32})] (.*)$")
    private val fullTime = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2}")
    private val counts = listOf("fetched","upserted","skipped","skipped_days","official_days","legacy_days","other_days","own_only_days")

    fun deviceLabel(value: String): String = value.takeIf { it.matches(Regex("[a-zA-Z0-9 ._()+-]{1,80}")) } ?: "unknown"

    private fun taskState(value: String): String = when {
        value in setOf("ok", "ok-no-new", "auth-failed", "no-account", "net-wait", "history-partial", "ok-backfill", "backfilling") -> value
        value.startsWith("error:") -> classify(value)
        value.startsWith("ok-") -> "special_task_returned"
        value.startsWith("backfilling ") -> "backfilling"
        value.contains("权限") -> "permission"
        else -> "unknown"
    }

    private fun classify(value: String): String {
        if (value in setOf("WEB_LOGIN_LOAD_TIMEOUT", "WEB_LOGIN_NAVIGATION_BLOCKED",
                "WEB_LOGIN_SCRIPT_RESOURCE_BLOCKED", "WEB_LOGIN_STYLE_RESOURCE_BLOCKED",
                "WEB_LOGIN_HTTP_ERROR", "WEB_LOGIN_TLS_ERROR", "WEB_LOGIN_NETWORK_ERROR")) return value.lowercase()
        val lower = value.lowercase()
        val http = Regex("\\bhttp(?: error)?[ :]+(401|403|404|408|429|500|502|503|504)\\b", RegexOption.IGNORE_CASE)
            .find(value)?.groupValues?.get(1)
        if (http != null) return "http_$http"
        return when {
            "cancelled" in lower || "cancellationexception" in lower || "取消" in value -> "cancelled"
            "unable to resolve host" in lower || "unknownhost" in lower || "dns" in lower || "解析" in value -> "dns"
            "tls" in lower || "ssl" in lower || "handshake" in lower || "certificate" in lower -> "tls"
            "timed out" in lower || "timeout" in lower || "超时" in value -> "timeout"
            "network is unreachable" in lower || "unreachable" in lower || "connection refused" in lower -> "network"
            "登录态失效" in value || "未配置账号" in value || "auth" in lower -> "auth"
            "permission" in lower || "securityexception" in lower || "权限" in value -> "permission"
            "healthconnectexception" in lower || "health connect" in lower -> "health_connect"
            "illegalargumentexception" in lower -> "invalid_argument"
            "jsonexception" in lower -> "parse"
            value.startsWith("开始（") -> "started"
            value.startsWith("无新采样") -> "no_new_samples"
            value.startsWith("成功：") -> "success"
            value.startsWith("本轮耗时") -> "duration"
            value.startsWith("跳过：") -> "skipped"
            value.startsWith("本片未完成") -> "slice_partial"
            value.startsWith("判定：") || value.startsWith("发提醒：") -> "upstream_check"
            value.startsWith("其它类型：") -> "other_metrics"
            value.startsWith("异常：") || value.startsWith("失败：") -> "unexpected"
            else -> "event"
        }
    }

    fun render(status: JSONObject?, history: List<JSONObject>, logs: List<String>, now: Long): String = buildString {
        appendLine("Structured sync snapshot (no raw data):")
        val s = status ?: JSONObject()
        appendLine("state=" + taskState(s.optString("state")))
        for (key in listOf("at_ts", "observed_hr_ts", "last_ts", "last_attempt_ts", "next_auto_sync_earliest_ts")) {
            s.optLong(key, -1L).takeIf { it in 0..(now + 86400L) }?.let { appendLine("$key=$it") }
        }
        for (key in listOf("duration_ms", "fails", "count")) s.optLong(key, -1L)
            .takeIf { it in 0..100_000_000L }?.let { appendLine("$key=$it") }
        if (s.opt("auto_sync_paused") is Boolean) appendLine("auto_sync_paused=${s.optBoolean("auto_sync_paused")}")
        val m = s.optJSONObject("metrics")
        for (key in metricNames) {
            val obj = m?.optJSONObject(key) ?: continue
            val state = obj.optString("state").takeIf { it in states } ?: "unknown"
            val reason = obj.optString("reason").takeIf { it in reasons } ?: "none"
            append("$key state=$state reason=$reason")
            obj.optLong("observed_ts", -1L).takeIf { it in 0..(now + 86400L) }?.let { append(" observed_ts=$it") }
            for (c in counts) obj.optLong(c, -1L).takeIf { it in 0..100_000_000L }?.let { append(" $c=$it") }
            obj.optString("mode").takeIf { it in setOf("conservative", "xiaomi_cloud_preferred") }?.let { append(" mode=$it") }
            appendLine()
        }
        s.optJSONObject("history")?.let { h ->
            val state = h.optString("state").takeIf { it in setOf("RUNNING","PAUSED","FAILED","COMPLETE") } ?: "unknown"
            val reason = h.optString("reason").takeIf { it in reasons } ?: "none"
            appendLine("history state=$state reason=$reason done_days=${h.optInt("done_days",0).coerceIn(0,365)} total_days=${h.optInt("total_days",0).coerceIn(0,365)}")
        }
        val upstream = s.optJSONObject("upstream")
        if (upstream != null) {
            val a = upstream.optJSONArray("stale")
            val allowed = setOf("heart_rate","sleep","steps","spo2","cloud_empty")
            val stale = (0 until (a?.length() ?: 0)).mapNotNull { a?.optString(it)?.takeIf { k -> k in allowed } }
            appendLine("upstream_stale=${stale.distinct().joinToString(",")}; awaiting_upload=${upstream.optBoolean("awaiting_upload")}")
        }
        appendLine("\nRecent attempts:")
        for (h in history.take(10)) {
            val at = h.optString("at").takeIf { fullTime.matches(it) } ?: "unknown-time"
            val result = h.optString("result").takeIf { it in historyResults } ?: "unknown"
            val note = classify(h.optString("note"))
            appendLine("$at result=$result diagnostic=$note samples=${h.optInt("samples",0).coerceIn(0,100000000)} records=${h.optInt("records",0).coerceIn(0,100000000)}")
        }
        appendLine("\nRecent sanitized events (messages deliberately omitted):")
        for (line in logs.takeLast(300)) {
            val p = logLine.matchEntire(line) ?: continue
            val (at, tag, msg) = p.destructured
            if (tag !in tags) continue
            val event = classify(msg)
            append("$at [$tag] $event")
            if (event == "duration") Regex("^本轮耗时 ([0-9]{1,9})ms$").matchEntire(msg)?.groupValues?.get(1)?.let { append(" duration_ms=$it") }
            if (event == "no_new_samples") Regex("^无新采样（拉回 ([0-9]{1,8}) 条，last=[0-9]{1,12}）$").matchEntire(msg)?.groupValues?.get(1)?.let { append(" fetched=$it") }
            appendLine()
        }
    }
}

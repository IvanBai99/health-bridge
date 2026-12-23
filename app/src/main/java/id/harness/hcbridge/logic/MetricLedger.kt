package id.harness.hcbridge.logic

import org.json.JSONObject

/** Current run counters; never stores measurements or exception text. */
internal class MetricLedger {
    private class Entry {
        var fetched = 0; var observed = 0L; var upserted = 0; var skipped = 0
        var attempts = 0; var completed = 0; var failed = false
        var reason = "not_run"; var errorReason = ""; var conflictReason = ""
        var skippedDays = 0; var officialDays = 0; var legacyDays = 0; var otherDays = 0; var ownOnlyDays = 0
        var mode = ""
    }
    private val keys = listOf("heart_rate", "sleep", "spo2", "steps", "distance", "weight", "body_fat", "respiratory_rate", "hrv", "active_calories", "body_extras")
    private val entries = keys.associateWith { Entry() }
    private val knownReasons = setOf("", "not_run", "official_source_present", "legacy_bridge_present", "other_source_present", "multiple_sources_preferred", "already_present", "no_valid_samples", "no_new_samples", "source_read_incomplete", "permission", "network", "auth", "unexpected")
    private fun safe(reason: String) = if (reason in knownReasons) reason else "unexpected"
    fun observe(key: String, count: Int, latest: Long) {
        val e = entries.getValue(key); e.attempts++; e.fetched += count.coerceAtLeast(0); e.observed = maxOf(e.observed, latest)
    }
    fun finish(key: String, upserted: Int = 0, skipped: Int = 0, reason: String = "") {
        val e = entries.getValue(key); e.completed++; e.upserted += upserted.coerceAtLeast(0); e.skipped += skipped.coerceAtLeast(0)
        e.reason = safe(reason)
        if (reason in setOf("official_source_present", "legacy_bridge_present", "other_source_present", "multiple_sources_preferred", "source_read_incomplete")) e.conflictReason = safe(reason)
    }
    fun fail(key: String, reason: String) { val e = entries.getValue(key); e.failed = true; e.errorReason = safe(reason); if (e.attempts == 0) e.attempts++ }
    fun hasFailed(key: String): Boolean = entries.getValue(key).failed
    fun anyFailed(): Boolean = entries.values.any { it.failed }
    fun failedKeys(): List<String> = entries.filterValues { it.failed }.keys.toList()
    fun failPending(reason: String) { for ((key, e) in entries) if (e.attempts > e.completed && !e.failed) fail(key, reason) }
    fun activityDay(key: String, decision: ActivityOriginPolicy.Decision, preferred: Boolean) =
        activityDay(key, setOf(decision), preferred)
    fun activityDay(key: String, decisions: Set<ActivityOriginPolicy.Decision>, preferred: Boolean) {
        val e = entries.getValue(key); e.mode = if (preferred) "xiaomi_cloud_preferred" else "conservative"
        if (decisions.any { !it.write }) e.skippedDays++
        if (ActivityOriginPolicy.Decision.OFFICIAL in decisions) e.officialDays++
        if (ActivityOriginPolicy.Decision.LEGACY in decisions) e.legacyDays++
        if (decisions.any { it == ActivityOriginPolicy.Decision.OTHER || it == ActivityOriginPolicy.Decision.PREFERRED }) e.otherDays++
        if (ActivityOriginPolicy.Decision.OWN_ONLY in decisions) e.ownOnlyDays++
        decisions.firstOrNull { !it.write && it.reason.isNotEmpty() }?.let { e.conflictReason = it.reason }
            ?: decisions.firstOrNull { it.reason.isNotEmpty() }?.let { if (e.conflictReason.isEmpty()) e.conflictReason = it.reason }
    }
    fun json(): JSONObject = JSONObject().also { all ->
        for ((key, e) in entries) {
            val state = when {
                e.failed -> if (e.completed > 0 || e.upserted > 0) "partial" else "error"
                e.attempts == 0 -> "not_run"
                e.upserted > 0 && e.skipped > 0 -> "partial"
                e.upserted > 0 -> "updated"
                e.skipped > 0 -> "skipped"
                e.fetched == 0 || e.reason == "no_valid_samples" -> "no_data"
                else -> "no_new"
            }
            val reason = when { e.failed -> e.errorReason; e.conflictReason.isNotEmpty() -> e.conflictReason; state == "not_run" -> "not_run"; else -> e.reason.takeUnless { it == "not_run" } ?: "" }
            val json = JSONObject().put("state", state).put("reason", reason).put("fetched", e.fetched).put("observed_ts", e.observed).put("upserted", e.upserted).put("skipped", e.skipped)
            if (key == "steps" || key == "distance" || key == "active_calories") json.put("mode", e.mode).put("skipped_days", e.skippedDays).put("official_days", e.officialDays).put("legacy_days", e.legacyDays).put("other_days", e.otherDays).put("own_only_days", e.ownOnlyDays)
            all.put(key, json)
        }
    }
}

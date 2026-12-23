package id.harness.hcbridge.logic

/** Positive activity origins for a day, as read from raw HC records (not deduplicated aggregates). */
internal object ActivityOriginPolicy {
    const val XIAOMI = "com.mi.health"
    private val legacy = setOf("id.harness.hcbridge", "id.harness.hcbridge.local")
    enum class Decision(val write: Boolean, val reason: String) {
        NONE(true, ""), OWN_ONLY(true, ""), OFFICIAL(false, "official_source_present"),
        LEGACY(false, "legacy_bridge_present"), OTHER(false, "other_source_present"),
        PREFERRED(true, "multiple_sources_preferred"), UNKNOWN(false, "source_read_incomplete")
    }
    fun nextVersion(maxOwn: Long): Long {
        require(maxOwn in 0 until Long.MAX_VALUE) { "source version exhausted" }
        return maxOwn + 1
    }
    fun hourStart(timestamp: Long): Long = Math.floorDiv(timestamp, 3600L) * 3600L
    fun hourEnd(timestamp: Long): Long = if (timestamp % 3600L == 0L) timestamp else hourStart(timestamp) + 3600L
    fun recognizedId(id: String?, key: String, startTs: Long): Boolean =
        id == "hc-cloud-${if (key == "steps") "steps" else "dist"}-$startTs" && startTs % 3600L == 0L
    fun assess(origins: Set<String>, ownPackage: String, preferCloud: Boolean, complete: Boolean = true): Decision {
        if (!complete || origins.any { it.isBlank() }) return Decision.UNKNOWN
        val foreign = origins - ownPackage
        if (XIAOMI in foreign) return Decision.OFFICIAL
        if (foreign.any { it in legacy }) return Decision.LEGACY
        if (foreign.isNotEmpty()) return if (preferCloud) Decision.PREFERRED else Decision.OTHER
        return if (ownPackage in origins) Decision.OWN_ONLY else Decision.NONE
    }
}

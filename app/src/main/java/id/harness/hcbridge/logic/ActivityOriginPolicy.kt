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
    fun recognizedId(id: String?, key: String, startTs: Long): Boolean {
        return id == "hc-cloud-${when (key) { "steps" -> "steps"; "distance" -> "dist"; "active_calories" -> "active-kcal"; else -> return false }}-$startTs" && startTs % 3600L == 0L
    }
    data class OriginSpan(val from: Long, val to: Long, val pkg: String, val clientId: String?)

    /** Only overlapping hours can conflict. Existing records remain untouched. The explicit Xiaomi
     * cloud preference may coexist with foreign legacy sources; an unidentified own record can
     * never be safely deduplicated by Health Connect's app priority and still blocks its bucket. */
    fun assessBucket(spans: List<OriginSpan>, hour: Long, end: Long, key: String,
                     ownPackage: String, preferCloud: Boolean): Decision {
        require(end > hour && end <= hour + 3600)
        val overlap = spans.filter { it.from < end && it.to > hour }
        if (overlap.any { it.pkg.isBlank() }) return Decision.UNKNOWN
        if (overlap.any { it.pkg == ownPackage && !recognizedId(it.clientId, key, it.from) }) return Decision.LEGACY
        val origins = overlap.map { it.pkg }.toSet()
        if (XIAOMI in origins && ownPackage != XIAOMI) return Decision.OFFICIAL
        if (preferCloud && origins.any { it != ownPackage }) return Decision.PREFERRED
        return assess(origins, ownPackage, preferCloud)
    }

    /** Same value and same observed end needs no write. Changed values or interval bounds do. */
    fun needsUpsert(previous: List<Pair<Double, Long>>, value: Double, end: Long): Boolean =
        previous.size != 1 || previous.first().first != value || previous.first().second != end

    fun assess(origins: Set<String>, ownPackage: String, preferCloud: Boolean, complete: Boolean = true): Decision {
        if (!complete || origins.any { it.isBlank() }) return Decision.UNKNOWN
        val foreign = origins - ownPackage
        if (XIAOMI in foreign) return Decision.OFFICIAL
        if (foreign.any { it in legacy }) return Decision.LEGACY
        if (foreign.isNotEmpty()) return if (preferCloud) Decision.PREFERRED else Decision.OTHER
        return if (ownPackage in origins) Decision.OWN_ONLY else Decision.NONE
    }
}

package id.harness.hcbridge.logic

/** Stable sample union: retain previous samples missing from a partial cloud window. */
internal object HeartRateBuckets {
    const val SECONDS = 900L
    fun bucket(t: Long) = Math.floorDiv(t, SECONDS) * SECONDS
    fun merge(earlier: List<Pair<Long, Long>>, incoming: List<Pair<Long, Long>>): List<Pair<Long, Long>> =
        (earlier + incoming).associate { it.first to it.second }.toSortedMap().toList()
}

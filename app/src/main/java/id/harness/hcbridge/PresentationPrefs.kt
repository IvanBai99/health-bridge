package id.harness.hcbridge

import android.content.Context

/** Independent UI preferences: never consulted by cloud sync, Health Connect or credentials. */
object PresentationPrefs {
    enum class Page { OVERVIEW, DATA }
    enum class Mode { FULL, SIMPLE }
    private const val FILE = "presentation"
    val keys = listOf("steps", "distance", "active_calories", "sleep", "heart_rate", "spo2",
        "respiratory_rate", "hrv", "weight", "body_fat", "basal_metabolic_rate", "bone_mass",
        "lean_body_mass", "body_water_mass", "height")
    fun defaults(page: Page): List<String> = when (page) {
        Page.OVERVIEW -> listOf("steps", "sleep", "heart_rate", "spo2")
        Page.DATA -> keys
    }

    // Empty list is intentional. Unknown/duplicate keys in old serialized preferences are discarded.
    fun normalize(raw: List<String>): List<String> = raw.filter { it in keys }.distinct()
    internal fun migrateLegacyOrder(old: List<String>): List<String> = normalize(old.flatMap {
        when (it) {
            "steps" -> listOf("steps", "distance", "active_calories")
            "hr" -> listOf("heart_rate")
            "body" -> keys.dropWhile { key -> key != "weight" }
            else -> listOf(it)
        }
    } + keys)

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun key(page: Page) = "visible_order_" + page.name
    fun mode(c: Context): Mode = if (prefs(c).getString("mode", null) == Mode.SIMPLE.name) Mode.SIMPLE else Mode.FULL
    fun setMode(c: Context, mode: Mode) { prefs(c).edit().putString("mode", mode.name).apply() }
    fun visible(c: Context, page: Page): List<String> {
        val saved = prefs(c).getString(key(page), null)
        if (saved != null) return normalize(saved.split(","))
        // Respect an explicitly saved old data-page card order on first upgrade, but not its defaults.
        return if (page == Page.DATA && Prefs.get(c).contains("cardOrder"))
            migrateLegacyOrder(Prefs.cardOrder(c)) else defaults(page)
    }
    fun setVisible(c: Context, page: Page, order: List<String>) {
        prefs(c).edit().putString(key(page), normalize(order).joinToString(",")).apply()
    }
    fun reset(c: Context, page: Page) = setVisible(c, page, defaults(page))
    fun label(key: String): String = when (key) {
        "steps" -> AppLanguage.t("步数", "Steps")
        "distance" -> AppLanguage.t("距离", "Distance")
        "active_calories" -> AppLanguage.t("活动热量", "Active calories")
        "sleep" -> AppLanguage.t("睡眠", "Sleep")
        "heart_rate" -> AppLanguage.t("心率", "Heart rate")
        "spo2" -> AppLanguage.t("血氧", "Blood oxygen")
        "respiratory_rate" -> AppLanguage.t("呼吸率", "Respiratory rate")
        "hrv" -> AppLanguage.t("心率变异性", "Heart rate variability")
        "weight" -> AppLanguage.t("体重", "Weight")
        "body_fat" -> AppLanguage.t("体脂率", "Body fat")
        "basal_metabolic_rate" -> AppLanguage.t("基础代谢", "Basal metabolic rate")
        "bone_mass" -> AppLanguage.t("骨量", "Bone mass")
        "lean_body_mass" -> AppLanguage.t("去脂体重", "Lean body mass")
        "body_water_mass" -> AppLanguage.t("体水分", "Body water")
        "height" -> AppLanguage.t("身高", "Height")
        else -> key
    }
}

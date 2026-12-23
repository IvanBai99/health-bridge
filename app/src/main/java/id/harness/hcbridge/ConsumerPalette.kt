package id.harness.hcbridge

import android.content.res.Configuration
import android.graphics.Color
import android.view.View

/** Stable, accessible semantic colors even when the user opts in to dynamic system accents. */
object ConsumerPalette {
    data class Tone(val background: Int, val foreground: Int, val accent: Int)
    fun isDark(v: View) =
        v.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private fun hex(s: String) = Color.parseColor(s)
    fun forMetric(v: View, key: String): Tone {
        val colors = when (key) {
            "steps", "weight", "lean_body_mass" -> arrayOf("#E3EFDF", "#163B28", "#2F8450", "#243F33", "#E0F3E3", "#8DE2A6")
            "sleep", "hrv", "bone_mass" -> arrayOf("#E2E6FB", "#2B3165", "#555BC0", "#31344D", "#E8E9FF", "#B6BAFF")
            "heart_rate", "active_calories", "body_fat", "basal_metabolic_rate" -> arrayOf("#F7E5E7", "#612A3B", "#B04765", "#45313D", "#F9E5EB", "#F5A7BD")
            "spo2", "distance", "respiratory_rate", "body_water_mass" -> arrayOf("#DFEDF8", "#203D58", "#276C98", "#283E54", "#E0F1FF", "#91D6F1")
            else -> arrayOf("#ECECE6", "#323B36", "#566C5C", "#30373B", "#E5EBE6", "#B7C9BE")
        }
        val i = if (isDark(v)) 3 else 0
        return Tone(hex(colors[i]), hex(colors[i + 1]), hex(colors[i + 2]))
    }
}

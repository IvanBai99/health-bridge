package id.harness.hcbridge

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

object ConsumerAppearance {
    enum class Mode { SYSTEM, LIGHT, DARK }
    private fun store(c: Context) = c.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    fun mode(c: Context): Mode = runCatching {
        Mode.valueOf(store(c).getString("theme", Mode.SYSTEM.name) ?: Mode.SYSTEM.name)
    }.getOrDefault(Mode.SYSTEM)
    fun apply(c: Context) {
        val next = when (mode(c)) {
            Mode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            Mode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            Mode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
        }
        if (AppCompatDelegate.getDefaultNightMode() != next) AppCompatDelegate.setDefaultNightMode(next)
    }
    fun select(c: Context, m: Mode) {
        store(c).edit().putString("theme", m.name).apply()
        apply(c)
    }
}

package id.harness.hcbridge

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

/** Explicit app-only language choice. Chinese remains the fresh-install default. */
object AppLanguage {
    @Volatile var english: Boolean = false
        private set

    fun restore(context: Context) {
        val code = context.getSharedPreferences("ui_language", Context.MODE_PRIVATE)
            .getString("language", "zh-CN") ?: "zh-CN"
        apply(code)
    }

    fun select(context: Context, english: Boolean) {
        val code = if (english) "en" else "zh-CN"
        context.getSharedPreferences("ui_language", Context.MODE_PRIVATE).edit()
            .putString("language", code).apply()
        apply(code)
    }

    private fun apply(code: String) {
        english = code == "en"
        val locales = LocaleListCompat.forLanguageTags(if (english) "en" else "zh-CN")
        if (AppCompatDelegate.getApplicationLocales() != locales) {
            AppCompatDelegate.setApplicationLocales(locales)
        }
    }

    fun localizedContext(context: Context): Context {
        val locale = java.util.Locale.forLanguageTag(if (english) "en" else "zh-CN")
        val cfg = android.content.res.Configuration(context.resources.configuration)
        cfg.setLocale(locale)
        return context.createConfigurationContext(cfg)
    }

    fun metricText(value: String): String {
        if (!english) return value
        return value.replace("深睡", "Deep").replace("浅睡", "Light")
            .replace("清醒", "Awake").replace("离床", "Out of bed")
            .replace("未知", "Unknown").replace("睡眠", "Sleep")
            .replace("体脂", "Body fat").replace("呼吸率", "Respiratory rate")
            .replace("心率", "Heart rate").replace("步数", "Steps").replace("血氧", "Blood oxygen")
    }

    fun choose(english: Boolean, zh: String, en: String): String = if (english) en else zh
    fun t(zh: String, en: String): String = choose(english, zh, en)
}

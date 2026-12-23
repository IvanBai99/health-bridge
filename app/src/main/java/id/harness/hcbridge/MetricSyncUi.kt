package id.harness.hcbridge

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Presentation-only view of locally reported sync outcomes; never interprets upserts as net-new. */
internal object MetricSyncUi {
    val labels get() = linkedMapOf(
        "heart_rate" to AppLanguage.t("心率", "Heart rate"), "sleep" to AppLanguage.t("睡眠", "Sleep"), "spo2" to AppLanguage.t("血氧", "Blood oxygen"),
        "steps" to AppLanguage.t("步数", "Steps"), "distance" to AppLanguage.t("距离", "Distance"), "active_calories" to AppLanguage.t("活动热量", "Active calories"),
        "weight" to AppLanguage.t("体重", "Weight"), "body_fat" to AppLanguage.t("体脂", "Body fat"), "respiratory_rate" to AppLanguage.t("呼吸率", "Respiratory rate"), "hrv" to AppLanguage.t("心率变异性", "HRV"), "body_extras" to AppLanguage.t("体成分扩展", "Body composition extras")
    )

    fun stateLabel(value: String): String = when (value) {
        "updated" -> AppLanguage.t("已写入", "Written")
        "no_new" -> AppLanguage.t("暂无新增", "No new data")
        "skipped" -> AppLanguage.t("已跳过", "Skipped")
        "error" -> AppLanguage.t("失败", "Failed")
        "no_data" -> AppLanguage.t("无可用数据", "No available data")
        "partial" -> AppLanguage.t("部分完成", "Partially completed")
        else -> AppLanguage.t("本轮未报告", "Not reported")
    }

    private fun reasonLabel(reason: String): String? = when (reason) {
        "official_source_present" -> AppLanguage.t("小米运动健康已有数据，保留原记录", "Mi Fitness data exists; preserved")
        "legacy_bridge_present" -> AppLanguage.t("旧桥接记录覆盖部分时段，保留原记录", "Legacy bridge overlaps some hours; preserved")
        "other_source_present" -> AppLanguage.t("其他来源覆盖部分时段，保守模式跳过", "Other source overlaps hours; conservative mode skipped")
        "multiple_sources_preferred" -> AppLanguage.t("检测到其他来源；已按小米云优先策略处理", "Other sources detected; Xiaomi cloud preferred")
        "already_present" -> AppLanguage.t("对应记录已存在", "Record already exists")
        "source_read_incomplete" -> AppLanguage.t("来源读取不完整，为避免重复已保守处理", "Incomplete source read; safeguarded against duplicates")
        "no_valid_samples" -> AppLanguage.t("没有可用的云端样本", "No valid cloud samples")
        "no_new_samples" -> AppLanguage.t("没有更新的样本", "No updated samples")
        "permission" -> AppLanguage.t("检查 Health Connect 读写权限", "Check Health Connect read/write permissions")
        "network" -> AppLanguage.t("等待网络连接", "Waiting for network")
        "auth" -> AppLanguage.t("检查小米账号登录状态", "Check Xiaomi sign-in")
        "unexpected" -> AppLanguage.t("请查看本机同步日志", "See local sync logs")
        "not_run" -> null
        else -> null // Never surface unconstrained errors which may contain account data.
    }

    fun rowText(metric: JSONObject?): String {
        if (metric == null || metric.optString("state") in setOf("", "not_run")) {
            return AppLanguage.t("本轮未提供指标结果", "No metric results reported")
        }
        val observations = metric.optLong("observed_ts", 0L)
        val latest = if (observations > 0L)
            SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(observations * 1000))
        else AppLanguage.t("未报告", "Not reported")
        fun count(key: String): String = metric.optLong(key, -1L).let { if (it >= 0L) "$it" else AppLanguage.t("未报告", "Not reported") }
        return buildString {
            append(AppLanguage.t("最新云端样本  $latest", "Latest cloud sample  $latest"))
            append(AppLanguage.t("\n拉取 ${count("fetched")} · 写入/覆盖 ${count("upserted")} · 已知跳过 ${count("skipped")}", "\nFetched ${count("fetched")} · Written/upserted ${count("upserted")} · Skipped ${count("skipped")}"))
            reasonLabel(metric.optString("reason"))?.let { append("\n$it") }
        }
    }

    fun stepsReport(metric: JSONObject?): String {
        if (metric == null || !metric.has("official_days") && !metric.has("legacy_days") &&
            !metric.has("other_days") && !metric.has("skipped_days")) {
            return AppLanguage.t("等待步数来源报告。", "Waiting for step source report.")
        }
        fun format(label: String, key: String): String? = metric.optLong(key, -1L)
            .takeIf { it >= 0L }?.let { AppLanguage.t("$label $it 天", "$label $it days") }
        val conflicts = listOfNotNull(
            format(AppLanguage.t("小米运动健康", "Mi Fitness"), "official_days"), format(AppLanguage.t("旧桥接应用", "Legacy bridge"), "legacy_days"),
            format(AppLanguage.t("其他来源", "Other sources"), "other_days"), format(AppLanguage.t("本应用独有", "This app only"), "own_only_days")
        )
        return buildString {
            append(AppLanguage.t("本轮来源检查", "Source check"))
            when (metric.optString("mode")) {
                "xiaomi_cloud_preferred" -> append(AppLanguage.t(" · 小米云优先", " · Xiaomi cloud preferred"))
                "conservative" -> append(AppLanguage.t(" · 保守补缺", " · Conservative"))
            }
            if (conflicts.isNotEmpty()) append("\n" + conflicts.joinToString(" · "))
            format(AppLanguage.t("含跳过时段的日期", "Dates with skipped hours"), "skipped_days")?.let { append("\n$it") }
            append(AppLanguage.t("\n各来源覆盖日期可能重叠，不等于去重后的总天数。", "\nSource coverage dates may overlap; not a deduplicated total."))
        }
    }
}

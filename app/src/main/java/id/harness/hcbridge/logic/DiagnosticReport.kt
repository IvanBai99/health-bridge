package id.harness.hcbridge.logic

import id.harness.hcbridge.AppLanguage
import org.json.JSONObject

/** Explicitly allowlisted presentation; never includes raw status text or metric measurements. */
internal object DiagnosticReport {
    enum class Hc { AVAILABLE, UPDATE_REQUIRED, UNAVAILABLE, UNKNOWN }
    enum class Network { VALIDATED, UNVALIDATED, OFFLINE, UNKNOWN }

    private val labels get() = linkedMapOf(
        "heart_rate" to AppLanguage.t("心率", "Heart rate"), "sleep" to AppLanguage.t("睡眠", "Sleep"), "spo2" to AppLanguage.t("血氧", "Blood oxygen"),
        "steps" to AppLanguage.t("步数", "Steps"), "distance" to AppLanguage.t("距离", "Distance"), "active_calories" to AppLanguage.t("活动热量", "Active calories"),
        "weight" to AppLanguage.t("体重", "Weight"), "body_fat" to AppLanguage.t("体脂", "Body fat"), "respiratory_rate" to AppLanguage.t("呼吸率", "Respiratory rate"), "hrv" to "HRV", "body_extras" to AppLanguage.t("体成分扩展", "Body composition extras")
    )

    private fun state(value: String): String = when {
        value == "ok" || value == "ok-no-new" -> AppLanguage.t("最近一次常规同步已返回", "Latest regular sync returned")
        value.startsWith("ok-backfill ") -> AppLanguage.t("历史回补已返回", "History backfill returned")
        value.startsWith("backfilling ") -> AppLanguage.t("历史回补进行中", "Backfill in progress")
        value.startsWith("ok-") -> AppLanguage.t("最近的专项任务已返回", "Latest special task returned")
        value == "no-account" -> AppLanguage.t("未配置账户", "Account not configured")
        value == "auth-failed" -> AppLanguage.t("登录状态需要检查", "Check sign-in state")
        value == "net-wait" -> AppLanguage.t("等待网络", "Waiting for network")
        value.startsWith("error:") -> AppLanguage.t("执行失败", "Execution failed")
        value.contains("权限缺") -> AppLanguage.t("权限缺失", "Permissions missing")
        else -> AppLanguage.t("未报告或状态未知", "Not reported or unknown")
    }
    private fun metricState(value: String): String = when (value) {
        "updated" -> AppLanguage.t("已提交写入", "Write submitted")
        "no_new" -> AppLanguage.t("无更新", "No updates")
        "skipped" -> AppLanguage.t("跳过", "Skipped")
        "error" -> AppLanguage.t("失败", "Failed")
        "no_data" -> AppLanguage.t("无可用样本", "No valid samples")
        "partial" -> AppLanguage.t("部分完成", "Partially completed")
        else -> AppLanguage.t("本轮未报告", "Not reported")
    }
    private fun age(epoch: Long, now: Long): String {
        if (epoch <= 0L || epoch > now) return AppLanguage.t("未知", "Unknown")
        val minutes = (now - epoch) / 60L
        return when {
            minutes < 1 -> AppLanguage.t("不足 1 分钟前", "Less than 1 minute ago")
            minutes < 60 -> AppLanguage.t("$minutes 分钟前", "$minutes minutes ago")
            minutes < 1440 -> AppLanguage.t("${minutes / 60} 小时 ${minutes % 60} 分钟前", "${minutes / 60}h ${minutes % 60}m ago")
            else -> AppLanguage.t("${minutes / 1440} 天前", "${minutes / 1440} days ago")
        }
    }

    fun render(
        version: String, hc: Hc, permissions: Set<String>?, network: Network,
        configured: Boolean?, status: JSONObject?, now: Long
    ): String = buildString {
        appendLine(AppLanguage.t("Health Bridge · 本地诊断", "Health Bridge · Local diagnostics"))
        appendLine(AppLanguage.t("版本：${version.takeIf { it.matches(Regex("[0-9A-Za-z._+-]{1,32}")) } ?: "未知"}", "Version: ${version.takeIf { it.matches(Regex("[0-9A-Za-z._+-]{1,32}")) } ?: "未知"}"))
        appendLine("Health Connect：" + when (hc) {
            Hc.AVAILABLE -> AppLanguage.t("可用", "Available")
            Hc.UPDATE_REQUIRED -> AppLanguage.t("需要安装或更新", "Install or update required")
            Hc.UNAVAILABLE -> AppLanguage.t("设备不可用", "Unavailable on device")
            Hc.UNKNOWN -> AppLanguage.t("未知", "Unknown")
        })
        if (permissions == null) appendLine(AppLanguage.t("权限：无法读取", "Permissions: unreadable"))
        else {
            val missing = HcPermissions.missing(permissions)
            appendLine(AppLanguage.t("权限：${HcPermissions.used.size - missing.size}/${HcPermissions.used.size} 项已授权", "Permissions: ${HcPermissions.used.size - missing.size}/${HcPermissions.used.size} granted"))
            if (missing.isNotEmpty()) appendLine(AppLanguage.t("缺少：${missing.joinToString("、") { HcPermissions.label(it) }}", "Missing: ${missing.joinToString(", ") { it.substringAfterLast('.') }}"))
        }
        appendLine(AppLanguage.t("系统网络：", "System network: ") + when (network) {
            Network.VALIDATED -> AppLanguage.t("网络已通过系统互联网验证", "Internet validated by system")
            Network.UNVALIDATED -> AppLanguage.t("网络已连接，但未通过系统互联网验证", "Network connected but internet not validated")
            Network.OFFLINE -> AppLanguage.t("未发现可用互联网连接", "No available internet connection")
            Network.UNKNOWN -> AppLanguage.t("未知", "Unknown")
        })
        appendLine(AppLanguage.t("小米登录：", "Xiaomi login: ") + when (configured) {
            true -> AppLanguage.t("已配置（是否仍有效需看实际同步）", "Configured (validity requires actual sync)")
            false -> AppLanguage.t("未配置或本地凭据不可用", "Not configured or credentials unavailable locally")
            null -> AppLanguage.t("无法确认", "Unable to confirm")
        })
        appendLine(AppLanguage.t("最近任务：${state(status?.optString("state").orEmpty())}", "Last task: ${state(status?.optString("state").orEmpty())}"))
        appendLine(AppLanguage.t("状态记录：${age(status?.optLong("at_ts", 0L) ?: 0L, now)}", "Status recorded: ${age(status?.optLong("at_ts", 0L) ?: 0L, now)}"))
        appendLine(AppLanguage.t("本轮心率样本时间：${age(status?.optLong("observed_hr_ts", 0L) ?: 0L, now)}", "Current run heart rate: ${age(status?.optLong("observed_hr_ts", 0L) ?: 0L, now)}"))
        appendLine(AppLanguage.t("心率写入检查点：${age(status?.optLong("last_ts", 0L) ?: 0L, now)}", "Heart rate write checkpoint: ${age(status?.optLong("last_ts", 0L) ?: 0L, now)}"))
        val metrics = status?.optJSONObject("metrics")
        if (metrics != null) {
            appendLine()
            appendLine(AppLanguage.t("最近任务的指标结果（不含测量值）", "Last task metric results (no measurements)"))
            for ((key, label) in labels) {
                val metric = metrics.optJSONObject(key)
                appendLine(AppLanguage.t("$label：${metricState(metric?.optString("state").orEmpty())}；样本时间 ${age(metric?.optLong("observed_ts", 0L) ?: 0L, now)}", "$label: ${metricState(metric?.optString("state").orEmpty())}; sample time ${age(metric?.optLong("observed_ts", 0L) ?: 0L, now)}"))
            }
        }
        appendLine()
        append(AppLanguage.t("仅检查本机状态及既有同步结果；没有实时请求小米 API，也没有读取、导出健康测量值或展示账户凭据。", "Local status and existing sync results only. No live Xiaomi API request, health measurement export, or credential display."))
    }
}

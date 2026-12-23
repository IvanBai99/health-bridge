package id.harness.hcbridge

/** Fixed bilingual copy: never render worker exception strings, tokens or account information. */
internal object ConsumerSyncCopy {
    fun overall(state: String, signedIn: Boolean, hcOk: Boolean, missing: Int): Pair<String,String> = when {
        !signedIn || state in setOf("no-account", "auth-failed") ->
            "请登录小米账号" to "Sign in to Xiaomi"
        !hcOk || missing > 0 || state.startsWith("HC ") ->
            "检查 Health Connect 权限" to "Check Health Connect permissions"
        state.startsWith("net") -> "等待网络" to "Waiting for network"
        state.contains("partial") || state.startsWith("error") || state.contains("failed") ->
            "部分数据需处理" to "Some data needs attention"
        state == "backfilling" -> "正在导入历史" to "Importing history"
        state.startsWith("ok") -> "已处理同步任务" to "Sync processed"
        else -> "准备同步" to "Ready to sync"
    }

    fun metric(state: String, reason: String): Pair<String,String> = when {
        reason == "permission" -> "需授权" to "Permission needed"
        reason == "auth" -> "需重新登录" to "Sign in again"
        reason == "network" -> "等待网络" to "Waiting for network"
        reason in setOf("official_source_present", "legacy_bridge_present", "other_source_present") ->
            "已保留其他来源的数据" to "Other source preserved"
        reason == "source_read_incomplete" -> "来源需检查" to "Check data sources"
        state == "updated" -> "已写入" to "Written"
        state == "no_new" || reason == "already_present" -> "暂无新增" to "No new data"
        state == "no_data" -> "等待新数据" to "Waiting for new data"
        state == "partial" -> "部分完成" to "Partially completed"
        state == "error" -> "未完成，请重试" to "Incomplete; retry"
        state == "skipped" -> "已跳过" to "Skipped"
        else -> "本轮未报告" to "Not reported"
    }
}

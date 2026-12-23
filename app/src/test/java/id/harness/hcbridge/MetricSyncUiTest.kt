package id.harness.hcbridge

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MetricSyncUiTest {
    @Test fun missingMetricIsNotPresentedAsZero() {
        assertEquals("本轮未提供指标结果", MetricSyncUi.rowText(null))
        assertEquals("本轮未提供指标结果", MetricSyncUi.rowText(JSONObject().put("state", "not_run")))
    }

    @Test fun countsAreDistinguishedAndUnknownCountsStayUnknown() {
        val metric = JSONObject().put("state", "partial").put("fetched", 15)
            .put("upserted", 2).put("reason", "source_read_incomplete")
        val text = MetricSyncUi.rowText(metric)
        assertTrue(text.contains("拉取 15"))
        assertTrue(text.contains("写入/覆盖 2"))
        assertTrue(text.contains("已知跳过 未报告"))
        assertTrue(text.contains("来源读取不完整"))
    }

    @Test fun unknownReasonsNeverEchoUnconstrainedErrorText() {
        val metric = JSONObject().put("state", "error").put("reason", "secret_token=synthetic")
        assertFalse(MetricSyncUi.rowText(metric).contains("secret_token"))
    }

    @Test fun stepReportShowsLastPolicyAndOverlappingDays() {
        val metric = JSONObject().put("mode", "xiaomi_cloud_preferred")
            .put("official_days", 1).put("legacy_days", 2).put("other_days", 3)
            .put("own_only_days", 0).put("skipped_days", 3)
        val summary = MetricSyncUi.stepsReport(metric)
        assertTrue(summary.contains("小米云优先"))
        assertTrue(summary.contains("小米运动健康 1 天"))
        assertTrue(summary.contains("旧桥接应用 2 天"))
        assertTrue(summary.contains("其他来源 3 天"))
        assertTrue(summary.contains("含跳过时段的日期 3 天"))
        assertTrue(summary.contains("可能重叠"))
    }
}

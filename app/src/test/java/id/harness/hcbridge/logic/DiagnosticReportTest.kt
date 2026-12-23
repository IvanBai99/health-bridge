package id.harness.hcbridge.logic

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticReportTest {
    @Test fun noStatusDistinguishesConnectivityFromCloudAccess() {
        val report = DiagnosticReport.render("0.9.3", DiagnosticReport.Hc.AVAILABLE,
            HcPermissions.used.toSet(), DiagnosticReport.Network.VALIDATED, true, null, 100000)
        assertTrue(report.contains("网络已通过系统互联网验证"))
        assertTrue(report.contains("是否仍有效需看实际同步"))
        assertTrue(report.contains("没有实时请求小米 API"))
        assertTrue(report.contains("状态记录：未知"))
    }

    @Test fun malformedStatusCannotLeakUntrustedStringsOrHealthValues() {
        val status = JSONObject().put("state", "error: secret-token").put("at_ts", 94000)
            .put("observed_hr_ts", 93400).put("last_ts", 90000)
            .put("metrics", JSONObject().put("heart_rate", JSONObject()
                .put("state", "secret-token").put("observed_ts", 93400).put("bpm", 12345)
                .put("reason", "account-secret")))
        val report = DiagnosticReport.render("secret-token?x", DiagnosticReport.Hc.AVAILABLE,
            emptySet(), DiagnosticReport.Network.UNVALIDATED, false, status, 100000)
        assertTrue(report.contains("版本：未知"))
        assertTrue(report.contains("最近任务：执行失败"))
        assertTrue(report.contains("心率：本轮未报告"))
        assertFalse(report.contains("secret-token"))
        assertFalse(report.contains("account-secret"))
        assertFalse(report.contains("12345"))
    }

    @Test fun missingPermissionsAndUnknownFreshnessAreReported() {
        val report = DiagnosticReport.render("0.9.3", DiagnosticReport.Hc.AVAILABLE,
            setOf(HcPermissions.READ_HR), DiagnosticReport.Network.OFFLINE, null,
            JSONObject().put("observed_hr_ts", 100001), 100000)
        assertTrue(report.contains("写心率"))
        assertTrue(report.contains("本轮心率样本时间：未知"))
        assertTrue(report.contains("未发现可用互联网连接"))
    }
}

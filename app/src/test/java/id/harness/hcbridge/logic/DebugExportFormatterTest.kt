package id.harness.hcbridge.logic

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DebugExportFormatterTest {
    @Test fun fiveTapsWithinWindowOnly() {
        val g = FiveTapGate()
        for (i in 0..3) assertFalse(g.tap(i * 500L))
        assertTrue(g.tap(2000))
        assertFalse(g.tap(2100))
        assertFalse(g.tap(9000))
        for (i in 1..3) assertFalse(g.tap(9000 + i * 500L))
        assertTrue(g.tap(11000))
        g.reset()
        assertFalse(g.tap(12000))
    }

    @Test fun structuredExportNeverCopiesRawFields() {
        val status = JSONObject("""{"state":"error: passToken=SECRET123","last_ts":100,"userId":"SECRET123","metrics":{"heart_rate":{"state":"updated","reason":"SECRET123","fetched":287,"upserted":3,"bpm":99},"SECRET123":{"state":"updated"}}}""")
        val history = listOf(JSONObject("""{"at":"2026-12-23 12:39:46","result":"error","note":"SSL handshake SECRET123","samples":0,"records":0}"""))
        val logs = listOf("12-23 12:39:46 [sync] 无新采样（拉回 287 条，last=1797959400）",
            "12-23 12:38:06 [sync] 异常：Job was cancelled SECRET123", "12-23 12:39:47 [sync] password=SECRET123",
            "12-23 12:39:48 [SECRET123] anything", "SECRET123")
        val out = DebugExportFormatter.render(status, history, logs, 1797990000)
        assertFalse(out.contains("SECRET123"))
        assertFalse(out.contains("bpm"))
        assertFalse(out.contains("password"))
        assertTrue(out.contains("fetched=287"))
        assertTrue(out.contains("cancelled"))
        assertTrue(out.contains("diagnostic=tls"))
        assertTrue(out.contains("heart_rate state=updated"))
    }
    @Test fun safeWebLoginCodesSurviveSanitization() {
        val logs = listOf("12-23 12:39:46 [login] WEB_LOGIN_SCRIPT_RESOURCE_BLOCKED",
            "12-23 12:39:47 [login] WEB_LOGIN_NETWORK_ERROR https://example.org/?token=SECRET")
        val text = DebugExportFormatter.render(null, emptyList(), logs, 1797990000)
        assertTrue(text.contains("web_login_script_resource_blocked"))
        assertFalse(text.contains("SECRET"))
        assertFalse(text.contains("example.org"))
    }
}

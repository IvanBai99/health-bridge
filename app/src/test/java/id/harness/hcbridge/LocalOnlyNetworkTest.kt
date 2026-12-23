package id.harness.hcbridge
import org.junit.Assert.*
import org.junit.Test
class LocalOnlyNetworkTest {
    @Test fun remoteProbeFailsClosedWithoutNetwork() {
        val r = Remote.check("https://invalid.example/mcp", "synthetic-fixture")
        assertFalse(r.reachable)
        assertEquals(0, r.code)
    }
    @Test fun tunnelTransportFailsClosedWithoutNetwork() {
        assertEquals(403, HttpUrlFetch().get("https://invalid.example/health", 100).first)
    }
}

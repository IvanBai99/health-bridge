package id.harness.hcbridge.logic
import org.junit.Assert.*
import org.junit.Test
class XiaomiHostPolicyTest {
    @Test fun acceptsXiaomiHttpsEndpoints() {
        for (url in listOf(
            "https://account.xiaomi.com/pass/serviceLogin",
            "https://hlth.io.mi.com/app/v1/data/get_fitness_data_by_time",
            "https://sts-hlth.io.mi.com:443/healthapp/sts",
            "https://XIAOMI.COM/",
            "https://account.miui.com/qr",
            "https://nested.account.xiaomi.com/qr"
        )) assertTrue(url, XiaomiHostPolicy.allows(url))
    }
    @Test fun rejectsUntrustedOrAmbiguousUrls() {
        for (url in listOf(
            "http://account.xiaomi.com/qr", "https://example.com",
            "https://evilxiaomi.com/", "https://xiaomi.com.example.org/",
            "https://mi.com.example.org/", "https://xiaomi.com@evil.example/",
            "https://fake@account.xiaomi.com/", "https://account.xiaomi.com:8443/",
            "https://127.0.0.1/", "file:///data/test", "//account.xiaomi.com/",
            "https://account.xiaomi.com\\@evil.example/", "https://account.xiaomi.com./",
            "https://account.xiaomi.com:65536/", "not a url"
        )) assertFalse(url, XiaomiHostPolicy.allows(url))
    }
}

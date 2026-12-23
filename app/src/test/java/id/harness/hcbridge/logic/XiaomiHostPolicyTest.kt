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

    @Test fun allowsVerifiedAccountCdnOnlyAsStaticSubresources() {
        val prefix = "https://cdn.web-global.fds.api.mi-img.com"
        for (asset in listOf(
            "$prefix/mcfe--mi-account/static/static/js/main.00e741d9.js",
            "$prefix/mcfe--mi-account/static/static/js/react.fdcae0e7.js",
            "$prefix/mcfe--mi-account/static/static/js/runtime-main.f50b7e30.js",
            "$prefix/mcfe--mi-account/static/static/js/crypto-util.7ebfad42.js",
            "$prefix/mcfe--mi-account/static/static/css/main.55154b3f.chunk.css",
            "$prefix/mcfe--fds-common-code/static/font/font-jp.0fdd089b.css"
        )) {
            assertTrue(asset, XiaomiHostPolicy.allowsWebResource(asset, "GET", false))
            assertTrue(asset, XiaomiHostPolicy.allowsWebResource(asset, "HEAD", false))
            assertFalse(asset, XiaomiHostPolicy.allows(asset))
            assertFalse(asset, XiaomiHostPolicy.allowsWebResource(asset, "GET", true))
            assertFalse(asset, XiaomiHostPolicy.allowsWebResource(asset, "POST", false))
        }
        assertTrue(XiaomiHostPolicy.allowsWebResource("https://account.xiaomi.com/pass/serviceLogin", "POST", true))
    }

    @Test fun rejectsCdnSpoofingTraversalAndNonStaticRequests() {
        val host = "cdn.web-global.fds.api.mi-img.com"
        val path = "/mcfe--mi-account/static/static/js/main.js"
        for (asset in listOf(
            "http://$host$path", "https://$host:8443$path",
            "https://fake@$host$path", "https://$host.evil.example$path",
            "https://$host@evil.example$path", "https://nested.$host$path",
            "https://mi-img.com$path", "https://ssl-cdn.static.browser.mi-img.com$path",
            "https://$host./mcfe--mi-account/static/main.js",
            "https://$host/mcfe--mi-account/static/../main.js",
            "https://$host/mcfe--mi-account/static/%2e%2e/main.js",
            "https://$host/mcfe--mi-account/static/a%2f..%2fmain.js",
            "https://$host/mcfe--mi-account/static/a%5c..%5cmain.js",
            "https://$host/mcfe--mi-account/static//main.js",
            "https://$host/mcfe--mi-account/static2/main.js",
            "https://$host/mcfe--mi-account/static/api/login",
            "https://$host/mcfe--mi-account/static/main.html",
            "https://$host/other/static/main.js",
            "https://$host$path?secret=x", "https://$host$path#secret"
        )) assertFalse(asset, XiaomiHostPolicy.allowsWebResource(asset, "GET", false))
    }
}

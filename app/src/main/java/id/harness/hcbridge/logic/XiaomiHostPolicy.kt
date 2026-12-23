package id.harness.hcbridge.logic

import java.net.URI
import java.util.Locale

object XiaomiHostPolicy {
    private val domains = setOf("xiaomi.com", "mi.com", "miui.com")
    fun allows(raw: String): Boolean = runCatching {
        val uri = URI(raw)
        val host = uri.host?.lowercase(Locale.ROOT) ?: return@runCatching false
        uri.scheme.equals("https", ignoreCase = true) &&
            uri.userInfo == null && (uri.port == -1 || uri.port == 443) &&
            domains.any { host == it || host.endsWith("." + it) }
    }.getOrDefault(false)
}

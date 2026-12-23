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

    // The official account page loads its React, runtime and login scripts from this
    // exact Xiaomi CDN host. This exception is only for read-only static subresources.
    private const val ACCOUNT_CDN = "cdn.web-global.fds.api.mi-img.com"
    private val ACCOUNT_STATIC_PREFIXES = listOf("/mcfe--mi-account/static/", "/mcfe--fds-common-code/static/")
    private val STATIC_SEGMENT = Regex("[A-Za-z0-9._-]+")
    private val STATIC_EXTENSIONS = setOf("js", "css", "woff", "woff2", "ttf", "otf", "eot",
        "png", "jpg", "jpeg", "webp", "gif", "svg", "ico")

    fun allowsWebResource(raw: String, method: String, isMainFrame: Boolean): Boolean {
        if (allows(raw)) return true
        if (isMainFrame || method !in setOf("GET", "HEAD")) return false
        return runCatching {
            val uri = URI(raw)
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.userInfo != null ||
                (uri.port != -1 && uri.port != 443) || uri.host?.lowercase(Locale.ROOT) != ACCOUNT_CDN ||
                uri.rawQuery != null || uri.rawFragment != null) return@runCatching false
            val path = uri.rawPath ?: return@runCatching false
            if (!ACCOUNT_STATIC_PREFIXES.any { path.startsWith(it) }) return@runCatching false
            // Deliberately reject encoded, ambiguous, or path-traversal spellings.
            val segments = path.removePrefix("/").split('/')
            if (segments.any { it == "." || it == ".." || !STATIC_SEGMENT.matches(it) }) return@runCatching false
            segments.last().substringAfterLast('.', "").lowercase(Locale.ROOT) in STATIC_EXTENSIONS
        }.getOrDefault(false)
    }
}

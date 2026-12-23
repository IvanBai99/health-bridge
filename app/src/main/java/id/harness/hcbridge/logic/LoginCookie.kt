package id.harness.hcbridge.logic

/**
 * WebView 登录成功后，从 `CookieManager` 返回的 cookie 串里取小米凭据。
 *
 * 只认精确的 `userId` / `passToken` 两个键（`cUserId`、`serviceToken` 之类不能混用）；
 * 值可能带引号或空格，这里一并归一化。
 */
object LoginCookie {

    fun parse(cookie: String?): Pair<String, String>? {
        if (cookie.isNullOrBlank()) return null
        var userId: String? = null
        var passToken: String? = null
        for (raw in cookie.split(';')) {
            val part = raw.trim()
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val value = part.substring(eq + 1).trim().trim('"')
            if (value.isEmpty()) continue
            val key = part.substring(0, eq).trim()
            if (key != "userId" && key != "passToken") continue
            // Never form a later HTTP Cookie header from control characters or another header.
            if (value.any { it.code !in 0x21..0x7e || it == ';' || it == ',' || it == '"' || it == '\\' }) return null
            when (key) {
                "userId" -> {
                    if (userId != null && userId != value) return null
                    userId = value
                }
                "passToken" -> {
                    if (passToken != null && passToken != value) return null
                    passToken = value
                }
            }
        }
        return if (userId != null && passToken != null) userId to passToken else null
    }
}

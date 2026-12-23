package id.harness.hcbridge

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceError
import android.webkit.WebChromeClient
import android.webkit.SslErrorHandler
import android.net.http.SslError
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import id.harness.hcbridge.logic.LoginCookie
import id.harness.hcbridge.logic.XiaomiHostPolicy
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicBoolean

/** The user enters credentials only on Xiaomi's own HTTPS page. No password fields or JS bridge. */
class WebLoginActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var status: TextView
    private lateinit var complete: Button
    private var ready = false
    private var successful = false
    private var pageFailed = false
    private val blockedScript = AtomicBoolean(false)
    private val blockedStyle = AtomicBoolean(false)
    private val loadTimeout = Runnable {
        if (!successful && !isFinishing && !isDestroyed && !pageFailed) {
            if (!ready) failPage(R.string.auth_web_timeout, "WEB_LOGIN_LOAD_TIMEOUT")
            else status.text = getString(R.string.auth_web_loading_help)
        }
    }

    private fun armLoadTimeout() {
        status.removeCallbacks(loadTimeout)
        status.postDelayed(loadTimeout, 30_000L)
    }
    private fun failPage(message: Int, code: String) {
        pageFailed = true
        ready = false
        complete.isEnabled = false
        status.removeCallbacks(loadTimeout)
        web.stopLoading()
        status.text = getString(message)
        AppLog.log(applicationContext, "login", code)
    }


    override fun attachBaseContext(newBase: android.content.Context) {
        AppLanguage.restore(newBase)
        super.attachBaseContext(AppLanguage.localizedContext(newBase))
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 32, 16, 16) }
        status = TextView(this).apply { text = getString(R.string.auth_web_instruction); textSize = 14f }
        complete = Button(this).apply { text = getString(R.string.auth_finish_web); isEnabled = false }
        web = WebView(this)
        root.addView(status)
        root.addView(web, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(complete)
        setContentView(root)

        WebView.setWebContentsDebuggingEnabled(false)
        with(web.settings) {
            javaScriptEnabled = true // Official sign-in page needs scripts; no native bridge is installed.
            domStorageEnabled = true // Some official login flows require origin-local storage; cleared below.
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            safeBrowsingEnabled = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            saveFormData = false
            @Suppress("DEPRECATION")
            savePassword = false
        }
        web.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(web, false)
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
                val blocked = !XiaomiHostPolicy.allows(req.url.toString())
                if (blocked && req.isForMainFrame) failPage(R.string.auth_blocked, "WEB_LOGIN_NAVIGATION_BLOCKED")
                return blocked
            }
            override fun shouldInterceptRequest(v: WebView, req: WebResourceRequest): WebResourceResponse? {
                // WebView only reports the initial resource URL, not all redirect hops.
                // Cookies are also restricted to first-party and TLS errors fail closed by default.
                if (XiaomiHostPolicy.allowsWebResource(req.url.toString(), req.method, req.isForMainFrame)) return null
                if (!req.isForMainFrame) {
                    // No URL, query, cookie, exception, or credential is written to the log.
                    val path = req.url.path.orEmpty()
                    if (path.endsWith(".js", ignoreCase = true) && blockedScript.compareAndSet(false, true))
                        AppLog.log(applicationContext, "login", "WEB_LOGIN_SCRIPT_RESOURCE_BLOCKED")
                    if (path.endsWith(".css", ignoreCase = true) && blockedStyle.compareAndSet(false, true))
                        AppLog.log(applicationContext, "login", "WEB_LOGIN_STYLE_RESOURCE_BLOCKED")
                }
                return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden",
                    mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(ByteArray(0)))
            }
            override fun onPageStarted(v: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                ready = false
                complete.isEnabled = false
                if (url == null || !XiaomiHostPolicy.allows(url)) {
                    v.visibility = android.view.View.INVISIBLE
                    failPage(R.string.auth_blocked, "WEB_LOGIN_NAVIGATION_BLOCKED")
                } else {
                    pageFailed = false
                    v.visibility = android.view.View.VISIBLE
                    status.text = getString(R.string.auth_web_loading)
                    armLoadTimeout()
                }
            }
            override fun onPageFinished(v: WebView, url: String?) {
                if (url == null || !XiaomiHostPolicy.allows(url)) {
                    v.visibility = android.view.View.INVISIBLE
                    failPage(R.string.auth_blocked, "WEB_LOGIN_NAVIGATION_BLOCKED")
                    return
                }
                if (pageFailed || successful) return
                ready = true
                complete.isEnabled = true
                status.text = getString(R.string.auth_web_instruction)
            }
            override fun onReceivedHttpError(v: WebView, req: WebResourceRequest, response: WebResourceResponse) {
                if (req.isForMainFrame) failPage(R.string.auth_web_error, "WEB_LOGIN_HTTP_ERROR")
            }
            override fun onReceivedSslError(v: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                failPage(R.string.auth_web_error, "WEB_LOGIN_TLS_ERROR")
            }
            override fun onReceivedError(v: WebView, req: WebResourceRequest, err: WebResourceError) {
                if (req.isForMainFrame) {
                    failPage(R.string.auth_web_error, "WEB_LOGIN_NETWORK_ERROR")
                }
            }
        }
        complete.setOnClickListener {
            if (!ready || successful || web.url?.let { XiaomiHostPolicy.allows(it) } != true) return@setOnClickListener
            // The user explicitly requests handoff after completing the official page.
            val creds = LoginCookie.parse(cookies.getCookie(LOGIN_ORIGIN))
            if (creds == null) {
                status.text = getString(R.string.auth_session_missing)
                return@setOnClickListener
            }
            try {
                Prefs.saveCreds(this, creds.first, creds.second)
                successful = true
                complete.isEnabled = false
                clearWebSession()
                Prefs.setFails(this, 0)
                SyncWorker.schedule(this)
                SyncWorker.runNow(this)
                status.text = getString(R.string.auth_saved)
                status.postDelayed({ if (!isFinishing) finish() }, 1000)
            } catch (_: Exception) {
                status.text = getString(R.string.auth_save_failed)
            }
        }
        // A previous abandoned sign-in must not accidentally be reused.
        status.text = getString(R.string.auth_web_loading)
        armLoadTimeout()
        cookies.removeAllCookies {
            cookies.flush()
            if (!isFinishing && !isDestroyed && !pageFailed) {
                android.webkit.WebStorage.getInstance().deleteAllData()
                web.clearCache(true)
                val english = resources.configuration.locales[0].language == "en"
                web.loadUrl("$LOGIN_ORIGIN/pass/serviceLogin?sid=miothealth&_locale=" + if (english) "en_US" else "zh_CN")
            }
        }
    }

    private fun clearWebSession() {
        if (::web.isInitialized) {
            status.removeCallbacks(loadTimeout)
            web.stopLoading()
            web.clearHistory()
            web.clearFormData()
            web.clearCache(true)
        }
        android.webkit.WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush() }
    }

    override fun onDestroy() {
        clearWebSession()
        if (::web.isInitialized) web.destroy()
        super.onDestroy()
    }

    companion object {
        private const val LOGIN_ORIGIN = "https://account.xiaomi.com"
    }
}

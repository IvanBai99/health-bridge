package id.harness.hcbridge

import androidx.appcompat.app.AppCompatActivity
import android.content.Intent
import android.view.WindowManager
import android.view.View
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CancellationException
import android.graphics.BitmapFactory
import android.os.Bundle
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 账号自愈页（app 内）：扫码，或走“账号密码登录（网页）”的 WebView。
 * 入口：通知点进来，或 `am start -n id.harness.hcbridge/.LoginActivity`。
 */
class LoginActivity : AppCompatActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var status: TextView
    private lateinit var qrView: ImageView
    private lateinit var retry: MaterialButton
    private var loginJob: kotlinx.coroutines.Job? = null

    override fun attachBaseContext(newBase: android.content.Context) {
        AppLanguage.restore(newBase)
        super.attachBaseContext(AppLanguage.localizedContext(newBase))
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        applySystemBarAppearance()
        val ui = SettingsUiForLogin(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        root.addView(ui.button(AppLanguage.t("‹ 返回", "‹ Back")) { finish() })
        root.addView(TextView(this).apply {
            text = AppLanguage.t("登录小米账号", "Sign in to Xiaomi")
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_HeadlineMedium)
            setTextColor(m3("colorOnSurface"))
            setPadding(0,dp(16),0,dp(6))
        })
        root.addView(TextView(this).apply {
            text = AppLanguage.t("选择扫码或在小米官方网页登录。", "Scan a QR code or sign in on Xiaomi's official account page.")
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setTextColor(m3("colorOnSurfaceVariant"))
        })
        status = TextView(this).apply {
            textSize = 15f
            setTextColor(m3("colorOnSurface"))
            setPadding(0,dp(20),0,dp(10))
            text = getString(R.string.auth_qr_loading)
        }
        qrView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(android.graphics.Color.WHITE)
            contentDescription = AppLanguage.t("登录二维码", "Sign-in QR code")
        }
        root.addView(status)
        root.addView(qrView, LinearLayout.LayoutParams(-1, dp(280)))
        retry = ui.button(AppLanguage.t("重新生成二维码", "Regenerate QR code")) { startLogin() }
        retry.visibility = View.GONE
        root.addView(retry)
        root.addView(ui.button(getString(R.string.auth_account_login)) {
            scope.cancel()
            startActivity(Intent(this@LoginActivity, WebLoginActivity::class.java))
            finish()
        })
        root.addView(TextView(this).apply {
            text = AppLanguage.t("登录会话加密保存在本机。无需额外服务器。", "Your login session is encrypted on this device. No additional server is needed.")
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(m3("colorOnSurfaceVariant"))
            setPadding(0,dp(12),0,dp(12))
        })
        setContentView(android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(root)
        })
        startLogin()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun startLogin() {
        loginJob?.cancel()
        retry.visibility = View.GONE
        qrView.setImageDrawable(null)
        status.text = getString(R.string.auth_qr_loading)
        loginJob = scope.launch {
            try {
                val qr = withContext(Dispatchers.IO) { CloudApi.fetchQr() }
                val bytes = withContext(Dispatchers.IO) { CloudApi.downloadQrImage(qr.qrUrl) }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                qrView.setImageBitmap(bmp)
                status.text = getString(R.string.auth_qr_instructions, qr.timeoutSec)
                val creds = withContext(Dispatchers.IO) { CloudApi.pollQr(qr.lpUrl, qr.timeoutSec) }
                if (creds == null) {
                    status.text = getString(R.string.auth_qr_timeout)
                    qrView.setImageDrawable(null)
                    retry.visibility = View.VISIBLE
                } else {
                    Prefs.saveCreds(this@LoginActivity, creds.first, creds.second)
                    Prefs.setFails(this@LoginActivity, 0)
                    SyncWorker.schedule(this@LoginActivity)
                    SyncWorker.runNow(this@LoginActivity)
                    AppLog.log(this@LoginActivity, "login", "登录成功，凭据已加密保存")
                    status.text = getString(R.string.auth_saved)
                    qrView.postDelayed({ finish() }, 2000)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppLog.log(this@LoginActivity, "login", "失败：" + t.javaClass.simpleName)
                status.text = getString(R.string.auth_save_failed)
                qrView.setImageDrawable(null)
                retry.visibility = View.VISIBLE
            }
        }
    }
}

private class SettingsUiForLogin(private val c: AppCompatActivity) {
    fun button(label: String, action: () -> Unit) = MaterialButton(c).apply {
        text = label; isAllCaps = false; minimumHeight = c.dp(48); cornerRadius = c.dp(20)
        layoutParams = LinearLayout.LayoutParams(-1,-2).apply { topMargin = c.dp(8) }
        setOnClickListener { action() }
    }
}

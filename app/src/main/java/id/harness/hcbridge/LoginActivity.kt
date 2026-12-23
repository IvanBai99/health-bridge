package id.harness.hcbridge

import android.app.Activity
import android.content.Intent
import android.view.WindowManager
import android.widget.Button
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
class LoginActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var status: TextView
    private lateinit var qrView: ImageView

    override fun attachBaseContext(newBase: android.content.Context) {
        AppLanguage.restore(newBase)
        super.attachBaseContext(AppLanguage.localizedContext(newBase))
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 96, 32, 32)
        }
        status = TextView(this).apply {
            textSize = 15f
            text = getString(R.string.auth_qr_loading)
        }
        qrView = ImageView(this)
        root.addView(status)
        root.addView(Button(this).apply {
            text = getString(R.string.auth_account_login)
            setOnClickListener {
                scope.cancel()
                startActivity(Intent(this@LoginActivity, WebLoginActivity::class.java))
                finish()
            }
        })
        root.addView(qrView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        qrView.scaleType = ImageView.ScaleType.FIT_CENTER
        setContentView(root)
        startLogin()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun startLogin() {
        scope.launch {
            try {
                val qr = withContext(Dispatchers.IO) { CloudApi.fetchQr() }
                val bytes = withContext(Dispatchers.IO) { CloudApi.downloadQrImage(qr.qrUrl) }
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                qrView.setImageBitmap(bmp)
                status.text = getString(R.string.auth_qr_instructions, qr.timeoutSec)
                val creds = withContext(Dispatchers.IO) { CloudApi.pollQr(qr.lpUrl, qr.timeoutSec) }
                if (creds == null) {
                    status.text = getString(R.string.auth_qr_timeout)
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
            }
        }
    }
}

package id.harness.hcbridge

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * 密钥类数据（远端 token）落在 EncryptedSharedPreferences：
 * 主密钥在 Android Keystore（AES256-GCM，不可导出），文件里只有密文。
 * Keystore 不可用时失败关闭，不保存明文。
 */
object Secure {

    private const val FILE = "secure_prefs"
    @Volatile private var cached: SharedPreferences? = null

    private fun sp(c: Context): SharedPreferences? = cached ?: runCatching {
        val key = MasterKey.Builder(c).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            c, FILE, key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }.getOrElse {
        android.util.Log.w("HCBridge", "EncryptedSharedPreferences unavailable: " + it.javaClass.simpleName)
        null
    }.also { cached = it }

    fun getString(c: Context, key: String): String? = runCatching { sp(c)?.getString(key, null) }.getOrNull()

    fun putString(c: Context, key: String, value: String?) {
        runCatching {
            sp(c)?.edit()?.apply {
                if (value.isNullOrBlank()) remove(key) else putString(key, value)
            }?.apply()
        }
    }
}

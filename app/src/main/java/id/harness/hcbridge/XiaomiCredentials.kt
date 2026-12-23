package id.harness.hcbridge

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Reusable Xiaomi session credentials never enter ordinary SharedPreferences. */
object XiaomiCredentials {
    private const val USER = "xiaomi_user"
    private const val PASS = "xiaomi_session"
    @Volatile private var cached: SharedPreferences? = null

    private fun store(c: Context): SharedPreferences {
        cached?.let { return it }
        val ctx = c.applicationContext
        val key = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        return EncryptedSharedPreferences.create(
            ctx, "xiaomi_credentials_encrypted", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        ).also { cached = it }
    }

    @Synchronized fun read(c: Context): Pair<String, String>? = runCatching {
        val p = store(c)
        val u = p.getString(USER, null)
        val t = p.getString(PASS, null)
        if (u.isNullOrBlank() || t.isNullOrBlank()) null else u to t
    }.getOrElse {
        android.util.Log.w("HCBridge", "Encrypted credentials unavailable: " + it.javaClass.simpleName)
        null
    }

    @Synchronized fun save(c: Context, userId: String, passToken: String) {
        require(userId.isNotBlank() && passToken.isNotBlank()) { "Empty login session" }
        check(store(c).edit().putString(USER, userId).putString(PASS, passToken).commit()) {
            "Encrypted credentials could not be saved"
        }
    }

    @Synchronized fun clear(c: Context) {
        check(store(c).edit().remove(USER).remove(PASS).commit()) { "Encrypted credentials could not be cleared" }
    }

    @Synchronized fun rotate(c: Context, passToken: String) {
        val previous = read(c) ?: throw IllegalStateException("Encrypted credentials unavailable")
        save(c, previous.first, passToken)
    }
}

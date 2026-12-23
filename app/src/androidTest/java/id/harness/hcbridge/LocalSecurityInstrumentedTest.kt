package id.harness.hcbridge
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Run only in a disposable test installation, never against a real account. */
@RunWith(AndroidJUnit4::class)
class LocalSecurityInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    @Test fun noPrivilegedComponentsRegistered() {
        val pm = context.packageManager
        val info = pm.getPackageInfo(context.packageName,
            PackageManager.GET_ACTIVITIES or PackageManager.GET_RECEIVERS or PackageManager.GET_SERVICES)
        assertTrue(context.packageName.endsWith(".local.v2"))
        val names = (info.activities.orEmpty().map { it.name } +
            info.receivers.orEmpty().map { it.name } +
            info.services.orEmpty().map { it.name }).toSet()
        for (name in listOf("CmdReceiver","McpService","McpConsentActivity",
            "McpAdminActivity","McpWebAdminActivity")) {
            assertFalse(name, names.any { it.endsWith("."+name) })
        }
        for (name in listOf("LoginActivity","FixActivity","WebLoginActivity")) {
            assertFalse(info.activities.orEmpty().single { it.name.endsWith("."+name) }.exported)
        }
    }
    @Test fun syntheticSessionIsNotStoredAsPlaintext() {
        assertNull("Use a clean test installation, never a real account", Prefs.creds(context))
        val user = "fixture_user_only"
        val session = "fixture_session_only"
        try {
            XiaomiCredentials.save(context, user, session)
            assertEquals(user to session, XiaomiCredentials.read(context))
            val xml = java.io.File(context.applicationInfo.dataDir, "shared_prefs/xiaomi_credentials_encrypted.xml")
            assertTrue(xml.isFile)
            assertFalse(xml.readText().contains(user))
            assertFalse(xml.readText().contains(session))
            assertNull(Prefs.get(context).getString("passToken", null))
        } finally {
            XiaomiCredentials.clear(context)
        }
    }
}

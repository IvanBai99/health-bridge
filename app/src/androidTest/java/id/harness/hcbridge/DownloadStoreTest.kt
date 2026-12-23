package id.harness.hcbridge
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    @Test fun sharedExportsAreDisabled() {
        val name = "local-only-instrumentation-fixture.json"
        assertFalse(DownloadStore.put(context, name, "application/json", """{"synthetic":true}""").ok)
        assertTrue(DownloadStore.rows(context, name).isEmpty())
        assertNull(DownloadStore.getText(context, name))
    }
    @Test fun statusRemainsPrivate() {
        SyncStatus.write(context, "instrumentation-fixture", 0, 0)
        assertEquals("instrumentation-fixture", SyncStatus.read(context)?.optString("state"))
        assertTrue(java.io.File(context.filesDir, SyncStatus.FILE_NAME).isFile)
        assertTrue(DownloadStore.rows(context, SyncStatus.FILE_NAME).isEmpty())
    }
}

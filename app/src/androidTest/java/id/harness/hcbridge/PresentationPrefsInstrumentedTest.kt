package id.harness.hcbridge

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PresentationPrefsInstrumentedTest {
    private val ctx: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    @Before fun before() { ctx.getSharedPreferences("presentation", Context.MODE_PRIVATE).edit().clear().commit() }
    @After fun after() { ctx.getSharedPreferences("presentation", Context.MODE_PRIVATE).edit().clear().commit() }

    @Test fun modeAndDisplayPreferencesRemainIndependentOfSync() {
        val paused = Prefs.autoSyncPaused(ctx)
        val interval = Prefs.interval(ctx)
        PresentationPrefs.setVisible(ctx, PresentationPrefs.Page.OVERVIEW, emptyList())
        PresentationPrefs.setVisible(ctx, PresentationPrefs.Page.DATA, listOf("height", "steps"))
        PresentationPrefs.setMode(ctx, PresentationPrefs.Mode.SIMPLE)
        assertEquals(PresentationPrefs.Mode.SIMPLE, PresentationPrefs.mode(ctx))
        assertEquals(emptyList<String>(), PresentationPrefs.visible(ctx, PresentationPrefs.Page.OVERVIEW))
        assertEquals(listOf("height", "steps"), PresentationPrefs.visible(ctx, PresentationPrefs.Page.DATA))
        PresentationPrefs.setMode(ctx, PresentationPrefs.Mode.FULL)
        assertEquals(emptyList<String>(), PresentationPrefs.visible(ctx, PresentationPrefs.Page.OVERVIEW))
        assertEquals(paused, Prefs.autoSyncPaused(ctx))
        assertEquals(interval, Prefs.interval(ctx))
    }
}

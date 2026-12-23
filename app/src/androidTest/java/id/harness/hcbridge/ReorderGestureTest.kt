package id.harness.hcbridge

import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.hamcrest.Matchers.allOf
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Consumer editor replaces long-press reordering on the chart itself.
 * Verify the actual entry, reorder/save, hide/save and preference restoration after recreation.
 * Accessible arrow controls provide the same reorder contract as touch drag.
 */
@RunWith(AndroidJUnit4::class)
class ReorderGestureTest {
    private val ctx:Context get()=ApplicationProvider.getApplicationContext()
    private lateinit var scenario:ActivityScenario<MainActivity>
    private lateinit var oldOverview:List<String>
    private lateinit var oldData:List<String>
    private lateinit var oldMode:PresentationPrefs.Mode
    @Before fun before(){
        ctx.getSharedPreferences("setup_flow",Context.MODE_PRIVATE).edit().putBoolean("seen",true).commit()
        oldOverview=PresentationPrefs.visible(ctx,PresentationPrefs.Page.OVERVIEW)
        oldData=PresentationPrefs.visible(ctx,PresentationPrefs.Page.DATA)
        oldMode=PresentationPrefs.mode(ctx)
        PresentationPrefs.setMode(ctx,PresentationPrefs.Mode.FULL)
        PresentationPrefs.setVisible(ctx,PresentationPrefs.Page.OVERVIEW,listOf("steps","sleep","heart_rate","spo2"))
        scenario=ActivityScenario.launch(MainActivity::class.java)
    }
    @After fun after(){
        scenario.close()
        PresentationPrefs.setVisible(ctx,PresentationPrefs.Page.OVERVIEW,oldOverview)
        PresentationPrefs.setVisible(ctx,PresentationPrefs.Page.DATA,oldData)
        PresentationPrefs.setMode(ctx,oldMode)
    }
    private fun t(zh:String,en:String)=AppLanguage.t(zh,en)
    private fun openEditor(){
        onView(allOf(withText(t("编辑指标","Edit metrics")),isDisplayed())).perform(click())
    }
    @Test fun reorderAndHidePersistWithoutChangingSync(){
        val pause=Prefs.autoSyncPaused(ctx);val interval=Prefs.interval(ctx)
        openEditor()
        onView(allOf(withContentDescription(t("向下移动","Move down")),hasSibling(withText("⋮⋮  "+PresentationPrefs.label("steps"))),isDisplayed())).perform(click())
        onView(allOf(withContentDescription(t("隐藏 ","Hide ")+PresentationPrefs.label("heart_rate")),isDisplayed())).perform(click())
        onView(allOf(withText(t("完成","Save")),isDisplayed())).perform(click())
        assertEquals(listOf("sleep","steps","spo2"),PresentationPrefs.visible(ctx,PresentationPrefs.Page.OVERVIEW))
        assertEquals(pause,Prefs.autoSyncPaused(ctx));assertEquals(interval,Prefs.interval(ctx))
        scenario.recreate()
        assertEquals(listOf("sleep","steps","spo2"),PresentationPrefs.visible(ctx,PresentationPrefs.Page.OVERVIEW))
        openEditor()
        onView(allOf(withText(t("恢复默认","Reset")),isDisplayed())).perform(click())
        onView(allOf(withText(t("完成","Save")),isDisplayed())).perform(click())
        assertEquals(PresentationPrefs.defaults(PresentationPrefs.Page.OVERVIEW),PresentationPrefs.visible(ctx,PresentationPrefs.Page.OVERVIEW))
    }
    @Test fun cancelLeavesPreferencesUntouched(){
        openEditor()
        onView(allOf(withContentDescription(t("隐藏 ","Hide ")+PresentationPrefs.label("steps")),isDisplayed())).perform(click())
        onView(allOf(withText(t("取消","Cancel")),isDisplayed())).perform(click())
        assertEquals(listOf("steps","sleep","heart_rate","spo2"),PresentationPrefs.visible(ctx,PresentationPrefs.Page.OVERVIEW))
    }
    @Test fun bridgeOnlyModeHidesDataTabAndFullModeRestoresIt(){
        PresentationPrefs.setMode(ctx,PresentationPrefs.Mode.SIMPLE)
        scenario.recreate()
        onView(withId(R.id.nav)).check(matches(withEffectiveVisibility(Visibility.GONE)))
        onView(allOf(withText(t("切换到完整模式","Switch to full mode")),isDisplayed())).perform(click())
        onView(withId(R.id.nav)).check(matches(isDisplayed()))
        assertEquals(PresentationPrefs.Mode.FULL,PresentationPrefs.mode(ctx))
    }
}

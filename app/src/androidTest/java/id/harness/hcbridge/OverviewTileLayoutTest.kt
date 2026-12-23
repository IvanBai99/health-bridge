package id.harness.hcbridge

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.card.MaterialCardView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class OverviewTileLayoutTest {
    @Test fun twoColumnTilesKeepEqualSizeWithMissingAndMixedMeasurements() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val context=instrumentation.targetContext
        val old=PresentationPrefs.visible(context,PresentationPrefs.Page.OVERVIEW)
        PresentationPrefs.reset(context,PresentationPrefs.Page.OVERVIEW)
        try {
            instrumentation.runOnMainSync {
                val config=Configuration(context.resources.configuration).apply {
                    screenWidthDp=400; fontScale=1f
                }
                val themed=ContextThemeWrapper(context.createConfigurationContext(config),R.style.Theme_HCBridge)
                val dashboard=ConsumerDashboard(themed,PresentationPrefs.Page.OVERVIEW,LocalDate.now(),{},
                    {},{},{},{},{},{},{})
                fun verify(snapshot:Snapshot) {
                    dashboard.update(snapshot)
                    val width=themed.dp(400);val height=themed.dp(800)
                    dashboard.root.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
                    dashboard.root.layout(0,0,width,height)
                    fun collect(v:View):List<MaterialCardView> {
                        val own=if(v is MaterialCardView && !v.contentDescription.isNullOrEmpty())listOf(v) else emptyList()
                        return own+if(v is ViewGroup)(0 until v.childCount).flatMap{collect(v.getChildAt(it))} else emptyList()
                    }
                    val cards=collect(dashboard.root)
                    assertEquals(4,cards.size)
                    assertTrue(cards.maxOf{it.measuredWidth}-cards.minOf{it.measuredWidth}<=1)
                    assertEquals(1,cards.map{it.measuredHeight}.distinct().size)
                    assertTrue(cards.all{it.measuredHeight>0 && it.measuredWidth>0})
                }
                verify(Snapshot())
                verify(Snapshot(metricReadings=mapOf(
                    "steps" to ConsumerMetrics.Reading(value=6420.0,points=listOf(1L to 100.0,2L to 400.0),state="ok"),
                    "sleep" to ConsumerMetrics.Reading(value=468.0,state="ok"),
                    "heart_rate" to ConsumerMetrics.Reading(value=72.0,points=listOf(1L to 68.0,2L to 72.0),state="ok"),
                    "spo2" to ConsumerMetrics.Reading(value=98.0,state="ok")
                )))
            }
        } finally {
            PresentationPrefs.setVisible(context,PresentationPrefs.Page.OVERVIEW,old)
        }
    }
}

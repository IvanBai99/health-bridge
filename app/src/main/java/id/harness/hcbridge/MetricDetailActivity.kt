package id.harness.hcbridge

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.app.DatePickerDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.health.connect.client.HealthConnectClient
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter
import id.harness.hcbridge.logic.SleepTimelineMath as M

/** Date and range controls query actual Health Connect data. UI never invents unavailable values. */
class MetricDetailActivity : AppCompatActivity() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
    private var loadJob:Job?=null
    private var metric="heart_rate"
    private var day=LocalDate.now()
    private var days=1
    private lateinit var chart:ConsumerChartView
    private lateinit var dateButton:MaterialButton
    private lateinit var summary:LinearLayout
    private lateinit var nextDate:MaterialButton
    private var stepGoal:com.google.android.material.progressindicator.LinearProgressIndicator?=null
    private var stepGoalText:TextView?=null
    private lateinit var large:TextView
    private lateinit var sub:TextView
    private lateinit var caption:TextView
    private lateinit var tip:TextView
    private var stagesChart:SleepTimelineView?=null
    private var nightsChart:SleepNightsView?=null
    private data class Loaded(val reading:ConsumerMetrics.Reading,val extra:String="",val sleeps:List<M.Session> = emptyList())
    private val zone get()=ZoneId.systemDefault()
    override fun attachBaseContext(newBase:android.content.Context){
        AppLanguage.restore(newBase);super.attachBaseContext(AppLanguage.localizedContext(newBase))
    }
    override fun onCreate(b:Bundle?){
        super.onCreate(b);applySystemBarAppearance();setContentView(R.layout.activity_metric)
        metric=ConsumerMetrics.normal(intent.getStringExtra("metric")?:"heart_rate")
        // Sparse scale or height measurements should open on the last measured date rather than a misleading zero today.
        if(b!=null){
            day=runCatching{LocalDate.parse(b.getString("day"))}.getOrDefault(LocalDate.now())
            days=b.getInt("days",1).takeIf{it in listOf(1,7,30)}?:1
        }else if(intent.hasExtra("date") && intent.getStringExtra("date")!=LocalDate.now().toString()){
            day=runCatching{LocalDate.parse(intent.getStringExtra("date"))}.getOrDefault(LocalDate.now())
        }else if(metric in setOf("weight","body_fat","basal_metabolic_rate","bone_mass","lean_body_mass","body_water_mass","height")){
            Snapshot.cached()?.metricReadings?.get(metric)?.at?.let{day=Instant.ofEpochSecond(it).atZone(zone).toLocalDate()}
        }
        findViewById<MaterialToolbar>(R.id.toolbar).apply{title=ConsumerMetrics.title(metric);setNavigationOnClickListener{finish()}}
        large=findViewById(R.id.valueBig);sub=findViewById(R.id.valueSub)
        summary=findViewById(R.id.statsBody);caption=findViewById(R.id.chartCaption);tip=findViewById(R.id.metricTip)
        val holder=findViewById<LinearLayout>(R.id.metricContent)
        val hero=findViewById<com.google.android.material.card.MaterialCardView>(R.id.metricHero)
        val tone=ConsumerPalette.forMetric(hero,metric)
        hero.setCardBackgroundColor(tone.background)
        large.setTextColor(tone.foreground);sub.setTextColor(tone.foreground)
        findViewById<LinearLayout>(R.id.metricHeroLabel).apply{
            addView(MetricGlyph(this@MetricDetailActivity,metric,tone.accent),LinearLayout.LayoutParams(dp(27),dp(27)).apply{marginEnd=dp(8)})
            addView(TextView(this@MetricDetailActivity).apply{
                text=ConsumerMetrics.title(metric);textSize=14f;setTextColor(tone.foreground)
            })
        }
        if(metric=="steps"){
            val heroBody=findViewById<LinearLayout>(R.id.metricHeroBody)
            stepGoalText=TextView(this).apply{textSize=12f;setTextColor(tone.foreground);visibility=View.GONE}
            stepGoal=com.google.android.material.progressindicator.LinearProgressIndicator(this).apply{
                max=Snapshot.STEP_GOAL.toInt();trackThickness=dp(5);trackCornerRadius=dp(5)
                setIndicatorColor(tone.accent);trackColor=(tone.accent and 0x00ffffff) or 0x44000000
                visibility=View.GONE
            }
            heroBody.addView(stepGoalText,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(6)})
            heroBody.addView(stepGoal,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(4)})
        }
        val controls=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        val navRow=LinearLayout(this)
        fun button(label:String,action:()->Unit)=MaterialButton(this,null,com.google.android.material.R.attr.materialButtonStyle).apply{
            text=label;isAllCaps=false;minWidth=0;minimumWidth=0;minimumHeight=dp(48);textSize=13f
            setPadding(dp(6),0,dp(6),0);insetTop=dp(5);insetBottom=dp(5);cornerRadius=dp(21)
            backgroundTintList=android.content.res.ColorStateList.valueOf(m3("colorSurfaceContainer"))
            setTextColor(m3("colorOnSurface"));setOnClickListener{action()}
        }
        navRow.addView(button("‹"){ day=day.minusDays(days.toLong());refresh() },LinearLayout.LayoutParams(dp(48),-2))
        dateButton=button(day.toString()){
            DatePickerDialog(this,{_,y,m,d->day=LocalDate.of(y,m+1,d);refresh()},day.year,day.monthValue-1,day.dayOfMonth).apply{
                datePicker.maxDate=System.currentTimeMillis()
            }.show()
        }
        dateButton.setIconResource(R.drawable.ic_calendar);dateButton.iconSize=dp(17);dateButton.iconPadding=dp(6)
        navRow.addView(dateButton,LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f).apply{marginStart=dp(6);marginEnd=dp(6)})
        nextDate=button("›"){day=minOf(LocalDate.now(),day.plusDays(days.toLong()));refresh()}
        navRow.addView(nextDate,LinearLayout.LayoutParams(dp(48),-2))
        controls.addView(navRow)
        val range=LinearLayout(this)
        val rangeButtons=mutableListOf<MaterialButton>()
        fun tintRanges(){
            rangeButtons.forEachIndexed{i,b->
                val chosen=listOf(1,7,30)[i]==days
                b.isChecked=chosen
                b.backgroundTintList=android.content.res.ColorStateList.valueOf(if(chosen)tone.background else b.m3("colorSurfaceContainer"))
                b.setTextColor(if(chosen)tone.foreground else b.m3("colorOnSurface"))
            }
        }
        for(n in listOf(1,7,30)){
            val b0=button(AppLanguage.t("${n}天","${n}D")) {
                days=n;tintRanges();refresh()
            };b0.isCheckable=true
            rangeButtons.add(b0);range.addView(b0,LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f).apply{if(n!=1)marginStart=dp(6)})
        }
        tintRanges()
        controls.addView(range);holder.addView(controls,0)
        val plot=findViewById<android.widget.FrameLayout>(R.id.chart)
        chart=ConsumerChartView(this)
        plot.addView(chart,android.widget.FrameLayout.LayoutParams(-1,-1))
        findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardChart).setCardBackgroundColor(chart.m3("colorSurfaceContainer"))
        caption.setTextColor(chart.m3("colorOnSurface"))
        chart.onSelect={ (t,v)->tip.text=DateTimeFormatter.ofPattern("MM-dd HH:mm").format(Instant.ofEpochSecond(t).atZone(zone))+" · "+ConsumerMetrics.format(metric,v);tip.visibility=View.VISIBLE }
        if(metric=="sleep"){
            chart.visibility=View.GONE
            val stage=SleepTimelineView(this)
            stagesChart=stage
            plot.addView(stage,android.widget.FrameLayout.LayoutParams(-1,-1))
            val nights=SleepNightsView(this);nightsChart=nights
            findViewById<android.widget.FrameLayout>(R.id.sleepTimeline).apply{
                visibility=View.VISIBLE
                val content=LinearLayout(this@MetricDetailActivity).apply{orientation=LinearLayout.VERTICAL;setPadding(0,dp(12),0,0)}
                content.addView(TextView(this@MetricDetailActivity).apply{
                    text=AppLanguage.t("多日睡眠会话 · 入睡与醒来时间","Sleep sessions · bedtime and wake time")
                    setTextColor(ConsumerPalette.forMetric(stage,"sleep").foreground)
                })
                content.addView(nights,LinearLayout.LayoutParams(-1,-2))
                addView(content,android.widget.FrameLayout.LayoutParams(-1,-2))
            }
            val select:(String)->Unit={tip.text=it;tip.visibility=View.VISIBLE}
            stage.onSelect=select;nights.onSelect=select
        }
    }
    override fun onResume(){super.onResume();refresh()}
    private fun refresh(){
        loadJob?.cancel();dateButton.text=if(days==1)day.toString() else "${day.minusDays(days-1L)} – $day"
        nextDate.isEnabled=day<LocalDate.now()
        large.text="—";sub.text=AppLanguage.t("正在读取","Loading…");summary.removeAllViews();stepGoal?.visibility=View.GONE;stepGoalText?.visibility=View.GONE;tip.visibility=View.INVISIBLE
        val from=day.minusDays(days-1L).atStartOfDay(zone).toEpochSecond()
        val to=day.plusDays(1).atStartOfDay(zone).toEpochSecond()
        chart.setMetric(metric,emptyList(),from,to,days)
        stagesChart?.setSession(null);nightsChart?.setNights(day.minusDays(days-1L),day,emptyList())
        loadJob=scope.launch {
            val d=day;val n=days
            val loaded=withContext(Dispatchers.IO){
                val c=runCatching{HealthConnectClient.getOrCreate(this@MetricDetailActivity)}.getOrNull()
                if(c==null) Loaded(ConsumerMetrics.Reading(state="error")) else if(metric=="sleep"){
                    try{
                        val sessions=SleepTimelineData.read(c,d.minusDays(n-1L),d,zone)
                        val main=M.latestMain(sessions,zone)
                        val measured=main?.let{M.measuredSeconds(it)}
                        val value=main?.let{(measured?:it.seconds)/60.0}
                        val reading=ConsumerMetrics.Reading(value=value,at=main?.end,origin=main?.origin,
                            state=if(main==null)"empty" else "ok",note=main?.let{
                                M.wakeDate(it,zone).toString()+" · "+
                                    if(measured!=null)AppLanguage.t("已记录的睡眠","Recorded asleep time") else AppLanguage.t("会话时长","Session duration")
                            })
                        Loaded(reading,sleeps=sessions)
                    }catch(e:CancellationException){throw e}catch(_:SecurityException){Loaded(ConsumerMetrics.Reading(state="permission"))}
                    catch(_:Exception){Loaded(ConsumerMetrics.Reading(state="error"))}
                }else{
                    val rd=ConsumerMetrics.query(c,metric,d,n)
                    val bmi=if(metric=="weight"&&rd.value!=null){
                        val h=ConsumerMetrics.query(c,"height",d,1,overview=true).value?.div(100)
                        if(h!=null&&h>0.5)AppLanguage.t("BMI（计算值）","BMI (calculated)")+" "+ "%.1f".format(rd.value/(h*h)) else ""
                    }else ""
                    Loaded(rd,bmi)
                }
            }
            val r=loaded.reading
            val extra=loaded.extra
            if(day!=d||days!=n)return@launch
            large.text=ConsumerMetrics.format(metric,r.value)+(if(r.value!=null&&ConsumerMetrics.unit(metric).isNotBlank()) " "+ConsumerMetrics.unit(metric) else "")
            sub.text=ConsumerMetrics.description(metric,r)+
                (if(metric in setOf("respiratory_rate","hrv") && r.origin==packageName) " · "+AppLanguage.t("夜间记录","Nightly record") else "")
            if(metric=="steps"&&n==1&&r.value!=null){
                stepGoal?.progress=r.value.toInt().coerceIn(0,Snapshot.STEP_GOAL.toInt())
                stepGoal?.visibility=View.VISIBLE
                stepGoalText?.text=AppLanguage.t("步数目标 · ","Step goal · ")+ConsumerMetrics.format("steps",r.value)+" / "+ConsumerMetrics.format("steps",Snapshot.STEP_GOAL.toDouble())
                stepGoalText?.visibility=View.VISIBLE
            }
            if(metric=="sleep"){
                val main=M.latestMain(loaded.sleeps,zone)
                stagesChart?.setSession(main)
                nightsChart?.setNights(d.minusDays(n-1L),d,loaded.sleeps)
                caption.text=AppLanguage.t("睡眠分期 · 真实时间","Sleep stages · recorded time")
                if(main==null)statNote(ConsumerMetrics.description(metric,r)) else {
                    statRow(listOf(AppLanguage.t("入睡","Session start") to SleepTimelineView.clock(main.start),
                        AppLanguage.t("醒来","Session end") to SleepTimelineView.clock(main.end)))
                    val totals=M.totals(main)
                    if(M.measuredSeconds(main)==null)statNote(AppLanguage.t("暂无可用睡眠分期","No available sleep stages"))
                    else for(k in M.Kind.entries){
                        val v=totals[k]?:continue
                        if(v>0)statRow(listOf(SleepTimelineView.stageLabel(k) to ConsumerMetrics.format("sleep",v/60.0)))
                    }
                    statNote(AppLanguage.t("数据来源：","Source: ")+originLabel(main.origin))
                }
                return@launch
            }
            caption.text=AppLanguage.t("实际记录","Recorded data")
            chart.setMetric(metric,r.points,from,to,n)
            val vals=r.points.map{it.second}
            if(vals.isEmpty())statNote(ConsumerMetrics.description(metric,r))
            else if(metric=="steps"||metric=="distance"||metric=="active_calories"){
                statRow(listOf(AppLanguage.t(if(n==1)"最高小时" else "最高日","Peak "+if(n==1)"hour" else "day") to ConsumerMetrics.format(metric,vals.max()),
                    AppLanguage.t(if(n==1)"当日合计" else "区间合计","Total") to ConsumerMetrics.format(metric,r.value)))
            }else{
                val stats=mutableListOf(AppLanguage.t("最小值","Minimum") to ConsumerMetrics.format(metric,vals.min()),
                    AppLanguage.t("最大值","Maximum") to ConsumerMetrics.format(metric,vals.max()))
                if(metric in setOf("heart_rate","spo2","respiratory_rate","hrv"))stats.add(AppLanguage.t("平均值","Mean") to ConsumerMetrics.format(metric,vals.average()))
                statRow(stats)
            }
            if(extra.isNotBlank())statNote(extra)
            r.origin?.let{statNote(AppLanguage.t("数据来源：","Source: ")+originLabel(it))}

        }
    }
    private fun statRow(values:List<Pair<String,String>>){
        val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        for((label,value) in values){
            val box=LinearLayout(this).apply{
                orientation=LinearLayout.VERTICAL;setPadding(dp(10),dp(8),dp(10),dp(8))
                background=android.graphics.drawable.GradientDrawable().apply{
                    cornerRadius=dp(12).toFloat();setColor(summary.m3("colorSurfaceContainerHigh"))
                }
            }
            box.addView(TextView(this).apply{text=label;textSize=12f;setTextColor(summary.m3("colorOnSurfaceVariant"))})
            box.addView(TextView(this).apply{text=value;textSize=22f;setTypeface(typeface,android.graphics.Typeface.BOLD);setTextColor(summary.m3("colorOnSurface"))})
            row.addView(box,LinearLayout.LayoutParams(0,-2,1f).apply{if(row.childCount>0)marginStart=dp(6)})
        }
        summary.addView(row,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
    }
    private fun statNote(message:String){
        summary.addView(TextView(this).apply{text=message;textSize=12f;setTextColor(summary.m3("colorOnSurfaceVariant"));setPadding(0,dp(4),0,dp(4))})
    }
    private fun originLabel(origin:String):String = when(origin){
        packageName->"Health Bridge"
        "com.mi.health"->AppLanguage.t("小米运动健康","Mi Fitness")
        else->runCatching{packageManager.getApplicationLabel(packageManager.getApplicationInfo(origin,0)).toString()}
            .getOrDefault(AppLanguage.t("其他应用","Other app"))
    }
    override fun onSaveInstanceState(outState:Bundle){
        outState.putString("day",day.toString());outState.putInt("days",days);super.onSaveInstanceState(outState)
    }
    override fun onDestroy(){scope.cancel();super.onDestroy()}
}

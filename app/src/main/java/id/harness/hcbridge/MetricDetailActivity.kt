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
    private lateinit var summary:TextView
    private lateinit var detail:TextView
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
        }else if(metric in setOf("weight","body_fat","basal_metabolic_rate","bone_mass","lean_body_mass","body_water_mass","height")){
            Snapshot.cached()?.metricReadings?.get(metric)?.at?.let{day=Instant.ofEpochSecond(it).atZone(zone).toLocalDate()}
        }
        findViewById<MaterialToolbar>(R.id.toolbar).apply{title=ConsumerMetrics.title(metric);setNavigationOnClickListener{finish()}}
        large=findViewById(R.id.valueBig);sub=findViewById(R.id.valueSub)
        summary=findViewById(R.id.statsBody);detail=findViewById(R.id.detailBody);caption=findViewById(R.id.chartCaption);tip=findViewById(R.id.metricTip)
        val holder=large.parent as LinearLayout
        val controls=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        val navRow=LinearLayout(this)
        fun button(label:String,action:()->Unit)=MaterialButton(this,null,com.google.android.material.R.attr.materialButtonOutlinedStyle).apply{
            text=label;isAllCaps=false;setOnClickListener{action()}
        }
        navRow.addView(button("‹"){ day=day.minusDays(days.toLong());refresh() })
        dateButton=button(day.toString()){
            DatePickerDialog(this,{_,y,m,d->day=LocalDate.of(y,m+1,d);refresh()},day.year,day.monthValue-1,day.dayOfMonth).apply{
                datePicker.maxDate=System.currentTimeMillis()
            }.show()
        }
        navRow.addView(dateButton,LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f))
        navRow.addView(button("›"){day=minOf(LocalDate.now(),day.plusDays(days.toLong()));refresh()})
        controls.addView(navRow)
        val range=LinearLayout(this)
        val rangeButtons=mutableListOf<MaterialButton>()
        for(n in listOf(1,7,30)){
            val b0=button(AppLanguage.t("${n}天","${n}D")) {
                days=n;rangeButtons.forEachIndexed{i,v->v.isChecked=listOf(1,7,30)[i]==n};refresh()
            };b0.isCheckable=true;b0.isChecked=n==days
            rangeButtons.add(b0);range.addView(b0,LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f))
        }
        controls.addView(range);holder.addView(controls,0)
        val plot=findViewById<android.widget.FrameLayout>(R.id.chart)
        chart=ConsumerChartView(this)
        plot.addView(chart,android.widget.FrameLayout.LayoutParams(-1,-1))
        findViewById<com.google.android.material.card.MaterialCardView>(R.id.cardChart).setCardBackgroundColor(ConsumerPalette.forMetric(chart,metric).background)
        caption.setTextColor(ConsumerPalette.forMetric(chart,metric).foreground)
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
        large.text="—";sub.text=AppLanguage.t("正在读取","Loading…");summary.text="—";detail.text="—";tip.visibility=View.INVISIBLE
        val from=day.minusDays(days-1L).atStartOfDay(zone).toEpochSecond()
        val to=minOf(day.plusDays(1).atStartOfDay(zone).toEpochSecond(),Instant.now().epochSecond)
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
            val sleepDetails=loaded.extra
            if(day!=d||days!=n)return@launch
            large.text=ConsumerMetrics.format(metric,r.value)+(if(r.value!=null&&ConsumerMetrics.unit(metric).isNotBlank()) " "+ConsumerMetrics.unit(metric) else "")
            sub.text=ConsumerMetrics.description(metric,r)+
                (if(metric in setOf("respiratory_rate","hrv") && r.origin==packageName) " · "+AppLanguage.t("夜间记录","Nightly record") else "")
            if(metric=="sleep"){
                val main=M.latestMain(loaded.sleeps,zone)
                stagesChart?.setSession(main)
                nightsChart?.setNights(d.minusDays(n-1L),d,loaded.sleeps)
                caption.text=AppLanguage.t("睡眠分期 · 真实时间","Sleep stages · recorded time")
                summary.text=if(main==null)ConsumerMetrics.description(metric,r)else buildString{
                    append(AppLanguage.t("入睡 / 醒来","Session start / end")+": "+SleepTimelineView.clock(main.start)+" – "+SleepTimelineView.clock(main.end)+"\n")
                    append(AppLanguage.t("会话时长","Session duration")+": "+ConsumerMetrics.format("sleep",main.seconds/60.0)+"\n")
                    val totals=M.totals(main)
                    if(M.measuredSeconds(main)==null)append(AppLanguage.t("暂无可用睡眠分期，未推测具体阶段。","No usable sleep stages; none inferred.")+"\n")
                    for(k in M.Kind.entries){
                        val v=totals[k]?:continue
                        if(v>0)append(SleepTimelineView.stageLabel(k)+": "+ConsumerMetrics.format("sleep",v/60.0)+"\n")
                    }
                    append(AppLanguage.t("最近记录来源","Latest record source")+": "+originLabel(main.origin))
                }
                val fmt=DateTimeFormatter.ofPattern("MM-dd HH:mm")
                detail.text=if(loaded.sleeps.isEmpty())AppLanguage.t("暂无记录","No records") else
                    loaded.sleeps.reversed().joinToString("\n"){s->
                        fmt.format(Instant.ofEpochSecond(s.start).atZone(zone))+" → "+
                            fmt.format(Instant.ofEpochSecond(s.end).atZone(zone))+" · "+ConsumerMetrics.format("sleep",s.seconds/60.0)
                    }
                return@launch
            }
            caption.text=AppLanguage.t("实际记录","Recorded data")
            chart.setMetric(metric,r.points,from,to,n)
            val vals=r.points.map{it.second}
            summary.text=if(vals.isEmpty()) ConsumerMetrics.description(metric,r) else
                AppLanguage.t("最小值","Minimum")+"  "+ConsumerMetrics.format(metric,vals.min())+"\n"+
                    AppLanguage.t("最大值","Maximum")+"  "+ConsumerMetrics.format(metric,vals.max())+
                    (if(sleepDetails.isNotBlank()) "\n\n"+sleepDetails else "")+
                    (r.origin?.let{"\n"+AppLanguage.t("最近记录来源","Latest record source")+": "+originLabel(it)} ?: "")
            val fmt=DateTimeFormatter.ofPattern("MM-dd HH:mm")
            detail.text=if(vals.isEmpty())AppLanguage.t("暂无记录","No records") else r.points.takeLast(100).reversed().joinToString("\n"){
                fmt.format(Instant.ofEpochSecond(it.first).atZone(zone))+"    "+ConsumerMetrics.format(metric,it.second)+" "+ConsumerMetrics.unit(metric)
            }
        }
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

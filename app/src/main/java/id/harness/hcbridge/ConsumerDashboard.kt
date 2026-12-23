package id.harness.hcbridge

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.text.DateFormat
import java.util.Date
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import android.app.DatePickerDialog
import kotlin.math.max
import kotlin.math.min
import id.harness.hcbridge.logic.SleepTimelineMath as Sleep

/** Main pages share one visual vocabulary and only render measurements returned from Health Connect. */
class ConsumerDashboard(
    private val context: Context,
    private val page: PresentationPrefs.Page,
    initialDate: LocalDate,
    private val onDate: (LocalDate) -> Unit,
    private val onMetric: (String) -> Unit,
    private val onEdit: () -> Unit,
    private val onSync: () -> Unit,
    private val onSyncDetail: () -> Unit,
    private val onLogin: () -> Unit,
    private val onPermissions: () -> Unit,
    private val onMiFitness: () -> Unit,
) {
    private val t = AppLanguage::t
    private var date=initialDate
    private lateinit var dateLabel:MaterialButton
    private lateinit var dateNext:MaterialButton
    private val isOverview = page == PresentationPrefs.Page.OVERVIEW
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(12), context.dp(4), context.dp(12), context.dp(12))
    }
    val root: View = ScrollView(context).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled=false
        addView(content, android.widget.FrameLayout.LayoutParams(-1, -2))
    }
    private val status = TextView(context).apply { id = R.id.statusChip; textSize = 15f; setTypeface(typeface, Typeface.BOLD) }
    private val stamp = TextView(context).apply { textSize=12f }
    private lateinit var statusCard: MaterialCardView
    private lateinit var cloudGlyph:MetricGlyph
    private lateinit var connectionText:TextView
    private val sync = MaterialButton(context).apply {
        id = R.id.btnSync
        text = t("立即同步", "Sync now")
        isAllCaps = false
        minimumHeight = context.dp(48)
        minWidth = 0
        textSize=12f
        setPadding(context.dp(12),0,context.dp(12),0)
        insetTop=context.dp(4);insetBottom=context.dp(4)
        cornerRadius = context.dp(22)
        setOnClickListener { onSync() }
    }
    private val notice = LinearLayout(context).apply { orientation=LinearLayout.VERTICAL }
    private val metricsBox = LinearLayout(context).apply {
        if (!isOverview) id = R.id.cardsBox
        orientation = LinearLayout.VERTICAL
    }
    private var rendered: Snapshot? = null
    private var renderedKeys: List<String>? = null
    private var renderedMetrics: Snapshot? = null
    private var statusSignature: List<Any?>? = null
    private var running = false

    init {
        if (isOverview) {
            statusCard = MaterialCardView(context).apply {
                radius=context.dp(20).toFloat(); strokeWidth=0; cardElevation=0f
            }
            val inner = LinearLayout(context).apply {
                orientation=LinearLayout.VERTICAL; setPadding(context.dp(14),context.dp(10),context.dp(12),context.dp(10))
            }
            val row = LinearLayout(context).apply {
                orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
            }
            cloudGlyph=MetricGlyph(context,"cloud",0xFF23714A.toInt())
            row.addView(cloudGlyph,LinearLayout.LayoutParams(context.dp(30),context.dp(30)).apply { marginEnd=context.dp(12) })
            val texts = LinearLayout(context).apply { orientation=LinearLayout.VERTICAL }
            texts.addView(status)
            connectionText=TextView(context).apply { text=t("小米云 → Health Connect","Xiaomi Cloud → Health Connect"); textSize=11f }
            texts.addView(connectionText)
            texts.addView(stamp)
            row.addView(texts,LinearLayout.LayoutParams(0,-2,1f))
            val compact=context.resources.configuration.screenWidthDp>=360 && context.resources.configuration.fontScale<=1.25f
            if(compact) row.addView(sync,LinearLayout.LayoutParams(-2,-2).apply{marginStart=context.dp(6)})
            inner.addView(row)
            if(!compact) inner.addView(sync,LinearLayout.LayoutParams(-1,-2).apply{topMargin=context.dp(4)})
            val buttonTone=ConsumerPalette.forMetric(statusCard,"spo2")
            sync.backgroundTintList=ColorStateList.valueOf(buttonTone.background)
            sync.setTextColor(buttonTone.foreground)
            statusCard.addView(inner)
            content.addView(statusCard,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=context.dp(12) })
            content.addView(notice)
        }
        val row=LinearLayout(context).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        fun dateControl(label:String,action:()->Unit)=MaterialButton(context,null,com.google.android.material.R.attr.materialButtonStyle).apply{
            text=label;isAllCaps=false;textSize=14f;minWidth=0;minimumWidth=0
            minimumHeight=context.dp(48);setPadding(context.dp(6),0,context.dp(6),0)
            insetTop=context.dp(4);insetBottom=context.dp(4);cornerRadius=context.dp(22)
            backgroundTintList=ColorStateList.valueOf(m3("colorSurfaceContainer"))
            setTextColor(m3("colorOnSurface"));setOnClickListener{action()}
        }
        row.addView(dateControl("‹"){onDate(date.minusDays(1))},LinearLayout.LayoutParams(context.dp(48),-2))
        dateLabel=dateControl(""){
            DatePickerDialog(context,{_,y,m,d->onDate(LocalDate.of(y,m+1,d))},date.year,date.monthValue-1,date.dayOfMonth).apply{
                datePicker.maxDate=System.currentTimeMillis()
            }.show()
        }
        dateLabel.setIconResource(R.drawable.ic_calendar);dateLabel.iconSize=context.dp(17);dateLabel.iconPadding=context.dp(6)
        row.addView(dateLabel,LinearLayout.LayoutParams(0,-2,1f).apply{marginStart=context.dp(6);marginEnd=context.dp(6)})
        dateNext=dateControl("›"){if(date<LocalDate.now())onDate(date.plusDays(1))}
        row.addView(dateNext,LinearLayout.LayoutParams(context.dp(48),-2))
        content.addView(row,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=context.dp(8)})
        setDate(date)
        content.addView(metricsBox)
        if (isOverview) renderStatus(null)
        rebuildMetrics(null)
    }

    fun setDate(day:LocalDate) {
        val changed=date!=day
        date=day
        val text=DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).format(date)
        dateLabel.text=if(day==LocalDate.now())t("今天 · ","Today · ")+text else text
        dateNext.isEnabled=day<LocalDate.now()
        if(changed){rendered=null;rebuildMetrics(null)}
    }
    fun update(snapshot: Snapshot?, busy: Boolean = running) {
        rendered=snapshot
        running=busy
        if(isOverview) renderStatus(snapshot)
        rebuildMetrics(snapshot?.takeIf{it.date==date})
    }

    fun refreshVisibility()=rebuildMetrics(rendered)
    fun setBusy(busy: Boolean) {
        running=busy
        if(isOverview) renderStatus(rendered)
    }
    private fun renderStatus(s: Snapshot?) {
        val code=s?.status?.optString("state").orEmpty()
        val ts=s?.status?.optLong("at_ts",0L) ?: 0L
        val known = s != null
        val signIn=known && (!s!!.hasCreds || code=="auth-failed" || code=="no-account")
        val needsPerm=known && (!s!!.hcOk || s.coreMissing>0)
        val partialPerm=known && !needsPerm && (s?.missingPerms?:0)>0
        val partial=s?.status?.optJSONObject("metrics")?.let { m ->
            m.keys().asSequence().any { k -> m.optJSONObject(k)?.optString("state") in listOf("partial","error") }
        } ?: false
        val failed=known && (code.startsWith("error") || code.endsWith("failed") || (s?.fails ?: 0)>0 || partial)
        val upstreamWaiting=known && Prefs.upstreamStale(context).isNotEmpty()
        status.text=when {
            !known -> t("正在读取状态","Checking status")
            signIn -> t("需要登录小米账号","Xiaomi sign-in required")
            needsPerm -> t("需要管理权限","Access required")
            running -> t("正在同步…","Syncing…")
            code=="net-wait" -> t("等待网络连接","Waiting for network")
            partialPerm -> t("部分权限未授予","Some permissions missing")
            failed -> t("部分数据未更新","Some data needs attention")
            upstreamWaiting -> t("等待小米云更新","Waiting for Xiaomi data")
            ts<=0 -> t("准备同步","Ready to sync")
            code=="ok" -> t("已连接 · 已同步","Connected · synced")
            code=="backfilling" -> t("正在导入历史","Importing history")
            else -> t("已连接","Connected")
        }
        val tone=ConsumerPalette.forMetric(statusCard,"steps")
        val signature=listOf(known,code,ts,signIn,needsPerm,partialPerm,failed,upstreamWaiting,running)
        if(signature==statusSignature)return
        statusSignature=signature
        val attention=signIn||needsPerm||partialPerm||failed
        val dark=ConsumerPalette.isDark(statusCard)
        val warning=attention||code=="net-wait"||upstreamWaiting
        val bg=if(warning)android.graphics.Color.parseColor(if(dark)"#3C3322" else "#F8EBD2") else tone.background
        val fg=if(warning)android.graphics.Color.parseColor(if(dark)"#F6D593" else "#6E4A12") else tone.foreground
        statusCard.setCardBackgroundColor(bg)
        status.setTextColor(fg); stamp.setTextColor(fg); connectionText.setTextColor(fg)
        cloudGlyph.setTintColor(if(warning)fg else tone.accent)
        statusCard.isClickable=warning
        statusCard.setOnClickListener(if(warning)View.OnClickListener{
            when{signIn->onLogin();needsPerm||partialPerm->onPermissions();upstreamWaiting&&!failed->onMiFitness();else->onSyncDetail()}
        }else null)
        stamp.text=when {
            !known -> "—"
            ts<=0L -> t("尚无同步记录","Not yet synced")
            code=="ok" && !partial -> t("上次同步：","Last synced: ")+formatTime(ts)
            else -> t("最近状态：","Last status: ")+formatTime(ts)
        }
        sync.isEnabled=known&&!running
        sync.text=when { running->t("正在同步…","Syncing…");signIn->t("连接小米账号","Connect Xiaomi");needsPerm->t("管理权限","Manage access");else->t("立即同步","Sync now") }
        sync.setOnClickListener { when { signIn->onLogin();needsPerm->onPermissions();else->onSync() } }
        notice.removeAllViews()
        notice.visibility=View.GONE
    }

    private fun formatTime(epoch: Long)=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(epoch*1000))

    private fun rebuildMetrics(s: Snapshot?) {
        val keys=PresentationPrefs.visible(context,page)
        if (renderedKeys == keys && renderedMetrics?.metricReadings == s?.metricReadings) return
        renderedKeys=keys
        renderedMetrics=s
        metricsBox.removeAllViews()
        val config=context.resources.configuration
        val columns=if(config.screenWidthDp>=360 && config.fontScale<=1.30f) 2 else 1
        // Two-column cards use the same explicit row height, independent of missing values,
        // chart availability, units or extra text. Larger font sizes get a taller row.
        val uniform=columns==2
        val tileHeight=if(uniform) context.dp((((config.screenWidthDp-34)/2).coerceIn(168,200)+((config.fontScale-1f).coerceAtLeast(0f)*115)).toInt()) else -2
        val blocks=mutableListOf<MutableList<String>>()
        if(!isOverview){
            for(key in keys){
                val last=blocks.lastOrNull()
                if(last==null || ConsumerMetrics.category(last.first())!=ConsumerMetrics.category(key)) blocks.add(mutableListOf(key))
                else last.add(key)
            }
        }
        val categories=blocks.map{ConsumerMetrics.category(it.first())}
        val grouped=!isOverview && categories.distinct().size==categories.size
        val groups=if(grouped)blocks.map{it.toList()}else listOf(keys)
        for(groupKeys in groups){
            if(grouped&&groupKeys.isNotEmpty()) metricsBox.addView(TextView(context).apply{
                text=ConsumerMetrics.category(groupKeys.first());textSize=15f;setTypeface(typeface,Typeface.BOLD)
                setTextColor(m3("colorOnSurfaceVariant"));setPadding(0,context.dp(4),0,context.dp(8))
            })
            if(!isOverview){
                for(key in groupKeys)metricsBox.addView(buildMetricRow(key,s),LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=context.dp(8)})
                continue
            }
            for(group in groupKeys.chunked(columns)){
                val row=LinearLayout(context).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.TOP }
                for((i,k) in group.withIndex()) {
                    val card=buildMetric(k,s,uniform)
                    row.addView(card,LinearLayout.LayoutParams(0,if(uniform) -1 else -2,1f).apply { if(i>0) marginStart=context.dp(10) })
                }
                if(group.size<columns) row.addView(View(context),LinearLayout.LayoutParams(0,0,1f).apply { marginStart=context.dp(10) })
                metricsBox.addView(row,LinearLayout.LayoutParams(-1,tileHeight).apply { bottomMargin=context.dp(10) })
            }
        }
        if(keys.isEmpty()) {
        val add=MaterialButton(context,null,android.R.attr.borderlessButtonStyle).apply {
            text=if(keys.isEmpty())t("＋ 添加指标","＋ Add metrics") else t("编辑显示的指标","Customize visible metrics")
            isAllCaps=false; minimumHeight=context.dp(48)
            setOnClickListener{onEdit()}
        }
        metricsBox.addView(add)
        }
    }

    /** Dense Data catalog mirrors the approved list concept; Overview alone uses 2x2 cards. */
    private fun buildMetricRow(key:String,s:Snapshot?):View {
        val card=MaterialCardView(context).apply{
            radius=context.dp(17).toFloat();strokeWidth=0;cardElevation=0f
            isClickable=true;isFocusable=true;setOnClickListener{onMetric(key)};setOnLongClickListener{onEdit();true}
        }
        val tone=ConsumerPalette.forMetric(card,key)
        card.setCardBackgroundColor(tone.background)
        val row=LinearLayout(context).apply{
            orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
            minimumHeight=context.dp(66);setPadding(context.dp(12),context.dp(8),context.dp(10),context.dp(8))
        }
        row.addView(MetricGlyph(context,key,tone.accent),LinearLayout.LayoutParams(context.dp(26),context.dp(26)).apply{marginEnd=context.dp(10)})
        val labels=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL}
        labels.addView(TextView(context).apply{
            text=ConsumerMetrics.title(key);textSize=13f;setTextColor(tone.foreground)
        })
        val value=s?.let{ConsumerMetrics.value(key,it)}?:"—"
        val units=ConsumerMetrics.unit(key)
        labels.addView(TextView(context).apply{
            text=value+if(value!="—"&&units.isNotBlank())" "+units else "";textSize=21f
            setTextColor(tone.foreground);setTypeface(typeface,Typeface.BOLD)
        })
        if(value=="—")labels.addView(TextView(context).apply{
            text=s?.let{ConsumerMetrics.subtitle(key,it)}?:t("正在读取","Loading");textSize=11f;setTextColor(tone.foreground)
        })
        row.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
        val points=s?.let{ConsumerMetrics.points(key,it)}.orEmpty()
        val conf=context.resources.configuration
        if(conf.screenWidthDp>=360 && conf.fontScale<=1.25f){
            val session=s?.metricReadings?.get(key)?.sleepSession
            if(key=="sleep"&&session!=null)row.addView(SleepMiniStrip(context,session),LinearLayout.LayoutParams(context.dp(88),context.dp(22)).apply{marginStart=context.dp(8)})
            else if(points.size>=2&&key!="sleep")row.addView(MetricMiniChart(context,key,tone.accent,points),LinearLayout.LayoutParams(context.dp(88),context.dp(32)).apply{marginStart=context.dp(8)})
        }
        row.addView(TextView(context).apply{
            text="›";textSize=20f;setTextColor(tone.foreground);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(-2,-2).apply{marginStart=context.dp(8)})
        card.addView(row);card.contentDescription=ConsumerMetrics.title(key)+", "+value+" "+units
        return card
    }

    private fun buildMetric(key: String,s: Snapshot?,uniform:Boolean): View {
        val card=MaterialCardView(context).apply {
            radius=context.dp(22).toFloat(); strokeWidth=0; cardElevation=0f; isClickable=true; isFocusable=true
            setOnClickListener{onMetric(key)}; setOnLongClickListener{onEdit();true}
        }
        val tone=ConsumerPalette.forMetric(card,key)
        card.setCardBackgroundColor(tone.background)
        val body=LinearLayout(context).apply {
            orientation=LinearLayout.VERTICAL; minimumHeight=if(uniform)0 else context.dp(152)
            setPadding(context.dp(14),context.dp(12),context.dp(14),context.dp(12))
        }
        body.addView(MetricGlyph(context,key,tone.accent),LinearLayout.LayoutParams(context.dp(27),context.dp(27)))
        body.addView(TextView(context).apply {
            text=ConsumerMetrics.title(key); textSize=13f; setTextColor(tone.foreground); setTypeface(typeface,Typeface.BOLD)
        })
        val v=s?.let{ConsumerMetrics.value(key,it)}?:"—"
        val unit=ConsumerMetrics.unit(key)
        val inlineUnit=v!="—"&&unit.isNotBlank()&&key!="steps"
        body.addView(TextView(context).apply {
            val suffix=if(inlineUnit)if(unit=="%")unit else " "+unit else ""
            text=android.text.SpannableString(v+suffix).apply{
                if(suffix.isNotEmpty())setSpan(android.text.style.RelativeSizeSpan(if(unit=="%")0.82f else 0.5f),v.length,length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            textSize=if(key=="sleep")24f else 28f;setTypeface(typeface,Typeface.BOLD);setTextColor(tone.foreground)
            maxLines=1
            setAutoSizeTextTypeUniformWithConfiguration(17,if(key=="sleep")24 else 28,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        },LinearLayout.LayoutParams(-1,context.dp(if(context.resources.configuration.fontScale<=1f)36 else 44)))
        if(v!="—"&&key=="steps") body.addView(TextView(context).apply{text=unit;textSize=12f;setTextColor(tone.foreground)})
        val points=s?.let{ConsumerMetrics.points(key,it)}.orEmpty()
        val note=if(v!="—"&&key in setOf("steps","distance","active_calories"))t("当日累计","Day total")
        else s?.let{ConsumerMetrics.subtitle(key,it)}?:t("正在读取","Loading")
        if(v=="—"||key !in setOf("steps","distance","active_calories")) body.addView(TextView(context).apply {
            text=note; textSize=11f; setTextColor(tone.foreground); maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
        },LinearLayout.LayoutParams(-1,-2).apply{topMargin=context.dp(2)})
        if(uniform)body.addView(View(context),LinearLayout.LayoutParams(-1,0,1f))
        val sleep=s?.metricReadings?.get(key)?.sleepSession
        if(key=="sleep"&&sleep!=null) body.addView(SleepMiniStrip(context,sleep),LinearLayout.LayoutParams(-1,context.dp(24)).apply{topMargin=context.dp(7)})
        else if(key!="sleep"&&points.size>=2) body.addView(MetricMiniChart(context,key,tone.accent,points),LinearLayout.LayoutParams(-1,context.dp(30)).apply {topMargin=context.dp(7)})
        else if(key=="steps"&&s?.metricReadings?.get(key)?.value!=null) {
            val steps=s?.metricReadings?.get(key)?.value ?: 0.0
            body.addView(LinearProgressIndicator(context).apply {
                max=Snapshot.STEP_GOAL.toInt()
                progress=steps.toInt().coerceIn(0,max)
                setIndicatorColor(tone.accent); trackColor=android.graphics.Color.argb(42,android.graphics.Color.red(tone.accent),android.graphics.Color.green(tone.accent),android.graphics.Color.blue(tone.accent))
                trackThickness=context.dp(5); trackCornerRadius=context.dp(5)
            },LinearLayout.LayoutParams(-1,-2).apply{topMargin=context.dp(8)})
        }
        card.addView(body,android.widget.FrameLayout.LayoutParams(-1,if(uniform) -1 else -2))
        card.contentDescription=ConsumerMetrics.title(key)+", "+v+" "+unit+", "+note
        return card
    }
}

/** Simple, neutral line glyphs rather than platform-dependent emoji. */
internal class MetricGlyph(context: Context, private val key:String, color:Int):View(context) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color=color; style=Paint.Style.STROKE; strokeWidth=1.8f; strokeCap=Paint.Cap.ROUND; strokeJoin=Paint.Join.ROUND }
    init { importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO }
    fun setTintColor(color:Int){paint.color=color;invalidate()}
    override fun onDraw(c:Canvas){
        super.onDraw(c); c.save(); c.scale(width/24f,height/24f)
        val p=Path()
        when(key){
            "heart_rate" -> { p.moveTo(12f,21f);p.cubicTo(10f,19f,2f,14f,2f,8f);p.cubicTo(2f,2f,9f,2f,12f,7f);p.cubicTo(15f,2f,22f,2f,22f,8f);p.cubicTo(22f,14f,14f,19f,12f,21f);p.close();c.drawPath(p,paint) }
            "sleep" -> {p.moveTo(18f,2f);p.cubicTo(2f,1f,1f,22f,16f,22f);p.cubicTo(20f,21f,22f,17f,22f,15f);p.cubicTo(11f,18f,7f,8f,18f,2f);p.close();c.drawPath(p,paint)}
            "spo2","body_water_mass" -> {p.moveTo(12f,2f);p.cubicTo(9f,7f,4f,12f,4f,16f);p.cubicTo(4f,24f,20f,24f,20f,16f);p.cubicTo(20f,12f,15f,7f,12f,2f);p.close();c.drawPath(p,paint)}
            "steps","distance" -> {p.moveTo(3f,15f);p.lineTo(10f,12f);p.lineTo(13f,5f);p.lineTo(17f,7f);p.lineTo(20f,14f);p.lineTo(22f,16f);p.lineTo(22f,20f);p.lineTo(3f,20f);p.cubicTo(1f,20f,1f,16f,3f,15f);p.close();c.drawPath(p,paint);c.drawLine(3f,17f,21f,17f,paint)}
            "active_calories","basal_metabolic_rate" -> {p.moveTo(12f,2f);p.cubicTo(19f,10f,22f,14f,19f,19f);p.cubicTo(15f,25f,5f,22f,4f,16f);p.cubicTo(3f,12f,7f,8f,9f,6f);p.cubicTo(8f,12f,13f,13f,12f,2f);p.close();c.drawPath(p,paint)}
            "cloud" -> {p.moveTo(5f,19f);p.cubicTo(-1f,19f,0f,10f,5f,10f);p.cubicTo(4f,1f,18f,0f,19f,10f);p.cubicTo(26f,9f,25f,19f,19f,19f);p.close();c.drawPath(p,paint)}
            "account" -> {c.drawCircle(12f,7f,3.5f,paint);c.drawArc(4f,12f,20f,25f,180f,180f,false,paint)}
            "shield" -> {p.moveTo(12f,2f);p.lineTo(21f,6f);p.lineTo(20f,15f);p.quadTo(18f,20f,12f,23f);p.quadTo(6f,20f,4f,15f);p.lineTo(3f,6f);p.close();c.drawPath(p,paint);c.drawLine(8f,12f,11f,15f,paint);c.drawLine(11f,15f,16f,9f,paint)}
            "clock" -> {c.drawCircle(12f,12f,9f,paint);c.drawLine(12f,6f,12f,12f,paint);c.drawLine(12f,12f,16f,14f,paint)}
            "history" -> {c.drawArc(4f,4f,21f,21f,210f,310f,false,paint);c.drawLine(3f,5f,3f,11f,paint);c.drawLine(3f,11f,9f,11f,paint);c.drawLine(12f,8f,12f,13f,paint);c.drawLine(12f,13f,16f,15f,paint)}
            "source" -> {p.moveTo(12f,3f);p.lineTo(22f,8f);p.lineTo(12f,13f);p.lineTo(2f,8f);p.close();c.drawPath(p,paint);p.reset();p.moveTo(3f,13f);p.lineTo(12f,18f);p.lineTo(21f,13f);c.drawPath(p,paint);p.reset();p.moveTo(3f,18f);p.lineTo(12f,23f);p.lineTo(21f,18f);c.drawPath(p,paint)}
            "mode" -> {c.drawRoundRect(3f,4f,21f,20f,3f,3f,paint);c.drawLine(12f,4f,12f,20f,paint)}
            "appearance" -> {c.drawCircle(12f,12f,9f,paint);c.drawArc(5f,5f,19f,19f,90f,180f,false,paint)}
            "language" -> {c.drawCircle(12f,12f,9f,paint);c.drawOval(8f,3f,16f,21f,paint);c.drawLine(3f,12f,21f,12f,paint)}
            "about" -> {c.drawCircle(12f,12f,9f,paint);c.drawLine(12f,11f,12f,17f,paint);c.drawPoint(12f,7f,paint)}
            "sync" -> {c.drawArc(4f,4f,20f,20f,205f,150f,false,paint);c.drawArc(4f,4f,20f,20f,25f,150f,false,paint);c.drawLine(20f,4f,20f,10f,paint);c.drawLine(20f,10f,14f,10f,paint);c.drawLine(4f,14f,4f,20f,paint);c.drawLine(4f,14f,10f,14f,paint)}
            "respiratory_rate","hrv" -> {p.moveTo(2f,12f);p.lineTo(7f,12f);p.lineTo(10f,6f);p.lineTo(13f,18f);p.lineTo(16f,10f);p.lineTo(22f,10f);c.drawPath(p,paint)}
            else -> {c.drawRoundRect(3f,3f,21f,21f,5f,5f,paint);c.drawArc(7f,7f,17f,17f,180f,180f,false,paint); c.drawLine(12f,12f,15f,8f,paint)}
        }
        c.restore()
    }
}

/** Small visualization: no extrapolation and no connection across long heart-rate gaps. */
private class MetricMiniChart(context:Context,private val key:String,color:Int,raw:List<Pair<Long,Double>>):View(context) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{this.color=color; strokeWidth=context.dp(2).toFloat();strokeCap=Paint.Cap.ROUND;style=Paint.Style.STROKE}
    private val points=raw.filter{it.second.isFinite()}.sortedBy{it.first}.takeLast(120)
    init{importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO}
    override fun onDraw(c:Canvas){
        super.onDraw(c);if(points.size<2)return
        val lo=points.minOf{it.second};val hi=points.maxOf{it.second};val range=max(hi-lo,0.0001)
        val t0=points.first().first;val span=max(1L,points.last().first-t0)
        fun x(t:Long)=2f+(width-4f)*(t-t0).toFloat()/span.toFloat()
        fun y(v:Double)=height-3f-(height-6f)*((v-lo)/range).toFloat()
        val sparse=key=="spo2"
        val bars=key in setOf("steps","distance","active_calories","sleep")
        paint.style=if(bars||sparse)Paint.Style.FILL else Paint.Style.STROKE
        if(bars){
            val denom=max(0.0001,hi)
            val half=min(context.dp(4).toFloat(),width.toFloat()/max(2,points.size)/3)
            for((t,v)in points) {val h=(height-3)*max(0.0,v/denom).toFloat();c.drawRoundRect(x(t)-half,height-h,x(t)+half,height-1f,1.5f,1.5f,paint)}
        } else if(sparse){for((t,v)in points)c.drawCircle(x(t),y(v),context.dp(2).toFloat(),paint)}
        else {
            val path=Path()
            points.forEachIndexed{i,(t,v)->
                val previous=points.getOrNull(i-1)
                if(previous==null||(key=="heart_rate"&&t-previous.first>1800L)) path.moveTo(x(t),y(v))
                else path.lineTo(x(t),y(v))
            }
            c.drawPath(path,paint)
        }
    }
}

/** Compact overview hypnogram uses measured intervals only; missing stages remain blank. */
private class SleepMiniStrip(context:Context,private val session:Sleep.Session):View(context){
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    init{importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO}
    override fun onDraw(c:Canvas){
        val seconds=session.seconds.coerceAtLeast(1)
        val h=height*.62f;val y=(height-h)/2f
        val clip=Path().apply{addRoundRect(0f,y,width.toFloat(),y+h,context.dp(5).toFloat(),context.dp(5).toFloat(),Path.Direction.CW)}
        c.save();c.clipPath(clip)
        for(seg in session.segments){
            if(seg.kind==Sleep.Kind.GAP)continue
            paint.color=SleepTimelineView.stageColor(seg.kind,ConsumerPalette.isDark(this))
            fun x(t:Long)=width*((t-session.start).toDouble()/seconds).toFloat()
            c.drawRect(x(seg.start),y,x(seg.end),y+h,paint)
        }
        c.restore()
    }
}

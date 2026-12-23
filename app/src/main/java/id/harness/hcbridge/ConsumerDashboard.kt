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
import kotlin.math.max
import kotlin.math.min

/** Main pages share one visual vocabulary and only render measurements returned from Health Connect. */
class ConsumerDashboard(
    private val context: Context,
    private val page: PresentationPrefs.Page,
    private val onMetric: (String) -> Unit,
    private val onEdit: () -> Unit,
    private val onSync: () -> Unit,
    private val onSyncDetail: () -> Unit,
    private val onLogin: () -> Unit,
    private val onPermissions: () -> Unit,
    private val onMiFitness: () -> Unit,
) {
    private val t = AppLanguage::t
    private val isOverview = page == PresentationPrefs.Page.OVERVIEW
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(18), context.dp(8), context.dp(18), context.dp(24))
    }
    val root: View = ScrollView(context).apply {
        isFillViewport = true
        addView(content, android.widget.FrameLayout.LayoutParams(-1, -2))
    }
    private val status = TextView(context).apply { id = R.id.statusChip; textSize = 18f; setTypeface(typeface, Typeface.BOLD) }
    private val stamp = TextView(context).apply { textSize=12f }
    private lateinit var statusCard: MaterialCardView
    private val sync = MaterialButton(context).apply {
        id = R.id.btnSync
        text = t("立即同步", "Sync now")
        isAllCaps = false
        minimumHeight = context.dp(48)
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
                radius=context.dp(24).toFloat(); strokeWidth=0; cardElevation=0f
            }
            val inner = LinearLayout(context).apply {
                orientation=LinearLayout.VERTICAL; setPadding(context.dp(16),context.dp(14),context.dp(16),context.dp(14))
            }
            val row = LinearLayout(context).apply {
                orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
            }
            row.addView(MetricGlyph(context,"cloud",0xFF23714A.toInt()),LinearLayout.LayoutParams(context.dp(35),context.dp(35)).apply { marginEnd=context.dp(12) })
            val texts = LinearLayout(context).apply { orientation=LinearLayout.VERTICAL }
            texts.addView(status)
            texts.addView(TextView(context).apply { text=t("小米云 → Health Connect","Xiaomi Cloud → Health Connect"); textSize=12f })
            texts.addView(stamp)
            row.addView(texts,LinearLayout.LayoutParams(0,-2,1f))
            inner.addView(row)
            inner.addView(sync,LinearLayout.LayoutParams(-1,-2).apply { topMargin=context.dp(8) })
            inner.addView(MaterialButton(context,null,android.R.attr.borderlessButtonStyle).apply {
                text=t("同步详情","Sync details"); isAllCaps=false; setOnClickListener { onSyncDetail() }
            },LinearLayout.LayoutParams(-1,-2))
            statusCard.addView(inner)
            content.addView(statusCard,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=context.dp(12) })
            content.addView(notice)
        }
        val row = LinearLayout(context).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
        row.addView(TextView(context).apply {
            text=if(isOverview) t("今日与最近","Today & latest") else t("我的健康指标","My health metrics")
            textSize=17f; setTypeface(typeface,Typeface.BOLD)
            setTextColor(m3("colorOnSurface"))
        },LinearLayout.LayoutParams(0,-2,1f))
        row.addView(MaterialButton(context,null,android.R.attr.borderlessButtonStyle).apply {
            text=t("编辑指标","Edit metrics"); isAllCaps=false; setOnClickListener { onEdit() }
        })
        content.addView(row)
        if (!isOverview) content.addView(TextView(context).apply {
            text=t("点开任意指标查看日期、趋势与明细。","Tap a metric to view dates, trends and details.")
            textSize=13f; setTextColor(m3("colorOnSurfaceVariant"))
            setPadding(0,0,0,context.dp(8))
        })
        content.addView(metricsBox)
        if (isOverview) renderStatus(null)
        rebuildMetrics(null)
    }

    fun update(snapshot: Snapshot?, busy: Boolean = running) {
        rendered=snapshot
        running=busy
        if(isOverview) renderStatus(snapshot)
        rebuildMetrics(snapshot)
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
        val bg=if(attention)statusCard.m3("colorErrorContainer") else tone.background
        val fg=if(attention)statusCard.m3("colorOnErrorContainer") else tone.foreground
        statusCard.setCardBackgroundColor(bg)
        status.setTextColor(fg); stamp.setTextColor(fg)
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
        fun alert(message: String, button: String, action: () -> Unit) {
            val row=MaterialCardView(context).apply {
                radius=context.dp(18).toFloat(); strokeWidth=0; cardElevation=0f
                setCardBackgroundColor(m3("colorSurfaceContainer"))
            }
            val body=LinearLayout(context).apply { orientation=LinearLayout.VERTICAL; setPadding(context.dp(14),context.dp(8),context.dp(14),context.dp(8)) }
            body.addView(TextView(context).apply { text=message; textSize=13f; setTextColor(m3("colorOnSurface")) })
            body.addView(MaterialButton(context,null,android.R.attr.borderlessButtonStyle).apply { text=button;isAllCaps=false;setOnClickListener{action()} })
            row.addView(body)
            notice.addView(row,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=context.dp(8) })
        }
        if (partialPerm && !signIn) alert(t("部分数据需要额外授权。","Some metrics need additional access."),t("管理权限","Manage access"),onPermissions)
        if (upstreamWaiting && !signIn && !needsPerm) alert(t("小米运动健康尚未上传最新数据。","Mi Fitness has not uploaded fresh data yet."),t("打开小米运动健康","Open Mi Fitness"),onMiFitness)
        if(failed && !signIn && !needsPerm && !running) alert(t("查看需要处理的指标。","Check the metrics that need attention."),t("查看同步详情","Sync details"),onSyncDetail)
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
            for(group in groupKeys.chunked(columns)){
                val row=LinearLayout(context).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.TOP }
                for((i,k) in group.withIndex()) {
                    val card=buildMetric(k,s)
                    row.addView(card,LinearLayout.LayoutParams(0,-2,1f).apply { if(i>0) marginStart=context.dp(10) })
                }
                if(group.size<columns) row.addView(View(context),LinearLayout.LayoutParams(0,0,1f).apply { marginStart=context.dp(10) })
                metricsBox.addView(row,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=context.dp(10) })
            }
        }
        val add=MaterialButton(context,null,android.R.attr.borderlessButtonStyle).apply {
            text=if(keys.isEmpty())t("＋ 添加指标","＋ Add metrics") else t("编辑显示的指标","Customize visible metrics")
            isAllCaps=false; minimumHeight=context.dp(48)
            setOnClickListener{onEdit()}
        }
        metricsBox.addView(add)
    }

    private fun buildMetric(key: String,s: Snapshot?): View {
        val card=MaterialCardView(context).apply {
            radius=context.dp(22).toFloat(); strokeWidth=0; cardElevation=0f; isClickable=true; isFocusable=true
            setOnClickListener{onMetric(key)}; setOnLongClickListener{onEdit();true}
        }
        val tone=ConsumerPalette.forMetric(card,key)
        card.setCardBackgroundColor(tone.background)
        val body=LinearLayout(context).apply {
            orientation=LinearLayout.VERTICAL; minimumHeight=context.dp(146)
            setPadding(context.dp(14),context.dp(14),context.dp(14),context.dp(12))
        }
        body.addView(MetricGlyph(context,key,tone.accent),LinearLayout.LayoutParams(context.dp(31),context.dp(31)))
        body.addView(TextView(context).apply {
            text=ConsumerMetrics.title(key); textSize=14f; setTextColor(tone.foreground); setTypeface(typeface,Typeface.BOLD)
        })
        val v=s?.let{ConsumerMetrics.value(key,it)}?:"—"
        body.addView(TextView(context).apply {
            text=v; textSize=if(key=="sleep") 24f else 28f; setTypeface(typeface,Typeface.BOLD); setTextColor(tone.foreground)
        })
        val unit=ConsumerMetrics.unit(key)
        if(v!="—"&&unit.isNotBlank()) body.addView(TextView(context).apply {text=unit;textSize=12f;setTextColor(tone.foreground)})
        val points=s?.let{ConsumerMetrics.points(key,it)}.orEmpty()
        val note=if(v!="—"&&key in setOf("steps","distance","active_calories"))t("今日累计","Today total")
        else s?.let{ConsumerMetrics.subtitle(key,it)}?:t("正在读取","Loading")
        body.addView(TextView(context).apply {
            text=note; textSize=11f; setTextColor(tone.foreground); maxLines=2
        },LinearLayout.LayoutParams(-1,-2).apply{topMargin=context.dp(2)})
        if(points.size>=2) body.addView(MetricMiniChart(context,key,tone.accent,points),LinearLayout.LayoutParams(-1,context.dp(30)).apply {topMargin=context.dp(7)})
        else if(key=="steps"&&s?.metricReadings?.get(key)?.value!=null) {
            val steps=s?.metricReadings?.get(key)?.value ?: 0.0
            body.addView(LinearProgressIndicator(context).apply {
                max=Snapshot.STEP_GOAL.toInt()
                progress=steps.toInt().coerceIn(0,max)
                setIndicatorColor(tone.accent); trackColor=android.graphics.Color.argb(42,android.graphics.Color.red(tone.accent),android.graphics.Color.green(tone.accent),android.graphics.Color.blue(tone.accent))
                trackThickness=context.dp(5); trackCornerRadius=context.dp(5)
            },LinearLayout.LayoutParams(-1,-2).apply{topMargin=context.dp(8)})
        }
        card.addView(body)
        card.contentDescription=ConsumerMetrics.title(key)+", "+v+" "+unit+", "+note
        return card
    }
}

/** Simple, neutral line glyphs rather than platform-dependent emoji. */
internal class MetricGlyph(context: Context, private val key:String, color:Int):View(context) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color=color; style=Paint.Style.STROKE; strokeWidth=1.8f; strokeCap=Paint.Cap.ROUND; strokeJoin=Paint.Join.ROUND }
    init { importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO }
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

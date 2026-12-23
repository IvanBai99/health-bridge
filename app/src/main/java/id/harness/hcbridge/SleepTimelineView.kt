package id.harness.hcbridge

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import id.harness.hcbridge.logic.SleepTimelineMath as M
import java.time.*
import java.time.format.DateTimeFormatter
import kotlin.math.*

/** Horizontal hypnogram showing real epoch intervals in distinct stage lanes. */
class SleepTimelineView(context:Context):View(context){
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    private val dp=resources.displayMetrics.density
    private val labels=listOf(M.Kind.AWAKE,M.Kind.REM,M.Kind.LIGHT,M.Kind.DEEP,M.Kind.SLEEPING,M.Kind.UNKNOWN)
    private var session:M.Session?=null
    var onSelect:((String)->Unit)?=null
    fun setSession(s:M.Session?){session=s;contentDescription=AppLanguage.t("睡眠分期时间轴","Sleep stage timeline");invalidate()}
    private fun left()=76*dp
    private fun right()=width-12*dp
    private fun top()=10*dp
    private fun bottom()=height-28*dp
    private fun lane(k:M.Kind)=when(k){M.Kind.OUT_OF_BED->0;M.Kind.GAP->5;else->labels.indexOf(k).coerceAtLeast(0)}
    private fun x(t:Long,s:M.Session)=left()+(right()-left())*((t-s.start).toDouble()/s.seconds.coerceAtLeast(1)).toFloat()
    override fun onDraw(c:Canvas){
        val tone=ConsumerPalette.forMetric(this,"sleep")
        p.color=tone.foreground;p.textSize=11*dp;p.style=Paint.Style.FILL
        val s=session
        if(s==null){p.textAlign=Paint.Align.CENTER;c.drawText(AppLanguage.t("暂无睡眠会话","No sleep session"),width/2f,height/2f,p);return}
        val h=(bottom()-top())/labels.size
        if(h<=0||right()<=left())return
        p.textAlign=Paint.Align.RIGHT
        labels.forEachIndexed{i,k->
            val y=top()+i*h
            p.color=(tone.foreground and 0xffffff) or 0x18000000;c.drawLine(left(),y+h,right(),y+h,p)
            p.color=tone.foreground;c.drawText(stageLabel(k),left()-5*dp,y+h*.65f,p)
        }
        for(seg in s.segments){
            if(seg.kind==M.Kind.GAP)continue
            p.color=stageColor(seg.kind,ConsumerPalette.isDark(this))
            val y=top()+lane(seg.kind)*h+3*dp
            c.drawRect(x(seg.start,s),y,x(seg.end,s),y+h-6*dp,p)
        }
        p.color=tone.foreground;p.textAlign=Paint.Align.CENTER
        for(i in 0..3){val t=s.start+s.seconds*i/3;c.drawText(clock(t),x(t,s),height-9*dp,p)}
    }
    override fun onTouchEvent(e:MotionEvent):Boolean{
        if(e.action==MotionEvent.ACTION_DOWN||e.action==MotionEvent.ACTION_MOVE){
            val s=session?:return false
            if(e.x<left()||e.x>right())return false
            val t=(s.start+(s.seconds*(e.x-left())/(right()-left())).toLong()).coerceAtMost(s.end-1)
            s.segments.firstOrNull{t>=it.start&&t<it.end}?.let{
                onSelect?.invoke(stageLabel(it.kind)+" · "+clock(it.start)+"–"+clock(it.end))
            }
            return true
        }
        if(e.action==MotionEvent.ACTION_UP){performClick();return true};return super.onTouchEvent(e)
    }
    override fun performClick():Boolean{super.performClick();return true}
    companion object{
        fun clock(t:Long)=DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochSecond(t).atZone(ZoneId.systemDefault()))
        fun stageLabel(k:M.Kind)=when(k){
            M.Kind.AWAKE->AppLanguage.t("清醒","Awake");M.Kind.REM->"REM";M.Kind.LIGHT->AppLanguage.t("浅睡","Light")
            M.Kind.DEEP->AppLanguage.t("深睡","Deep");M.Kind.SLEEPING->AppLanguage.t("未细分","Asleep")
            M.Kind.OUT_OF_BED->AppLanguage.t("离床","Out of bed");M.Kind.UNKNOWN->AppLanguage.t("未知","Unknown");M.Kind.GAP->AppLanguage.t("无分期","Unrecorded")
        }
        fun stageColor(k:M.Kind,dark:Boolean):Int=Color.parseColor(when(k){
            M.Kind.AWAKE,M.Kind.OUT_OF_BED->if(dark)"#F5BE95" else "#AA6031"
            M.Kind.REM->if(dark)"#A7BEFF" else "#5576C3"
            M.Kind.LIGHT->if(dark)"#AFA6ED" else "#8B7CD2"
            M.Kind.DEEP->if(dark)"#8276DE" else "#5744A6"
            M.Kind.SLEEPING->if(dark)"#9CBAC7" else "#527D8D"
            else->if(dark)"#9297A5" else "#777C88"
        })
    }
}

/** One row per selected wake date: same wall-clock scale, absent dates stay empty. */
class SleepNightsView(context:Context):View(context){
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    private val dp=resources.displayMetrics.density
    private var rows:List<Pair<LocalDate,List<M.Session>>> = emptyList()
    private val zone get()=ZoneId.systemDefault()
    private var lo=-360L;private var hi=720L
    private val rowH=26*dp
    var onSelect:((String)->Unit)?=null
    fun setNights(first:LocalDate,last:LocalDate,sessions:List<M.Session>){
        val byDate=sessions.groupBy{M.wakeDate(it,zone)}
        rows=generateSequence(first){if(it<last)it.plusDays(1) else null}.take(30).map{it to byDate[it].orEmpty()}.toList()
        val intervals=sessions.map{M.wallInterval(it,zone)}
        lo=minOf(-360L,intervals.minOfOrNull{it.first}?:-360L)
        hi=maxOf(720L,intervals.maxOfOrNull{it.second}?:720L)
        lo=floor(lo/180.0).toLong()*180;hi=ceil(hi/180.0).toLong()*180
        contentDescription=AppLanguage.t("睡眠会话时间","Sleep session times")
        requestLayout();invalidate()
    }
    override fun onMeasure(w:Int,h:Int){setMeasuredDimension(MeasureSpec.getSize(w),resolveSize((rowH*rows.size+38*dp).toInt(),h))}
    private fun x(m:Long)=57*dp+(width-72*dp)*(m-lo).toFloat()/(hi-lo).coerceAtLeast(1)
    override fun onDraw(c:Canvas){
        val tone=ConsumerPalette.forMetric(this,"sleep")
        p.textSize=10.5f*dp;p.style=Paint.Style.FILL
        rows.forEachIndexed{i,(date,ss)->
            val y=i*rowH+8*dp
            p.textAlign=Paint.Align.RIGHT;p.color=tone.foreground;c.drawText(date.toString().takeLast(5),49*dp,y+14*dp,p)
            p.color=(tone.foreground and 0xffffff) or 0x18000000;c.drawLine(x(lo),y+rowH-2*dp,x(hi),y+rowH-2*dp,p)
            ss.forEach{s->
                val (a,b)=M.wallInterval(s,zone)
                p.color=tone.accent;c.drawRoundRect(x(a),y+3*dp,x(b),y+19*dp,4*dp,4*dp,p)
            }
            if(ss.isEmpty()){p.color=tone.foreground;p.textAlign=Paint.Align.CENTER;c.drawText("—",(x(lo)+x(hi))/2,y+14*dp,p)}
        }
        p.color=tone.foreground;p.textAlign=Paint.Align.CENTER
        for(i in 0..3){
            val m=lo+(hi-lo)*i/3
            val time=LocalTime.ofSecondOfDay(Math.floorMod(m,1440L)*60)
            c.drawText(time.toString().take(5),x(m),height-8*dp,p)
        }
    }
    override fun onTouchEvent(e:MotionEvent):Boolean{
        if(e.action==MotionEvent.ACTION_UP){
            val i=((e.y-8*dp)/rowH).toInt()
            val row=rows.getOrNull(i)?:return false
            val s=row.second.firstOrNull{val(a,b)=M.wallInterval(it,zone);e.x>=x(a)&&e.x<=x(b)}
            val msg=if(s==null)row.first.toString()+": "+if(row.second.isEmpty())AppLanguage.t("无会话","No session") else AppLanguage.t("该时段无会话","No session at this time") else
                row.first.toString()+" · "+SleepTimelineView.clock(s.start)+"–"+SleepTimelineView.clock(s.end)
            onSelect?.invoke(msg);performClick();return true
        }
        return e.action==MotionEvent.ACTION_DOWN
    }
    override fun performClick():Boolean{super.performClick();return true}
}

package id.harness.hcbridge

import android.content.Context
import android.graphics.*
import android.view.View
import android.view.MotionEvent
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Real-time-coordinate chart: gaps remain gaps, discrete measurements stay discrete. */
class ConsumerChartView(context:Context): View(context) {
    private var samples:List<Pair<Long,Double>> = emptyList()
    private var from=0L
    private var end=1L
    private var key="heart_rate"
    private var days=1
    var onSelect:((Pair<Long,Double>)->Unit)?=null
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    private val density=resources.displayMetrics.density
    private var selected:Pair<Long,Double>?=null
    fun setMetric(metric:String, points:List<Pair<Long,Double>>, from:Long, end:Long, days:Int) {
        key=metric; samples=points.sortedBy{it.first};this.from=from;this.end=end.coerceAtLeast(from+1);this.days=days;selected=null
        contentDescription=ConsumerMetrics.title(key)+" · "+AppLanguage.t("图表","Chart")
        invalidate()
    }
    private fun x(t:Long):Float=48*density+((t-from).toDouble()/(end-from)).toFloat()*(width-64*density).coerceAtLeast(1f)
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        val fg=ConsumerPalette.forMetric(this,key).foreground
        val accent=ConsumerPalette.forMetric(this,key).accent
        val bar=key in setOf("steps","distance","active_calories","sleep")
        val scatter=key !in setOf("heart_rate","steps","distance","active_calories","sleep")
        val left=48*density;val right=width-16*density;val top=14*density;val bottom=height-30*density
        if(right<=left||bottom<=top)return
        p.color=fg;p.textSize=11*density;p.style=Paint.Style.FILL;p.textAlign=Paint.Align.CENTER
        if(samples.isEmpty()){
            canvas.drawText(AppLanguage.t("暂无数据","No data yet"),width/2f,height/2f,p);return
        }
        val lo=if(bar)0.0 else samples.minOf{it.second}
        val hi=samples.maxOf{it.second}.coerceAtLeast(lo+1)
        // Readable grid values with consistent spacing. The axes do not change sample data.
        val rawStep=((hi-lo)/3).coerceAtLeast(0.01)
        val base=10.0.pow(floor(log10(rawStep)))
        val scale=rawStep/base
        val step=base*when{scale<=1->1.0;scale<=2->2.0;scale<=2.5->2.5;scale<=5->5.0;else->10.0}
        val min=if(bar)0.0 else floor(lo/step)*step
        val max=maxOf(ceil(hi/step)*step,min+step)
        val gridCount=((max-min)/step).toInt().coerceIn(1,6)
        fun y(v:Double)=bottom-((v-min)/(max-min)).toFloat()*(bottom-top)
        p.textAlign=Paint.Align.RIGHT
        for(i in 0..gridCount){
            val v=min+(max-min)*i/gridCount
            val y=y(v)
            p.color=(fg and 0x00ffffff) or 0x28000000;p.strokeWidth=density
            canvas.drawLine(left,y,right,y,p)
            p.color=fg
            canvas.drawText(if(step<1) "%.1f".format(v) else "%.0f".format(v),left-4*density,y+4*density,p)
        }
        val fmt=DateTimeFormatter.ofPattern(if(days==1) "HH:mm" else "MM-dd")
        p.textAlign=Paint.Align.CENTER;p.color=fg
        val ticks=if(days==1)4 else 3
        for(i in 0..ticks){
            val t=from+(end-from)*i/ticks
            val label=if(days==1&&i==ticks&&end-from==86400L)"24:00" else fmt.format(Instant.ofEpochSecond(t).atZone(ZoneId.systemDefault()))
            p.textAlign=if(i==0)Paint.Align.LEFT else if(i==ticks)Paint.Align.RIGHT else Paint.Align.CENTER
            canvas.drawText(label,x(t),height-9*density,p)
        }
        p.color=accent;p.strokeWidth=2*density
        val shown=samples.filter{it.first in from..end}
        if(bar){
            val w=((right-left)/(if(days==1)24 else days)*.55f).coerceIn(2*density,22*density)
            for((t,v) in shown){val x=x(t);canvas.drawRoundRect(x,y(v),minOf(x+w,right),bottom,2*density,2*density,p)}
        }else{
            if(!scatter){
                for((a,b) in shown.zipWithNext()) {
                    // Never interpolate a long gap or synthesize a missing day's sample.
                    if(b.first-a.first<=1800) canvas.drawLine(x(a.first),y(a.second),x(b.first),y(b.second),p)
                }
            }
            for((t,v) in shown) canvas.drawCircle(x(t),y(v),2f*density,p)
        }
        selected?.let{(t,v)->p.color=fg;canvas.drawCircle(x(t),y(v),4*density,p)}
    }
    override fun onTouchEvent(event:MotionEvent):Boolean {
        if(event.action==MotionEvent.ACTION_DOWN||event.action==MotionEvent.ACTION_MOVE){
            val best=samples.minByOrNull{kotlin.math.abs(x(it.first)-event.x)}?:return false
            selected=best;onSelect?.invoke(best);invalidate();return true
        }
        if(event.action==MotionEvent.ACTION_UP){performClick();return true}
        return super.onTouchEvent(event)
    }
    override fun performClick():Boolean {super.performClick();return true}
}

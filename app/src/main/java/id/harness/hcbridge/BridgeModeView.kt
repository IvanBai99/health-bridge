package id.harness.hcbridge

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import java.text.DateFormat
import java.util.Date

/** Bridge-only home: contains no personal metric values or charts. */
class BridgeModeView(context: Context, private val callbacks: Callbacks) : ScrollView(context) {
    data class Callbacks(
        val onSync: () -> Unit,
        val onHistory: () -> Unit,
        val onSettings: () -> Unit,
        val onFull: () -> Unit,
        val onAutoSync: (Boolean) -> Unit,
        val onLogin: () -> Unit,
        val onPermissions: () -> Unit,
        val onOpenMiFitness: () -> Unit
    )

    private val t = AppLanguage::t
    private val page = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(20))
    }
    private fun textView(value: String, size: Float, bold: Boolean = false) = TextView(context).apply {
        text = value; textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun card(role: String): Pair<MaterialCardView, LinearLayout> {
        val contents = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
        }
        val card = MaterialCardView(context).apply {
            radius = context.dp(24).toFloat(); cardElevation = 0f; strokeWidth = 0
            setCardBackgroundColor(ColorStateList.valueOf(m3(role)))
            addView(contents)
        }
        page.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(14) })
        return card to contents
    }
    private fun button(value: String, action: () -> Unit) = MaterialButton(context).apply {
        text = value; isAllCaps = false; minimumHeight = context.dp(52)
        setOnClickListener { action() }
    }
    private val state = textView("—", 21f, true).apply { gravity = Gravity.CENTER }
    private val last = textView("—", 14f).apply { gravity = Gravity.CENTER }
    private val connection = textView(t("小米云 → Health Connect", "Xiaomi Cloud → Health Connect"), 19f, true).apply {
        gravity = Gravity.CENTER
    }
    private val issueBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val auto = MaterialSwitch(context).apply { text = t("自动同步", "Auto sync"); minHeight = context.dp(48) }
    private val interval = textView("", 14f)
    private var rendering = false
    private lateinit var syncButton:MaterialButton
    private var busy=false
    private var latest:Snapshot?=null
    private var renderedSignature:List<Any?>?=null
    private var hero: MaterialCardView
    init {
        isFillViewport = true;isVerticalScrollBarEnabled=false
        addView(page)
        val pair = card("colorPrimaryContainer")
        hero = pair.first
        pair.second.apply {
            val endpoints=LinearLayout(context).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
            fun endpoint(label:String,key:String,bg:Int):View=LinearLayout(context).apply{
                orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER
                val glyph=MetricGlyph(context,key,android.graphics.Color.WHITE).apply{
                    background=android.graphics.drawable.GradientDrawable().apply{
                        cornerRadius=context.dp(13).toFloat();setColor(bg)
                    }
                    setPadding(context.dp(8),context.dp(8),context.dp(8),context.dp(8))
                }
                addView(glyph,LinearLayout.LayoutParams(context.dp(42),context.dp(42)))
                addView(textView(label,12f,true).apply{gravity=Gravity.CENTER},LinearLayout.LayoutParams(-1,-2).apply{topMargin=context.dp(5)})
            }
            endpoints.addView(endpoint(t("小米云","Xiaomi Cloud"),"cloud",0xFFBE5B2F.toInt()),LinearLayout.LayoutParams(0,-2,1f))
            endpoints.addView(textView("→",24f,true).apply{gravity=Gravity.CENTER},LinearLayout.LayoutParams(context.dp(36),-2))
            endpoints.addView(endpoint("Health Connect","heart_rate",0xFF286D77.toInt()),LinearLayout.LayoutParams(0,-2,1f))
            addView(endpoints)
            addView(state, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(16) })
            addView(last, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(8) })
        }
        syncButton=button(t("立即同步", "Sync now"), callbacks.onSync).apply { isEnabled=false }
        page.addView(syncButton, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = context.dp(16)
        })
        page.addView(issueBox)
        card("colorSurfaceContainer").second.apply {
            addView(auto)
            addView(interval)
        }
        auto.setOnCheckedChangeListener { _, checked -> if (!rendering) callbacks.onAutoSync(checked) }
        val history=MaterialButton(context,null,com.google.android.material.R.attr.materialButtonOutlinedStyle).apply{
            text=t("历史导入  ›","History import  ›");isAllCaps=false;minimumHeight=context.dp(48)
            setOnClickListener{callbacks.onHistory()}
        }
        page.addView(history,LinearLayout.LayoutParams(-1,-2))
        page.addView(MaterialButton(context, null, android.R.attr.borderlessButtonStyle).apply {
            text = t("切换到完整模式", "Switch to full mode")
            isAllCaps = false
            setOnClickListener { callbacks.onFull() }
        })
    }

    fun setBusy(value:Boolean) {
        busy=value
        latest?.let{render(it)}
    }
    fun render(snapshot: Snapshot) {
        latest=snapshot
        val signature=listOf(snapshot.hasCreds,snapshot.hcOk,snapshot.missingPerms,snapshot.coreMissing,snapshot.status?.optString("state"),snapshot.status?.optLong("at_ts"),
            snapshot.fails,Prefs.autoSyncPaused(context),Prefs.interval(context),Prefs.upstreamStale(context),busy)
        if(signature==renderedSignature)return
        renderedSignature=signature
        rendering = true
        auto.isChecked = !Prefs.autoSyncPaused(context)
        rendering = false
        interval.text = if (auto.isChecked) t("约每 ${Prefs.interval(context)} 分钟", "About every ${Prefs.interval(context)} minutes")
            else t("自动同步已关闭", "Automatic sync is paused")
        interval.setTextColor(interval.m3("colorOnSurfaceVariant"))
        val status = snapshot.status
        val code = status?.optString("state").orEmpty()
        val stamp = status?.optLong("at_ts", 0L) ?: 0
        val ready = snapshot.hasCreds && snapshot.hcOk && snapshot.missingPerms == 0
        state.text = when {
            !snapshot.hasCreds || code == "no-account" || code == "auth-failed" -> t("需要登录", "Sign-in required")
            !snapshot.hcOk || snapshot.missingPerms > 0 -> t("需要授权", "Access required")
            busy -> t("正在同步…", "Syncing…")
            code == "net-wait" -> t("等待网络", "Waiting for network")
            snapshot.fails > 0 || code.startsWith("error") || code.endsWith("failed") -> t("同步需要处理", "Sync needs attention")
            code == "backfilling" -> t("正在导入历史", "Importing history")
            ready -> t("已连接", "Connected")
            else -> t("尚未连接", "Not connected")
        }
        hero.setCardBackgroundColor(ColorStateList.valueOf(hero.m3("colorPrimaryContainer")))
        listOf(state, connection, last).forEach { it.setTextColor(hero.m3("colorOnPrimaryContainer")) }
        last.text = when {
            stamp <= 0 -> t("尚未同步", "Not yet synced")
            code == "ok" -> t("上次同步：", "Last synced: ") + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(stamp * 1000))
            else -> t("最近状态：", "Last status: ") + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(stamp * 1000))
        }
        syncButton.isEnabled=!busy
        syncButton.setOnClickListener{
            when{!snapshot.hasCreds||code=="auth-failed"->callbacks.onLogin();!snapshot.hcOk||snapshot.coreMissing>0->callbacks.onPermissions();else->callbacks.onSync()}
        }
        syncButton.text=when{
            busy->t("正在同步…","Syncing…")
            !snapshot.hasCreds || code=="auth-failed"->t("连接小米账号","Connect Xiaomi")
            !snapshot.hcOk || snapshot.coreMissing>0->t("管理权限","Manage access")
            else->t("立即同步","Sync now")
        }
        issueBox.removeAllViews()
        fun issue(label: String, action: () -> Unit) {
            issueBox.addView(button(label, action), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(8) })
        }
        if (snapshot.hasCreds&&snapshot.hcOk&&snapshot.coreMissing==0&&snapshot.missingPerms>0) issue(t("管理 Health Connect 权限", "Manage Health Connect access"), callbacks.onPermissions)
        if (code == "net-wait" || snapshot.fails > 0 || code.startsWith("error"))
            issue(t("重试同步", "Retry sync"), callbacks.onSync)
        if (Prefs.upstreamStale(context).isNotEmpty()) issue(t("等待小米运动健康更新 · 打开应用", "Waiting for Mi Fitness · Open app"), callbacks.onOpenMiFitness)
    }
}

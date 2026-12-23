package id.harness.hcbridge

import android.content.Context
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.graphics.Typeface
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView

/** Guided setup; never requests credentials or grants permissions automatically. */
class InitialSetupView(context:Context,onLogin:()->Unit,onAccess:()->Unit,onContinue:()->Unit,onSkip:()->Unit):ScrollView(context) {
    private val t=AppLanguage::t
    private val body=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;setPadding(context.dp(24),context.dp(20),context.dp(24),context.dp(20))}
    private val loginLabel=TextView(context)
    private val accessLabel=TextView(context)
    private val next=MaterialButton(context)
    init{
        isFillViewport=true;addView(body)
        body.addView(TextView(context).apply{text=t("你的健康数据，轻松同步","Your health data, connected");textSize=27f;setTypeface(typeface,Typeface.BOLD);setTextColor(m3("colorOnSurface"))})
        body.addView(TextView(context).apply{text=t("将小米运动健康的支持数据同步到 Health Connect。保留手环原有配对。","Sync supported Xiaomi health records to Health Connect. Keep your wearable paired.");textSize=15f;setTextColor(m3("colorOnSurfaceVariant"));setPadding(0,context.dp(12),0,context.dp(20))})
        fun step(title:String,label:TextView,action:()->Unit){
            val card=MaterialCardView(context).apply{radius=context.dp(22).toFloat();strokeWidth=0;cardElevation=0f;setCardBackgroundColor(m3("colorSurfaceContainer"))}
            val col=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;setPadding(context.dp(16),context.dp(16),context.dp(16),context.dp(12))}
            col.addView(TextView(context).apply{text=title;textSize=18f;setTypeface(typeface,Typeface.BOLD);setTextColor(m3("colorOnSurface"))})
            label.textSize=13f;label.setTextColor(label.m3("colorOnSurfaceVariant"));col.addView(label)
            col.addView(MaterialButton(context,null,android.R.attr.borderlessButtonStyle).apply{text=t("继续","Continue");setOnClickListener{action()}})
            card.addView(col);body.addView(card,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=context.dp(12)})
        }
        step(t("1 连接小米账号","1 Connect Xiaomi"),loginLabel,onLogin)
        step(t("2 管理 Health Connect 权限","2 Allow Health Connect access"),accessLabel,onAccess)
        next.text=t("开始使用","Get started");next.minimumHeight=context.dp(52);next.setOnClickListener{onContinue()};body.addView(next)
        body.addView(MaterialButton(context,null,android.R.attr.borderlessButtonStyle).apply{text=t("稍后设置","Set up later");setOnClickListener{onSkip()}})
    }
    fun render(s:Snapshot){
        loginLabel.text=if(s.hasCreds)t("已连接","Connected")else t("选择扫码或官方账号登录","Choose QR or official account sign-in")
        accessLabel.text=when{!s.hcOk->t("需要可用的 Health Connect","Health Connect is required");s.coreMissing>0->t("尚未授予核心权限","Core access not granted");s.missingPerms>0->t("已连接；部分指标需额外权限","Connected; some metrics need additional access");else->t("已授权","Access granted")}
        next.text=when{!s.hasCreds->t("连接小米账号","Connect Xiaomi");!s.hcOk||s.coreMissing>0->t("管理权限","Manage access");else->t("开始使用","Get started")}
    }
}

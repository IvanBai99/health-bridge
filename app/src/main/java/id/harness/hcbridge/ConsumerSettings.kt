package id.harness.hcbridge

import android.app.DatePickerDialog
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.text.DateFormat
import java.util.Date

/** Consumer settings only; worker, permissions and credential ownership stay with the existing sync stack. */
class ConsumerSettings(
    private val activity: AppCompatActivity,
    private val onBrandTap: () -> Unit,
    private val onMode: () -> Unit,
    private val onTheme: () -> Unit,
    private val onLanguage: () -> Unit,
    private val onRefresh: () -> Unit,
    private val onOpenData: () -> Unit = {}
) {
    private val t = AppLanguage::t
    private val ui = SettingsUi(activity)
    private val content = ui.column(12)
    val root: ScrollView = ScrollView(activity).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled=false
        addView(content, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }
    private var page = "settings"
    private var snapshot: Snapshot? = null
    private var from = LocalDate.now().minusDays(6)
    private var to = LocalDate.now()
    private var rangeChoice = 0
    private var lastHistorySignature = ""
    private var lastRootSignature = ""

    init { show("settings") }

    fun render(s: Snapshot?) {
        snapshot = s
        if (page == "history") { renderHistoryProgress(); return }
        val signature = listOf(s?.hasCreds, s?.hcOk, s?.missingPerms, Prefs.autoSyncPaused(activity),
            Prefs.interval(activity), Prefs.preferXiaomiCloudSteps(activity), s?.status?.optString("state")).toString()
        if (signature != lastRootSignature) { lastRootSignature = signature; show(page, scrollToTop = false) }
    }

    fun openHistory() = show("history")
    fun back(): Boolean {
        if (page == "settings") return false
        show("settings"); return true
    }
    fun close() = Unit

    private fun show(target: String, scrollToTop: Boolean = true) {
        page = target
        content.removeAllViews()
        if (target != "settings") {
            content.addView(ui.button("‹  " + t("设置", "Settings"), false) { show("settings") })
        }
        when (target) {
            "account" -> accountPage()
            "schedule" -> schedulePage()
            "history" -> historyPage()
            "sources" -> sourcesPage()
            "appearance" -> appearancePage()
            "about" -> aboutPage()
            else -> settingsPage()
        }
        if (scrollToTop) root.post { root.scrollTo(0, 0) }
    }

    private fun add(v: View) { content.addView(v) }
    private fun connected() = snapshot?.hasCreds ?: false

    private fun brandCard(text: String, subtitle: String) {
        val body = ui.column(0)
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val logo = ImageView(activity).apply {
            id = R.id.settingsBrandIcon
            setImageResource(R.mipmap.ic_launcher)
            contentDescription = "Health Bridge"
            setOnClickListener { onBrandTap() }
        }
        row.addView(logo, LinearLayout.LayoutParams(activity.dp(42), activity.dp(42)))
        val labels = ui.column(0).apply { setPadding(activity.dp(14),0,0,0); addView(ui.title(text)); addView(ui.note(subtitle)) }
        row.addView(labels, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        body.addView(row)
        add(ui.card(body, true, 12))
    }

    private fun settingsPage() {
        brandCard(if (connected()) t("已连接", "Connected") else t("连接小米账号", "Connect Xiaomi account"),
            "Health Bridge")
        add(ui.group(
            ui.row(t("小米账号", "Xiaomi account"), if (connected()) t("已登录", "Signed in") else t("未登录", "Not signed in"),"account") { show("account") },
            ui.row(t("管理 Health Connect 权限", "Manage Health Connect permissions"),
                if (snapshot?.hcOk == false) t("需要设置", "Setup needed") else null,"shield") { activity.startActivity(Intent(activity, FixActivity::class.java)) }
        ))
        add(ui.group(
            ui.toggleRow(t("自动同步", "Auto sync"), !Prefs.autoSyncPaused(activity), "sync") { enabled ->
                Prefs.setAutoSyncPaused(activity, !enabled); SyncWorker.schedule(activity); onRefresh()
            },
            ui.row(t("同步间隔", "Sync schedule"), intervalLabel(),"clock") { show("schedule") }
        ))
        add(ui.group(
            ui.row(t("历史导入", "History import"),icon="history") { openHistory() },
            ui.row(t("数据来源", "Data sources"), if (Prefs.preferXiaomiCloudSteps(activity)) t("小米云优先", "Xiaomi cloud preferred") else t("补充缺失", "Fill missing"),"source") { show("sources") }
        ))
        add(ui.group(
            ui.row(t("界面模式", "App mode"),icon="mode") { onMode() },
            ui.row(t("外观", "Appearance"),icon="appearance") { show("appearance") },
            ui.row(t("语言", "Language"), if (AppLanguage.english) "English" else "简体中文","language") { onLanguage() }
        ))
        add(ui.group(ui.row(t("关于与隐私", "About and privacy"),icon="about") { show("about") }))
    }

    private fun accountPage() {
        add(ui.title(t("小米账号", "Xiaomi account"), true))
        brandCard(if (connected()) t("已登录", "Signed in") else t("未登录", "Not signed in"),
            t("将小米健康数据同步到 Health Connect", "Sync Xiaomi health data to Health Connect"))
        add(ui.button(if (connected()) t("重新登录", "Sign in again") else t("登录小米账号", "Sign in to Xiaomi")) {
            activity.startActivity(Intent(activity, LoginActivity::class.java))
        })
        add(ui.note(t("支持扫码和小米官方账号网页登录。凭据保存在本机加密存储中。", "Use QR sign-in or the official Xiaomi account page. Credentials are stored encrypted on your device.")))
        add(ui.group(ui.row(t("管理权限", "Manage permissions")) { activity.startActivity(Intent(activity, FixActivity::class.java)) }))
        // Sign-in remains recoverable without modifying the existing pairing or Health Connect data.
        if (connected()) add(ui.button(t("退出账号", "Sign out"), false) {
            MaterialAlertDialogBuilder(activity).setTitle(t("退出账号？", "Sign out?"))
                .setMessage(t("仅清除本应用登录会话并暂停自动同步。已写入的健康数据及手环配对将保留。", "Clear this app's login session and pause auto sync. Existing health records and band pairing stay intact."))
                .setNegativeButton(t("取消", "Cancel"), null)
                .setPositiveButton(t("退出", "Sign out")) { _, _ ->
                    runCatching {
                        XiaomiCredentials.clear(activity)
                        Prefs.setAutoSyncPaused(activity, true)
                        SyncWorker.schedule(activity)
                        val manager = androidx.work.WorkManager.getInstance(activity)
                        for (name in listOf("hc-sync-now", "hc-weight-import", "hc-sleep-extras")) manager.cancelUniqueWork(name)
                        SyncWorker.pauseHistory(activity)
                        snapshot = null
                        show("account")
                        onRefresh()
                    }.onFailure { activity.toast(t("退出失败，请重试", "Sign-out failed. Try again.")) }
                }.show()
        })
    }

    private fun intervalLabel() = t("每 ${Prefs.interval(activity)} 分钟", "Every ${Prefs.interval(activity)} min")

    private fun schedulePage() {
        add(ui.title(t("同步间隔", "Sync schedule"), true))
        add(ui.card(ui.toggle(t("自动同步", "Automatic sync"), !Prefs.autoSyncPaused(activity)) { enabled ->
            Prefs.setAutoSyncPaused(activity, !enabled); SyncWorker.schedule(activity); onRefresh()
        }, true))
        add(ui.note(t("同步频率", "Sync frequency")))
        val radios = android.widget.RadioGroup(activity).apply { orientation = LinearLayout.VERTICAL }
        val options = listOf(15, 30, 60, 120)
        var selected = Prefs.interval(activity)
        options.forEachIndexed { index, minutes ->
            radios.addView(com.google.android.material.radiobutton.MaterialRadioButton(activity).apply {
                id = View.generateViewId()
                text = t("$minutes 分钟", "$minutes minutes")
                isChecked = selected == minutes
                minimumHeight = activity.dp(48)
                setOnClickListener { selected = options[index] }
            })
        }
        add(ui.card(radios))
        add(ui.note(t("Android 省电或网络限制可能让同步稍晚执行。", "Android may delay scheduled sync because of battery or network limits.")))
        add(ui.button(t("保存", "Save")) {
            Prefs.setInterval(activity, selected); SyncWorker.schedule(activity); onRefresh(); show("settings")
        })
    }

    private fun historyPage() {
        add(ui.title(t("历史导入", "History import"), true))
        val plan = HistoryBackfillStore.load(activity)
        val state = plan?.status?.name.orEmpty()
        val running = state == "RUNNING"
        if (plan != null) {
            val status = when (state) {
                "RUNNING" -> t("正在导入或等待执行", "Importing or queued")
                "PAUSED" -> t("已暂停", "Import paused")
                "FAILED" -> t("尚未完成，可继续", "Import incomplete")
                "COMPLETE" -> t("日期处理完成", "Import complete")
                else -> t("待同步", "Pending")
            }
            val body = ui.column(0)
            body.addView(ui.title(status))
            body.addView(ui.title(t("${plan.doneDays}/${plan.totalDays} 天", "${plan.doneDays} of ${plan.totalDays} days"), true))
            body.addView(ui.note("${plan.startDate} – ${plan.endInclusive}"))
            body.addView(LinearProgressIndicator(activity).apply {
                setProgressCompat((100L * plan.doneDays / plan.totalDays.coerceAtLeast(1)).toInt().coerceIn(0,100), false)
            }, LinearLayout.LayoutParams(MATCH_PARENT, activity.dp(12)).apply { topMargin = activity.dp(12); bottomMargin = activity.dp(12) })
            if (state == "FAILED") body.addView(ui.note(historyError(plan.errorReason)))
            if (plan.missingHeartDates.isNotEmpty() || plan.missingSleepDates.isNotEmpty()) {
                body.addView(ui.note(t("部分日期未收到心率或睡眠数据。", "Some dates had no received heart rate or sleep samples.")))
                body.addView(ui.button(t("查看日期", "View dates"), false) {
                    val heart = plan.missingHeartDates.sorted().joinToString("\n")
                    val sleep = plan.missingSleepDates.sorted().joinToString("\n")
                    MaterialAlertDialogBuilder(activity).setTitle(t("未收到的样本", "Missing samples"))
                        .setMessage(t("心率：\n$heart\n\n睡眠：\n$sleep\n\n未收到数据不代表手环没有记录。", "Heart rate:\n$heart\n\nSleep:\n$sleep\n\nMissing samples do not prove the band has no records."))
                        .setPositiveButton(t("关闭","Close"), null).show()
                })
            }
            if (running) body.addView(ui.button(t("暂停", "Pause"), false) {
                runCatching { SyncWorker.pauseHistory(activity) }.onFailure { activity.toast(t("暂停失败", "Pause failed")) }
                renderHistoryProgress()
            })
            if (state in setOf("PAUSED", "FAILED")) body.addView(ui.button(t("继续导入", "Resume import")) {
                runCatching { HistoryBackfillStore.resume(activity); SyncWorker.runHistory(activity) }
                    .onFailure { activity.toast(t("暂时无法继续", "Could not resume")) }
                renderHistoryProgress()
            })
            if (state == "COMPLETE") body.addView(ui.button(t("查看数据", "View data"), false) { onOpenData() })
            add(ui.card(body, true))
        }
        if (!running) {
            add(ui.note(t("选择导入日期。不会删除已有健康记录。", "Choose dates to import. Existing health records are kept.")))
            val group = android.widget.RadioGroup(activity).apply { orientation = LinearLayout.VERTICAL }
            listOf(t("最近 90 天", "Last 90 days"), t("最近 365 天", "Last 365 days"), t("自定义日期", "Custom range")).forEachIndexed { index, label ->
                group.addView(com.google.android.material.radiobutton.MaterialRadioButton(activity).apply {
                    id = View.generateViewId(); text = label; minimumHeight = activity.dp(48)
                    isChecked = rangeChoice == index
                    setOnClickListener {
                        rangeChoice = index
                        if(index != 2) { to = LocalDate.now(); from = to.minusDays(if(index == 0) 89 else 364) }
                        show("history", false)
                    }
                })
            }
            add(ui.card(group))
            if (rangeChoice == 2) {
                add(ui.button(t("开始日期：$from", "Start: $from"), false) { pickDate(true) })
                add(ui.button(t("结束日期：$to", "End: $to"), false) { pickDate(false) })
            }
            add(ui.button(t("开始导入", "Start import")) {
                if (rangeChoice != 2) { to = LocalDate.now(); from = to.minusDays(if(rangeChoice == 0) 89 else 364) }
                startHistory()
            })
        }
        lastHistorySignature = plan.toString()
    }

    fun renderHistoryProgress() {
        if (page != "history") return
        if (HistoryBackfillStore.load(activity).toString() != lastHistorySignature) show("history", false)
    }

    private fun pickDate(start: Boolean) {
        val date = if (start) from else to
        DatePickerDialog(activity, { _, year, month, day ->
            val chosen = LocalDate.of(year, month + 1, day)
            if (start) from = chosen else to = chosen
            show("history", false)
        }, date.year, date.monthValue - 1, date.dayOfMonth).apply {
            datePicker.maxDate = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1
        }.show()
    }

    private fun startHistory() {
        if (ChronoUnit.DAYS.between(from, to) !in 0L..364L || to.isAfter(LocalDate.now())) {
            activity.toast(t("请选择 1–365 天的有效日期", "Choose a valid 1–365 day range")); return
        }
        val existing = HistoryBackfillStore.load(activity)
        if (existing?.status?.name == "RUNNING") { activity.toast(t("已有导入任务", "An import is running")); return }
        fun start(replace: Boolean) {
            runCatching { HistoryBackfillStore.start(activity, from, to, replace = replace); SyncWorker.runHistory(activity) }
                .onFailure { activity.toast(t("无法开始导入，请重试", "Could not start import. Try again.")) }
            renderHistoryProgress()
        }
        if (existing?.status?.name in setOf("PAUSED", "FAILED")) {
            MaterialAlertDialogBuilder(activity).setTitle(t("开始新任务？", "Start a new import?"))
                .setMessage(t("替换未完成的导入计划，不会删除已写入的记录。", "Replace the unfinished plan, not existing health records."))
                .setNegativeButton(t("取消", "Cancel"), null)
                .setPositiveButton(t("开始", "Start")) { _, _ -> start(true) }.show()
        } else start(false)
    }

    private fun historyError(reason: String) = when(reason) {
        "auth" -> t("请先重新登录小米账号。", "Sign in to Xiaomi again first.")
        "network" -> t("请检查网络连接。", "Check the network connection.")
        "permission" -> t("请检查 Health Connect 权限。", "Check Health Connect permissions.")
        else -> t("部分数据未处理，可以继续。", "Some data is not processed. You can resume.")
    }

    private fun sourcesPage() {
        add(ui.title(t("数据来源", "Data sources"), true))
        add(ui.note(t("选择步数和距离的同步策略。", "Choose how to sync steps and distance.")))
        val preferred = Prefs.preferXiaomiCloudSteps(activity)
        listOf(false, true).forEach { p ->
            val body = ui.column(0)
            body.addView(com.google.android.material.radiobutton.MaterialRadioButton(activity).apply {
                isChecked = preferred == p
                text = if (p) t("优先小米云", "Prefer Xiaomi cloud") else t("仅补充缺失数据（推荐）", "Fill missing data (recommended)")
                minimumHeight = activity.dp(48)
                setOnClickListener { Prefs.setPreferXiaomiCloudSteps(activity, p); show("sources"); onRefresh() }
            })
            body.addView(ui.note(if(p) t("允许与其他来源共存；小米运动健康已有时段仍保留。请在 Health Connect 调整优先级。", "Allow overlap with other sources; existing Mi Fitness intervals are protected. Set your priority in Health Connect.") else t("只补充其他来源未覆盖的时段。", "Fill times not already covered by other sources.")))
            add(ui.card(body, preferred == p))
        }
        add(ui.note(t("不会删除其他来源的数据。原始记录可能重叠。", "Other sources' data is never deleted; raw records may overlap.")))
        add(ui.button(t("打开 Health Connect", "Open Health Connect")) { openHealthConnect() })
    }

    private fun openHealthConnect() {
        val opened = runCatching { activity.startActivity(Intent("android.health.connect.action.HEALTH_HOME_SETTINGS")); true }.getOrDefault(false)
        if (!opened) {
            val fallback = runCatching { activity.startActivity(Intent("androidx.health.ACTION_HEALTH_CONNECT_SETTINGS")); true }.getOrDefault(false)
            if (!fallback) activity.toast(t("在系统设置中打开 Health Connect → 数据来源和优先级", "Open Health Connect in system settings → Data sources and priority"))
        }
    }

    private fun appearancePage() {
        add(ui.title(t("外观和语言","Appearance"), true))
        add(ui.group(ui.row(t("明暗主题", "Light and dark theme"), t("跟随系统为默认","System by default")) { onTheme() },
            ui.row(t("语言", "Language"), if(AppLanguage.english) "English" else "简体中文") { onLanguage() }))
    }

    private fun aboutPage() {
        add(ui.title(t("关于与隐私", "About and privacy"), true))
        brandCard("Health Bridge", t("版本 ${BuildConfig.VERSION_NAME}", "Version ${BuildConfig.VERSION_NAME}"))
        add(ui.group(
            ui.row(t("隐私说明", "Privacy")) {
                MaterialAlertDialogBuilder(activity).setTitle(t("隐私说明", "Privacy"))
                    .setMessage(t("应用从小米官方云服务读取你有权访问的健康数据，并写入本机 Health Connect。无需额外服务器。登录会话加密存储，应用不提供远程管理或公开数据共享。", "The app reads authorized health data from official Xiaomi cloud services and writes it to Health Connect on this device. No additional server is needed. Sign-in sessions are encrypted; remote administration and public data sharing are not provided."))
                    .setPositiveButton(t("关闭", "Close"), null).show()
            },
            ui.row(t("原项目", "Original project"), "OhiyoX") { openUrl("https://github.com/OhiyoX/xiaomi-health-connect-bridge") },
            ui.row(t("开源许可证", "Open-source license"), "MIT · © 2026 OhiyoX") { openUrl("https://github.com/IvanBai99/health-bridge/blob/main/LICENSE") },
            ui.row("GitHub", t("查看源码与更新", "Source and updates")) { openUrl("https://github.com/IvanBai99/health-bridge") }
        ))
    }

    private fun openUrl(url: String) {
        runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { activity.toast(t("无法打开链接", "Could not open link")) }
    }
}

/** Shared compact settings components; colors resolve from the current Material theme. */
private class SettingsUi(private val c: AppCompatActivity) {
    private fun dp(n: Int) = c.dp(n)
    fun column(padding: Int = 20) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
    }
    fun title(value: String, large: Boolean = false) = TextView(c).apply {
        text = value
        setTextAppearance(if (large) com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall else com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
        setTextColor(m3("colorOnSurface"))
        setPadding(0, dp(6), 0, dp(6))
    }
    fun note(value: String) = TextView(c).apply {
        text = value
        setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
        setTextColor(m3("colorOnSurfaceVariant"))
        setPadding(0, dp(4), 0, dp(8))
    }
    fun card(body: View, highlighted: Boolean = false, padding:Int=12): MaterialCardView = MaterialCardView(c).apply {
        radius = dp(18).toFloat()
        cardElevation = 0f
        strokeWidth = 0
        // Neutral surface containers avoid strong dynamic-color fills on dark themes.
        setCardBackgroundColor(if(highlighted)ConsumerPalette.forMetric(this,"steps").background else m3("colorSurfaceContainer"))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) }
        val box = column(padding)
        box.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(box)
    }
    fun row(label: String, sub: String? = null, icon:String?=null, action: () -> Unit): View = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(54)
        isClickable = true; isFocusable = true
        setOnClickListener { action() }
        val attrs = c.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        foreground = attrs.getDrawable(0)
        attrs.recycle()
        if(icon!=null)addView(MetricGlyph(c,icon,ConsumerPalette.forMetric(this,"steps").accent),
            LinearLayout.LayoutParams(dp(24),dp(24)).apply{marginEnd=dp(12)})
        val labels=column(0).apply{
            setPadding(0,dp(5),dp(5),dp(5))
            addView(TextView(c).apply{text=label;textSize=15f;setTextColor(m3("colorOnSurface"))})
            if(sub!=null)addView(TextView(c).apply{
                text=sub;textSize=12f;setTextColor(m3("colorOnSurfaceVariant"))
            })
        }
        addView(labels, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(TextView(c).apply { text = "›"; textSize = 24f; setTextColor(m3("colorOnSurfaceVariant")); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    }
    fun group(vararg rows: View) = card(column(0).apply {
        rows.forEachIndexed { index, view ->
            if (index > 0) addView(View(c).apply { setBackgroundColor(m3("colorOutlineVariant")) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply{marginStart=dp(36)})
            addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    },padding=8)
    fun toggleRow(label:String,value:Boolean,icon:String,change:(Boolean)->Unit)=LinearLayout(c).apply{
        orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
        addView(MetricGlyph(c,icon,ConsumerPalette.forMetric(this,"steps").accent),
            LinearLayout.LayoutParams(dp(24),dp(24)).apply{marginEnd=dp(12)})
        addView(toggle(label,value,change),LinearLayout.LayoutParams(0,WRAP_CONTENT,1f))
    }
    fun button(label: String, primary: Boolean = true, action: () -> Unit) = MaterialButton(c).apply {
        text = label; isAllCaps = false; minimumHeight = dp(48); cornerRadius = dp(22)
        if (!primary) {
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(m3("colorSecondaryContainer")))
            setTextColor(m3("colorOnSecondaryContainer"))
        }
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(6) }
        setOnClickListener { action() }
    }
    fun toggle(label: String, value: Boolean, change: (Boolean) -> Unit) = MaterialSwitch(c).apply {
        text = label; textSize = 15f; isChecked = value; minimumHeight = dp(54)
        setTextColor(m3("colorOnSurface"))
        setOnCheckedChangeListener { _, enabled -> change(enabled) }
    }
}

/** Simple metric sync status. Aggregated body extras remain grouped because worker report is aggregate. */
class ConsumerSyncPanel(private val activity: AppCompatActivity, private val onRefresh: () -> Unit) {
    private val ui = SettingsUi(activity)
    private val content = ui.column(0)
    private val t = AppLanguage::t
    val root: View = content
    fun render(s: Snapshot?) {
        content.removeAllViews()
        val report = s?.status
        val body = ui.column(0)
        body.addView(ui.title(t("指标同步", "Metric sync")))
        val state = report?.optString("state").orEmpty()
        val label = ConsumerSyncCopy.overall(state, s?.hasCreds == true, s?.hcOk != false, s?.missingPerms ?: 0)
        body.addView(ui.title(t(label.first, label.second)))
        val at = report?.optLong("at_ts", 0L) ?: 0
        if (at > 0) body.addView(ui.note(t("最近一次尝试：", "Last attempt: ") + formatTs(at)))
        body.addView(ui.button(t("立即同步", "Sync now")) {
            SyncWorker.runNow(activity); activity.toast(t("已排队", "Queued")); onRefresh()
        })
        val metrics = report?.optJSONObject("metrics")
        MetricSyncUi.labels.forEach { (key, title) ->
            val metric = metrics?.optJSONObject(key)
            val status = ConsumerSyncCopy.metric(metric?.optString("state").orEmpty(), metric?.optString("reason").orEmpty())
            val observed = metric?.optLong("observed_ts", 0L) ?: 0L
            val row = ui.column(0).apply {
                addView(ui.title(title))
                addView(ui.note(t(status.first, status.second) +
                    if (observed > 0) "\n" + t("最新云端样本：", "Latest cloud sample: ") + formatTs(observed) else ""))
                if (key == "body_extras") addView(ui.note(t("基础代谢、骨量、去脂体重、体水分、身高（合并报告）", "BMR, bone mass, lean mass, body water, height (grouped report)")))
            }
            body.addView(ui.card(row))
        }
        content.addView(body)
    }
    private fun formatTs(epochSeconds: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        .format(Date(epochSeconds * 1000L))
}

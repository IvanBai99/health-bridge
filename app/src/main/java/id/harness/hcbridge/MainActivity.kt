package id.harness.hcbridge

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import id.harness.hcbridge.auth.McpConfig
import id.harness.hcbridge.logic.BodyMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancel
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 单 Activity 外壳：底栏切换三个视图（概览 / 数据 / 设置），不重建窗口。
 * 详情仍是二级 Activity（带返回）。
 */
class MainActivity : AppCompatActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** 迁移提示的视图引用（`bindSettings` 之后才有效；`onResume` 用它刷新）。 */
    private var mcpAuthNotice: TextView? = null
    private var mcpNoticeBar: View? = null
    private var snap: Snapshot? = null
    private lateinit var container: FrameLayout
    private lateinit var nav: NavigationBarView
    private lateinit var topBar: com.google.android.material.appbar.MaterialToolbar

    private lateinit var overview: View
    private lateinit var data: View
    private lateinit var settings: View
    private var current = R.id.nav_overview
    private var paneMetric = "heart_rate"

    // 概览
    private lateinit var statusChip: Chip
    private lateinit var spark: HrSparkView
    private lateinit var sparkCaption: TextView
    private lateinit var needsBox: LinearLayout
    private lateinit var todaySteps: TextView
    private lateinit var todaySleep: TextView
    private lateinit var todayHr: TextView
    private lateinit var syncLine: TextView

    // 数据
    private lateinit var dataSub: TextView

    // 设置
    private lateinit var intervalGroup: ChipGroup
    private lateinit var tokenInput: TextInputEditText
    private lateinit var remoteState: TextView
    private var historyFrom = LocalDate.now().minusDays(6)
    private var historyTo = LocalDate.now()
    private var historyRefreshJob: Job? = null
    private val debugTapGate = id.harness.hcbridge.logic.FiveTapGate()
    private var debugExportBusy = false
    private var pendingDebugReport: DebugExport.Report? = null
    private val createDebugDocument = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val report = pendingDebugReport
        pendingDebugReport = null
        if (uri != null && report != null) scope.launch {
            try {
                DebugExport.saveToUri(this@MainActivity, uri, report)
                toast(AppLanguage.t("脱敏日志已保存", "Sanitized log saved"))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                toast(AppLanguage.t("日志保存失败", "Could not save log"))
            } finally { debugExportBusy = false }
        } else debugExportBusy = false
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        AppLanguage.restore(newBase)
        super.attachBaseContext(AppLanguage.localizedContext(newBase))
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        applySystemBarAppearance()
        setContentView(R.layout.activity_shell)
        container = findViewById(R.id.container)
        nav = findViewById(R.id.nav)
        topBar = findViewById(R.id.topBar)

        overview = layoutInflater.inflate(R.layout.view_overview, container, false)
        data = layoutInflater.inflate(R.layout.view_data, container, false)
        settings = layoutInflater.inflate(R.layout.view_settings, container, false)
        for (v in listOf(overview, data, settings)) {
            container.addView(v, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            v.visibility = View.GONE
        }
        bindOverview()
        bindData()
        bindSettings()
        SyncWorker.runHistory(this)

        topBar.inflateMenu(R.menu.top_actions)
        topBar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_refresh) {
                SyncWorker.runNow(this@MainActivity)
                toast(AppLanguage.t("已排队同步", "Sync queued"))
                scope.launch { load(deep = current != R.id.nav_overview) }
                true
            } else false
        }

        nav.setOnItemSelectedListener { item ->
            show(item.itemId)
            true
        }
        show(R.id.nav_overview)

    }

    private fun show(id: Int) {
        if (id != R.id.nav_settings) debugTapGate.reset()
        current = id
        topBar.title = when (id) {
            R.id.nav_data -> AppLanguage.t("数据", "Data")
            R.id.nav_settings -> AppLanguage.t("设置", "Settings")
            else -> AppLanguage.t("健康概览", "Health overview")
        }
        overview.visibility = if (id == R.id.nav_overview) View.VISIBLE else View.GONE
        data.visibility = if (id == R.id.nav_data) View.VISIBLE else View.GONE
        settings.visibility = if (id == R.id.nav_settings) View.VISIBLE else View.GONE
        // 立刻用已有快照铺一次（切 tab 不再等查询）
        snap?.let { renderFor(id, it) }
        scope.launch { load(deep = id != R.id.nav_overview) }
    }

    override fun onResume() {
        super.onResume()
        scope.launch { load(deep = current != R.id.nav_overview) }
        // Progress is read from the app-local plan only while Settings is visible.
        historyRefreshJob?.cancel()
        historyRefreshJob = scope.launch {
            while (true) {
                delay(2000)
                if (current == R.id.nav_settings) renderHistoryProgress()
            }
        }
        // local-only: no MCP migration prompts
    }

    override fun onPause() {
        historyRefreshJob?.cancel()
        historyRefreshJob = null
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------------- 概览

    private fun bindOverview() {
        statusChip = overview.findViewById(R.id.statusChip)
        spark = overview.findViewById(R.id.spark)
        sparkCaption = overview.findViewById(R.id.sparkCaption)
        needsBox = overview.findViewById(R.id.needsBox)
        todaySteps = overview.findViewById(R.id.todaySteps)
        todaySleep = overview.findViewById(R.id.todaySleep)
        todayHr = overview.findViewById(R.id.todayHr)
        syncLine = overview.findViewById(R.id.syncLine)

        overview.findViewById<View>(R.id.cardSpark).setOnClickListener {
            startActivity(Intent(this, MetricDetailActivity::class.java).putExtra("metric", "heart_rate"))
        }
        overview.findViewById<View>(R.id.cardToday).setOnClickListener { nav.selectedItemId = R.id.nav_data }
        overview.findViewById<View>(R.id.btnSync).setOnClickListener {
            SyncWorker.runNow(this); toast(AppLanguage.t("已排队同步", "Sync queued")); scope.launch { load() }
        }
        val center = overview.findViewById<View>(R.id.metricSyncCenter)
        overview.findViewById<MaterialButton>(R.id.btnMetricSyncCenter).setOnClickListener { btn ->
            val expanded = center.visibility != View.VISIBLE
            center.visibility = if (expanded) View.VISIBLE else View.GONE
            (btn as MaterialButton).text = if (expanded) AppLanguage.t("收起指标同步中心", "Hide metric sync") else AppLanguage.t("查看各指标同步情况", "View metric sync")
            if (expanded) scope.launch { load() }
        }
        overview.findViewById<View>(R.id.btnRefreshMetricStatus).setOnClickListener {
            scope.launch { load() }
        }

    }

    private fun need(msg: String, action: String? = null, act: (() -> Unit)? = null) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        row.addView(TextView(this).apply {
            text = msg
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (action != null && act != null) {
            row.addView(MaterialButton(this, null, android.R.attr.borderlessButtonStyle).apply {
                text = action
                textSize = 13f
                isAllCaps = false
                setOnClickListener { act() }
            })
        }
        needsBox.addView(row)
    }

    private fun renderOverview(s: Snapshot) {
        val observed = s.status?.optLong("observed_hr_ts", 0L) ?: 0L
        val statusAt = s.status?.optLong("at_ts", 0L) ?: 0L
        val state = s.status?.optString("state").orEmpty()
        val lagMin = if (observed > 0 && s.lastWriteTs > 0) (observed - s.lastWriteTs) / 60 else 0

        needsBox.removeAllViews()
        var issues = 0
        if (!s.hcOk) { issues++; need(AppLanguage.t("Health Connect 不可用", "Health Connect unavailable")) }
        if (s.missingPerms > 0) {
            issues++
            need(AppLanguage.t("HC 权限缺 ${s.missingPerms} 项", "${s.missingPerms} Health Connect permissions missing"), AppLanguage.t("恢复", "Restore")) { startActivity(Intent(this, FixActivity::class.java)) }
        }
        // 副机从自建服务拉数据，不需要小米账号
        if (!s.hasCreds && Prefs.role(this) == "primary") {
            issues++
            need(AppLanguage.t("小米账号未配置", "Xiaomi account not configured"), AppLanguage.t("登录", "Sign in")) { startActivity(Intent(this, LoginActivity::class.java)) }
        }
        if (lagMin > 30) {
            issues++
            need(AppLanguage.t("本机落后云端 $lagMin 分钟", "Device is $lagMin minutes behind cloud"), AppLanguage.t("同步", "Sync")) { SyncWorker.runNow(this); toast(AppLanguage.t("已排队同步", "Sync queued")) }
        }
        // 上游（小米运动健康）自己没同步：桥已经催过但数据还没到 —— 给人一个一键唤醒
        val upStale = Prefs.upstreamStale(this)
        if (upStale.isNotEmpty()) {
            issues++
            need(AppLanguage.t("小米云记录未更新（${AppLanguage.metricText(id.harness.hcbridge.logic.UpstreamFreshness.labels(upStale))}）", "Xiaomi cloud data not updated (${AppLanguage.metricText(id.harness.hcbridge.logic.UpstreamFreshness.labels(upStale))})"), AppLanguage.t("唤醒", "Wake")) {
                SyncWorker.runKick(this)
                toast(AppLanguage.t("已请求小米运动健康同步，稍后自动重试", "Requested Mi Fitness sync; retrying later"))
            }
        }
        if (s.fails > 0 || state.startsWith("error") || state == "auth-failed") {
            issues++
            need(AppLanguage.t("最近任务未完成，可查看设置中的运行日志", "Last task incomplete; check logs in Settings"), AppLanguage.t("日志", "Logs")) { nav.selectedItemId = R.id.nav_settings }
        }
        if (issues == 0) {
            needsBox.addView(TextView(this).apply {
                text = AppLanguage.t("当前没有待处理的同步问题", "No pending sync issues")
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(color(com.google.android.material.R.attr.colorOnSurfaceVariant))
                setPadding(0, dp(4), 0, 0)
            })
        }

        statusChip.text = when {
            issues > 0 -> AppLanguage.t("$issues 项待处理", "$issues pending issues")
            state == "net-wait" -> AppLanguage.t("等待网络", "Waiting for network")
            statusAt <= 0 -> AppLanguage.t("尚未同步", "Not yet synced")
            observed <= 0 -> AppLanguage.t("等待新数据", "Waiting for new data")
            else -> AppLanguage.t("已执行同步", "Sync completed")
        }
        val bg = if (issues == 0) com.google.android.material.R.attr.colorPrimaryContainer
        else com.google.android.material.R.attr.colorErrorContainer
        val fg = if (issues == 0) com.google.android.material.R.attr.colorOnPrimaryContainer
        else com.google.android.material.R.attr.colorOnErrorContainer
        statusChip.chipBackgroundColor = android.content.res.ColorStateList.valueOf(statusChip.color(bg))
        statusChip.setTextColor(statusChip.color(fg))

        spark.setData(s.hr, spark.m3("colorPrimary"))
        spark.setTooltipColors(resources.getColor(R.color.md_inverse_surface, theme))
        val ovTip = overview.findViewById<TextView>(R.id.ovTip)
        styleTooltip(ovTip, MetricStyle.onContainer(overview, "heart_rate"), MetricStyle.container(overview, "heart_rate"))
        spark.onSelect = { t ->
            ovTip.text = t
            ovTip.visibility = if (t == null) View.INVISIBLE else View.VISIBLE
        }
        spark.visibility = if (s.hr.size >= 2) View.VISIBLE else View.GONE
        val latest = s.hr.lastOrNull()
        overview.findViewById<TextView>(R.id.heroHr).text =
            latest?.let { "${it.second} bpm" } ?: "—"
        sparkCaption.text = latest?.let { AppLanguage.t("本机最新样本 ${ts(it.first)} · ${s.hr.size} 条", "Latest local sample ${ts(it.first)} · ${s.hr.size} records") }
            ?: AppLanguage.t("本机尚无近 24 小时心率记录", "No local heart rate in past 24 hours")

        todaySteps.text = if (s.steps > 0) "%,d".format(s.steps) else "—"
        todaySleep.text = hhmm(s.sleepMin)
        todayHr.text = s.hrAvg?.toString() ?: "—"

        // 状态时间是最近一次状态落盘，不等于最新心率测量，也不以零差距暗示实时同步。
        syncLine.text = buildString {
            append(AppLanguage.t("最近状态  ${ts(statusAt)}", "Last status  ${ts(statusAt)}"))
            append(AppLanguage.t("\n云端本轮心率  ${if (observed > 0) ts(observed) else AppLanguage.t("未报告", "Not reported")}", "\nCloud heart rate  ${if (observed > 0) ts(observed) else AppLanguage.t("未报告", "Not reported")}"))
            append(AppLanguage.t("\n已写入心率  ${ts(s.lastWriteTs)}", "\nWritten heart rate  ${ts(s.lastWriteTs)}"))
            val duration = s.status?.optLong("duration_ms", -1L) ?: -1L
            if (duration >= 0) append(AppLanguage.t("\n本轮运行  ${"%.1f".format(duration / 1000.0)} 秒", "\nRun time  ${"%.1f".format(duration / 1000.0)} sec"))
            if (s.fails > 0) append(AppLanguage.t("\n近期失败 ${s.fails} 次", "\nRecent failures ${s.fails}"))
        }

        renderMetricSyncCenter(s.status)
    }

    private fun renderMetricSyncCenter(status: org.json.JSONObject?) {
        // Do not allocate metric views while the report is collapsed.
        if (overview.findViewById<View>(R.id.metricSyncCenter).visibility != View.VISIBLE) return
        val metrics = status?.optJSONObject("metrics")
        val note = overview.findViewById<TextView>(R.id.metricSyncNote)
        note.text = if (metrics == null) AppLanguage.t("暂无逐指标报告。完整同步后点击刷新报告。", "No metric report yet. Refresh after a full sync.")
            else AppLanguage.t("最近任务 ${ts(status?.optLong("at_ts", 0L) ?: 0L)}\n拉取为云端样本或记录数，写入/覆盖为本轮成功提交的 HC 记录，并非净新增；未报告不表示没有数据。", "Last task ${ts(status?.optLong("at_ts", 0L) ?: 0L)}\nFetched counts cloud samples; writes include upserts, not just new records. Not reported does not mean no data.")
        val rows = overview.findViewById<LinearLayout>(R.id.metricSyncRows)
        rows.removeAllViews()
        for ((key, label) in MetricSyncUi.labels) {
            val metric = metrics?.optJSONObject(key)
            val state = metric?.optString("state").orEmpty()
            val body = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(10), 0, dp(10))
            }
            val title = TextView(this).apply {
                text = "$label  ·  ${MetricSyncUi.stateLabel(state)}"
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall)
                setTextColor(when (state) {
                    "updated" -> spark.m3("colorPrimary")
                    "error" -> spark.m3("colorError")
                    else -> color(com.google.android.material.R.attr.colorOnSurface)
                })
            }
            val detail = TextView(this).apply {
                text = MetricSyncUi.rowText(metric)
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
                setTextColor(color(com.google.android.material.R.attr.colorOnSurfaceVariant))
                setPadding(0, dp(4), 0, 0)
                setLineSpacing(dp(2).toFloat(), 1f)
            }
            body.addView(title)
            body.addView(detail)
            rows.addView(View(this).apply { setBackgroundColor(color(com.google.android.material.R.attr.colorOutlineVariant)) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
            rows.addView(body)
        }
    }

    // ------------------------------------------------------------- 数据

    private fun metricKeyOf(tipId: Int) = when (tipId) {
        R.id.hrTip -> "heart_rate"
        R.id.spo2Tip -> "spo2"
        R.id.sleepTip -> "sleep"
        else -> "steps"
    }

    private fun bindData() {
        dataSub = data.findViewById(R.id.dataSub)
        // 卡片打 tag（供拖拽排序读取顺序）。用**资源键 tag**，别用 View.tag——它会被别的用途覆盖。
        for ((k, id) in cardIds) data.findViewById<View>(id)?.setTag(R.id.tag_reorder_key, k)
        applyCardOrder()
        (data.findViewById<View>(R.id.cardsBox) as? ReorderLinearLayout)?.onOrderChanged = { order ->
            if (order.size == cardIds.size) {
                Prefs.setCardOrder(this, order)
                AppLog.log(this, "ui", "卡片顺序 → ${order.joinToString(",")}")
            }
        }
        // 点图表区域也能进详情（图表消费触摸，之前点在图上没反应）
        data.findViewById<View>(R.id.hrChart)?.setOnClickListener { open("heart_rate") }
        data.findViewById<View>(R.id.spo2Chart)?.setOnClickListener { open("spo2") }
        data.findViewById<View>(R.id.sleepChart)?.setOnClickListener { open("sleep") }
        data.findViewById<View>(R.id.stepsChart)?.setOnClickListener { open("steps") }
        data.findViewById<View>(R.id.bodyChart)?.setOnClickListener { open("body") }

        data.findViewById<View>(R.id.cardHr).setOnClickListener { open("heart_rate") }
        data.findViewById<View>(R.id.cardSleep).setOnClickListener { open("sleep") }
        data.findViewById<View>(R.id.cardSpo2).setOnClickListener { open("spo2") }
        data.findViewById<View>(R.id.cardSteps).setOnClickListener { open("steps") }
        data.findViewById<View>(R.id.cardBody).setOnClickListener { open("body") }
    }

    private fun open(metric: String) {
        val pane = data.findViewById<View>(R.id.detailPane)
        if (pane != null) {                       // 平板：list-detail，就地渲染
            paneMetric = metric
            snap?.let { MetricDetailBinder.render(this, pane, metric, it) }
        } else {
            startActivity(Intent(this, MetricDetailActivity::class.java).putExtra("metric", metric))
        }
    }



    /** 用官方容器角色区分四类指标（role 配对，不自造色值）。 */
    private fun tintCard(cardId: Int, textIds: List<Int>, metric: String) {
        val card = data.findViewById<com.google.android.material.card.MaterialCardView>(cardId)
        val bg = MetricStyle.container(card, metric)
        val fg = MetricStyle.onContainer(card, metric)
        card.setCardBackgroundColor(bg)
        for (id in textIds) data.findViewById<TextView>(id).setTextColor(fg)
    }

    private val cardIds = mapOf(
        "steps" to R.id.cardSteps, "hr" to R.id.cardHr,
        "spo2" to R.id.cardSpo2, "sleep" to R.id.cardSleep,
        "body" to R.id.cardBody,
    )
    private val cardNames = mapOf(
        "steps" to AppLanguage.t("步数", "Steps"), "hr" to AppLanguage.t("心率", "Heart rate"), "spo2" to AppLanguage.t("血氧", "Blood oxygen"),
        "sleep" to AppLanguage.t("睡眠", "Sleep"), "body" to AppLanguage.t("体成分", "Body composition")
    )

    /** 按 Prefs 里的顺序重排四张卡（长按可调）。 */
    private fun applyCardOrder() {
        val box = data.findViewById<LinearLayout>(R.id.cardsBox) ?: return
        val views = cardIds.mapNotNull { (k, id) -> data.findViewById<View>(id)?.let { k to it } }.toMap()
        box.removeAllViews()
        for (k in Prefs.cardOrder(this)) views[k]?.let { box.addView(it) }
    }


    private fun renderData(s: Snapshot) {
        dataSub.text = if (s.missingPerms > 0) AppLanguage.t("缺 ${s.missingPerms} 项 HC 权限 · 去设置→恢复权限", "${s.missingPerms} HC permissions missing · Settings → Restore permissions")
        else AppLanguage.t("本机 Health Connect · 近 30 天心率 ${s.hcRecords} 条", "Local Health Connect · ${s.hcRecords} heart rate records in 30 days")

        data.findViewById<TextView>(R.id.hrValue).text =
            AppLanguage.t("心率 ", "Heart rate ") + (s.hr.lastOrNull()?.second?.let { "$it bpm" } ?: "—")
        data.findViewById<TextView>(R.id.hrSub).text =
            if (s.hrAvg != null) AppLanguage.t("今日均 ${s.hrAvg} · 低 ${s.hrMin ?: "—"} / 高 ${s.hrMax ?: "—"} · 近 24h ${s.hr.size} 采样", "Today avg ${s.hrAvg} · min ${s.hrMin ?: "—"} / max ${s.hrMax ?: "—"} · ${s.hr.size} samples in 24h")
            else AppLanguage.t("近 24h ${s.hr.size} 采样", "${s.hr.size} samples in 24h")

        data.findViewById<TextView>(R.id.sleepValue).text = AppLanguage.t("睡眠 ", "Sleep ") + hhmm(s.sleepMin)
        val stageLine = s.nightStages?.takeIf { it.hasData }?.let { st ->
            " · " + st.rows.joinToString(" ") { "${it.name}${it.minutes}m" }
        } ?: ""
        data.findViewById<TextView>(R.id.sleepSub).text =
            if (s.sleepWeek.isNotEmpty())
                AppLanguage.t("${s.sleepWakeDate.takeLast(5)} ${if (s.sleepMeasured) "实际睡眠" else "会话时长"} · 近 ${s.sleepWeek.map { it.label }.distinct().size} 晚$stageLine", "${s.sleepWakeDate.takeLast(5)} ${if (s.sleepMeasured) "asleep" else "session duration"} · ${s.sleepWeek.map { it.label }.distinct().size} nights$stageLine")
            else AppLanguage.t("近 7 天无记录", "No records in 7 days")

        val spo2Last = s.spo2.lastOrNull()
        data.findViewById<TextView>(R.id.spo2Value).text =
            AppLanguage.t("血氧 ", "Blood oxygen ") + (spo2Last?.let { "%.0f%%".format(it) } ?: "—")
        data.findViewById<TextView>(R.id.spo2Sub).text =
            if (s.spo2.isEmpty()) AppLanguage.t("近 24h 无样本", "No samples in 24h")
            else {
                val sorted = s.spo2.sorted()
                val base = sorted[sorted.size / 2]
                val dips = s.spo2.count { it <= base - 3.0 }
                AppLanguage.t("${s.spo2LatestAt.takeLast(8).take(5)} · 近 24h ${s.spo2.size} 样本 · 最低 ${"%.0f".format(s.spo2.min())}% · 掉点 $dips", "${s.spo2LatestAt.takeLast(8).take(5)} · ${s.spo2.size} samples in 24h · min ${"%.0f".format(s.spo2.min())}% · dips $dips")
            }

        data.findViewById<TextView>(R.id.stepsValue).text =
            AppLanguage.t("步数 ", "Steps ") + if (s.steps > 0) "%,d".format(s.steps) else "—"
        data.findViewById<View>(R.id.detailPane)?.let { pane ->
            MetricDetailBinder.render(this, pane, paneMetric, s)
        }

        data.findViewById<TextView>(R.id.stepsSub).text =
            if (s.steps > 0) AppLanguage.t("今日 · %.1f km · 活动 %.0f kcal", "Today · %.1f km · active %.0f kcal").format(s.distanceKm, s.activeKcal) else AppLanguage.t("今日暂无数据", "No data today")


        val latest = s.bodyLatest
        data.findViewById<TextView>(R.id.bodyValue).text =
            AppLanguage.t("体成分 ", "Body composition ") + (latest?.let { "%.1f kg".format(it.kg) } ?: "—")
        data.findViewById<TextView>(R.id.bodySub).text = when {
            latest == null -> AppLanguage.t("暂无体成分记录", "No body composition records")
            else -> AppLanguage.metricText(BodyMath.summaryLine(latest)) + AppLanguage.t(" · ${s.bodySeries.size} 天记录", " · ${s.bodySeries.size} days recorded")
        }
        val bodyChart = data.findViewById<BodyTrendView>(R.id.bodyChart)
        bodyChart.setData(s.bodySeries, MetricStyle.accent(bodyChart, "body"))
        bodyChart.visibility = if (s.bodySeries.size >= 2) View.VISIBLE else View.GONE
        bodyChart.contentDescription = if (latest == null) AppLanguage.t("体成分趋势，暂无数据", "Body composition trend, no data")
        else AppLanguage.t("体成分趋势，${s.bodySeries.size} 次测量，最新 %.1f 公斤（${latest.day}）", "Body composition trend, ${s.bodySeries.size} measurements, latest %.1f kg (${latest.day})").format(latest.kg)

        tintCard(R.id.cardHr, listOf(R.id.hrValue, R.id.hrSub), "heart_rate")
        tintCard(R.id.cardBody, listOf(R.id.bodyValue, R.id.bodySub), "body")
        tintCard(R.id.cardSleep, listOf(R.id.sleepValue, R.id.sleepSub), "sleep")
        tintCard(R.id.cardSpo2, listOf(R.id.spo2Value, R.id.spo2Sub), "spo2")
        tintCard(R.id.cardSteps, listOf(R.id.stepsValue, R.id.stepsSub), "steps")

        // 四种指标各用各的可视化
        val hrChart = data.findViewById<HrSparkView>(R.id.hrChart)
        hrChart.setData(s.hr, hrChart.m3("colorOnPrimaryContainer"))
        val sleepChart = data.findViewById<SleepBarsView>(R.id.sleepChart)
        sleepChart.setData(s.sleepWeek, sleepChart.m3("colorOnTertiaryContainer"))
        val spo2Chart = data.findViewById<Spo2RangeView>(R.id.spo2Chart)
        spo2Chart.setData(s.spo2, MetricStyle.accent(spo2Chart, "spo2"))
        val stepsChart = data.findViewById<StepsRingView>(R.id.stepsChart)
        stepsChart.setData(s.steps, Snapshot.STEP_GOAL, stepsChart.m3("colorOnSurface"))

        // 触摸选中值 → 卡片顶部的 M3 tooltip（4dp 圆角、inverseSurface 底）
        fun wireTip(v: android.view.View, tipId: Int) {
            val tip = data.findViewById<TextView>(tipId)
            // tooltip 配色跟随所在卡片：底 = 卡片 on-color，字 = 卡片 container color
            styleTooltip(
                tip,
                MetricStyle.onContainer(tip, metricKeyOf(tipId)),
                MetricStyle.container(tip, metricKeyOf(tipId)),
            )
            when (v) {
                is HrSparkView -> v.onSelect = { t -> tip.text = t; tip.visibility = if (t == null) View.INVISIBLE else View.VISIBLE }
                is Spo2RangeView -> v.onSelect = { t -> tip.text = t; tip.visibility = if (t == null) View.INVISIBLE else View.VISIBLE }
                is SleepBarsView -> v.onSelect = { t -> tip.text = t; tip.visibility = if (t == null) View.INVISIBLE else View.VISIBLE }
            }
        }
        wireTip(hrChart, R.id.hrTip)
        val bodyTip = data.findViewById<TextView>(R.id.bodyTip)
        styleTooltip(bodyTip, MetricStyle.onContainer(bodyTip, "body"), MetricStyle.container(bodyTip, "body"))
        bodyChart.onSelect = { t -> bodyTip.text = t; bodyTip.visibility = if (t == null) View.INVISIBLE else View.VISIBLE }
        wireTip(spo2Chart, R.id.spo2Tip)
        wireTip(sleepChart, R.id.sleepTip)

        // 无数据时不显示空图表（避免大片空白）
        hrChart.visibility = if (s.hr.size >= 2) View.VISIBLE else View.GONE
        spo2Chart.visibility = if (s.spo2.isNotEmpty()) View.VISIBLE else View.GONE
        sleepChart.visibility = if (s.sleepWeek.isNotEmpty()) View.VISIBLE else View.GONE

        // 无障碍：图表给文本替代（M3 数据可视化要求"给出图表想表达什么"）
        hrChart.contentDescription = if (s.hr.isEmpty()) AppLanguage.t("24 小时心率趋势，暂无数据", "24-hour heart rate trend, no data")
            else AppLanguage.t("24 小时心率趋势，最新 ${s.hr.last().second} bpm，共 ${s.hr.size} 个采样", "24-hour heart rate trend, latest ${s.hr.last().second} bpm, ${s.hr.size} samples")
        spo2Chart.contentDescription = if (s.spo2.isEmpty()) AppLanguage.t("24 小时血氧，暂无数据", "24-hour blood oxygen, no data")
            else AppLanguage.t("24 小时血氧，最低 ${"%.0f".format(s.spo2.min())}%，基线 90%", "24-hour blood oxygen, min ${"%.0f".format(s.spo2.min())}%, baseline 90%")
        sleepChart.contentDescription = if (s.sleepWeek.isEmpty()) AppLanguage.t("近 7 晚睡眠，暂无数据", "Sleep in past 7 nights, no data")
            else AppLanguage.t("近 7 晚睡眠，最近一晚 ${(s.sleepMin / 60).toInt()} 小时 ${(s.sleepMin % 60).toInt()} 分", "Sleep in past 7 nights, last night ${(s.sleepMin / 60).toInt()}h ${(s.sleepMin % 60).toInt()}m")
        stepsChart.contentDescription = AppLanguage.t("今日步数 ${"%,d".format(s.steps)}，目标 ${"%,d".format(Snapshot.STEP_GOAL)}", "Today's steps ${"%,d".format(s.steps)}, goal ${"%,d".format(Snapshot.STEP_GOAL)}")

        // 图表文字/浮层用 M3 角色色（labelSmall + surfaceContainerHighest + onSurface）
        val label = hrChart.m3("colorOnPrimaryContainer")
        val tipBg = hrChart.m3("colorOnPrimaryContainer")   // 与图线同色系
        sleepChart.setLabelColors(sleepChart.m3("colorOnTertiaryContainer"), sleepChart.m3("colorOnTertiaryContainer"))
        hrChart.setTooltipColors(tipBg)
        hrChart.setAxisColor(hrChart.m3("colorOnPrimaryContainer"))
        spo2Chart.setTooltipColors(spo2Chart.m3("colorOnSecondaryContainer"))
        spo2Chart.setWarnColor(spo2Chart.m3("colorError"))
        spo2Chart.setLabelColor(MetricStyle.label(spo2Chart, "spo2"))   // 与点阵同色，保证在卡底上可读
    }

    // ------------------------------------------------------------- 设置

    private fun bindSettings() {
        settings.findViewById<MaterialButton>(R.id.btnAppLanguage).apply {
            text = AppLanguage.t("语言：简体中文", "Language: English")
            setOnClickListener {
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle(AppLanguage.t("选择语言", "Choose language"))
                    .setSingleChoiceItems(arrayOf("简体中文", "English"), if (AppLanguage.english) 1 else 0) { dialog, which ->
                        if ((which == 1) != AppLanguage.english) {
                            AppLanguage.select(this@MainActivity, which == 1)
                            recreate()
                        }
                        dialog.dismiss()
                    }
                    .setNegativeButton(AppLanguage.t("取消", "Cancel"), null)
                    .show()
            }
        }

        intervalGroup = settings.findViewById(R.id.intervalGroup)
        tokenInput = settings.findViewById(R.id.tokenInput)
        remoteState = settings.findViewById(R.id.remoteState)

        settings.findViewById<TextInputEditText>(R.id.urlInput).setText(Prefs.remoteUrl(this))
        settings.findViewById<MaterialButton>(R.id.btnHeroSync).setOnClickListener {
            SyncWorker.runNow(this)
            toast(AppLanguage.t("已开始同步", "Sync started"))
            settings.postDelayed({ renderSettingsStatus() }, 800)
        }
        settings.findViewById<View>(R.id.diagHeader).setOnClickListener {
            val body = settings.findViewById<View>(R.id.diagBody)
            val open = body.visibility != View.VISIBLE
            body.visibility = if (open) View.VISIBLE else View.GONE
            settings.findViewById<TextView>(R.id.diagChevron).text = if (open) AppLanguage.t("收起", "Collapse") else AppLanguage.t("展开", "Expand")
        }
        tokenInput.setText(Prefs.remoteToken(this) ?: "")
        val about = BuildInfo.aboutText(this)
        settings.findViewById<TextView>(R.id.about).text = about
        AppLog.log(this, "ui", "关于：" + about.replace("\n", " | "))

        val roleGroup = settings.findViewById<ChipGroup>(R.id.roleGroup)
        for ((id, label) in listOf("primary" to AppLanguage.t("主设备（手机）", "Primary device (phone)"), "secondary" to AppLanguage.t("副设备（平板/镜像）", "Secondary device (tablet/mirror)"))) {
            roleGroup.addView(Chip(this).apply {
                text = label
                isCheckable = true
                chipCornerRadius = 20f * resources.displayMetrics.density
                isChecked = Prefs.role(this@MainActivity) == id
                setOnClickListener {
                    Prefs.setRole(this@MainActivity, id)
                    AppLog.log(this@MainActivity, "ui", "设备角色 → $id")
                    SyncWorker.runNow(this@MainActivity)
                    settings.findViewById<TextView>(R.id.roleHint).text =
                        if (id == "secondary") AppLanguage.t("平板：从服务端拉取全量，写入本机 HC。", "Tablet: fetch from server and write local HC.")
                        else AppLanguage.t("手机：从小米云取数，写入本机 HC。", "Phone: fetch Xiaomi cloud and write local HC.")
                    toast(if (id == "secondary") AppLanguage.t("副设备：将只从服务端拉取", "Secondary: fetch only") else AppLanguage.t("主设备：从小米云取数", "Primary: fetch Xiaomi cloud"))
                }
            })
        }

        for (m in listOf(15, 30, 60, 120)) {
            intervalGroup.addView(Chip(this).apply {
                text = AppLanguage.t("$m 分钟", "$m min")
                isCheckable = true
                chipCornerRadius = 20f * resources.displayMetrics.density
                isChecked = Prefs.interval(this@MainActivity) == m
                setOnClickListener {
                    Prefs.setInterval(this@MainActivity, m)
                    SyncWorker.schedule(this@MainActivity)
                    AppLog.log(this@MainActivity, "ui", "同步间隔 → $m 分钟")
                    renderAutoSchedule(SyncStatus.read(this@MainActivity))
                    toast(AppLanguage.t("已设为每 $m 分钟", "Set to every $m minutes"))
                }
            })
        }

        settings.findViewById<MaterialSwitch>(R.id.switchAutoSync).apply {
            isChecked = !Prefs.autoSyncPaused(this@MainActivity)
            setOnCheckedChangeListener { _, enabled ->
                Prefs.setAutoSyncPaused(this@MainActivity, !enabled)
                SyncWorker.schedule(this@MainActivity)
                renderAutoSchedule(SyncStatus.read(this@MainActivity))
                toast(if (enabled) AppLanguage.t("自动同步已恢复", "Automatic sync resumed") else AppLanguage.t("自动同步已暂停，仍可手动同步", "Automatic sync paused; manual sync remains available"))
            }
        }
        settings.findViewById<MaterialButton>(R.id.btnBackfill90).setOnClickListener { backfill(90) }
        settings.findViewById<MaterialButton>(R.id.btnBackfill365).setOnClickListener { backfill(365) }
        settings.findViewById<MaterialButton>(R.id.btnHistoryStartDate).setOnClickListener { pickHistoryDate(true) }
        settings.findViewById<MaterialButton>(R.id.btnHistoryEndDate).setOnClickListener { pickHistoryDate(false) }
        settings.findViewById<MaterialButton>(R.id.btnStartHistory).setOnClickListener { requestHistoryRange() }
        settings.findViewById<MaterialButton>(R.id.btnPauseHistory).setOnClickListener {
            runCatching { SyncWorker.pauseHistory(this) }.onFailure { toast(AppLanguage.t("暂停失败，请重试", "Pause failed; try again")) }
            renderHistoryProgress()
        }
        settings.findViewById<MaterialButton>(R.id.btnResumeHistory).setOnClickListener {
            runCatching {
                HistoryBackfillStore.resume(this)
                SyncWorker.runHistory(this)
            }.onFailure { toast(AppLanguage.t("暂时无法继续回补，请重试", "Could not resume backfill; try again")) }
            renderHistoryProgress()
        }
        settings.findViewById<MaterialButton>(R.id.btnHistoryRefresh).setOnClickListener { renderHistoryProgress() }
        renderHistoryDates()
        settings.findViewById<View>(R.id.settingsBrandIcon).setOnClickListener {
            if (debugTapGate.tap(android.os.SystemClock.elapsedRealtime()) && !debugExportBusy) {
                debugExportBusy = true
                scope.launch {
                    try {
                        val report = DebugExport.prepare(this@MainActivity)
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                            val path = DebugExport.saveToDownloads(this@MainActivity, report)
                            toast(AppLanguage.t("脱敏日志已保存：$path", "Sanitized log saved: $path"))
                            debugExportBusy = false
                        } else {
                            pendingDebugReport = report
                            createDebugDocument.launch(report.name)
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        debugExportBusy = false
                        throw e
                    } catch (_: Exception) {
                        debugExportBusy = false
                        toast(AppLanguage.t("日志导出失败，请重试", "Export failed; try again"))
                    }
                }
            }
        }
        settings.findViewById<MaterialButton>(R.id.btnLocalDiagnostic).setOnClickListener { btn ->
            btn.isEnabled = false
            scope.launch {
                try {
                    val report = withContext(Dispatchers.IO) { LocalDiagnostics.collect(this@MainActivity) }
                    if (!isFinishing && !isDestroyed) {
                        MaterialAlertDialogBuilder(this@MainActivity)
                            .setTitle(AppLanguage.t("本机诊断报告 · 已脱敏", "Local diagnostic report · sanitized"))
                            .setMessage(report)
                            .setPositiveButton(AppLanguage.t("关闭", "Close"), null)
                            .show()
                    }
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    toast(AppLanguage.t("暂时无法生成诊断报告，请重试", "Could not create report; try again"))
                } finally {
                    btn.isEnabled = true
                }
            }
        }
        settings.findViewById<MaterialButton>(R.id.btnFix).setOnClickListener {
            startActivity(Intent(this, FixActivity::class.java))
        }
        settings.findViewById<MaterialButton>(R.id.btnLogin).setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java))
        }
        settings.findViewById<MaterialButton>(R.id.btnClearLog).setOnClickListener {
            AppLog.clear(this); renderSettings()
        }

        settings.findViewById<MaterialSwitch>(R.id.switchPreferCloudSteps).apply {
            isChecked = Prefs.preferXiaomiCloudSteps(this@MainActivity)
            setOnCheckedChangeListener { _, on ->
                Prefs.setPreferXiaomiCloudSteps(this@MainActivity, on)
                renderStepsConflict(SyncStatus.read(this@MainActivity))
                toast(if (on) AppLanguage.t("已开启；请在 Health Connect 中设置优先级", "Enabled; set priority in Health Connect")
                    else AppLanguage.t("已恢复保守补缺；既有记录不自动删除", "Conservative mode restored; existing records are retained"))
            }
        }

        settings.findViewById<MaterialSwitch>(R.id.switchDyn).apply {
            isChecked = Prefs.dynColorOn(this@MainActivity)
            setOnCheckedChangeListener { _, on ->
                Prefs.setDynColorOn(this@MainActivity, on)
                AppLog.log(this@MainActivity, "ui", "跟随系统配色 → $on")
                toast(if (on) AppLanguage.t("已开启，重启 app 生效", "Enabled; restart to apply") else AppLanguage.t("已关闭，重启 app 生效", "Disabled; restart to apply"))
            }
        }
        settings.findViewById<MaterialSwitch>(R.id.switchAllowShot).apply {
            visibility = View.GONE
            isChecked = Prefs.adminAllowScreenshot(this@MainActivity)
            setOnCheckedChangeListener { _, on ->
                Prefs.setAdminAllowScreenshot(this@MainActivity, on)
                AppLog.log(this@MainActivity, "ui", "管理页截屏 → $on")
                toast(if (on) AppLanguage.t("已允许截屏；重新打开管理页生效", "Screenshots enabled; reopen admin page") else AppLanguage.t("已恢复防截屏", "Screenshot protection restored"))
            }
        }


    }

    /**
     * 打开 MCP 管理页（0.9.0 起默认是共享前端 `McpWebAdminActivity`）。
     *
     * 选路（`web` / `native`）在 [AdminEntry] 里，读一次 `settings.adminUiMode`；
     * 原生页只是隐藏回退，没有设置界面。
     */
    private fun openMcpAdmin() = AdminEntry.open(this)

    /**
     * 默认鉴权迁移提示（计划 Task 9）：MCP 从「无鉴权」改成「默认要 Bearer」，
     * 老装机的本机客户端升级后会 401。这里只**提示** —— 不自动打开回环豁免。
     *
     * 显示条件在 [McpConfig.shouldShowMigrationNotice]（纯 JVM、有单测）：
     * 没提示过 **且** 还没配成「两个开关都关掉」的完整豁免。
     */
    private fun bindAuthMigrationNotice() {
        mcpAuthNotice = settings.findViewById(R.id.mcpAuthNotice)
        mcpNoticeBar = settings.findViewById(R.id.mcpNoticeBar)
        renderMigrationNotice()
        settings.findViewById<MaterialButton>(R.id.btnMcpNoticeAdmin).setOnClickListener { openMcpAdmin() }
        settings.findViewById<MaterialButton>(R.id.btnMcpNoticeDismiss).setOnClickListener {
            scope.launch {
                withContext(Dispatchers.IO) {
                    runCatching { McpConfig(Store.of(this@MainActivity)).migrationNoticeSeen = true }
                }
                renderMigrationNotice()
            }
            toast(AppLanguage.t("以后随时可以在「MCP 管理」里改鉴权与静态 key", "MCP authentication can be changed later"))
        }
    }

    /**
     * 刷新迁移提示。**不在主线程开库**：`McpConfig` 要读 `mcp.db` 的 settings，
     * 冷启动时那是第一次打开数据库（I/O）。读失败（库坏/没权限）按"不提示"处理，
     * 不能让设置页因为一条提示崩掉。
     *
     * `onResume` 也会调：从「MCP 管理」配完回来，提示要立刻消失（不留过期状态）。
     */
    private fun renderMigrationNotice() {
        val notice: TextView = mcpAuthNotice ?: return
        val bar: View = mcpNoticeBar ?: return
        scope.launch {
            val show = withContext(Dispatchers.IO) {
                runCatching { McpConfig(Store.of(this@MainActivity)).shouldShowMigrationNotice() }
                    .getOrDefault(false)
            }
            notice.visibility = if (show) View.VISIBLE else View.GONE
            bar.visibility = if (show) View.VISIBLE else View.GONE
        }
    }

    /** 切回设置页时重读远端配置：广播/文件导入的 token 不该等 Activity 重建才显示（不覆盖正在输入的内容）。 */
    private fun refreshRemoteInputs() {
        settings.findViewById<TextInputEditText>(R.id.urlInput)?.takeIf { !it.isFocused }
            ?.setText(Prefs.remoteUrl(this))
        tokenInput.takeIf { !it.isFocused }?.setText(Prefs.remoteToken(this) ?: "")
    }

    private fun renderSettingsStatus() {
        val status = SyncStatus.read(this)
        val fails = status?.optInt("fails", 0) ?: Prefs.fails(this)
        val state = status?.optString("state", "") ?: ""
        val at = status?.optString("at", "")?.take(16) ?: "—"
        val bad = fails > 0 || state.startsWith("error") || state in setOf("fail", "auth-failed", "no-account")
        val stale = Prefs.upstreamStale(this).isNotEmpty()
        val warn = state in setOf("net-wait", "net_wait", "ok-no-new", "no_new") || stale
        settings.findViewById<TextView>(R.id.settingsStatus).text =
            when { bad -> AppLanguage.t("需处理", "Action needed"); warn -> AppLanguage.t("留意", "Attention"); else -> AppLanguage.t("正常", "Normal") }
        settings.findViewById<TextView>(R.id.settingsTitle).text =
            when { bad -> AppLanguage.t("同步需处理", "Sync needs attention"); stale -> AppLanguage.t("等待小米云更新", "Waiting for Xiaomi cloud update"); state.startsWith("net") -> AppLanguage.t("等待网络", "Waiting for network"); warn -> AppLanguage.t("暂无新样本", "No new samples"); at == "—" -> AppLanguage.t("尚未同步", "Not yet synced"); else -> AppLanguage.t("任务状态正常", "Task status normal") }
        settings.findViewById<TextView>(R.id.settingsSummary).text =
            AppLanguage.t("最近状态 $at · 连续失败 $fails 次", "Last status $at · $fails consecutive failures")

        val mcpOn = Prefs.mcpEnabled(this) && McpService.RUNNING
        settings.findViewById<TextView>(R.id.mcpStatus).text =
            if (mcpOn) AppLanguage.t("已开启", "Enabled") else AppLanguage.t("已关闭", "Disabled")
        settings.findViewById<TextView>(R.id.mcpEndpoint).text =
            if (mcpOn) AppLanguage.t("127.0.0.1:8765 · 需要 Bearer", "127.0.0.1:8765 · Bearer required") else AppLanguage.t("打开后本机客户端可连接", "Local clients can connect when enabled")
    }

    private fun renderStepsConflict(status: org.json.JSONObject?) {
        val preferred = Prefs.preferXiaomiCloudSteps(this)
        val metric = status?.optJSONObject("metrics")?.optJSONObject("steps")
        settings.findViewById<TextView>(R.id.stepsConflictSummary).text =
            AppLanguage.t("当前模式：${if (preferred) AppLanguage.t("小米云优先", "Xiaomi cloud preferred") else AppLanguage.t("保守补缺", "Conservative")}\n${MetricSyncUi.stepsReport(metric)}", "Current mode: ${if (preferred) AppLanguage.t("小米云优先", "Xiaomi cloud preferred") else AppLanguage.t("保守补缺", "Conservative")}\n${MetricSyncUi.stepsReport(metric)}")
    }

    private fun renderSettings() {
        refreshRemoteInputs()
        renderSettingsStatus()
        val localStatus = SyncStatus.read(this)
        renderStepsConflict(localStatus)
        renderAutoSchedule(localStatus)
        renderHistoryProgress()
        settings.findViewById<TextView>(R.id.historyBody).text = SyncHistory.all(this).take(5).joinToString("\n") {
            AppLanguage.t("${it.optString("at").take(16)}  ${it.optString("result")}  ${it.optInt("samples")} 采样", "${it.optString("at").take(16)}  ${it.optString("result")}  ${it.optInt("samples")} samples")
        }.ifBlank { AppLanguage.t("（还没有记录）", "(No records yet)") }
        settings.findViewById<TextView>(R.id.logBody).text =
            AppLog.tail(this, 20).joinToString("\n").ifBlank { AppLanguage.t("（暂无日志）", "(No logs yet)") }
    }

    private suspend fun checkRemote() {
        remoteState.text = AppLanguage.t("检查中…", "Checking…")
        val tok = Prefs.remoteToken(this)
        android.util.Log.i("HCBridge", "remote token len=${tok?.length ?: 0} url=${Prefs.remoteUrl(this)}")
        val r = withContext(Dispatchers.IO) {
            Remote.check(Prefs.remoteUrl(this@MainActivity), Prefs.remoteToken(this@MainActivity))
        }
        remoteState.text = when {
            !r.reachable -> AppLanguage.t("不可达 · ${r.note}", "Unreachable · ${r.note}")
            r.tools > 0 -> AppLanguage.t("可达 · ${r.ms} ms · ${r.tools} 个工具", "Reachable · ${r.ms} ms · ${r.tools} tools")
            else -> AppLanguage.t("可达 · ${r.ms} ms · ${r.note}", "Reachable · ${r.ms} ms · ${r.note}")
        }
    }

    private fun renderAutoSchedule(status: org.json.JSONObject?) {
        val interval = Prefs.interval(this)
        val estimated = status?.optLong("next_auto_sync_earliest_ts", 0L) ?: 0L
        val paused = Prefs.autoSyncPaused(this)
        settings.findViewById<TextView>(R.id.autoSyncEstimate).text = if (paused) {
            AppLanguage.t("后台自动任务已暂停。手动同步与历史回补不受影响。", "Automatic background jobs paused. Manual sync and backfill still available.")
        } else buildString {
            append(AppLanguage.t("计划约每 $interval 分钟尝试一次。", "Scheduled approximately every $interval minutes."))
            if (estimated > System.currentTimeMillis() / 1000L && status?.optBoolean("auto_sync_paused", false) != true)
                append(AppLanguage.t("\n上轮报告估算的最早时间：${ts(estimated)}", "\nEarliest estimate: ${ts(estimated)}"))
            else append(AppLanguage.t("\n等待系统调度。", "\nWaiting for system scheduling."))
            append(AppLanguage.t("\n可能因网络、系统省电和后台限制而延后，并非精确闹钟。", "\nNetwork, battery and background limits may delay execution."))
        }
    }

    private fun renderHistoryDates() {
        settings.findViewById<MaterialButton>(R.id.btnHistoryStartDate).text = historyFrom.toString()
        settings.findViewById<MaterialButton>(R.id.btnHistoryEndDate).text = historyTo.toString()
    }

    private fun pickHistoryDate(start: Boolean) {
        val initial = if (start) historyFrom else historyTo
        android.app.DatePickerDialog(this, { _, y, m, d ->
            val selected = LocalDate.of(y, m + 1, d)
            if (start) historyFrom = selected else historyTo = selected
            renderHistoryDates()
        }, initial.year, initial.monthValue - 1, initial.dayOfMonth).apply {
            datePicker.maxDate = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault())
                .toInstant().toEpochMilli() - 1
        }.show()
    }

    private fun requestHistoryRange() {
        val days = ChronoUnit.DAYS.between(historyFrom, historyTo) + 1L
        if (days !in 1L..365L || historyTo.isAfter(LocalDate.now())) {
            toast(AppLanguage.t("请选择有效的过去日期区间（含首尾共 1–365 天）", "Select a valid date range (1–365 days inclusive)"))
            return
        }
        val existing = HistoryBackfillStore.load(this)
        if (existing?.status?.name == "RUNNING") {
            toast(AppLanguage.t("已有历史回补任务，先暂停或等待完成", "A backfill is active. Pause or wait for completion."))
            return
        }
        fun start(replace: Boolean) {
            try {
                HistoryBackfillStore.start(this, historyFrom, historyTo, replace = replace)
                SyncWorker.runHistory(this)
                renderHistoryProgress()
                toast(AppLanguage.t("历史回补已排队", "Backfill queued"))
            } catch (_: Exception) {
                toast(AppLanguage.t("无法创建历史任务，请检查日期或先继续旧任务", "Could not create backfill; check dates or resume existing task"))
            }
        }
        if (existing?.status?.name in setOf("PAUSED", "FAILED")) {
            MaterialAlertDialogBuilder(this)
                .setTitle(AppLanguage.t("开始新的历史回补？", "Start new backfill?"))
                .setMessage(AppLanguage.t("当前还有未完成区间。开始新任务会替换进度计划，但不会删除已写入的健康记录。", "An unfinished range exists. Starting a new task replaces the plan, not existing health records."))
                .setNegativeButton(AppLanguage.t("取消", "Cancel"), null)
                .setPositiveButton(AppLanguage.t("开始新任务", "Start new task")) { _, _ -> start(true) }
                .show()
        } else start(false)
    }

    private fun renderHistoryProgress() {
        val plan = HistoryBackfillStore.load(this)
        val progress = settings.findViewById<LinearProgressIndicator>(R.id.historyProgress)
        val summary = settings.findViewById<TextView>(R.id.historyProgressSummary)
        val resume = settings.findViewById<MaterialButton>(R.id.btnResumeHistory)
        val pause = settings.findViewById<MaterialButton>(R.id.btnPauseHistory)
        val state = plan?.status?.name.orEmpty()
        val active = state == "RUNNING"
        val canResume = state in setOf("PAUSED", "FAILED")
        pause.isEnabled = active
        resume.isEnabled = canResume
        settings.findViewById<MaterialButton>(R.id.btnStartHistory).isEnabled = !active
        settings.findViewById<MaterialButton>(R.id.btnBackfill90).isEnabled = !active
        settings.findViewById<MaterialButton>(R.id.btnBackfill365).isEnabled = !active
        if (plan == null) {
            progress.visibility = View.GONE
            summary.text = AppLanguage.t("暂无回补任务", "No backfill task")
            return
        }
        progress.visibility = View.VISIBLE
        progress.setProgressCompat(((plan.doneDays.toDouble() / plan.totalDays.coerceAtLeast(1)) * 100)
            .toInt().coerceIn(0, 100), false)
        val statusLabel = when (state) {
            "RUNNING" -> AppLanguage.t("等待执行或回补中", "Queued or backfilling")
            "PAUSED" -> AppLanguage.t("已暂停，可继续", "Paused; can resume")
            "FAILED" -> AppLanguage.t("部分完成，待重试", "Partial; retry needed")
            "COMPLETE" -> AppLanguage.t("计划日期已处理", "Scheduled dates processed")
            else -> AppLanguage.t("待同步", "Pending")
        }
        fun missing(label: String, dates: Set<LocalDate>): String = buildString {
            append(AppLanguage.t("$label ${dates.size} 天", "$label ${dates.size} days"))
            if (dates.isNotEmpty()) {
                append("：")
                append(dates.sorted().take(8).joinToString("、") { it.toString() })
                if (dates.size > 8) append(AppLanguage.t(" 等 ${dates.size} 天", " etc. (${dates.size} days)"))
            }
        }
        summary.text = buildString {
            append(AppLanguage.t("$statusLabel · ${plan.doneDays}/${plan.totalDays} 天", "$statusLabel · ${plan.doneDays}/${plan.totalDays} days"))
            append(AppLanguage.t("\n${plan.startDate} 至 ${plan.endInclusive}", "\n${plan.startDate} to ${plan.endInclusive}"))
            if (state != "COMPLETE") append(AppLanguage.t("\n下一个日期：${plan.nextDate}", "\nNext date: ${plan.nextDate}"))
            if (state == "FAILED") {
                val reason = when (plan.errorReason) {
                    "network" -> AppLanguage.t("网络未就绪", "Network not ready")
                    "auth" -> AppLanguage.t("小米账号登录需确认", "Check Xiaomi sign-in")
                    "permission" -> AppLanguage.t("Health Connect 权限不完整", "Health Connect permissions incomplete")
                    "storage" -> AppLanguage.t("本地进度保存失败", "Local checkpoint could not be saved")
                    "source_read_incomplete" -> AppLanguage.t("来源读取不完整", "Source read incomplete")
                    "partial" -> AppLanguage.t("部分指标未同步", "Some metrics not synced")
                    "cancelled" -> AppLanguage.t("任务被取消", "Task cancelled")
                    else -> AppLanguage.t("同步未完成", "Sync incomplete")
                }
                append(AppLanguage.t("\n$reason；未完成部分可继续。", "\n$reason; unfinished portion can resume."))
            }
            append("\n" + missing(AppLanguage.t("已处理日期未收到心率", "Processed dates without heart rate"), plan.missingHeartDates))
            append("\n" + missing(AppLanguage.t("已处理日期未收到睡眠", "Processed dates without sleep"), plan.missingSleepDates))
            append(AppLanguage.t("\n未收到数据不代表手环当天没有记录。", "\nNo received data does not mean the wearable had no record."))
        }
    }

    private fun backfill(days: Int) {
        historyTo = LocalDate.now()
        historyFrom = historyTo.minusDays(days.toLong() - 1L)
        renderHistoryDates()
        requestHistoryRange()
    }

    private fun saveToken() {
        // 地址与 token 一起保存（都不写死）
        settings.findViewById<TextInputEditText>(R.id.urlInput)?.text?.toString()?.trim()?.ifBlank { null }
            ?.let { Prefs.setRemoteUrl(this, it) }
        Prefs.setRemoteToken(this, tokenInput.text?.toString()?.ifBlank { null })
        toast(AppLanguage.t("已保存", "Saved"))
        scope.launch { checkRemote() }
    }

    // ------------------------------------------------------------- 加载

    private fun renderFor(id: Int, s: Snapshot) {
        when (id) {
            R.id.nav_overview -> renderOverview(s)
            R.id.nav_data -> renderData(s)
            else -> { renderSettings() }
        }
    }

    private suspend fun load(deep: Boolean = false) {
        val t0 = System.currentTimeMillis()
        try {
            // 所有快照读取都离开主线程：健康数据/文件状态再慢也不能让返回原生页卡住。
            val s = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                Snapshot.load(this@MainActivity, wantDetails = deep || current == R.id.nav_data)
            }
            snap = s
            renderFor(current, s)
            android.util.Log.i("HCBridge", "load ${System.currentTimeMillis() - t0}ms deep=$deep tab=$current")
        } catch (t: Throwable) {
            android.util.Log.e("HCBridge", "load failed deep=$deep current=$current", t)
            AppLog.log(this, "ui", "刷新失败：${t.javaClass.simpleName}: ${t.message}")
            statusChip.text = AppLanguage.t("刷新失败", "Refresh failed")
            statusChip.chipBackgroundColor = android.content.res.ColorStateList.valueOf(
                statusChip.m3("colorErrorContainer"))
            statusChip.setTextColor(statusChip.m3("colorOnErrorContainer"))
        }
    }

    private fun ts(epoch: Long) =
        if (epoch <= 0) "—" else SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(epoch * 1000))

    private fun hhmm(mins: Double): String {
        if (mins <= 0) return "—"
        return "${(mins / 60).toInt()}h${(mins % 60).toInt()}m"
    }
}

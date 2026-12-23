package id.harness.hcbridge

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** A local, transactional edit session. Save both pages together; cancel leaves preferences unchanged. */
object MetricEditor {
    fun show(activity: Activity, initialPage: PresentationPrefs.Page = PresentationPrefs.Page.OVERVIEW,
             onChanged: () -> Unit = {}) {
        val t = AppLanguage::t
        val draft = PresentationPrefs.Page.entries.associateWith { PresentationPrefs.visible(activity, it) }.toMutableMap()
        var page = initialPage
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(16), activity.dp(8), activity.dp(16), 0)
        }
        val tabs = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        panel.addView(tabs)
        val scroll = ScrollView(activity).apply { isFillViewport = false }
        panel.addView(scroll, LinearLayout.LayoutParams(-1, activity.dp(minOf(400, (activity.resources.configuration.screenHeightDp * 0.48).toInt().coerceAtLeast(160)))))
        val contents = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(contents)
        panel.addView(TextView(activity).apply {
            text = t("隐藏只影响显示，不影响同步。", "Hidden metrics keep syncing.")
            textSize = 13f
            setPadding(0, activity.dp(12), 0, 0)
        })
        fun section(textValue: String) {
            contents.addView(TextView(activity).apply {
                text = textValue; textSize = 17f
                setPadding(activity.dp(4), activity.dp(12), 0, activity.dp(4))
            })
        }
        fun render() {
            tabs.removeAllViews()
            for (p in PresentationPrefs.Page.entries) {
                tabs.addView(MaterialButton(activity).apply {
                    text = if (p == PresentationPrefs.Page.OVERVIEW) t("概览", "Overview") else t("数据", "Data")
                    isAllCaps = false
                    isEnabled = p != page
                    setOnClickListener { page = p; render() }
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            contents.removeAllViews()
            val visible = draft.getValue(page)
            section(t("显示的指标 · 长按拖动排序", "Visible metrics · Hold and drag to reorder"))
            val reorder = ReorderLinearLayout(activity)
            contents.addView(reorder)
            fun row(key: String, selected: Boolean): LinearLayout {
                val r = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = activity.dp(52)
                    setPadding(activity.dp(8), 0, 0, 0)
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = activity.dp(12).toFloat()
                        setColor(m3("colorSurfaceContainer"))
                    }
                    setTag(R.id.tag_reorder_key, key)
                }
                r.addView(TextView(activity).apply {
                    text = if (selected) "⋮⋮  " + PresentationPrefs.label(key) else PresentationPrefs.label(key)
                    textSize = 16f
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (selected) for (delta in listOf(-1, 1)) {
                    r.addView(MaterialButton(activity, null, android.R.attr.borderlessButtonStyle).apply {
                        text = if (delta < 0) "↑" else "↓"
                        contentDescription = if (delta < 0) t("向上移动", "Move up") else t("向下移动", "Move down")
                        minWidth = 0; minimumWidth = 0; setPadding(0, 0, 0, 0)
                        val i = visible.indexOf(key)
                        isEnabled = i + delta in visible.indices
                        setOnClickListener {
                            val new = draft.getValue(page).toMutableList()
                            val old = new.indexOf(key)
                            if (old + delta in new.indices) {
                                new.removeAt(old); new.add(old + delta, key); draft[page] = new; render()
                            }
                        }
                    }, LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)))
                }
                r.addView(MaterialButton(activity, null, android.R.attr.borderlessButtonStyle).apply {
                    text = if (selected) "−" else "+"
                    contentDescription = (if (selected) t("隐藏 ", "Hide ") else t("显示 ", "Show ")) + PresentationPrefs.label(key)
                    minWidth = 0; minimumWidth = 0; setPadding(0, 0, 0, 0)
                    setOnClickListener {
                        val current = draft.getValue(page)
                        draft[page] = if (selected) current - key else current + key
                        render()
                    }
                }, LinearLayout.LayoutParams(activity.dp(48), activity.dp(48)))
                return r
            }
            if (visible.isEmpty()) reorder.addView(TextView(activity).apply { text = t("暂无显示指标", "No visible metrics") })
            else for (key in visible) reorder.addView(row(key, true), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(4) })
            reorder.onOrderChanged = { if (it.toSet() == draft.getValue(page).toSet()) draft[page] = it; render() }
            section(t("隐藏的指标", "Hidden metrics"))
            for (key in PresentationPrefs.keys - visible.toSet()) {
                contents.addView(row(key, false), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = activity.dp(4) })
            }
        }
        render()
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(t("编辑指标", "Edit metrics"))
            .setView(panel)
            .setNegativeButton(t("取消", "Cancel"), null)
            .setNeutralButton(t("恢复默认", "Reset"), null)
            .setPositiveButton(t("完成", "Save")) { _, _ ->
                draft.forEach { (p, keys) -> PresentationPrefs.setVisible(activity, p, keys) }
                onChanged()
            }.create()
        dialog.setOnShowListener { dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
            draft[page] = PresentationPrefs.defaults(page); render()
        } }
        dialog.show()
    }

    fun showMode(activity: Activity, onChanged: () -> Unit = {}) {
        val t = AppLanguage::t
        val modes = PresentationPrefs.Mode.entries
        MaterialAlertDialogBuilder(activity)
            .setTitle(t("界面模式", "Display mode"))
            .setSingleChoiceItems(arrayOf(t("完整模式 · 健康概览与详情", "Full · Health overview and details"),
                t("简洁模式 · 专注数据同步", "Bridge-only · Focus on syncing")),
                modes.indexOf(PresentationPrefs.mode(activity))) { dialog, which ->
                PresentationPrefs.setMode(activity, modes[which]); dialog.dismiss(); onChanged()
            }
            .setNegativeButton(t("取消", "Cancel"), null)
            .show()
    }
}

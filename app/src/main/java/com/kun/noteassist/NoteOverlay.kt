package com.kun.noteassist

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.BackgroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max

/**
 * 贴边半透明悬浮球 + 可调节/迷你条/半透明双标签面板（查找替换 / 模板排版）。
 * v2.4.0 重构与增强：
 * - 拆分悬浮球（FloatingBallController）与文本写回（TextWriter），统一剪贴板降级与校验；
 * - 15 步撤销栈（UndoStack），支持批量替换与跨多次撤销；
 * - 支持正则表达式匹配、最近搜索历史芯片、当前命中项高亮与自动滚动；
 * - 修复「替换当前」后光标跳回第 1 处的问题；全部替换增加两步确认；
 * - 模板支持在线编辑、JSON 导出到剪贴板与从剪贴板导入。
 */
class NoteOverlay(private val service: NotesAccessibilityService) {

    companion object {
        private const val PREFS = "note_assist_ui"
        private const val KEY_ALPHA_PCT = "panel_alpha_pct"
        private const val KEY_LIST_HEIGHT_DP = "list_height_dp"
        private const val KEY_PANEL_Y = "panel_y_px"
        private const val DEFAULT_ALPHA_PCT = 84
        private const val DEFAULT_LIST_HEIGHT_DP = 96
        private const val CONFIRM_REPLACE_ALL_MS = 3500L
    }

    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val templateStore = TemplateStore(service)
    private val historyStore = SearchHistoryStore(service)
    private val textWriter = TextWriter(service, mainHandler)
    private val undoStack = UndoStack(maxSize = 15)
    private val prefs = service.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val ballController = FloatingBallController(service, wm, mainHandler) { togglePanel() }

    private var panelRoot: FrameLayout? = null
    private var panelCard: LinearLayout? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelFocusable: Boolean = false
    private var miniMode: Boolean = false
    private var adjustOpen: Boolean = false

    private var miniBar: LinearLayout? = null
    private var miniStatusView: TextView? = null
    private var fullBox: LinearLayout? = null
    private var adjustBox: LinearLayout? = null

    private var tabFindBtn: TextView? = null
    private var tabTplBtn: TextView? = null
    private var tabFindBox: LinearLayout? = null
    private var tabTplBox: LinearLayout? = null
    private var activeTab: Int = 0

    private var inputFind: EditText? = null
    private var inputReplace: EditText? = null
    private var caseBox: CheckBox? = null
    private var regexBox: CheckBox? = null
    private var historyScroll: HorizontalScrollView? = null
    private var historyBox: LinearLayout? = null
    private var replaceAllBtn: TextView? = null
    private var undoFindBtn: TextView? = null
    private var undoTplBtn: TextView? = null
    private var statusView: TextView? = null
    private var findScroll: ScrollView? = null
    private var listBox: LinearLayout? = null
    private var tplScroll: ScrollView? = null
    private var tplListBox: LinearLayout? = null

    private var tplEditBox: LinearLayout? = null
    private var tplEditName: EditText? = null
    private var tplEditContent: EditText? = null
    private var editingTplId: String? = null

    private var pendingReplaceAllKey: String? = null
    private val resetReplaceAllRunnable = Runnable {
        pendingReplaceAllKey = null
        replaceAllBtn?.text = "全替"
    }

    private var alphaPct: Int = prefs.getInt(KEY_ALPHA_PCT, DEFAULT_ALPHA_PCT).coerceIn(35, 100)
    private var listHeightDp: Int = prefs.getInt(KEY_LIST_HEIGHT_DP, DEFAULT_LIST_HEIGHT_DP).coerceIn(0, 220)

    private var fields: List<TargetScanner.FieldSnapshot> = emptyList()
    private var matches: List<TargetScanner.Match> = emptyList()
    private var activeQuery: String = ""
    private var cursor: Int = -1

    // ---------------- 基础工具 ----------------

    private fun dp(v: Int): Int {
        if (v == 0) return 0
        val d = service.resources.displayMetrics.density
        return max(1, (v * d).toInt())
    }

    private fun screenWidth(): Int = service.resources.displayMetrics.widthPixels

    private fun screenHeight(): Int = service.resources.displayMetrics.heightPixels

    fun destroy() {
        mainHandler.removeCallbacksAndMessages(null)
        hideAll()
    }

    private fun cardBackground(alphaPercent: Int): GradientDrawable {
        val bgAlpha = ((alphaPercent / 100f) * 255).toInt().coerceIn(70, 255)
        val strokeAlpha = ((alphaPercent / 100f) * 220).toInt().coerceIn(60, 220)
        return GradientDrawable().apply {
            setColor(Color.argb(bgAlpha, 255, 255, 255))
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), Color.argb(strokeAlpha, 200, 205, 212))
        }
    }

    private fun inputBackground(): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.argb(145, 241, 245, 249))
            cornerRadius = dp(7).toFloat()
            setStroke(dp(1), Color.argb(160, 203, 213, 225))
        }
    }

    private fun applyAppearance() {
        panelCard?.background = cardBackground(alphaPct)
        val lpFind = findScroll?.layoutParams
        if (lpFind != null) {
            lpFind.height = dp(listHeightDp)
            findScroll?.layoutParams = lpFind
            findScroll?.visibility = if (listHeightDp == 0) View.GONE else View.VISIBLE
        }
        val lpTpl = tplScroll?.layoutParams
        if (lpTpl != null) {
            lpTpl.height = dp(listHeightDp.coerceAtLeast(80))
            tplScroll?.layoutParams = lpTpl
        }
        updateMiniStatus()
    }

    // ---------------- 贴边半透明悬浮球（委托给 FloatingBallController） ----------------

    fun isBallShown(): Boolean = ballController.isShown()

    fun isPanelShown(): Boolean = panelRoot != null

    fun showBall() {
        ballController.show()
    }

    fun hideBall() {
        ballController.hide()
    }

    fun hideAll() {
        hideBall()
        hidePanel()
        ballController.setHiddenForPanel(false)
    }

    // ---------------- 面板 ----------------

    fun togglePanel() {
        if (panelRoot != null) hidePanel() else showPanel()
    }

    fun showPanel() {
        ballController.setHiddenForPanel(true)
        if (panelRoot == null) buildPanel()
        setMiniMode(false)
        switchTab(activeTab)
        applyAppearance()
        refreshUndoLabels()
        renderHistoryChips()
        refreshHint()
        renderTemplates()
    }

    fun hidePanel() {
        service.restoreKeyboardMode()
        val view = panelRoot ?: return
        hideKeyboard()
        try {
            wm.removeView(view)
        } catch (_: Throwable) {
        }
        mainHandler.removeCallbacks(resetReplaceAllRunnable)
        pendingReplaceAllKey = null
        panelRoot = null
        panelCard = null
        panelParams = null
        panelFocusable = false
        miniBar = null
        miniStatusView = null
        fullBox = null
        adjustBox = null
        tabFindBtn = null
        tabTplBtn = null
        tabFindBox = null
        tabTplBox = null
        inputFind = null
        inputReplace = null
        caseBox = null
        regexBox = null
        historyScroll = null
        historyBox = null
        replaceAllBtn = null
        undoFindBtn = null
        undoTplBtn = null
        statusView = null
        findScroll = null
        listBox = null
        tplScroll = null
        tplListBox = null
        tplEditBox = null
        tplEditName = null
        tplEditContent = null
        editingTplId = null
        ballController.setHiddenForPanel(false)
    }

    private fun setMiniMode(enable: Boolean) {
        miniMode = enable
        if (enable) {
            hideKeyboard()
            setPanelFocusable(false)
            fullBox?.visibility = View.GONE
            miniBar?.visibility = View.VISIBLE
            updateMiniStatus()
        } else {
            miniBar?.visibility = View.GONE
            fullBox?.visibility = View.VISIBLE
        }
    }

    private fun updateMiniStatus() {
        val tv = miniStatusView ?: return
        tv.text = when {
            activeQuery.isEmpty() -> "未查找"
            matches.isEmpty() -> "「$activeQuery」0"
            else -> {
                val pos = if (cursor in matches.indices) cursor + 1 else 0
                val qShort = if (activeQuery.length > 5) activeQuery.take(5) + "…" else activeQuery
                "$qShort $pos/${matches.size}"
            }
        }
    }

    private fun setPanelFocusable(focusable: Boolean) {
        val root = panelRoot ?: return
        val lp = panelParams ?: return
        if (panelFocusable == focusable) return
        panelFocusable = focusable
        lp.flags = if (focusable) {
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        } else {
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        try {
            wm.updateViewLayout(root, lp)
        } catch (_: Throwable) {
        }
    }

    private fun focusInput(edit: EditText) {
        if (!Settings.canDrawOverlays(service)) return
        service.restoreKeyboardMode()
        setPanelFocusable(true)
        edit.post {
            edit.requestFocus()
            try {
                val imm = service.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT)
            } catch (_: Throwable) {
            }
        }
    }

    private fun hideKeyboard() {
        inputFind?.clearFocus()
        inputReplace?.clearFocus()
        try {
            val imm = service.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            panelRoot?.let { imm.hideSoftInputFromWindow(it.windowToken, 0) }
        } catch (_: Throwable) {
        }
    }

    private fun openOverlaySettings() {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + service.packageName)
            )
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            service.startActivity(intent)
        } catch (_: Throwable) {
            setStatus("请手动到 设置 → 应用设置 → 其他权限 → 显示在其他应用上层 里授权")
        }
    }

    private fun attachVerticalDrag(handle: View) {
        var downY = 0f
        var startY = 0
        var moved = false
        handle.setOnTouchListener { _, event ->
            val lp = panelParams ?: return@setOnTouchListener false
            val root = panelRoot ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.rawY
                    startY = lp.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - downY
                    if (abs(dy) > dp(4)) moved = true
                    lp.y = (startY + dy).toInt().coerceIn(dp(18), (screenHeight() - dp(80)).coerceAtLeast(dp(18)))
                    try {
                        wm.updateViewLayout(root, lp)
                    } catch (_: Throwable) {
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (moved) {
                        prefs.edit().putInt(KEY_PANEL_Y, lp.y).apply()
                    }
                    moved
                }
                else -> false
            }
        }
    }

    private fun buildPanel() {
        val outer = FrameLayout(service)
        outer.setPadding(dp(8), dp(2), dp(8), dp(2))

        val card = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = cardBackground(alphaPct)
        }
        panelCard = card

        // -------- 迷你条模式（宽大的 ↑ / ↓ 按钮，方便单手点按） --------
        val mini = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        val dragDot = TextView(service).apply {
            text = "≡"
            textSize = 16f
            setTextColor(0xFF607D8B.toInt())
            setPadding(dp(4), dp(6), dp(6), dp(6))
        }
        attachVerticalDrag(dragDot)
        mini.addView(dragDot)

        miniStatusView = TextView(service).apply {
            text = "未查找"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF263238.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(2), dp(6), dp(4), dp(6))
        }
        attachVerticalDrag(miniStatusView!!)
        mini.addView(miniStatusView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        mini.addView(buildMiniNavBtn("上一个") { step(-1) })
        mini.addView(buildMiniNavBtn("下一个") { step(1) })
        mini.addView(buildCompactBtn("展开", 0xFF1976D2.toInt()) { setMiniMode(false) })
        mini.addView(buildCompactBtn("×", 0xFF757575.toInt()) { hidePanel() })
        miniBar = mini
        card.addView(mini)

        // -------- 完整紧凑面板 --------
        val full = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }

        val header = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headerDrag = TextView(service).apply {
            text = "≡"
            textSize = 15f
            setTextColor(0xFF90A4AE.toInt())
            setPadding(dp(2), dp(4), dp(6), dp(4))
        }
        attachVerticalDrag(headerDrag)
        header.addView(headerDrag)

        tabFindBtn = buildTabButton("查找替换") { switchTab(0) }
        tabTplBtn = buildTabButton("模板排版") { switchTab(1) }
        header.addView(tabFindBtn)
        header.addView(tabTplBtn)

        val dragSpacer = View(service)
        attachVerticalDrag(dragSpacer)
        header.addView(dragSpacer, LinearLayout.LayoutParams(0, dp(26), 1f))

        header.addView(buildCompactBtn("调节", 0xFF546E7A.toInt()) {
            adjustOpen = !adjustOpen
            adjustBox?.visibility = if (adjustOpen) View.VISIBLE else View.GONE
        })
        header.addView(buildCompactBtn("迷你", 0xFF1976D2.toInt()) { setMiniMode(true) })
        header.addView(buildCompactBtn("收起", 0xFF757575.toInt()) { hidePanel() })
        full.addView(header)

        // 调节区（背景不透明度 + 列表高度）
        val adj = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (adjustOpen) View.VISIBLE else View.GONE
            setPadding(dp(4), dp(2), dp(4), dp(4))
        }
        val alphaLabel = TextView(service).apply {
            text = "背景不透明度：$alphaPct%"
            textSize = 11f
            setTextColor(0xFF455A64.toInt())
        }
        val alphaSeek = SeekBar(service).apply {
            max = 65
            progress = alphaPct - 35
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    alphaPct = (progress + 35).coerceIn(35, 100)
                    alphaLabel.text = "背景不透明度：$alphaPct%"
                    applyAppearance()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    prefs.edit().putInt(KEY_ALPHA_PCT, alphaPct).apply()
                }
            })
        }
        adj.addView(alphaLabel)
        adj.addView(alphaSeek)

        val hLabel = TextView(service).apply {
            text = "结果列表高度：${if (listHeightDp == 0) "已隐藏" else "${listHeightDp}dp"}"
            textSize = 11f
            setTextColor(0xFF455A64.toInt())
        }
        val hSeek = SeekBar(service).apply {
            max = 220
            progress = listHeightDp
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    listHeightDp = progress.coerceIn(0, 220)
                    hLabel.text = "结果列表高度：${if (listHeightDp == 0) "已隐藏" else "${listHeightDp}dp"}"
                    applyAppearance()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    prefs.edit().putInt(KEY_LIST_HEIGHT_DP, listHeightDp).apply()
                }
            })
        }
        adj.addView(hLabel)
        adj.addView(hSeek)
        adjustBox = adj
        full.addView(adj)

        if (!Settings.canDrawOverlays(service)) {
            val warn = TextView(service).apply {
                text = "未授权悬浮窗，点此授权后才能在面板里打字"
                textSize = 11f
                setTextColor(0xFFD32F2F.toInt())
                setPadding(dp(2), dp(2), dp(2), dp(2))
                setOnClickListener { openOverlaySettings() }
            }
            full.addView(warn)
        }

        // -------- Tab 0: 合理权重布局（主按钮大，次按钮小） --------
        val findBox = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }

        // 输入行 1：查找词（轻盈圆角框，无刺眼长黑线）+ 区分大小写 + 正则
        val findRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        inputFind = buildInput("查找内容")
        findRow.addView(
            inputFind,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                topMargin = dp(3)
                bottomMargin = dp(3)
            }
        )
        caseBox = CheckBox(service).apply {
            text = "Aa"
            textSize = 10.5f
            setTextColor(0xFF455A64.toInt())
            setPadding(0, 0, dp(2), 0)
        }
        findRow.addView(caseBox)
        regexBox = CheckBox(service).apply {
            text = ".*"
            textSize = 10.5f
            setTextColor(0xFF455A64.toInt())
            setPadding(0, 0, dp(2), 0)
        }
        findRow.addView(regexBox)
        findBox.addView(findRow)

        // 最近搜索历史芯片行
        historyBox = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        historyScroll = HorizontalScrollView(service).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(historyBox)
        }
        findBox.addView(
            historyScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(3)
            }
        )

        // 输入行 2：替换为（留空即删除）
        inputReplace = buildInput("替换为（留空则删除）")
        findBox.addView(
            inputReplace,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5)
            }
        )

        // 主操作行（最高频）：大号宽按钮「查找」「上一个」「下一个」
        val primaryRow = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL }
        primaryRow.addView(buildPrimaryBtn("查找", filled = true) { doSearch() }, primaryWeightParams())
        primaryRow.addView(buildPrimaryBtn("上一个", filled = false) { step(-1) }, primaryWeightParams())
        primaryRow.addView(buildPrimaryBtn("下一个", filled = false) { step(1) }, primaryWeightParams())
        findBox.addView(primaryRow)

        // 次操作行（低频）：精致小按钮「替当前」「全替」「撤销」「隐列表」
        val secondaryRow = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        secondaryRow.addView(buildSecondaryBtn("替当前") { replaceCurrent() }, secondaryWeightParams())
        replaceAllBtn = buildSecondaryBtn("全替") { replaceAllFields() }
        secondaryRow.addView(replaceAllBtn, secondaryWeightParams())
        undoFindBtn = buildSecondaryBtn("撤销") { undoLast() }
        secondaryRow.addView(undoFindBtn, secondaryWeightParams())
        secondaryRow.addView(buildSecondaryBtn("隐列表") {
            listHeightDp = if (listHeightDp == 0) DEFAULT_LIST_HEIGHT_DP else 0
            prefs.edit().putInt(KEY_LIST_HEIGHT_DP, listHeightDp).apply()
            applyAppearance()
        }, secondaryWeightParams())
        findBox.addView(
            secondaryRow,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            }
        )

        listBox = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
        val fScroll = ScrollView(service).apply {
            background = GradientDrawable().apply {
                setColor(Color.argb(120, 248, 249, 250))
                cornerRadius = dp(6).toFloat()
            }
            addView(listBox)
        }
        findScroll = fScroll
        findBox.addView(
            fScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(listHeightDp)).apply {
                topMargin = dp(4)
            }
        )
        tabFindBox = findBox
        full.addView(findBox)

        // -------- Tab 1: 模板排版 --------
        val tplBox = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }

        val fmtRow = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL }
        fmtRow.addView(buildPrimaryBtn("+横线", filled = false) { applyFormat { TextLogic.appendDivider(it) } }, primaryWeightParams())
        fmtRow.addView(buildPrimaryBtn("加前点 •", filled = false) { applyFormat { TextLogic.formatBullets(it) } }, primaryWeightParams())
        fmtRow.addView(buildPrimaryBtn("加序号 1.", filled = false) { applyFormat { TextLogic.formatNumbered(it) } }, primaryWeightParams())
        tplBox.addView(fmtRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(3)
        })

        val toolRow = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL }
        toolRow.addView(buildSecondaryBtn("抓当前") { captureCurrentAsTemplate() }, secondaryWeightParams())
        undoTplBtn = buildSecondaryBtn("撤销") { undoLast() }
        toolRow.addView(undoTplBtn, secondaryWeightParams())
        toolRow.addView(buildSecondaryBtn("导出") { exportTemplatesToClipboard() }, secondaryWeightParams())
        toolRow.addView(buildSecondaryBtn("导入") { importTemplatesFromClipboard() }, secondaryWeightParams())
        toolRow.addView(buildSecondaryBtn("节点") { dumpNodesToClipboard() }, secondaryWeightParams())
        tplBox.addView(toolRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })

        // 内联模板编辑区
        val editBox = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = GradientDrawable().apply {
                setColor(0xFFF1F5F9.toInt())
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), 0xFFCBD5E1.toInt())
            }
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        tplEditName = buildInput("模板名称")
        tplEditContent = buildInput("模板内容").apply {
            isSingleLine = false
            maxLines = 4
            minLines = 2
            gravity = Gravity.TOP or Gravity.START
        }
        val editBtns = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL }
        editBtns.addView(buildSecondaryBtn("保存修改") { saveTemplateEdit() }, secondaryWeightParams())
        editBtns.addView(buildSecondaryBtn("取消") { closeTemplateEditor() }, secondaryWeightParams())
        editBox.addView(tplEditName)
        editBox.addView(tplEditContent, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(3)
            bottomMargin = dp(4)
        })
        editBox.addView(editBtns)
        tplEditBox = editBox
        tplBox.addView(editBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })

        tplListBox = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL }
        val tScroll = ScrollView(service).apply {
            background = GradientDrawable().apply {
                setColor(Color.argb(120, 248, 249, 250))
                cornerRadius = dp(6).toFloat()
            }
            addView(tplListBox)
        }
        tplScroll = tScroll
        tplBox.addView(
            tScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(listHeightDp.coerceAtLeast(80))).apply {
                topMargin = dp(4)
            }
        )
        tabTplBox = tplBox
        full.addView(tplBox)

        statusView = TextView(service).apply {
            textSize = 11f
            setTextColor(0xFF546E7A.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(2), dp(3), dp(2), 0)
        }
        full.addView(statusView)

        fullBox = full
        card.addView(full)

        outer.addView(
            card,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        )

        val canOverlay = Settings.canDrawOverlays(service)
        val windowType = if (canOverlay) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        }
        panelFocusable = false
        val savedY = prefs.getInt(KEY_PANEL_Y, dp(28)).coerceIn(dp(18), (screenHeight() / 2).coerceAtLeast(dp(28)))
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = savedY
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        }

        try {
            wm.addView(outer, lp)
        } catch (_: Throwable) {
            return
        }
        panelRoot = outer
        panelParams = lp
    }

    private fun buildTabButton(label: String, onClick: () -> Unit): TextView {
        return TextView(service).apply {
            text = label
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(6), dp(4), dp(6), dp(4))
            setOnClickListener { onClick() }
        }
    }

    private fun buildCompactBtn(label: String, color: Int = 0xFF37474F.toInt(), onClick: () -> Unit): TextView {
        return TextView(service).apply {
            text = label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(color)
            setPadding(dp(7), dp(5), dp(7), dp(5))
            setOnClickListener { onClick() }
        }
    }

    private fun buildMiniNavBtn(label: String, onClick: () -> Unit): TextView {
        return TextView(service).apply {
            text = label
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(0xFF1565C0.toInt())
            background = GradientDrawable().apply {
                setColor(Color.argb(180, 227, 242, 253))
                cornerRadius = dp(7).toFloat()
            }
            setPadding(dp(11), dp(6), dp(11), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun primaryWeightParams(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(0, dp(38), 1f).apply {
            marginStart = dp(2)
            marginEnd = dp(2)
        }
    }

    private fun secondaryWeightParams(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(0, dp(29), 1f).apply {
            marginStart = dp(2)
            marginEnd = dp(2)
        }
    }

    private fun buildPrimaryBtn(label: String, filled: Boolean, action: () -> Unit): Button {
        return Button(service).apply {
            text = label
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(4), dp(2), dp(4), dp(2))
            setTextColor(if (filled) Color.WHITE else 0xFF1565C0.toInt())
            background = GradientDrawable().apply {
                if (filled) {
                    setColor(0xFF1E88E5.toInt())
                } else {
                    setColor(Color.argb(200, 227, 242, 253))
                    setStroke(dp(1), 0xFF90CAF9.toInt())
                }
                cornerRadius = dp(8).toFloat()
            }
            setOnClickListener { action() }
        }
    }

    private fun buildSecondaryBtn(label: String, action: () -> Unit): Button {
        return Button(service).apply {
            text = label
            textSize = 11f
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(2), dp(1), dp(2), dp(1))
            setTextColor(0xFF455A64.toInt())
            background = GradientDrawable().apply {
                setColor(Color.argb(170, 236, 239, 241))
                cornerRadius = dp(6).toFloat()
            }
            setOnClickListener { action() }
        }
    }

    private fun switchTab(tab: Int) {
        activeTab = tab
        tabFindBox?.visibility = if (tab == 0) View.VISIBLE else View.GONE
        tabTplBox?.visibility = if (tab == 1) View.VISIBLE else View.GONE
        tabFindBtn?.setTextColor(if (tab == 0) 0xFF1976D2.toInt() else 0xFF9E9E9E.toInt())
        tabTplBtn?.setTextColor(if (tab == 1) 0xFF1976D2.toInt() else 0xFF9E9E9E.toInt())
        if (tab == 1) {
            hideKeyboard()
            setPanelFocusable(false)
            renderTemplates()
        }
    }

    private fun buildInput(hint: String): EditText {
        return EditText(service).apply {
            this.hint = hint
            textSize = 13f
            setSingleLine(true)
            setTextColor(0xFF212121.toInt())
            setHintTextColor(0xFF90A4AE.toInt())
            background = inputBackground()
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    focusInput(this)
                }
                false
            }
        }
    }

    // ---------------- 查找与定位 ----------------

    private fun setStatus(text: String) {
        statusView?.text = text
        updateMiniStatus()
    }

    private fun refreshHint() {
        val collected = TargetScanner.collect(service.targetRoots(), includeEmptyEditable = true)
        if (collected.isEmpty()) {
            setStatus("未检测到笔记正文：点进笔记即可")
        } else {
            val totalChars = collected.sumOf { it.text.length }
            val preview = collected.firstOrNull { it.text.isNotBlank() }?.text?.replace("\n", " ")?.take(18).orEmpty()
            val tail = if (preview.isNotEmpty()) "：$preview" else "（空白笔记）"
            setStatus("已连 ${collected.size} 处（$totalChars 字）$tail")
        }
    }

    private fun refreshUndoLabels() {
        val label = if (undoStack.isEmpty()) "撤销" else "撤销(${undoStack.size()})"
        undoFindBtn?.text = label
        undoTplBtn?.text = label
    }

    private fun renderHistoryChips() {
        val box = historyBox ?: return
        val scroll = historyScroll ?: return
        box.removeAllViews()
        val items = historyStore.list()
        if (items.isEmpty()) {
            scroll.visibility = View.GONE
            return
        }
        scroll.visibility = View.VISIBLE
        for (q in items) {
            val chip = TextView(service).apply {
                text = if (q.length > 8) q.take(8) + "…" else q
                textSize = 10.5f
                setTextColor(0xFF1565C0.toInt())
                background = GradientDrawable().apply {
                    setColor(0xFFE3F2FD.toInt())
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), 0xFFBBDEFB.toInt())
                }
                setPadding(dp(7), dp(2), dp(7), dp(2))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(4) }
                setOnClickListener {
                    inputFind?.setText(q)
                    doSearch()
                }
            }
            box.addView(chip)
        }
        val clearBtn = TextView(service).apply {
            text = "清空"
            textSize = 10f
            setTextColor(0xFF90A4AE.toInt())
            setPadding(dp(4), dp(2), dp(6), dp(2))
            setOnClickListener {
                historyStore.clear()
                renderHistoryChips()
            }
        }
        box.addView(clearBtn)
    }

    private fun doSearch(keepCursorAt: Int = 0) {
        val q = inputFind?.text?.toString().orEmpty().trim()
        val useRegex = regexBox?.isChecked == true
        val err = TextLogic.validateQuery(q, useRegex)
        if (err != null) {
            setStatus(err)
            return
        }
        hideKeyboard()
        setPanelFocusable(false)

        historyStore.record(q)
        renderHistoryChips()

        val caseSensitive = caseBox?.isChecked == true
        fields = TargetScanner.collect(service.targetRoots())
        activeQuery = q
        cursor = -1

        if (fields.isEmpty()) {
            matches = emptyList()
            renderMatches()
            setStatus("未读到正文，请先点进笔记")
            return
        }

        matches = TargetScanner.findMatches(fields, q, caseSensitive, useRegex)
        if (matches.isEmpty()) {
            renderMatches()
            setStatus("未找到「$q」")
        } else {
            val targetIdx = keepCursorAt.coerceIn(0, matches.lastIndex)
            jumpTo(matches[targetIdx], targetIdx)
        }
    }

    private fun renderMatches() {
        val box = listBox ?: return
        box.removeAllViews()
        if (matches.isEmpty()) {
            val empty = TextView(service).apply {
                text = "暂无匹配结果"
                textSize = 11.5f
                setTextColor(0xFF9E9E9E.toInt())
                setPadding(dp(8), dp(6), dp(8), dp(6))
            }
            box.addView(empty)
            return
        }

        var activeItemView: View? = null
        val limit = minOf(matches.size, 60)
        for (i in 0 until limit) {
            val match = matches[i]
            val field = fields.getOrNull(match.fieldIndex) ?: continue
            val isCurrent = i == cursor
            val snip = TargetScanner.snippetWithHighlight(field.text, match.start, match.end, radius = 14)
            val prefix = if (isCurrent) "▸ ${i + 1}. " else "${i + 1}. "
            val spannable = SpannableString(prefix + snip.text)
            val hlStart = (prefix.length + snip.matchStart).coerceIn(0, spannable.length)
            val hlEnd = (prefix.length + snip.matchEnd).coerceIn(hlStart, spannable.length)
            if (hlEnd > hlStart) {
                spannable.setSpan(BackgroundColorSpan(0xFFFFF176.toInt()), hlStart, hlEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                spannable.setSpan(StyleSpan(Typeface.BOLD), hlStart, hlEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val item = TextView(service).apply {
                text = spannable
                textSize = 11.5f
                setTextColor(if (isCurrent) 0xFF0D47A1.toInt() else 0xFF263238.toInt())
                background = if (isCurrent) {
                    GradientDrawable().apply {
                        setColor(0xFFE3F2FD.toInt())
                        cornerRadius = dp(5).toFloat()
                    }
                } else null
                setPadding(dp(6), dp(5), dp(6), dp(5))
                setOnClickListener { jumpTo(match, i) }
            }
            if (isCurrent) activeItemView = item
            box.addView(item)
        }

        if (matches.size > limit) {
            val more = TextView(service).apply {
                text = "…… 仅显示前 $limit 处"
                textSize = 11f
                setTextColor(0xFF9E9E9E.toInt())
                setPadding(dp(6), dp(4), dp(6), dp(4))
            }
            box.addView(more)
        }

        if (activeItemView != null) {
            val targetView = activeItemView
            findScroll?.post {
                val targetY = (targetView.top - dp(12)).coerceAtLeast(0)
                findScroll?.smoothScrollTo(0, targetY)
            }
        }
    }

    private fun step(delta: Int) {
        if (matches.isEmpty()) {
            setStatus("请先点「查找」")
            return
        }
        val next = if (cursor < 0) 0 else (cursor + delta + matches.size) % matches.size
        jumpTo(matches[next], next)
    }

    private fun jumpTo(match: TargetScanner.Match, index: Int) {
        cursor = index
        renderMatches()
        val field = fields.getOrNull(match.fieldIndex) ?: return
        if (!field.editable) {
            setStatus("第 ${index + 1}/${matches.size} 处：只读文本")
            return
        }
        hideKeyboard()
        setPanelFocusable(false)
        service.suppressKeyboardBriefly(550L)
        mainHandler.postDelayed({
            val node = field.node
            node.refresh()
            node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            mainHandler.postDelayed({
                node.refresh()
                val sel = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, match.start)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, match.end)
                }
                val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
                setStatus(
                    if (ok) "第 ${index + 1}/${matches.size} 处（位置 ${match.start}）已定位"
                    else "第 ${index + 1}/${matches.size} 处（不支持直接选中）"
                )
            }, 45L)
        }, 55L)
    }

    // ---------------- 替换与多步撤销 ----------------

    private fun replaceCurrent() {
        if (matches.isEmpty()) {
            setStatus("请先点「查找」")
            return
        }
        val index = if (cursor in matches.indices) cursor else 0
        val match = matches[index]
        val field = fields.getOrNull(match.fieldIndex) ?: return
        if (!field.editable) {
            setStatus("当前是只读文本，无法替换")
            return
        }
        val replacement = inputReplace?.text?.toString().orEmpty()
        val newText = field.text.substring(0, match.start) + replacement + field.text.substring(match.end)
        val entry = UndoStack.UndoEntry(
            backups = listOf(UndoStack.FieldBackup(match.fieldIndex, field.text, newText)),
            label = "替当前"
        )

        hideKeyboard()
        setPanelFocusable(false)
        textWriter.applyTextAsync(field.node, field.text.length, newText) { submitted, verified ->
            if (submitted) {
                undoStack.push(entry)
                refreshUndoLabels()
            }
            // 修复：重新查找后尽量留在原索引位置，不再跳回第 1 处
            doSearch(keepCursorAt = index)
            when {
                verified -> setStatus("已替第 ${index + 1} 处，剩 ${matches.size} 处")
                submitted -> setStatus("已提交替换，请确认正文")
                else -> setStatus("替换失败，请先点进正文再试")
            }
        }
    }

    private fun replaceAllFields() {
        val q = inputFind?.text?.toString().orEmpty().trim()
        val useRegex = regexBox?.isChecked == true
        val err = TextLogic.validateQuery(q, useRegex)
        if (err != null) {
            setStatus(err)
            return
        }
        activeQuery = q
        val caseSensitive = caseBox?.isChecked == true
        val replacement = inputReplace?.text?.toString().orEmpty()
        fields = TargetScanner.collect(service.targetRoots())
        if (fields.isEmpty()) {
            setStatus("未读到正文，请先点进笔记")
            return
        }

        val targets = fields.mapIndexedNotNull { idx, f ->
            if (f.editable && TargetScanner.contains(f.text, q, caseSensitive, useRegex)) idx to f else null
        }
        if (targets.isEmpty()) {
            setStatus("没有「$q」可替换")
            return
        }

        val totalHits = TargetScanner.findMatches(targets.map { it.second }, q, caseSensitive, useRegex).size
        val confirmKey = "$q|$caseSensitive|$useRegex|$replacement|$totalHits"
        if (pendingReplaceAllKey != confirmKey) {
            pendingReplaceAllKey = confirmKey
            replaceAllBtn?.text = "确认替$totalHits"
            mainHandler.removeCallbacks(resetReplaceAllRunnable)
            mainHandler.postDelayed(resetReplaceAllRunnable, CONFIRM_REPLACE_ALL_MS)
            setStatus("共命中 $totalHits 处（${targets.size} 个区域），3.5 秒内再点一次确认全替")
            return
        }

        mainHandler.removeCallbacks(resetReplaceAllRunnable)
        pendingReplaceAllKey = null
        replaceAllBtn?.text = "全替"

        val backups = ArrayList<UndoStack.FieldBackup>()
        val tasks = ArrayList<TextWriter.WriteTask>()
        for ((idx, field) in targets) {
            val newText = TargetScanner.replaceAll(field.text, q, replacement, caseSensitive, useRegex)
            if (newText != field.text) {
                backups.add(UndoStack.FieldBackup(idx, field.text, newText))
                tasks.add(TextWriter.WriteTask(field.node, field.text.length, newText))
            }
        }
        if (tasks.isEmpty()) {
            setStatus("无需替换")
            return
        }

        hideKeyboard()
        setPanelFocusable(false)
        textWriter.applyBatchAsync(tasks) { succeeded, verified, failed ->
            if (succeeded > 0) {
                undoStack.push(UndoStack.UndoEntry(backups, "全替($totalHits)"))
                refreshUndoLabels()
            }
            matches = emptyList()
            cursor = -1
            renderMatches()
            when {
                failed > 0 -> setStatus("已替 $succeeded 处（校验 $verified），$failed 处失败")
                else -> setStatus("已全部替换 $totalHits 处（校验 $verified/${tasks.size}，可撤销）")
            }
        }
    }

    private fun undoLast() {
        val entry = undoStack.pop()
        refreshUndoLabels()
        if (entry == null) {
            setStatus("没有可撤销的操作")
            return
        }
        val freshFields = TargetScanner.collect(service.targetRoots(), includeEmptyEditable = true)
        val tasks = ArrayList<TextWriter.WriteTask>()
        for (bk in entry.backups) {
            val matched = freshFields.firstOrNull { it.editable && it.text == bk.newText }
                ?: freshFields.getOrNull(bk.fieldIndex)?.takeIf { it.editable }
            if (matched != null) {
                tasks.add(TextWriter.WriteTask(matched.node, matched.text.length, bk.oldText))
            }
        }
        if (tasks.isEmpty()) {
            setStatus("撤销失败：未找到对应编辑区域")
            return
        }
        hideKeyboard()
        setPanelFocusable(false)
        textWriter.applyBatchAsync(tasks) { succeeded, verified, failed ->
            when {
                failed > 0 -> setStatus("已撤销 $succeeded 处（校验 $verified），$failed 处失败")
                succeeded > 0 -> setStatus("已撤销「${entry.label}」（剩 ${undoStack.size()} 步可撤）")
                else -> setStatus("撤销失败，请用笔记自带撤销")
            }
        }
    }

    // ---------------- 模板与快捷排版 ----------------

    private fun pickPrimaryEditableField(): TargetScanner.FieldSnapshot? {
        val all = TargetScanner.collect(service.targetRoots(), includeEmptyEditable = true)
            .filter { it.editable }
        if (all.isEmpty()) return null
        val focused = all.firstOrNull { it.node.isFocused }
        if (focused != null) return focused
        val longest = all.maxByOrNull { it.text.length }
        return if (longest != null && longest.text.isNotEmpty()) longest else all.last()
    }

    private fun applyFormat(transform: (String) -> String) {
        val target = pickPrimaryEditableField()
        if (target == null) {
            setStatus("未检测到可编辑正文")
            return
        }
        val newText = transform(target.text)
        if (newText == target.text) {
            setStatus("当前文本无需改动")
            return
        }
        val entry = UndoStack.UndoEntry(listOf(UndoStack.FieldBackup(0, target.text, newText)), "排版")
        hideKeyboard()
        setPanelFocusable(false)
        textWriter.applyTextAsync(target.node, target.text.length, newText) { submitted, verified ->
            if (submitted) {
                undoStack.push(entry)
                refreshUndoLabels()
            }
            setStatus(
                when {
                    verified -> "排版已应用（可点撤销）"
                    submitted -> "已提交排版，请确认正文"
                    else -> "写入失败，请先点击正文光标再试"
                }
            )
        }
    }

    private fun insertTemplate(tpl: TemplateStore.NoteTemplate, overwrite: Boolean) {
        val target = pickPrimaryEditableField()
        if (target == null) {
            setStatus("未检测到可编辑正文")
            return
        }
        val newText = if (overwrite || target.text.isBlank()) {
            tpl.content
        } else {
            target.text.trimEnd('\n') + "\n" + TextLogic.smartDivider(target.text) + "\n" + tpl.content
        }
        val entry = UndoStack.UndoEntry(listOf(UndoStack.FieldBackup(0, target.text, newText)), "模板")
        hideKeyboard()
        setPanelFocusable(false)
        textWriter.applyTextAsync(target.node, target.text.length, newText) { submitted, verified ->
            if (submitted) {
                undoStack.push(entry)
                refreshUndoLabels()
            }
            setStatus(
                when {
                    verified -> "已${if (overwrite) "覆盖" else "插入"}「${tpl.name}」"
                    submitted -> "已提交「${tpl.name}」，请确认正文"
                    else -> "插入失败，请先点击正文再试"
                }
            )
        }
    }

    private fun openTemplateEditor(tpl: TemplateStore.NoteTemplate) {
        editingTplId = tpl.id
        tplEditName?.setText(tpl.name)
        tplEditContent?.setText(tpl.content)
        tplEditBox?.visibility = View.VISIBLE
        setStatus("正在编辑「${tpl.name}」")
    }

    private fun closeTemplateEditor() {
        editingTplId = null
        tplEditBox?.visibility = View.GONE
        hideKeyboard()
        setPanelFocusable(false)
    }

    private fun saveTemplateEdit() {
        val id = editingTplId ?: return
        val name = tplEditName?.text?.toString().orEmpty().trim()
        val content = tplEditContent?.text?.toString().orEmpty()
        if (content.isEmpty()) {
            setStatus("模板内容不能为空")
            return
        }
        if (templateStore.update(id, name, content)) {
            renderTemplates()
            closeTemplateEditor()
            setStatus("已保存模板修改")
        } else {
            setStatus("保存失败")
        }
    }

    private fun exportTemplatesToClipboard() {
        try {
            val json = templateStore.exportJson()
            val cm = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("notes-assist-templates", json))
            setStatus("已导出 ${templateStore.list().size} 条模板 JSON 到剪贴板")
        } catch (_: Throwable) {
            setStatus("导出失败")
        }
    }

    private fun importTemplatesFromClipboard() {
        try {
            val cm = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val raw = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
            if (raw.isBlank()) {
                setStatus("剪贴板为空，请先复制模板 JSON")
                return
            }
            val count = templateStore.importJson(raw)
            when {
                count < 0 -> setStatus("导入失败：剪贴板不是合法模板 JSON")
                count == 0 -> setStatus("没有新增模板（可能已存在）")
                else -> {
                    renderTemplates()
                    setStatus("已成功导入 $count 条新模板")
                }
            }
        } catch (_: Throwable) {
            setStatus("读取剪贴板失败")
        }
    }

    private fun captureCurrentAsTemplate() {
        val all = TargetScanner.collect(service.targetRoots())
        if (all.isEmpty()) {
            setStatus("没读到正文，无法存模板")
            return
        }
        val joined = all.joinToString("\n") { it.text }.trim()
        if (joined.isEmpty()) {
            setStatus("当前笔记为空")
            return
        }
        val firstLine = joined.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val name = firstLine.take(10).ifEmpty { "抓取模板" }
        val saved = templateStore.add(name, joined)
        renderTemplates()
        setStatus("已存为模板「${saved.name}」")
    }

    private fun dumpNodesToClipboard() {
        val dump = TargetScanner.dumpTree(service.targetRoots())
        try {
            val cm = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("note-nodes", dump))
            setStatus("已复制 ${dump.lines().size} 行节点信息到剪贴板")
        } catch (_: Throwable) {
            setStatus("节点复制失败")
        }
    }

    private fun renderTemplates() {
        val box = tplListBox ?: return
        box.removeAllViews()
        val list = templateStore.list()
        if (list.isEmpty()) {
            val empty = TextView(service).apply {
                text = "暂无模板，点「抓当前」或「导入」添加"
                textSize = 11.5f
                setTextColor(0xFF9E9E9E.toInt())
                setPadding(dp(8), dp(6), dp(8), dp(6))
            }
            box.addView(empty)
            return
        }
        for (tpl in list) {
            val row = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(4), dp(6), dp(4))
            }
            val preview = tpl.content.replace("\n", " / ").take(16)
            val info = TextView(service).apply {
                text = "${tpl.name}  $preview"
                textSize = 11.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(0xFF263238.toInt())
            }
            row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(buildMiniBtn("插入", 0xFF1976D2.toInt()) { insertTemplate(tpl, overwrite = false) })
            row.addView(buildMiniBtn("覆盖", 0xFF455A64.toInt()) { insertTemplate(tpl, overwrite = true) })
            row.addView(buildMiniBtn("编", 0xFF7B1FA2.toInt()) { openTemplateEditor(tpl) })
            row.addView(buildMiniBtn("删", 0xFFD32F2F.toInt()) {
                templateStore.delete(tpl.id)
                renderTemplates()
                setStatus("已删除「${tpl.name}」")
            })
            box.addView(row)
        }
    }

    private fun buildMiniBtn(label: String, color: Int, onClick: () -> Unit): TextView {
        return TextView(service).apply {
            text = label
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(color)
            setPadding(dp(5), dp(4), dp(4), dp(4))
            setOnClickListener { onClick() }
        }
    }
}

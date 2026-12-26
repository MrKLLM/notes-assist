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
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max

/**
 * 贴边半透明悬浮球 + 可调节/迷你条/半透明双标签面板（查找替换 / 模板排版）。
 * v2.2 改进：
 * 1. 重新分配按键权重：最常用的「查找」「上一个」「下一个」改为大号主按钮行，替换/撤销/隐列表退居次要小按钮行；
 * 2. 迷你条模式下「↑」「↓」加宽，单手点按更顺手；
 * 3. 输入框去掉原生过长的黑下划线，改用轻盈的圆角底框；
 * 4. 面板展开时隐藏「查」悬浮球，支持背景不透明度与列表高度调节并记忆。
 */
class NoteOverlay(private val service: NotesAccessibilityService) {

    companion object {
        private const val PREFS = "note_assist_ui"
        private const val KEY_ALPHA_PCT = "panel_alpha_pct"
        private const val KEY_LIST_HEIGHT_DP = "list_height_dp"
        private const val KEY_PANEL_Y = "panel_y_px"
        private const val DEFAULT_ALPHA_PCT = 84
        private const val DEFAULT_LIST_HEIGHT_DP = 96
    }

    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val templateStore = TemplateStore(service)
    private val prefs = service.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private var ball: TextView? = null
    private var ballParams: WindowManager.LayoutParams? = null
    private val dimBallRunnable = Runnable { dimAndTuckBall() }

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
    private var statusView: TextView? = null
    private var findScroll: ScrollView? = null
    private var listBox: LinearLayout? = null
    private var tplScroll: ScrollView? = null
    private var tplListBox: LinearLayout? = null

    private var alphaPct: Int = prefs.getInt(KEY_ALPHA_PCT, DEFAULT_ALPHA_PCT).coerceIn(35, 100)
    private var listHeightDp: Int = prefs.getInt(KEY_LIST_HEIGHT_DP, DEFAULT_LIST_HEIGHT_DP).coerceIn(0, 220)

    private var fields: List<TargetScanner.FieldSnapshot> = emptyList()
    private var matches: List<TargetScanner.Match> = emptyList()
    private var activeQuery: String = ""
    private var cursor: Int = -1

    private var lastUndo: List<Pair<AccessibilityNodeInfo, String>> = emptyList()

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
        hidePanel()
        hideBall()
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

    // ---------------- 贴边半透明悬浮球 ----------------

    fun isBallShown(): Boolean = ball != null

    fun showBall() {
        if (ball != null) {
            if (panelRoot == null) {
                ball?.visibility = View.VISIBLE
                wakeBall()
                scheduleDimBall()
            }
            return
        }
        val size = dp(46)
        val view = TextView(service).apply {
            text = "查"
            setTextColor(Color.WHITE)
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF1E88E5.toInt())
                setStroke(dp(2), 0x88FFFFFF.toInt())
            }
            contentDescription = "笔记助手"
        }

        val lp = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenWidth() - size).coerceAtLeast(0)
            y = (screenHeight() / 3).coerceAtLeast(0)
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    wakeBall()
                    downX = event.rawX
                    downY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) dragging = true
                    lp.x = (startX + dx).toInt().coerceIn(0, (screenWidth() - size).coerceAtLeast(0))
                    lp.y = (startY + dy).toInt().coerceIn(dp(24), (screenHeight() - size - dp(24)).coerceAtLeast(dp(24)))
                    try {
                        wm.updateViewLayout(v, lp)
                    } catch (_: Throwable) {
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!dragging) {
                        togglePanel()
                    } else {
                        val mid = screenWidth() / 2
                        lp.x = if (lp.x + size / 2 < mid) 0 else (screenWidth() - size).coerceAtLeast(0)
                        try {
                            wm.updateViewLayout(v, lp)
                        } catch (_: Throwable) {
                        }
                    }
                    scheduleDimBall()
                    true
                }
                else -> false
            }
        }

        try {
            wm.addView(view, lp)
        } catch (_: Throwable) {
            return
        }
        ball = view
        ballParams = lp
        if (panelRoot != null) {
            view.visibility = View.GONE
        } else {
            scheduleDimBall()
        }
    }

    private fun wakeBall() {
        mainHandler.removeCallbacks(dimBallRunnable)
        val v = ball ?: return
        val lp = ballParams ?: return
        v.alpha = 1.0f
        val size = lp.width
        val maxX = (screenWidth() - size).coerceAtLeast(0)
        if (lp.x < 0) lp.x = 0
        if (lp.x > maxX) lp.x = maxX
        try {
            wm.updateViewLayout(v, lp)
        } catch (_: Throwable) {
        }
    }

    private fun scheduleDimBall() {
        mainHandler.removeCallbacks(dimBallRunnable)
        if (panelRoot == null) {
            mainHandler.postDelayed(dimBallRunnable, 2400L)
        }
    }

    private fun dimAndTuckBall() {
        if (panelRoot != null) return
        val v = ball ?: return
        val lp = ballParams ?: return
        v.alpha = 0.42f
        val size = lp.width
        val tuck = size / 3
        val mid = screenWidth() / 2
        lp.x = if (lp.x + size / 2 < mid) -tuck else screenWidth() - size + tuck
        try {
            wm.updateViewLayout(v, lp)
        } catch (_: Throwable) {
        }
    }

    fun hideBall() {
        mainHandler.removeCallbacks(dimBallRunnable)
        val view = ball ?: return
        try {
            wm.removeView(view)
        } catch (_: Throwable) {
        }
        ball = null
        ballParams = null
    }

    // ---------------- 面板 ----------------

    fun togglePanel() {
        if (panelRoot != null) hidePanel() else showPanel()
    }

    fun showPanel() {
        mainHandler.removeCallbacks(dimBallRunnable)
        ball?.visibility = View.GONE
        if (panelRoot == null) buildPanel()
        setMiniMode(false)
        switchTab(activeTab)
        applyAppearance()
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
        statusView = null
        findScroll = null
        listBox = null
        tplScroll = null
        tplListBox = null
        if (ball != null) {
            ball?.visibility = View.VISIBLE
            wakeBall()
            scheduleDimBall()
        }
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

        // 输入行 1：查找词（轻盈圆角框，无刺眼长黑线）+ 区分大小写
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
            textSize = 11f
            setTextColor(0xFF455A64.toInt())
            setPadding(0, 0, dp(2), 0)
        }
        findRow.addView(caseBox)
        findBox.addView(findRow)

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
        secondaryRow.addView(buildSecondaryBtn("全替") { replaceAllFields() }, secondaryWeightParams())
        secondaryRow.addView(buildSecondaryBtn("撤销") { undoLast() }, secondaryWeightParams())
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
        toolRow.addView(buildSecondaryBtn("抓当前存模板") { captureCurrentAsTemplate() }, secondaryWeightParams())
        toolRow.addView(buildSecondaryBtn("撤销") { undoLast() }, secondaryWeightParams())
        toolRow.addView(buildSecondaryBtn("节点调试") { dumpNodesToClipboard() }, secondaryWeightParams())
        tplBox.addView(toolRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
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

    private fun doSearch() {
        val q = inputFind?.text?.toString().orEmpty().trim()
        if (q.isEmpty()) {
            setStatus("请先输入查找词")
            return
        }
        hideKeyboard()
        setPanelFocusable(false)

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

        matches = TargetScanner.findMatches(fields, q, caseSensitive)
        renderMatches()
        if (matches.isEmpty()) {
            setStatus("未找到「$q」")
        } else {
            jumpTo(matches[0], 0)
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

        val limit = minOf(matches.size, 60)
        for (i in 0 until limit) {
            val match = matches[i]
            val field = fields.getOrNull(match.fieldIndex) ?: continue
            val snip = TargetScanner.snippetWithHighlight(field.text, match.start, match.end, radius = 14)
            val prefix = "${i + 1}. "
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
                setTextColor(0xFF263238.toInt())
                setPadding(dp(6), dp(5), dp(6), dp(5))
                setOnClickListener { jumpTo(match, i) }
            }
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
            // 先把目标编辑块滚进屏幕并聚焦，确保小米笔记执行 bringPointIntoView 自动滚到命中行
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

    // ---------------- 替换与撤销 ----------------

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
        lastUndo = listOf(field.node to field.text)

        hideKeyboard()
        setPanelFocusable(false)
        applyTextAsync(field.node, field.text.length, newText) { submitted, verified ->
            doSearch()
            when {
                verified -> setStatus("已替第 ${index + 1} 处，剩 ${matches.size} 处")
                submitted -> setStatus("已提交替换，请确认正文")
                else -> setStatus("替换失败，请先点进正文再试")
            }
        }
    }

    private fun replaceAllFields() {
        val q = inputFind?.text?.toString().orEmpty().trim()
        if (q.isEmpty()) {
            doSearch()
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

        val targets = fields.filter { it.editable && TargetScanner.contains(it.text, q, caseSensitive) }
        if (targets.isEmpty()) {
            setStatus("没有「$q」可替换")
            return
        }

        lastUndo = targets.map { it.node to it.text }
        hideKeyboard()
        setPanelFocusable(false)

        mainHandler.postDelayed({
            var done = 0
            var rejected = 0
            for (field in targets) {
                val newText = TargetScanner.replaceAll(field.text, q, replacement, caseSensitive)
                if (applyTextDirect(field.node, newText)) done++ else rejected++
            }
            matches = emptyList()
            renderMatches()
            when {
                rejected > 0 -> setStatus("已替 $done 处，$rejected 处被拒")
                else -> setStatus("已在 $done 处完成全部替换")
            }
        }, 60L)
    }

    private fun undoLast() {
        val backup = lastUndo
        if (backup.isEmpty()) {
            setStatus("没有可撤销的操作")
            return
        }
        hideKeyboard()
        setPanelFocusable(false)
        mainHandler.postDelayed({
            var restored = 0
            for ((node, oldText) in backup) {
                if (applyTextDirect(node, oldText)) restored++
            }
            if (restored > 0) {
                lastUndo = emptyList()
                setStatus("已撤销上次修改")
            } else {
                setStatus("撤销失败，请用笔记自带撤销")
            }
        }, 60L)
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
        lastUndo = listOf(target.node to target.text)
        hideKeyboard()
        setPanelFocusable(false)
        applyTextAsync(target.node, target.text.length, newText) { submitted, verified ->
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
        lastUndo = listOf(target.node to target.text)
        hideKeyboard()
        setPanelFocusable(false)
        applyTextAsync(target.node, target.text.length, newText) { submitted, verified ->
            setStatus(
                when {
                    verified -> "已${if (overwrite) "覆盖" else "插入"}「${tpl.name}」"
                    submitted -> "已提交「${tpl.name}」，请确认正文"
                    else -> "插入失败，请先点击正文再试"
                }
            )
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
                text = "暂无模板，点「抓当前存模板」添加"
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
            val preview = tpl.content.replace("\n", " / ").take(20)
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
            setPadding(dp(6), dp(4), dp(4), dp(4))
            setOnClickListener { onClick() }
        }
    }

    // ---------------- 文本写回（含焦点释放与剪贴板恢复） ----------------

    private fun applyTextDirect(node: AccessibilityNodeInfo, newText: String): Boolean {
        node.refresh()
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun applyTextAsync(
        node: AccessibilityNodeInfo,
        oldLength: Int,
        newText: String,
        onDone: (submitted: Boolean, verified: Boolean) -> Unit
    ) {
        mainHandler.postDelayed({
            if (applyTextDirect(node, newText)) {
                mainHandler.postDelayed({
                    node.refresh()
                    val actual = node.text?.toString().orEmpty()
                    onDone(true, actual == newText)
                }, 80L)
                return@postDelayed
            }

            try {
                val cm = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val savedClip = cm.primaryClip
                cm.setPrimaryClip(ClipData.newPlainText("note-assist", newText))
                node.refresh()
                node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                mainHandler.postDelayed({
                    val sel = Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, oldLength)
                    }
                    node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
                    val pasted = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                    mainHandler.postDelayed({
                        try {
                            if (savedClip != null) cm.setPrimaryClip(savedClip)
                        } catch (_: Throwable) {
                        }
                        node.refresh()
                        val actual = node.text?.toString().orEmpty()
                        onDone(pasted, pasted && actual == newText)
                    }, 150L)
                }, 70L)
            } catch (_: Throwable) {
                onDone(false, false)
            }
        }, 70L)
    }
}

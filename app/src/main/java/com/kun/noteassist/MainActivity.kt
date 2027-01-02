package com.kun.noteassist

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max

/**
 * 卡片式状态面板与权限引导页（零第三方依赖，纯原生 Android View）。
 * v2.4.0：
 * - 状态卡片与权限引导步骤徽章；
 * - 多品牌笔记应用白名单芯片（小米/华为/荣耀/OPPO/vivo/三星/Obsidian/Notion）+ 自定义包名管理；
 * - 未连接无障碍时也可预先切换白名单与显示范围，持久化至 SharedPreferences。
 */
class MainActivity : Activity() {

    companion object {
        @Volatile
        var isInForeground: Boolean = false
            private set
    }

    private lateinit var whitelistStore: AppWhitelistStore
    private lateinit var statusBadgeView: TextView
    private lateinit var accStateView: TextView
    private lateinit var overlayStateView: TextView
    private lateinit var scopeStateView: TextView
    private lateinit var modeButton: Button
    private lateinit var ballButton: Button
    private lateinit var presetBox: LinearLayout
    private lateinit var customBox: LinearLayout
    private lateinit var customPkgInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        whitelistStore = AppWhitelistStore(this)
        setContentView(buildContentView())
    }

    override fun onResume() {
        super.onResume()
        isInForeground = true
        NotesAccessibilityService.instance?.notifyAppForegroundChanged()
        refreshStatus()
        renderWhitelistChips()
    }

    override fun onPause() {
        isInForeground = false
        super.onPause()
        NotesAccessibilityService.instance?.notifyAppForegroundChanged()
    }

    private fun dp(v: Int): Int = if (v == 0) 0 else max(1, (v * resources.displayMetrics.density).toInt())

    private fun cardDrawable(bg: Int = Color.WHITE, stroke: Int = 0xFFE2E8F0.toInt()): GradientDrawable =
        GradientDrawable().apply {
            setColor(bg)
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), stroke)
        }

    private fun pillDrawable(bg: Int, stroke: Int = bg): GradientDrawable =
        GradientDrawable().apply {
            setColor(bg)
            cornerRadius = dp(999).toFloat()
            setStroke(dp(1), stroke)
        }

    private fun buildCard(bg: Int = Color.WHITE): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardDrawable(bg)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(12)
            }
        }

    private fun buildStyledButton(label: String, bgColor: Int, textColor: Int, strokeColor: Int = bgColor): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), strokeColor)
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }

    private fun sectionTitle(title: String): TextView =
        TextView(this).apply {
            text = title
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF0F172A.toInt())
            setPadding(0, 0, 0, dp(6))
        }

    private fun buildContentView(): ScrollView {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(0xFFF4F6FA.toInt())
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(24))
        }

        // 1. Header Card
        val headerCard = buildCard(0xFF1565C0.toInt()).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF1565C0.toInt(), 0xFF1E88E5.toInt())
            ).apply {
                cornerRadius = dp(18).toFloat()
            }
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = "笔记查找替换助手"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(TextView(this).apply {
            text = "v2.4.2"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFE3F2FD.toInt())
            background = pillDrawable(0x33FFFFFF, 0x55FFFFFF)
            setPadding(dp(8), dp(3), dp(8), dp(3))
        })
        headerCard.addView(titleRow)
        headerCard.addView(TextView(this).apply {
            text = "零第三方依赖 · 无网络权限 · 纯离线悬浮查找替换、正则与模板排版"
            textSize = 12f
            setTextColor(0xFFE3F2FD.toInt())
            setPadding(0, dp(6), 0, 0)
        })
        root.addView(headerCard)

        // 2. Live Status Card
        val statusCard = buildCard()
        val statusHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusHeader.addView(TextView(this).apply {
            text = "运行状态"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF0F172A.toInt())
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        statusBadgeView = TextView(this).apply {
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        statusHeader.addView(statusBadgeView)
        statusCard.addView(statusHeader)

        val metricsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        accStateView = buildStatusMetric(metricsRow, "无障碍服务")
        overlayStateView = buildStatusMetric(metricsRow, "悬浮窗权限")
        scopeStateView = buildStatusMetric(metricsRow, "生效范围")
        statusCard.addView(metricsRow)
        root.addView(statusCard)

        // 3. Permission Setup Card
        val permCard = buildCard()
        permCard.addView(sectionTitle("权限开启"))
        permCard.addView(TextView(this).apply {
            text = "按顺序完成以下两项本地权限即可使用（全程不联网）："
            textSize = 12f
            setTextColor(0xFF64748B.toInt())
        })
        permCard.addView(buildStyledButton("1. 去开启无障碍服务", 0xFF1976D2.toInt(), Color.WHITE).apply {
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    Toast.makeText(this@MainActivity, "在「已下载的服务」里开启「笔记查找替换助手」", Toast.LENGTH_LONG).show()
                } catch (_: Throwable) {
                    Toast.makeText(this@MainActivity, "请手动进入：设置 → 更多设置 → 无障碍", Toast.LENGTH_LONG).show()
                }
            }
        })
        permCard.addView(buildStyledButton("2. 授权「显示在其他应用上层」", 0xFFF1F5F9.toInt(), 0xFF1E293B.toInt(), 0xFFCBD5E1.toInt()).apply {
            setOnClickListener {
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                } catch (_: Throwable) {
                    Toast.makeText(this@MainActivity, "请手动到 设置 → 应用设置 → 其他权限 里开启", Toast.LENGTH_LONG).show()
                }
            }
        })
        root.addView(permCard)

        // 4. Display Scope & Multi-brand Whitelist Card
        val scopeCard = buildCard()
        scopeCard.addView(sectionTitle("显示范围与多品牌笔记适配"))
        scopeCard.addView(TextView(this).apply {
            text = "默认仅在勾选的白名单笔记应用内自动弹出悬浮球，切出自动隐藏。"
            textSize = 12f
            setTextColor(0xFF64748B.toInt())
        })

        modeButton = buildStyledButton("显示范围：仅白名单笔记", 0xFFE3F2FD.toInt(), 0xFF1565C0.toInt(), 0xFF90CAF9.toInt()).apply {
            setOnClickListener {
                val prefs = getSharedPreferences(NotesAccessibilityService.PREFS, MODE_PRIVATE)
                val current = prefs.getBoolean(NotesAccessibilityService.KEY_ONLY_IN_NOTES, true)
                val next = !current
                prefs.edit().putBoolean(NotesAccessibilityService.KEY_ONLY_IN_NOTES, next).apply()
                NotesAccessibilityService.instance?.setOnlyInNotesMode(next)
                refreshStatus()
                Toast.makeText(
                    this@MainActivity,
                    if (next) "已切换：仅白名单笔记自动显隐" else "已切换：所有应用都显示悬浮球",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        scopeCard.addView(modeButton)

        ballButton = buildStyledButton("停用悬浮球", 0xFFF8FAFC.toInt(), 0xFF334155.toInt(), 0xFFCBD5E1.toInt()).apply {
            setOnClickListener {
                val prefs = getSharedPreferences(NotesAccessibilityService.PREFS, MODE_PRIVATE)
                val current = prefs.getBoolean(NotesAccessibilityService.KEY_BALL_ENABLED, true)
                val next = !current
                prefs.edit().putBoolean(NotesAccessibilityService.KEY_BALL_ENABLED, next).apply()
                NotesAccessibilityService.instance?.setBallVisible(next)
                refreshStatus()
                Toast.makeText(this@MainActivity, if (next) "悬浮球功能已启用" else "悬浮球已停用", Toast.LENGTH_SHORT).show()
            }
        }
        scopeCard.addView(ballButton)

        scopeCard.addView(TextView(this).apply {
            text = "内置笔记白名单（点击开关）："
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF334155.toInt())
            setPadding(0, dp(14), 0, dp(6))
        })
        presetBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scopeCard.addView(presetBox)

        scopeCard.addView(TextView(this).apply {
            text = "自定义应用包名（如 md.obsidian）："
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF334155.toInt())
            setPadding(0, dp(12), 0, dp(6))
        })
        val addRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        customPkgInput = EditText(this).apply {
            hint = "输入包名，如 com.example.notes"
            textSize = 12.5f
            isSingleLine = true
            setTextColor(0xFF0F172A.toInt())
            setHintTextColor(0xFF94A3B8.toInt())
            background = GradientDrawable().apply {
                setColor(0xFFF8FAFC.toInt())
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), 0xFFCBD5E1.toInt())
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        addRow.addView(customPkgInput, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addRow.addView(Button(this).apply {
            text = "添加"
            isAllCaps = false
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(0xFF1976D2.toInt())
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(12), dp(6), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(8) }
            setOnClickListener {
                val pkg = customPkgInput.text?.toString().orEmpty().trim()
                if (whitelistStore.addCustom(pkg)) {
                    customPkgInput.setText("")
                    NotesAccessibilityService.instance?.notifyWhitelistChanged()
                    renderWhitelistChips()
                    refreshStatus()
                    Toast.makeText(this@MainActivity, "已添加 $pkg", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@MainActivity, "包名格式不正确或已存在", Toast.LENGTH_SHORT).show()
                }
            }
        })
        scopeCard.addView(addRow)
        customBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        scopeCard.addView(customBox)
        root.addView(scopeCard)

        // 5. Usage Guide Card
        val guideCard = buildCard()
        guideCard.addView(sectionTitle("使用与多机型兼容提示"))
        guideCard.addView(TextView(this).apply {
            text = "1. Android 13/14+ 侧载若提示「受限设置」：长按应用图标 → 应用信息 → 右上角 ⋮ → 允许受限设置。\n" +
                "2. 默认勾选小米笔记，可在上方一键开启华为、荣耀、OPPO、vivo、三星、Obsidian、Notion 或添加自定义包名。\n" +
                "3. 原生文本编辑框支持完整查找、定位、替换、模板与多步撤销；富文本块/WebView 编辑器（如 Obsidian/Notion/部分新版手写块笔记）可能仅支持查找，或替换后覆盖原有富文本格式；超长分段加载笔记仅扫描已加载段落。\n" +
                "4. 查找替换支持正则、搜索历史与 15 步撤销；全替需 3.5 秒内再点确认；模板支持在线编辑与 JSON 导入/导出。\n" +
                "5. 防杀后台：在系统应用信息中将省电策略设为「无限制」并允许后台运行。"
            textSize = 12.5f
            setTextColor(0xFF475569.toInt())
            setLineSpacing(dp(4).toFloat(), 1f)
        })
        root.addView(guideCard)

        root.addView(TextView(this).apply {
            text = "隐私承诺：零 INTERNET 权限 · 零第三方 SDK · 所有模板与历史仅保存在本机"
            textSize = 11.5f
            gravity = Gravity.CENTER
            setTextColor(0xFF94A3B8.toInt())
            setPadding(0, dp(4), 0, 0)
        })

        scroll.addView(root)
        return scroll
    }

    private fun buildStatusMetric(parent: LinearLayout, label: String): TextView {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardDrawable(0xFFF8FAFC.toInt(), 0xFFE2E8F0.toInt())
            setPadding(dp(8), dp(8), dp(8), dp(8))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(3)
                rightMargin = dp(3)
            }
        }
        col.addView(TextView(this).apply {
            text = label
            textSize = 10.5f
            setTextColor(0xFF64748B.toInt())
        })
        val valView = TextView(this).apply {
            text = "--"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        }
        col.addView(valView)
        parent.addView(col)
        return valView
    }

    private fun renderWhitelistChips() {
        presetBox.removeAllViews()
        val enabled = whitelistStore.enabledPresetIds()
        val presets = AppWhitelistStore.PRESETS
        var i = 0
        while (i < presets.size) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }
            for (j in 0 until 2) {
                val preset = presets.getOrNull(i + j)
                if (preset != null) {
                    val isOn = preset.id in enabled
                    row.addView(TextView(this).apply {
                        text = (if (isOn) "✓ " else "+ ") + preset.label
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        setTextColor(if (isOn) 0xFF1565C0.toInt() else 0xFF475569.toInt())
                        background = pillDrawable(
                            if (isOn) 0xFFE3F2FD.toInt() else 0xFFF1F5F9.toInt(),
                            if (isOn) 0xFF64B5F6.toInt() else 0xFFCBD5E1.toInt()
                        )
                        setPadding(dp(10), dp(7), dp(10), dp(7))
                        setOnClickListener {
                            whitelistStore.togglePreset(preset.id)
                            NotesAccessibilityService.instance?.notifyWhitelistChanged()
                            renderWhitelistChips()
                            refreshStatus()
                        }
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (j == 0) rightMargin = dp(4) else leftMargin = dp(4)
                    })
                } else {
                    row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                }
            }
            presetBox.addView(row)
            i += 2
        }

        customBox.removeAllViews()
        val customs = whitelistStore.customPackages()
        for (pkg in customs) {
            val itemRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pillDrawable(0xFFF8FAFC.toInt(), 0xFFCBD5E1.toInt())
                setPadding(dp(12), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(4) }
            }
            itemRow.addView(TextView(this).apply {
                text = pkg
                textSize = 12f
                setTextColor(0xFF1E293B.toInt())
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            itemRow.addView(TextView(this).apply {
                text = "移除"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(0xFFD32F2F.toInt())
                setPadding(dp(8), dp(2), dp(4), dp(2))
                setOnClickListener {
                    whitelistStore.removeCustom(pkg)
                    NotesAccessibilityService.instance?.notifyWhitelistChanged()
                    renderWhitelistChips()
                    refreshStatus()
                }
            })
            customBox.addView(itemRow)
        }
    }

    private fun refreshStatus() {
        val serviceOn = isServiceEnabled()
        val connected = serviceOn && NotesAccessibilityService.isRunning()
        val overlayOk = Settings.canDrawOverlays(this)
        val prefs = getSharedPreferences(NotesAccessibilityService.PREFS, MODE_PRIVATE)
        val onlyNotes = prefs.getBoolean(NotesAccessibilityService.KEY_ONLY_IN_NOTES, true)
        val enabled = prefs.getBoolean(NotesAccessibilityService.KEY_BALL_ENABLED, true)

        val allGood = connected && overlayOk
        statusBadgeView.text = when {
            !serviceOn -> "待开启"
            !connected -> "连接中"
            allGood -> "就绪"
            else -> "缺悬浮窗权限"
        }
        statusBadgeView.setTextColor(if (allGood) 0xFF1B5E20.toInt() else 0xFFB71C1C.toInt())
        statusBadgeView.background = pillDrawable(
            if (allGood) 0xFFE8F5E9.toInt() else 0xFFFFEBEE.toInt(),
            if (allGood) 0xFF81C784.toInt() else 0xFFEF9A9A.toInt()
        )

        accStateView.text = when {
            connected -> "已连接"
            serviceOn -> "连接中"
            else -> "未开启"
        }
        accStateView.setTextColor(if (connected) 0xFF2E7D32.toInt() else 0xFFC62828.toInt())

        overlayStateView.text = if (overlayOk) "已授权" else "未授权"
        overlayStateView.setTextColor(if (overlayOk) 0xFF2E7D32.toInt() else 0xFFD97706.toInt())

        scopeStateView.text = if (onlyNotes) whitelistStore.summaryLabel() else "全局显示"
        scopeStateView.setTextColor(0xFF1565C0.toInt())

        modeButton.text = if (onlyNotes) "显示范围：仅白名单笔记（点击切全局）" else "显示范围：所有应用（点击切白名单）"
        ballButton.text = if (enabled) "停用悬浮球" else "启用悬浮球"
    }

    private fun isServiceEnabled(): Boolean {
        val raw = try {
            Settings.Secure.getString(contentResolver, "enabled_accessibility_services").orEmpty()
        } catch (_: Throwable) {
            ""
        }
        val full = "$packageName/${NotesAccessibilityService::class.java.name}"
        val short = "$packageName/.NotesAccessibilityService"
        return raw.contains(full) || raw.contains(short)
    }
}

package com.kun.noteassist

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var statusView: TextView
    private lateinit var modeButton: Button
    private lateinit var ballButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildContentView())
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun buildContentView(): ScrollView {
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (18 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(Color.WHITE)
        }

        root.addView(TextView(this).apply {
            text = "笔记助手（查找 / 模板）"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFF1976D2.toInt())
        })

        root.addView(TextView(this).apply {
            text = "默认只在小米笔记里自动弹出贴边悬浮球，支持单篇查找定位、替换撤销、符号化模板与快捷排版。"
            textSize = 13f
            setTextColor(0xFF616161.toInt())
            setPadding(0, 8, 0, 18)
        })

        statusView = TextView(this).apply {
            textSize = 14f
            setPadding(0, 0, 0, 14)
        }
        root.addView(statusView)

        root.addView(Button(this).apply {
            text = "1. 去开启无障碍服务"
            isAllCaps = false
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    Toast.makeText(this@MainActivity, "在「已下载的服务」里开启「笔记查找替换助手」", Toast.LENGTH_LONG).show()
                } catch (_: Throwable) {
                    Toast.makeText(this@MainActivity, "无法跳转，请手动进入：设置 → 更多设置 → 无障碍", Toast.LENGTH_LONG).show()
                }
            }
        })

        root.addView(Button(this).apply {
            text = "2. 授权「显示在其他应用上层」（用于面板打字）"
            isAllCaps = false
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

        modeButton = Button(this).apply {
            text = "显示范围：仅在小米笔记"
            isAllCaps = false
            setOnClickListener {
                val svc = NotesAccessibilityService.instance
                if (svc == null) {
                    Toast.makeText(this@MainActivity, "请先开启无障碍服务", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val next = !svc.isOnlyInNotesMode()
                svc.setOnlyInNotesMode(next)
                refreshStatus()
                Toast.makeText(
                    this@MainActivity,
                    if (next) "已切换：仅在小米笔记里自动出现" else "已切换：所有应用都显示悬浮球",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        root.addView(modeButton)

        ballButton = Button(this).apply {
            text = "悬浮球开关"
            isAllCaps = false
            setOnClickListener {
                val svc = NotesAccessibilityService.instance
                if (svc == null) {
                    Toast.makeText(this@MainActivity, "请先开启无障碍服务", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val next = !svc.isBallEnabled()
                svc.setBallVisible(next)
                refreshStatus()
                Toast.makeText(this@MainActivity, if (next) "悬浮球功能已启用" else "悬浮球已停用", Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(ballButton)

        root.addView(TextView(this).apply {
            text = "使用说明（Redmi K50 / HyperOS）"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 22, 0, 8)
        })

        root.addView(TextView(this).apply {
            text = "1. 如果系统提示「受限设置」不让开无障碍：长按本应用图标 → 应用信息 → 右上角三个点 → 允许受限设置，再回去开无障碍即可。\n" +
                "2. 开启上面两项权限后，直接打开「小米笔记」，屏幕边缘会自动出现半透明蓝色「查」滑块；切出笔记自动隐藏。\n" +
                "3. 展开面板后可在「查找替换」与「模板排版」之间切换，支持一键插入分割线、补前点/序号、抓取当前笔记存为模板，改错可点「撤销上次」。\n" +
                "4. 防杀后台建议：应用信息 → 省电策略 → 设为「无限制」。"
            textSize = 13f
            setTextColor(0xFF424242.toInt())
            setLineSpacing(6f, 1f)
        })

        root.addView(TextView(this).apply {
            text = "隐私说明：本应用无网络权限、全程离线，所有模板和临时文本仅保存在本机。"
            textSize = 12f
            setTextColor(0xFF9E9E9E.toInt())
            setPadding(0, 20, 0, 0)
        })

        scroll.addView(root)
        return scroll
    }

    private fun refreshStatus() {
        val serviceOn = isServiceEnabled()
        val connected = serviceOn && NotesAccessibilityService.isRunning()
        val overlayOk = Settings.canDrawOverlays(this)
        val svc = NotesAccessibilityService.instance
        val onlyNotes = svc?.isOnlyInNotesMode() ?: true
        val enabled = svc?.isBallEnabled() ?: true

        statusView.text = when {
            !serviceOn -> "当前状态：无障碍服务未开启（功能不可用）"
            !connected -> "当前状态：服务已开启，正在连接中……"
            else -> "当前状态：已连接｜" +
                (if (onlyNotes) "仅小米笔记自动显隐" else "全局显示") +
                "｜悬浮窗输入权限" + (if (overlayOk) "已授权" else "未授权")
        }
        statusView.setTextColor(if (connected && overlayOk) 0xFF2E7D32.toInt() else 0xFFC62828.toInt())
        modeButton.text = if (onlyNotes) "显示范围：仅在小米笔记（点击切全局）" else "显示范围：所有应用（点击切仅小米笔记）"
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

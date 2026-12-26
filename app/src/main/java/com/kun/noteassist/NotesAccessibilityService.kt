package com.kun.noteassist

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager

/**
 * 无障碍服务（v2.2 稳定显隐版）：
 * - 以 windows 列表中真正的顶层 TYPE_APPLICATION 窗口为准，避免被弹窗/输入法/系统悬浮条误判而自动隐藏；
 * - 隐藏增加 400ms 防抖：切出小米笔记才隐藏，打开面板或点笔记空白/编辑态切换不会自己关掉；
 * - 只要处于小米笔记内（无论有没有光标），悬浮球都会稳定显示。
 */
class NotesAccessibilityService : AccessibilityService() {

    companion object {
        const val PREFS = "note_assist"
        const val KEY_BALL_ENABLED = "ball_visible"
        const val KEY_ONLY_IN_NOTES = "only_in_notes"
        private const val HIDE_DEBOUNCE_MS = 400L

        private val TRANSIENT_PACKAGES = setOf(
            "com.android.systemui",
            "android",
            "com.miui.securitycenter",
            "com.lbe.security.miui",
            "com.miui.contentextension",
            "com.miui.touchassistant",
            "com.xiaomi.misettings"
        )

        @Volatile
        var instance: NotesAccessibilityService? = null
            private set

        fun isRunning(): Boolean = instance != null
    }

    private var overlay: NoteOverlay? = null
    private lateinit var whitelistStore: AppWhitelistStore
    private var imePackages: Set<String> = emptySet()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val delayedHideRunnable = Runnable {
        if (!isBallEnabled()) {
            overlay?.hidePanel()
            overlay?.hideBall()
            return@Runnable
        }
        if (!isOnlyInNotesMode()) return@Runnable
        val topPkg = currentForegroundAppPackage()
        if (topPkg.isNotEmpty() && !whitelistStore.isAllowed(topPkg)) {
            overlay?.hidePanel()
            overlay?.hideBall()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        whitelistStore = AppWhitelistStore(this)
        imePackages = loadImePackages()
        syncBallVisibility()
    }

    fun getWhitelistStore(): AppWhitelistStore {
        if (!this::whitelistStore.isInitialized) {
            whitelistStore = AppWhitelistStore(this)
        }
        return whitelistStore
    }

    fun notifyWhitelistChanged() {
        syncBallVisibility()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return
        if (pkg in TRANSIENT_PACKAGES || pkg in imePackages) return
        if (!isBallEnabled()) return

        if (!isOnlyInNotesMode()) {
            mainHandler.removeCallbacks(delayedHideRunnable)
            ensureOverlay().showBall()
            return
        }

        val store = getWhitelistStore()
        val topPkg = currentForegroundAppPackage()
        val effectivePkg = topPkg.ifEmpty { pkg }

        if (store.isAllowed(effectivePkg) || store.isAllowed(pkg)) {
            mainHandler.removeCallbacks(delayedHideRunnable)
            ensureOverlay().showBall()
        } else {
            mainHandler.removeCallbacks(delayedHideRunnable)
            mainHandler.postDelayed(delayedHideRunnable, HIDE_DEBOUNCE_MS)
        }
    }

    override fun onInterrupt() {}

    private val restoreImeRunnable = Runnable { restoreKeyboardMode() }

    /** 跳转定位时短暂抑制系统输入法弹出，避免挡住正文，超时自动恢复正常弹键盘。 */
    fun suppressKeyboardBriefly(durationMs: Long = 520L) {
        mainHandler.removeCallbacks(restoreImeRunnable)
        try {
            softKeyboardController.showMode = SHOW_MODE_HIDDEN
        } catch (_: Throwable) {
        }
        mainHandler.postDelayed(restoreImeRunnable, durationMs)
    }

    fun restoreKeyboardMode() {
        mainHandler.removeCallbacks(restoreImeRunnable)
        try {
            if (softKeyboardController.showMode != SHOW_MODE_AUTO) {
                softKeyboardController.showMode = SHOW_MODE_AUTO
            }
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        restoreKeyboardMode()
        mainHandler.removeCallbacksAndMessages(null)
        overlay?.destroy()
        overlay = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun loadImePackages(): Set<String> {
        return try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.enabledInputMethodList.mapNotNull { it.packageName }.toSet()
        } catch (_: Throwable) {
            emptySet()
        }
    }

    private fun ensureOverlay(): NoteOverlay {
        val existing = overlay
        if (existing != null) return existing
        val created = NoteOverlay(this)
        overlay = created
        return created
    }

    fun isBallEnabled(): Boolean =
        getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_BALL_ENABLED, true)

    fun setBallVisible(visible: Boolean) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_BALL_ENABLED, visible).apply()
        syncBallVisibility()
    }

    fun isOnlyInNotesMode(): Boolean =
        getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ONLY_IN_NOTES, true)

    fun setOnlyInNotesMode(onlyInNotes: Boolean) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ONLY_IN_NOTES, onlyInNotes).apply()
        syncBallVisibility()
    }

    fun isBallVisible(): Boolean = overlay?.isBallShown() == true

    private fun syncBallVisibility() {
        mainHandler.removeCallbacks(delayedHideRunnable)
        if (!isBallEnabled()) {
            overlay?.hidePanel()
            overlay?.hideBall()
            return
        }
        if (!isOnlyInNotesMode()) {
            ensureOverlay().showBall()
            return
        }
        val activePkg = currentForegroundAppPackage()
        if (getWhitelistStore().isAllowed(activePkg)) {
            ensureOverlay().showBall()
        } else {
            overlay?.hidePanel()
            overlay?.hideBall()
        }
    }

    private fun currentForegroundAppPackage(): String {
        val self = packageName
        val store = getWhitelistStore()
        try {
            val winList = windows ?: emptyList()
            val apps = winList
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .sortedByDescending {
                    when {
                        it.isActive -> 2
                        it.isFocused -> 1
                        else -> 0
                    }
                }
            val matchedWindowPkg = apps.mapNotNull { it.root?.packageName?.toString() }.firstOrNull { store.isAllowed(it) }
            val topApp = apps.firstOrNull { win ->
                val pkg = win.root?.packageName?.toString().orEmpty()
                pkg.isNotEmpty() && pkg != self && pkg !in TRANSIENT_PACKAGES && pkg !in imePackages
            }
            val topPkg = topApp?.root?.packageName?.toString().orEmpty()
            if (store.isAllowed(topPkg)) return topPkg
            if (matchedWindowPkg != null && topPkg.isEmpty()) return matchedWindowPkg
            if (topPkg.isNotEmpty()) return topPkg
        } catch (_: Throwable) {
        }
        return ""
    }

    /**
     * 取当前正在展示的第三方应用窗口根节点（排除本应用自己的悬浮窗）。
     */
    fun targetRoots(): List<AccessibilityNodeInfo> {
        val result = ArrayList<AccessibilityNodeInfo>()
        val self = packageName
        try {
            val winList: List<AccessibilityWindowInfo> = windows ?: emptyList()
            val apps = winList.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .sortedByDescending { if (it.isActive) 1 else 0 }
            for (win in apps) {
                val root = win.root ?: continue
                val pkg = root.packageName?.toString().orEmpty()
                if (pkg.isEmpty() || pkg == self || pkg in imePackages) continue
                val duplicated = result.any { it.windowId == root.windowId && it.packageName == root.packageName }
                if (!duplicated) result.add(root)
            }
        } catch (_: Throwable) {
        }
        if (result.isEmpty()) {
            val active = rootInActiveWindow
            if (active != null && active.packageName?.toString() != self) result.add(active)
        }
        return result
    }
}

package com.kun.noteassist

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager

/**
 * 无障碍服务：
 * - 统一委托 [ForegroundPolicy] 基于真实窗口栈、图层、尺寸与亮屏状态判定是否处于白名单笔记内；
 * - 绝不盲信后台 Toast/提醒/速记条发出的 event.packageName；
 * - 隐藏防抖不会在连续事件下被反复重置饿死，非笔记窗口（含 root 为空的窗口）会稳定隐藏。
 */
class NotesAccessibilityService : AccessibilityService() {

    companion object {
        const val PREFS = "note_assist"
        const val KEY_BALL_ENABLED = "ball_visible"
        const val KEY_ONLY_IN_NOTES = "only_in_notes"
        private const val HIDE_DEBOUNCE_MS = 400L
        private const val SHOW_VERIFY_DELAY_MS = 220L

        @Volatile
        var instance: NotesAccessibilityService? = null
            private set

        fun isRunning(): Boolean = instance != null
    }

    private var overlay: NoteOverlay? = null
    private lateinit var whitelistStore: AppWhitelistStore
    private var imePackages: Set<String> = emptySet()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var hidePending: Boolean = false

    private val delayedHideRunnable = Runnable {
        hidePending = false
        if (!isBallEnabled()) {
            overlay?.hideAll()
            return@Runnable
        }
        if (!isOnlyInNotesMode()) return@Runnable
        val evaluation = evaluateCurrentOnlyInNotes()
        if (evaluation.decision != ForegroundPolicy.Decision.SHOW) {
            overlay?.hideAll()
        }
    }

    private val verifyShowRunnable = Runnable {
        if (!isBallEnabled()) {
            overlay?.hideAll()
            return@Runnable
        }
        if (!isOnlyInNotesMode()) {
            if (isScreenInteractive()) ensureOverlay().showBall()
            return@Runnable
        }
        val evaluation = evaluateCurrentOnlyInNotes()
        if (evaluation.decision == ForegroundPolicy.Decision.SHOW) {
            cancelPendingHide()
            ensureOverlay().showBall()
        } else if (isOverlayVisible()) {
            scheduleHideIfNeeded()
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

    fun notifyAppForegroundChanged() {
        syncBallVisibility()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val eventType = event.eventType
        if (eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            return
        }

        if (eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        ) {
            val relevantMask = AccessibilityEvent.WINDOWS_CHANGE_ADDED or
                AccessibilityEvent.WINDOWS_CHANGE_REMOVED or
                AccessibilityEvent.WINDOWS_CHANGE_ACTIVE or
                AccessibilityEvent.WINDOWS_CHANGE_FOCUSED or
                AccessibilityEvent.WINDOWS_CHANGE_LAYER or
                AccessibilityEvent.WINDOWS_CHANGE_PIP
            if (event.windowChanges != 0 && (event.windowChanges and relevantMask) == 0) {
                return
            }
        }

        if (!isBallEnabled()) {
            cancelPendingHide()
            mainHandler.removeCallbacks(verifyShowRunnable)
            overlay?.hideAll()
            return
        }

        if (!isOnlyInNotesMode()) {
            cancelPendingHide()
            mainHandler.removeCallbacks(verifyShowRunnable)
            if (isScreenInteractive()) {
                ensureOverlay().showBall()
            } else {
                overlay?.hideAll()
            }
            return
        }

        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val eventPkg = event.packageName?.toString().orEmpty()
            if (eventPkg == packageName && !MainActivity.isInForeground) return
            if (eventPkg.isNotEmpty() && eventPkg in imePackages) return
        }

        val evaluation = evaluateCurrentOnlyInNotes()
        if (evaluation.decision == ForegroundPolicy.Decision.SHOW) {
            cancelPendingHide()
            mainHandler.removeCallbacks(verifyShowRunnable)
            ensureOverlay().showBall()
            return
        }

        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val eventPkg = event.packageName?.toString().orEmpty()
            val eventClass = event.className?.toString().orEmpty()
            if (getWhitelistStore().isAllowed(eventPkg) &&
                !ForegroundPolicy.isTransientEventClass(eventClass)
            ) {
                mainHandler.removeCallbacks(verifyShowRunnable)
                mainHandler.postDelayed(verifyShowRunnable, SHOW_VERIFY_DELAY_MS)
            }
        }
        if (isOverlayVisible()) {
            scheduleHideIfNeeded()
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
        hidePending = false
        restoreKeyboardMode()
        mainHandler.removeCallbacksAndMessages(null)
        overlay?.destroy()
        overlay = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun cancelPendingHide() {
        hidePending = false
        mainHandler.removeCallbacks(delayedHideRunnable)
    }

    private fun scheduleHideIfNeeded() {
        if (!hidePending) {
            hidePending = true
            mainHandler.postDelayed(delayedHideRunnable, HIDE_DEBOUNCE_MS)
        }
    }

    private fun isOverlayVisible(): Boolean =
        overlay?.isBallShown() == true || overlay?.isPanelShown() == true

    private fun isScreenInteractive(): Boolean {
        return try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isInteractive ?: true
        } catch (_: Throwable) {
            true
        }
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
        cancelPendingHide()
        mainHandler.removeCallbacks(verifyShowRunnable)
        if (!isBallEnabled()) {
            overlay?.hideAll()
            return
        }
        if (!isOnlyInNotesMode()) {
            if (isScreenInteractive()) {
                ensureOverlay().showBall()
            } else {
                overlay?.hideAll()
            }
            return
        }
        if (evaluateCurrentOnlyInNotes().decision == ForegroundPolicy.Decision.SHOW) {
            ensureOverlay().showBall()
        } else {
            overlay?.hideAll()
        }
    }

    private fun evaluateCurrentOnlyInNotes(): ForegroundPolicy.Evaluation {
        val dm = resources.displayMetrics
        return ForegroundPolicy.evaluateOnlyInNotes(
            windows = collectWindowSnapshots(),
            allowedPackages = getWhitelistStore().allowedPackages(),
            selfPackage = packageName,
            imePackages = imePackages,
            screenWidth = dm.widthPixels,
            screenHeight = dm.heightPixels,
            isInteractive = isScreenInteractive(),
            isSelfActivityInForeground = MainActivity.isInForeground,
            currentlyVisible = isOverlayVisible()
        )
    }

    private fun collectWindowSnapshots(): List<ForegroundPolicy.WindowSnapshot> {
        val result = ArrayList<ForegroundPolicy.WindowSnapshot>()
        val rect = Rect()
        try {
            val winList = windows ?: emptyList()
            if (winList.isNotEmpty()) {
                for (win in winList) {
                    val type = win.type
                    val active = win.isActive
                    val focused = win.isFocused
                    val needPkg = type == AccessibilityWindowInfo.TYPE_APPLICATION ||
                        ((type == AccessibilityWindowInfo.TYPE_SYSTEM ||
                            type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) &&
                            (active || focused))
                    val pkg = if (needPkg) win.root?.packageName?.toString().orEmpty() else ""
                    win.getBoundsInScreen(rect)
                    val isPip = try {
                        win.isInPictureInPictureMode
                    } catch (_: Throwable) {
                        false
                    }
                    result.add(
                        ForegroundPolicy.WindowSnapshot(
                            packageName = pkg,
                            type = type,
                            isActive = active,
                            isFocused = focused,
                            layer = win.layer,
                            width = rect.width(),
                            height = rect.height(),
                            isInPictureInPicture = isPip
                        )
                    )
                }
                return result
            }
        } catch (_: Throwable) {
        }

        try {
            val activeRoot = rootInActiveWindow ?: return result
            val pkg = activeRoot.packageName?.toString().orEmpty()
            if (pkg.isEmpty()) return result
            val activeWin = activeRoot.window
            if (activeWin != null) {
                activeWin.getBoundsInScreen(rect)
                val isPip = try {
                    activeWin.isInPictureInPictureMode
                } catch (_: Throwable) {
                    false
                }
                result.add(
                    ForegroundPolicy.WindowSnapshot(
                        packageName = pkg,
                        type = activeWin.type,
                        isActive = activeWin.isActive,
                        isFocused = activeWin.isFocused,
                        layer = activeWin.layer,
                        width = rect.width(),
                        height = rect.height(),
                        isInPictureInPicture = isPip
                    )
                )
            } else {
                val dm = resources.displayMetrics
                result.add(
                    ForegroundPolicy.WindowSnapshot(
                        packageName = pkg,
                        type = ForegroundPolicy.WINDOW_TYPE_APPLICATION,
                        isActive = true,
                        isFocused = true,
                        layer = 0,
                        width = dm.widthPixels,
                        height = dm.heightPixels,
                        isInPictureInPicture = false
                    )
                )
            }
        } catch (_: Throwable) {
        }
        return result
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

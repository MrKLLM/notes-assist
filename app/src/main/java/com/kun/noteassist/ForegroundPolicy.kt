package com.kun.noteassist

/**
 * 纯 Kotlin 前台应用判定策略（零 Android 依赖，便于 JVM 单元测试）。
 *
 * 规则要点：
 * - 以实际窗口栈为准，绝不盲信后台 Toast/提醒/速记条发出的 event.packageName；
 * - 顶层实质应用窗口若包名为空（游戏、FLAG_SECURE、转场等），视为未知前台并隐藏，绝不穿透到下层笔记窗口；
 * - 过滤画中画与过小窗口（速记侧边条、气泡等），同时保留分屏、横屏+输入法、小窗自由窗口；
 * - 主动识别全屏系统遮挡（锁屏、控制中心等）以及本应用 MainActivity 在前台的场景。
 */
object ForegroundPolicy {

    const val WINDOW_TYPE_APPLICATION = 1
    const val WINDOW_TYPE_INPUT_METHOD = 2
    const val WINDOW_TYPE_SYSTEM = 3
    const val WINDOW_TYPE_ACCESSIBILITY_OVERLAY = 4

    data class WindowSnapshot(
        val packageName: String,
        val type: Int,
        val isActive: Boolean,
        val isFocused: Boolean,
        val layer: Int,
        val width: Int,
        val height: Int,
        val isInPictureInPicture: Boolean = false
    )

    enum class Decision { SHOW, HIDE }

    data class Evaluation(val decision: Decision, val primaryPackage: String)

    fun isTransientEventClass(className: String): Boolean {
        if (className.isEmpty()) return false
        return className.contains("Toast", ignoreCase = true) ||
            className.contains("PopupWindow", ignoreCase = true) ||
            className.contains("Snackbar", ignoreCase = true)
    }

    fun isSubstantialAppWindow(win: WindowSnapshot, screenWidth: Int, screenHeight: Int): Boolean {
        if (win.isInPictureInPicture || win.width <= 0 || win.height <= 0) return false
        if (screenWidth <= 0 || screenHeight <= 0) return true
        return win.width.toLong() * 4L >= screenWidth.toLong() &&
            win.height.toLong() * 6L >= screenHeight.toLong()
    }

    fun isFullscreenSystemBlocker(win: WindowSnapshot, screenWidth: Int, screenHeight: Int): Boolean {
        return win.type == WINDOW_TYPE_SYSTEM &&
            (win.isActive || win.isFocused) &&
            win.width > 0 &&
            win.height > 0 &&
            screenWidth > 0 &&
            screenHeight > 0 &&
            win.width.toLong() * 5L >= screenWidth.toLong() * 4L &&
            win.height.toLong() * 10L >= screenHeight.toLong() * 7L
    }

    fun evaluateOnlyInNotes(
        windows: List<WindowSnapshot>,
        allowedPackages: Set<String>,
        selfPackage: String,
        imePackages: Set<String>,
        screenWidth: Int,
        screenHeight: Int,
        isInteractive: Boolean = true,
        isSelfActivityInForeground: Boolean = false,
        currentlyVisible: Boolean = false
    ): Evaluation {
        if (!isInteractive) return Evaluation(Decision.HIDE, "")
        if (isSelfActivityInForeground) return Evaluation(Decision.HIDE, selfPackage)
        if (allowedPackages.isEmpty() || windows.isEmpty()) return Evaluation(Decision.HIDE, "")

        if (windows.any { it.packageName != selfPackage && isFullscreenSystemBlocker(it, screenWidth, screenHeight) }) {
            return Evaluation(Decision.HIDE, "")
        }

        val hasActiveImeOrSelfOverlay = windows.any { win ->
            (win.isActive || win.isFocused) && (
                win.type == WINDOW_TYPE_INPUT_METHOD ||
                    win.packageName == selfPackage ||
                    (win.packageName.isNotEmpty() && win.packageName in imePackages)
                )
        }

        val substantialApps = windows.filter { win ->
            win.type == WINDOW_TYPE_APPLICATION &&
                win.packageName != selfPackage &&
                !(win.packageName.isNotEmpty() && win.packageName in imePackages) &&
                isSubstantialAppWindow(win, screenWidth, screenHeight)
        }.sortedWith(
            compareByDescending<WindowSnapshot> { it.isActive }
                .thenByDescending { it.isFocused }
                .thenByDescending { it.layer }
        )

        val primary = substantialApps.firstOrNull() ?: return Evaluation(Decision.HIDE, "")
        if (primary.packageName.isEmpty()) return Evaluation(Decision.HIDE, "")
        if (primary.packageName !in allowedPackages) return Evaluation(Decision.HIDE, primary.packageName)

        val confirmedActive = primary.isActive || primary.isFocused || hasActiveImeOrSelfOverlay
        return if (currentlyVisible || confirmedActive) {
            Evaluation(Decision.SHOW, primary.packageName)
        } else {
            Evaluation(Decision.HIDE, primary.packageName)
        }
    }
}

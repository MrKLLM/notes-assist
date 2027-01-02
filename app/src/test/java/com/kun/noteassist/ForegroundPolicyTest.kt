package com.kun.noteassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundPolicyTest {

    private val allowed = setOf("com.miui.notes", "com.xiaomi.notes")
    private val selfPkg = "com.kun.noteassist"
    private val imePkgs = setOf("com.sohu.inputmethod.sogou.xiaomi")
    private val screenW = 1080
    private val screenH = 2400

    private fun appWin(
        pkg: String,
        active: Boolean = false,
        focused: Boolean = false,
        layer: Int = 1,
        width: Int = screenW,
        height: Int = screenH,
        isPip: Boolean = false
    ) = ForegroundPolicy.WindowSnapshot(
        packageName = pkg,
        type = ForegroundPolicy.WINDOW_TYPE_APPLICATION,
        isActive = active,
        isFocused = focused,
        layer = layer,
        width = width,
        height = height,
        isInPictureInPicture = isPip
    )

    private fun eval(
        windows: List<ForegroundPolicy.WindowSnapshot>,
        allowedPackages: Set<String> = allowed,
        isInteractive: Boolean = true,
        isSelfActivityInForeground: Boolean = false,
        currentlyVisible: Boolean = false
    ) = ForegroundPolicy.evaluateOnlyInNotes(
        windows = windows,
        allowedPackages = allowedPackages,
        selfPackage = selfPkg,
        imePackages = imePkgs,
        screenWidth = screenW,
        screenHeight = screenH,
        isInteractive = isInteractive,
        isSelfActivityInForeground = isSelfActivityInForeground,
        currentlyVisible = currentlyVisible
    )

    @Test
    fun activeFullscreenWhitelistedNotes_showsBall() {
        val result = eval(listOf(appWin("com.miui.notes", active = true, focused = true, layer = 5)))
        assertEquals(ForegroundPolicy.Decision.SHOW, result.decision)
        assertEquals("com.miui.notes", result.primaryPackage)
    }

    @Test
    fun nonNotesApps_hideBall() {
        val apps = listOf(
            "com.tencent.mm",
            "com.miui.home",
            "com.miui.securitycenter",
            "com.xiaomi.misettings"
        )
        for (pkg in apps) {
            val result = eval(listOf(appWin(pkg, active = true, focused = true, layer = 5)))
            assertEquals("Expected HIDE for $pkg", ForegroundPolicy.Decision.HIDE, result.decision)
        }
    }

    @Test
    fun xiaomiQuickNoteEdgeStripOverWeChat_hidesBall() {
        val quickNoteStrip = appWin("com.miui.notes", active = false, focused = false, layer = 20, width = 36, height = 220)
        val wechatActive = appWin("com.tencent.mm", active = true, focused = true, layer = 5)
        val wechatInactive = appWin("com.tencent.mm", active = false, focused = false, layer = 5)

        assertEquals(ForegroundPolicy.Decision.HIDE, eval(listOf(quickNoteStrip, wechatActive)).decision)
        assertEquals(ForegroundPolicy.Decision.HIDE, eval(listOf(quickNoteStrip, wechatInactive), currentlyVisible = true).decision)
    }

    @Test
    fun emptyPackageForegroundWindowAboveNotes_hidesWithoutFallthrough() {
        val secureApp = appWin("", active = true, focused = true, layer = 10)
        val lingeringNotes = appWin("com.miui.notes", active = false, focused = false, layer = 2)
        val result = eval(listOf(secureApp, lingeringNotes), currentlyVisible = true)
        assertEquals(ForegroundPolicy.Decision.HIDE, result.decision)
        assertEquals("", result.primaryPackage)
    }

    @Test
    fun inactiveLingeringNotesOnColdShow_hidesBall() {
        val lingeringNotes = appWin("com.miui.notes", active = false, focused = false, layer = 5)
        val result = eval(listOf(lingeringNotes), currentlyVisible = false)
        assertEquals(ForegroundPolicy.Decision.HIDE, result.decision)
    }

    @Test
    fun visibleNotesWithSmallSystemUiVolumeHudFocused_keepsShowing() {
        val notes = appWin("com.miui.notes", active = false, focused = false, layer = 5)
        val volumeHud = ForegroundPolicy.WindowSnapshot(
            packageName = "com.android.systemui",
            type = ForegroundPolicy.WINDOW_TYPE_SYSTEM,
            isActive = true,
            isFocused = true,
            layer = 30,
            width = 160,
            height = 600
        )
        val result = eval(listOf(notes, volumeHud), currentlyVisible = true)
        assertEquals(ForegroundPolicy.Decision.SHOW, result.decision)
    }

    @Test
    fun notesWithActiveIme_showsEvenOnColdShow() {
        val notes = appWin("com.miui.notes", active = false, focused = false, layer = 5)
        val ime = ForegroundPolicy.WindowSnapshot(
            packageName = "com.sohu.inputmethod.sogou.xiaomi",
            type = ForegroundPolicy.WINDOW_TYPE_INPUT_METHOD,
            isActive = true,
            isFocused = true,
            layer = 20,
            width = screenW,
            height = 900
        )
        val result = eval(listOf(notes, ime), currentlyVisible = false)
        assertEquals(ForegroundPolicy.Decision.SHOW, result.decision)
    }

    @Test
    fun notesWithActiveSelfOverlayPanel_keepsShowing() {
        val notes = appWin("com.miui.notes", active = false, focused = false, layer = 5)
        val panel = ForegroundPolicy.WindowSnapshot(
            packageName = selfPkg,
            type = ForegroundPolicy.WINDOW_TYPE_SYSTEM,
            isActive = true,
            isFocused = true,
            layer = 30,
            width = screenW,
            height = 600
        )
        val result = eval(listOf(notes, panel), isSelfActivityInForeground = false, currentlyVisible = false)
        assertEquals(ForegroundPolicy.Decision.SHOW, result.decision)
    }

    @Test
    fun selfMainActivityInForeground_hidesBall() {
        val notes = appWin("com.miui.notes", active = true, focused = true, layer = 5)
        val result = eval(listOf(notes), isSelfActivityInForeground = true, currentlyVisible = true)
        assertEquals(ForegroundPolicy.Decision.HIDE, result.decision)
        assertEquals(selfPkg, result.primaryPackage)
    }

    @Test
    fun activeFullscreenSystemUiOverNotes_hidesBall() {
        val notes = appWin("com.miui.notes", active = true, focused = true, layer = 5)
        val lockScreen = ForegroundPolicy.WindowSnapshot(
            packageName = "com.android.systemui",
            type = ForegroundPolicy.WINDOW_TYPE_SYSTEM,
            isActive = true,
            isFocused = true,
            layer = 40,
            width = screenW,
            height = screenH
        )
        val result = eval(listOf(notes, lockScreen), currentlyVisible = true)
        assertEquals(ForegroundPolicy.Decision.HIDE, result.decision)
    }

    @Test
    fun inactiveFullscreenSystemUiScrimOverActiveNotes_showsBall() {
        val notes = appWin("com.miui.notes", active = true, focused = true, layer = 5)
        val scrim = ForegroundPolicy.WindowSnapshot(
            packageName = "com.android.systemui",
            type = ForegroundPolicy.WINDOW_TYPE_SYSTEM,
            isActive = false,
            isFocused = false,
            layer = 40,
            width = screenW,
            height = screenH
        )
        val result = eval(listOf(notes, scrim), currentlyVisible = false)
        assertEquals(ForegroundPolicy.Decision.SHOW, result.decision)
    }

    @Test
    fun screenOff_hidesBall() {
        val notes = appWin("com.miui.notes", active = true, focused = true, layer = 5)
        val result = eval(listOf(notes), isInteractive = false, currentlyVisible = true)
        assertEquals(ForegroundPolicy.Decision.HIDE, result.decision)
    }

    @Test
    fun pipWhitelistedWindowOverNonNotes_hidesBall() {
        val notesPip = appWin("com.miui.notes", active = true, focused = true, layer = 20, width = 500, height = 800, isPip = true)
        val chrome = appWin("com.android.chrome", active = false, focused = false, layer = 5)
        val result = eval(listOf(notesPip, chrome), currentlyVisible = true)
        assertEquals(ForegroundPolicy.Decision.HIDE, result.decision)
    }

    @Test
    fun splitScreen_followsActivePane() {
        val notesTop = appWin("com.miui.notes", active = true, focused = true, layer = 6, width = screenW, height = 1200)
        val chromeBottom = appWin("com.android.chrome", active = false, focused = false, layer = 5, width = screenW, height = 1200)
        assertEquals(ForegroundPolicy.Decision.SHOW, eval(listOf(notesTop, chromeBottom)).decision)

        val notesInactive = appWin("com.miui.notes", active = false, focused = false, layer = 5, width = screenW, height = 1200)
        val chromeActive = appWin("com.android.chrome", active = true, focused = true, layer = 6, width = screenW, height = 1200)
        assertEquals(ForegroundPolicy.Decision.HIDE, eval(listOf(notesInactive, chromeActive), currentlyVisible = true).decision)
    }

    @Test
    fun freeformSmallWindowOfNotesOverLauncher_showsBall() {
        val notesFreeform = appWin("com.miui.notes", active = true, focused = true, layer = 12, width = 540, height = 1100)
        val launcher = appWin("com.miui.home", active = false, focused = false, layer = 1)
        val result = eval(listOf(notesFreeform, launcher))
        assertEquals(ForegroundPolicy.Decision.SHOW, result.decision)
        assertEquals("com.miui.notes", result.primaryPackage)
    }

    @Test
    fun emptyWindowsOrEmptyWhitelist_hidesBall() {
        assertEquals(ForegroundPolicy.Decision.HIDE, eval(emptyList()).decision)
        val notes = appWin("com.miui.notes", active = true, focused = true, layer = 5)
        assertEquals(ForegroundPolicy.Decision.HIDE, eval(listOf(notes), allowedPackages = emptySet()).decision)
    }

    @Test
    fun transientEventClass_detection() {
        assertTrue(ForegroundPolicy.isTransientEventClass("android.widget.Toast\$TN"))
        assertTrue(ForegroundPolicy.isTransientEventClass("android.widget.PopupWindow\$PopupDecorView"))
        assertTrue(ForegroundPolicy.isTransientEventClass("com.google.android.material.snackbar.Snackbar"))
        assertFalse(ForegroundPolicy.isTransientEventClass("com.miui.notes.ui.NotesListActivity"))
        assertFalse(ForegroundPolicy.isTransientEventClass(""))
    }
}

package com.kun.noteassist

import android.content.Context

/**
 * 多品牌笔记应用白名单仓库（SharedPreferences 持久化，零网络、零第三方依赖）。
 * 默认启用小米笔记；用户可在主界面一键勾选其他常见笔记 App 或手动添加包名。
 */
class AppWhitelistStore(context: Context) {

    data class AppPreset(
        val id: String,
        val label: String,
        val packages: List<String>,
        val defaultEnabled: Boolean
    )

    companion object {
        private const val PREFS = "note_assist_whitelist"
        private const val KEY_ENABLED_PRESETS = "enabled_presets"
        private const val KEY_CUSTOM_PACKAGES = "custom_packages"

        val PRESETS: List<AppPreset> = listOf(
            AppPreset("xiaomi", "小米笔记", listOf("com.miui.notes", "com.xiaomi.notes"), true),
            AppPreset("huawei", "华为备忘录", listOf("com.huawei.notepad", "com.example.android.notepad"), false),
            AppPreset("honor", "荣耀笔记", listOf("com.hihonor.notepad"), false),
            AppPreset("oppo", "OPPO 便签", listOf("com.coloros.note", "com.nearme.note"), false),
            AppPreset("vivo", "vivo 原子笔记", listOf("com.android.notes"), false),
            AppPreset("samsung", "三星笔记", listOf("com.samsung.android.app.notes"), false),
            AppPreset("obsidian", "Obsidian", listOf("md.obsidian"), false),
            AppPreset("notion", "Notion", listOf("notion.id"), false)
        )
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabledPresetIds(): Set<String> {
        val saved = prefs.getStringSet(KEY_ENABLED_PRESETS, null)
        return if (saved == null) {
            PRESETS.filter { it.defaultEnabled }.map { it.id }.toSet()
        } else {
            HashSet(saved)
        }
    }

    fun togglePreset(presetId: String): Boolean {
        val current = HashSet(enabledPresetIds())
        val added = if (presetId in current) {
            current.remove(presetId)
            false
        } else {
            current.add(presetId)
            true
        }
        prefs.edit().putStringSet(KEY_ENABLED_PRESETS, current).apply()
        return added
    }

    fun customPackages(): List<String> {
        val saved = prefs.getStringSet(KEY_CUSTOM_PACKAGES, emptySet()).orEmpty()
        return saved.sorted()
    }

    fun addCustom(rawPackage: String): Boolean {
        val pkg = rawPackage.trim()
        if (!pkg.matches(Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$"))) {
            return false
        }
        val next = HashSet(prefs.getStringSet(KEY_CUSTOM_PACKAGES, emptySet()).orEmpty())
        val changed = next.add(pkg)
        prefs.edit().putStringSet(KEY_CUSTOM_PACKAGES, next).apply()
        return changed
    }

    fun removeCustom(pkg: String) {
        val next = HashSet(prefs.getStringSet(KEY_CUSTOM_PACKAGES, emptySet()).orEmpty())
        if (next.remove(pkg)) {
            prefs.edit().putStringSet(KEY_CUSTOM_PACKAGES, next).apply()
        }
    }

    fun allowedPackages(): Set<String> {
        val enabledIds = enabledPresetIds()
        val result = HashSet<String>()
        for (preset in PRESETS) {
            if (preset.id in enabledIds) {
                result.addAll(preset.packages)
            }
        }
        result.addAll(customPackages())
        return result
    }

    fun isAllowed(pkg: String): Boolean = pkg.isNotEmpty() && pkg in allowedPackages()

    fun summaryLabel(): String {
        val ids = enabledPresetIds()
        val labels = PRESETS.filter { it.id in ids }.map { it.label }
        val customCount = customPackages().size
        return when {
            labels.isEmpty() && customCount == 0 -> "未选择应用"
            labels.size <= 2 && customCount == 0 -> labels.joinToString(" / ")
            else -> "${labels.size + customCount} 个白名单应用"
        }
    }

    fun resetDefaults() {
        prefs.edit()
            .remove(KEY_ENABLED_PRESETS)
            .remove(KEY_CUSTOM_PACKAGES)
            .apply()
    }
}

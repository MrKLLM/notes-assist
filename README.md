# 安卓笔记查找替换助手 (Notes Assist)

一个**零第三方依赖、纯离线、无网络权限**的 Android 无障碍悬浮辅助工具，支持主流安卓手机笔记应用（内置小米、华为、荣耀、OPPO、vivo、三星、Obsidian、Notion 预设，默认勾选小米笔记）及自定义包名。

[![CI & Release](https://github.com/MrKLLM/notes-assist/actions/workflows/ci-release.yml/badge.svg)](https://github.com/MrKLLM/notes-assist/actions/workflows/ci-release.yml)
[![Release](https://img.shields.io/github/v/release/MrKLLM/notes-assist?color=1976D2)](https://github.com/MrKLLM/notes-assist/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-475569.svg)](LICENSE)

> 当前版本：**v2.4.2** ｜ [GitHub Releases](https://github.com/MrKLLM/notes-assist/releases) ｜ [Gitee 镜像](https://gitee.com/mrkllm/notes-assist)

---

## 核心特性

- **多品牌笔记智能显隐**：内置小米笔记、华为备忘录、荣耀笔记、OPPO 便签、vivo 原子笔记、三星笔记、Obsidian、Notion 白名单预设，也支持手动添加任意包名；切出白名单应用自动隐藏（400ms 防抖）。
- **查找定位与正则替换**：
  - 大号主按钮行（「查找」「上一个」「下一个」），支持 **区分大小写 (`Aa`)** 与 **正则表达式 (`.*`)**（内置语法校验与零长匹配防护）；
  - **最近搜索历史芯片**（最多 8 条离线保存，一键重查）；
  - 匹配列表高亮当前命中项并自动滚动居中；修复「替换当前」后光标跳回第 1 处的问题；
  - 「全替」增加 **两步确认**（首次点击统计命中数与区域数，3.5 秒内再点确认执行）。
- **稳定写回与多步撤销**：
  - 抽离统一 `TextWriter`，单处、批量替换与撤销全部支持 `ACTION_SET_TEXT` → 剪贴板降级写回（自动备份恢复原剪贴板）→ 读回校验；
  - 升级 **15 步撤销栈 (`UndoStack`)**，按钮实时显示可撤销步数。
- **符号化模板与快捷排版**：
  - 模板支持 **在线编辑（改名/改内容）**、**JSON 导出到剪贴板** 与 **从剪贴板导入**；
  - 自适应短分割线 `smartDivider()`（默认 8 格 `────────`，按上一行长度延长至最多 16 格）、一键加前点 `• `、加序号 `1. 2. 3.`。
- **卡片式状态主界面**：零第三方 UI 库重构 `MainActivity`，集中展示运行状态徽章、权限引导、多品牌白名单开关与自定义包名管理。
- **极致轻量化与隐私安全**：零第三方库、零 `INTERNET` 权限、纯原生 Android API。

---

## 安装与权限开启

1. 前往 [GitHub Releases](https://github.com/MrKLLM/notes-assist/releases) 或 [Gitee Releases](https://gitee.com/mrkllm/notes-assist/releases) 下载 `notes-assist-v2.4.2.apk` 并安装。
2. Android 13/14+（含 HyperOS / 鸿蒙 / ColorOS / OriginOS / One UI）侧载 APK 若提示「受限设置」：
   - **系统设置 → 应用管理 → 笔记查找替换 → 右上角 ⋮ → 允许受限设置**。
3. 打开应用，依次授予 **无障碍服务** 与 **悬浮窗权限**。
4. 详见 [使用指南.md](./使用指南.md)。

---

## 多机型与编辑器兼容性说明

- **完整支持**：使用标准原生 `EditText` / 可编辑节点的笔记应用（如小米笔记及多数国产系统便签/备忘录纯文本编辑模式）支持查找、定位、替换、全替、模板插入与 15 步撤销。
- **部分受限场景**：
  - WebView / 自绘 / 富文本块编辑器（如 Obsidian、Notion、部分新版富文本或手写块笔记）可能仅支持只读查找、无法精准选中，或替换后覆盖原有富文本格式（加粗、颜色、待办框等）；
  - 采用分段懒加载的超长笔记仅扫描当前已加载进无障碍树的段落；
  - 各品牌安卓 ROM 建议关闭省电限制并允许后台运行，防止无障碍服务被系统清理。

---

## 本地构建与 CI

环境要求：JDK 17、Android SDK、Gradle 8.7。

```bash
# 运行单元测试（TextLogicTest / UndoStackTest）并编译 Debug APK
gradle testDebugUnitTest assembleDebug
```

Windows 下可直接双击运行 `build_apk.bat`（自动优先使用 `PATH` 中的 `gradle`，兼容 `_toolchain\gradle-8.7`）。

GitHub Actions 会在每次推送 `main` 或 `v*` 标签时自动跑单测并构建 APK；推 `v*` 标签自动发布 GitHub Release。如需启用正式签名，请在仓库 **Settings → Secrets** 配置：`KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`（未配置时默认产出 Debug APK）。

---

## 仓库结构

- `app/src/main/java/com/kun/noteassist/`
  - `MainActivity.kt`：卡片式状态面板与多品牌白名单管理
  - `NotesAccessibilityService.kt`：无障碍服务与动态白名单显隐
  - `FloatingBallController.kt`：贴边半透明悬浮球控制器
  - `NoteOverlay.kt`：双标签悬浮面板（查找替换 / 模板排版）
  - `TextWriter.kt`：统一异步文本写回（含剪贴板降级与校验）
  - `ForegroundPolicy.kt` / `TextLogic.kt` / `UndoStack.kt`：纯 Kotlin 前台判定、查找、正则、排版与多步撤销栈
  - `AppWhitelistStore.kt` / `SearchHistoryStore.kt` / `TemplateStore.kt`：本地持久化仓库
  - `TargetScanner.kt`：节点树采集与调试导出
- `app/src/test/`：JVM 单元测试（`ForegroundPolicyTest`、`TextLogicTest`、`UndoStackTest`）
- `使用指南.md`：详细的安装、权限设置与使用说明
- `CHANGELOG.md`：版本更新日志
- **License**：[MIT](./LICENSE)

# 更新日志 (Changelog)

## v2.4.0 (2026-12-26)
- **重构：模块化拆分** — 从 1,340 行 `NoteOverlay.kt` 拆离 `FloatingBallController.kt` 与 `TextWriter.kt`，新增 `UndoStack.kt`、`AppWhitelistStore.kt`、`SearchHistoryStore.kt`。
- **修复：批量写回与撤销稳定性** — 全部替换与撤销统一走 `TextWriter.applyBatchAsync`，支持剪贴板降级写回（自动备份恢复）与读回校验；升级为 **15 步撤销栈** 并实时显示步数。
- **修复：替换当前光标跳转** — 替换单处后尽量停留在原命中索引，不再跳回第 1 处。
- **新增：查找替换增强** — 支持正则表达式（`.*`）与语法校验、最近 8 条搜索历史芯片、当前命中项高亮与列表自动滚动、全部替换两步确认防误触。
- **新增：多品牌笔记白名单** — 内置小米/华为/荣耀/OPPO/vivo/三星/Obsidian/Notion 预设开关及自定义包名添加/移除。
- **新增：模板管理增强** — 支持面板内直接编辑模板名称与内容，支持 JSON 导出到剪贴板与从剪贴板导入。
- **优化：卡片式主界面** — 重写 `MainActivity.kt` 为纯原生卡片式状态面板与权限引导页（零第三方依赖）。
- **工程化：测试与 CI** — 扩充 `TextLogicTest`（含 `smartDivider` 与正则测试）、新增 `UndoStackTest`；新增 GitHub Actions 自动跑单测、构建 APK（支持可选签名 Secrets）与发布 Release。

## v2.3
- 优化紧凑可调面板与迷你单行悬浮条，新增背景不透明度（35%–100%）与结果列表高度调节。
- 增加 `softKeyboardController` 短暂抑制键盘弹出，避免上下切换命中项时顶起输入法。
- 升级智能短分割线 `smartDivider()`（默认 8 格 `────────`，最长 16 格）。

# 更新日志

本项目的所有重要变更都记录在这里。

格式参照 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循[语义化版本 2.0.0](https://semver.org/lang/zh-CN/)。从 0.9.0 起，手表端与 Android 端共用同一个版本号；在此之前两端各自编号（手表端最后的独立版本是 0.4.1，Android 端是 0.8.2）。

## [Unreleased]

（暂无）

## [0.9.0] - 2026-12-29

首个统一版本号发布，汇总此前手表端与 Android 端的功能。

### 新增

- 手表端 Vela 快应用：PIN 锁（6–12 位，连续 5 次错误清空数据）、列表（置顶 / 最近 / 分类）、详情页大号验证码与倒计时、字体三档、设置页。
- 手表端纯 JS 实现 SHA-1/256/512、HMAC、RFC 6238 TOTP 与 AES-256-CBC + HMAC-SHA256（encrypt-then-MAC）；条目库按 1500 字符分块写入 `@system.storage`。
- Android 伴生端：本机 TOTP 算码；列表点按复制、长按看详情；搜索与状态 / 分类筛选；手动新增、扫码、Bitwarden 与 otpauth 文本导入。
- 手机与手表双向同步：`velaotp.sync` / `clear` / `query` / `delete` 与 `velaotp.state`（超过约 900 字节时按 480 字节分片回传）；手机端「手表」页支持读取对账、冲突三选、仅手表条目迁移或删除、单条推送与推送全部。
- 应用锁：6–12 位 PIN、一次性恢复代码、可选的系统指纹 / 图案解锁（Android Keystore 用户认证密钥，Android 11+ 使用 per-use CryptoObject）。
- 手机端数据层：SQLite（`velaotp.db`）配合 AES-256-GCM 加密，DEK 由 PIN / 恢复码 / Keystore 设备密钥 / 生物识别密钥包裹。
- 加密备份文件的导出与导入（PBKDF2 + AES-256-GCM，包含条目、手表快照与主题）。
- 10 套主题，独立的主题页（两列预览网格），默认浅色主题。

### 变更

- 版本管理统一：根目录 `VERSION` 作为唯一来源，`scripts/version.sh` 同步 manifest、Gradle、应用内版本展示与文档，`versionCode` 由 `MAJOR*10000 + MINOR*100 + PATCH` 计算；`check.sh` 加入版本一致性校验。
- 首页状态筛选改为单行分段控件，分类筛选改为单行横滑胶囊。
- 设置页主题入口缩为一行，主题选择移入独立页面。
- 列表默认手势改为点按复制验证码、长按打开详情，列表上方加手势提示。
- 应用锁 PIN 输入界面固定显示 12 个圆点槽位、实时位数与「确定·N位」，避免误以为只能设 6 位（校验始终支持 6–12 位）。

### 安全

- 手机端复制验证码时在 Android 13+ 标记 `IS_SENSITIVE`。
- 文档新增独立的「隐私与安全」章节，说明权限、数据位置、加密边界与威胁模型。

[Unreleased]: https://github.com/12ain/vela-otp/compare/v0.9.0...HEAD
[0.9.0]: https://github.com/12ain/vela-otp/releases/tag/v0.9.0

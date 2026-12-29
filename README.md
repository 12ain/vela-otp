# vela-otp

在 **Redmi Watch 6（Xiaomi Vela / HyperOS 3）** 上离线查看 TOTP 验证码的开源方案：
一个带 PIN 锁与静态加密的 Vela 快应用（`.rpk`），配一个 Android 伴生端（同样可独立当验证器用，带应用锁与三栏界面）。
两端应用名均为「腕上验证器」，包名 `dev.velaotp.app` 保持一致以通过 `interconnect` 的同包名校验。

> 定位：复刻 Apple Watch 上 Bitwarden 的「抬腕看 2FA」体验。**只放 TOTP，不放密码。**

## 仓库结构

```
vela-otp/
├── watch-app/            Vela 快应用（手表端，产出 .rpk）
│   ├── src/
│   │   ├── manifest.json 包名 dev.velaotp.app，designWidth 432（Redmi Watch 6 方屏）
│   │   ├── app.ux
│   │   ├── pages/        lock / index / detail / settings
│   │   └── common/scripts/  SHA-1/256/512、HMAC、TOTP、AES-256-CBC、vault、协议解析
│   └── test/             Node 端向量测试（RFC 6238 / NIST / Node crypto 交叉验证）
├── android-companion/    Android 伴生端（Kotlin + Jetpack Compose）
├── tools/                bw2otpauth.py：Bitwarden 导出 JSON → otpauth 列表
└── docs/                 架构、协议、威胁模型、开发指南
```

## 本地存储与备份（手机端 0.8.0）

- **数据库**：SQLite（`velaotp.db`，`VaultDb` 带 schema 版本，覆盖安装/升级保留数据并支持 onUpgrade 迁移）；`entries` 表存条目密文，`kv` 表存安全信封、加密快照与主题。
- **加密**：随机 256-bit 数据密钥（DEK）以 AES-256-GCM 加密每条条目与手表快照。设置 PIN 时 DEK 仅由 PIN 派生 KEK（PBKDF2-HMAC-SHA256 12 万轮）和恢复代码 KEK 包裹；未设 PIN 时由 Android Keystore 设备密钥包裹。修改 PIN / 恢复代码重置只重包裹 DEK，已有密文不变。开启「指纹 / 图案解锁」后 DEK 额外由 Android Keystore 用户认证密钥包裹（需系统指纹/面容或锁屏图案、密码验证），PIN 仍始终可用。
- **导出 / 导入**：设置 → 数据 → 「导出加密备份 / 导入加密备份」。文件为 JSON 信封（PBKDF2 + AES-256-GCM），密码由用户设置（≥6 位），内含条目（含同步/仅本机等状态）、手表快照与主题；新手机导入后得到一致状态。文件本身不含任何明文条目。
- **卸载说明**：Android 卸载会清除应用私有数据（含数据库），系统层面无法阻止；覆盖安装/升级会保留。换机或卸载前请导出一份备份文件，重装后「导入加密备份」即可恢复（PIN 需重新设置）。

## 技术栈

| 端 | 技术 |
|---|---|
| 手机端 | Kotlin 2.3.20 + Jetpack Compose（Material3，BOM 2026.12）+ AGP 9.1.1 / Gradle 9.5；CameraX 1.7.0 取景 + ZXing core 3.5.4 本地解码；androidx.biometric 1.1.0（系统指纹 / 锁屏图案密码验证）+ Android Keystore；`javax.crypto`（HMAC/TOTP、PBKDF2）；SQLite（应用私有目录）；org.json |
| 手表端 | Vela 快应用（`.ux` + ES6 JS，aiot-toolkit 2.0.5 打包），纯 JS SHA/HMAC/TOTP/AES-256-CBC；`@system.storage`、`@system.interconnect`、`@system.router` |
| 工具 | Python 3 标准库（Bitwarden 导出转换）；Node ≥ 18 向量测试 |

## 设计要点

| 维度 | 方案 |
|---|---|
| 同步通道 | Vela `system.interconnect`，消息为 JSON（见 [docs/protocol.md](docs/protocol.md)） |
| 静态加密 | PIN 经加盐迭代 SHA-256 派生主密钥；AES-256-CBC + HMAC-SHA256（encrypt-then-MAC）；纯 JS 实现，已做向量测试 |
| 算法覆盖 | TOTP：SHA-1 / SHA-256 / SHA-512，6/8 位，任意周期（默认 30s） |
| 锁定策略 | 打开即要求 PIN；退到后台立即上锁；连续输错 5 次清空本地数据 |
| 检索 | 置顶收藏 → 最近使用 → 全部列表（按分类分组） |
| 手机端本机算码 | 伴生端用 `javax.crypto` 实现同一套 RFC 6238 TOTP：卡片列表实时出码、倒计时条；点卡片进入条目面板，实时预览、复制（Android 13+ 标记为敏感剪贴板内容） |
| 同步 | 三个 Tab：验证码 / 手表 / 设置（底部浮动胶囊 Dock，圆形图标按钮 + 选中高亮）。手机端视图只展示手机自己的条目；手表视图是独立数据视图，通过 `velaotp.query` 直读手表库（`velaotp.state` 回传），显示与手机端的一致 / 冲突 / 仅手表条目，支持冲突三选（保留手机 / 采用手表 / 从手表移除）、仅手表条目迁移到手机、以及从手表删除。「手表」页可选通道、看已同步 / 待推送 / 仅本机统计、推送全部（replace）；条目面板可编辑、删除、开关「同步到手表」、单条推送（merge）。推送成功后才记为已同步，改任一字段自动回到「待推送」 |
| 状态模型 | 每条手机端条目四态：**未处理**（默认，导入后未操作，冷蓝）、**已同步**（薄荷）、**待推送**（编辑或漂移后，琥珀）、**仅本机**（用户在详情页明确选择不同步，灰）。只有明确选「仅本机」才不随同步；详情页只读，编辑必须点「编辑」按钮；列表**点按=复制当前验证码**（Toast 提示剩余秒数，剪贴板标 IS_SENSITIVE），**长按=打开详情**（列表上方提示「点按复制验证码 · 长按查看详情」） |
| 新增与扫码 | 手机端「＋ 新增」手动填单条（名称/账号/分类/Secret/算法/位数/周期，空名称记为未命名）；「导入 → 扫一扫二维码」用 CameraX + ZXing 本地识别 `otpauth://` 并生成条目（与导入同语义：未处理，可在详情单条推送）。需 `CAMERA` 权限，无网络调用 |
| 搜索与筛选 | 手机端顶部搜索框按名称/账号/分类分词匹配；状态筛选为单行分段控件（全部/未处理/已同步/待推送/仅本机，计数在标签下方，不再折成两排）；分类多于一个时显示单行可横向滑动的胶囊分类条 |
| 应用锁与恢复代码 | 设置页开启启动 PIN 时展示一次性 12 位恢复代码（`XXXX-XXXX-XXXX`，仅存 PBKDF2 哈希）；锁屏「忘记 PIN？」凭恢复代码重置 PIN 并生成新恢复代码。支持在设置里真正关闭应用锁（先验证当前 PIN） |\n| 主题 | 10 套主题，独立「主题」页两列预览网格（浅色在前：浅色/纸白/雾蓝/樱粉；深色：暗夜/深海/森林/暮紫/暖琥珀/玫红），点按即时预览并存入数据库，状态栏图标随深浅色适配；设置页只保留一行当前主题入口；**默认主题为浅色（day）** |\n| 应用锁 | 设置页可开启启动 PIN（6–12 位数字可自由选择，界面显示 12 个圆点槽位、实时位数与「确定·N位」；PBKDF2-HMAC-SHA256 120k 轮派生 KEK 包裹 DEK；离开超过 1 分钟返回需重新解锁） |
| 生物识别解锁 | 应用锁开启后可再开「指纹 / 图案解锁」：系统 BiometricPrompt 验证指纹/面容或锁屏图案、密码，通过即解密 DEK 解锁（Keystore 用户认证密钥包裹，`b1:`）；锁屏自动弹系统验证并提供按钮重试，PIN 键盘始终保留；录入新指纹会使密钥失效并自动回退 PIN |
| 手表存储 | 条目库分块写入 `@system.storage`（每块 1500 字符 + 块计数），旧单键库可读并自动迁移；写入失败会显示平台错误码 |
| 性能 | 手表 0.3.2：列表仅在验证码翻转或到期变色时重建（每秒只更新标题栏「Ns 后刷新」，不再整表重绘），`<list-item type>` 复用、倒计时固定宽度避免二次排版；TOTP 按时间步缓存、AES 查表；手机：秒级 tick 只驱动代码/倒计时叶子节点，推荐 release APK（滑卡顿帧 10.98% → 0.46%）|\n| 交互 | 手表 PIN 输入满位数自动提交（确认步骤同样自动），提交后先显示「正在验证…」避免误以为要按确定；四页统一加顶部/侧边安全内边距适配圆形表框 |
| 字体大小 | 应用内「标准（1.18，默认）/ 大（1.36）/ 超大（1.5）」三档（Vela 未暴露系统字号 API，见 docs/development.md） |
| 依赖 | 无运行时第三方依赖；手表端不联网（`fetch` 未申请） |

## 为什么不用 `@system.cipher` 做静态加密

Vela 的 `@system.cipher` 虽然提供 `aes` 方法，但固件文档没有约定 AES 模式、padding、密钥/IV 编码
（见 [docs/security.md](docs/security.md#为什么自带-aes-实现)）。加密落盘的数据一旦换固件解不开就是灾难，
因此 vela-otp 采用可测试、可复现的纯 JS AES-256-CBC + HMAC-SHA256，并在 Node 端用 NIST 向量交叉验证。

## 快速开始

```bash
# 1) 手表端算法测试（Node ≥ 18，无第三方依赖）
cd watch-app && node test/run.mjs

# 2) 构建 .rpk（需要 AIoT-IDE 或 aiot-toolkit）
cd watch-app && npm install && npm run build

# 3) 用 AstroBox 侧载 watch-app/dist/*.rpk 到手表（见 docs/development.md）

# 4) Bitwarden 导出转换
python3 tools/bw2otpauth.py --help

# 5) Android 伴生端
cd android-companion && ./gradlew assembleDebug
```

## 当前状态（手表端 0.4.1 / 手机端 0.8.2）

本机已验证：

| 检查 | 结果 |
|---|---|
| 手表端算法/协议/存储 `cd watch-app && node test/run.mjs` | 33 项通过（RFC 6238 / RFC 4231 / NIST SP 800-38A / Node crypto 交叉验证 + 4 项模拟 storage 分块测试 + query/delete/state 协议 3 项 + TOTP 时间步缓存 1 项） |
| 转换工具 `python3 -m unittest discover -s tests` | 16 项通过 |
| 手表端构建 `npm run build`（aiot-toolkit 2.0.5） | 通过，产出 `dist/dev.velaotp.app.debug.0.1.0.rpk` |
| 安卓端 `./gradlew testDebugUnitTest assembleDebug assembleRelease` | 61 项单测通过（含 TOTP 向量、PIN 哈希、同步状态、对账、双向协议、搜索筛选、二维码编解码各 3 项），产出 Debug 与 Release APK |
| 一键检查 | `./scripts/check.sh`（`SKIP_ANDROID=1` 可跳过安卓） |

待在 Redmi Watch 6 真机验证（清单见 [docs/development.md](docs/development.md)）：432×514 布局与冷启动耗时、
interconnect 包名/签名与消息大小上限、60s 过期锁与 5 次自毁、小米穿戴 SDK 直连（需自行提供 AAR 并登记包名签名）。

## 文档

- [docs/architecture.md](docs/architecture.md) — 组件划分与数据流
- [docs/protocol.md](docs/protocol.md) — interconnect 消息格式（v1）
- [docs/security.md](docs/security.md) — 威胁模型、密码学参数、已知限制
- [docs/development.md](docs/development.md) — 环境、构建、真机验证清单、发布流程
- [CONTRIBUTING.md](CONTRIBUTING.md) — 分支与 squash 合并规范
- [SECURITY.md](SECURITY.md) — 漏洞报告方式

## 许可证

[MIT](LICENSE)。与 Bitwarden, Inc.、小米集团均无关联；Bitwarden 是其各自权利人的商标。

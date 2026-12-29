# 架构

## 组件与职责

```
┌────────────────────────── Android 手机 ──────────────────────────┐
│  Bitwarden 导出 JSON / otpauth 文本 / 二维码 / 手动新增           │
│        │                                                          │
│        ▼                                                          │
│  android-companion   解析、去重、本机算码、应用锁、条目编辑、对账   │
│        │  WatchTransport（小米穿戴 SDK，同包名 + 同签名）           │
└────────┼──────────────────────────────────────────────────────────┘
         │  system.interconnect（JSON 字符串，双向）
         ▼
┌────────────────────── Redmi Watch 6（Vela 快应用） ───────────────┐
│  sync.js      校验载荷、合并条目、落盘（vault 密文）                │
│  vault.js     PIN 派生密钥、加解密、失败计数与自毁                  │
│  pages/lock   PIN 设置 / 解锁                                      │
│  pages/index  置顶 → 最近 → 全部（按分类）                          │
│  pages/detail 大号验证码 + 倒计时条 + 置顶 / 删除                   │
│  pages/settings 字体大小、修改 PIN、清空数据、版本                  │
└───────────────────────────────────────────────────────────────────┘
```

两端也可以各自独立使用：手机端不依赖手表就能完成导入、算码、应用锁和备份；手表端在收到推送后离线可用。

## 手表端模块（`watch-app/src/common/scripts/`）

| 模块 | 职责 |
|---|---|
| `sha.js` | SHA-1 / SHA-256 / SHA-512 与 HMAC，纯 JS，字节数组进、字节数组出 |
| `base32.js` | RFC 4648 Base32 解码（忽略空格、`-`、`=`，大小写不敏感） |
| `bytes.js` | UTF-8、Base64、十六进制与字节数组互转 |
| `totp.js` | RFC 6238 TOTP：6/8 位、任意周期、SHA-1/256/512；带时间步缓存（`cachedTokenState`） |
| `aes.js` | AES-256-CBC 加解密与 PKCS#7（GF 乘法查表、ShiftRows 置换） |
| `vault.js` | KDF、加密封装与解封、解锁校验、失败计数、自毁 |
| `store.js` | `@system.storage` 读写封装：条目库分块（1500 字符/块）、PIN 长度、元数据 |
| `session.js` | 解锁会话，挂在 `globalThis` 上跨页共享（每页独立打包，模块级单例不共享）；60 秒过期锁 |
| `protocol.js` | `velaotp.sync` / `clear` / `query` / `delete` 校验；`velaotp.state` 与分片 `state.chunk` 生成 |
| `sync.js` | 动态加载 `@system.interconnect`，串行分片回传；缺能力时静默降级 |
| `state.js` | 列表排序（置顶 / 最近 / 分类）与最近使用记录 |
| `font.js` | 字体三档换算（标准 1.18 / 大 1.36 / 超大 1.5） |

### 存储键（`@system.storage`）

| 键 | 内容 | 敏感度 |
|---|---|---|
| `vo_vault_0..n-1`、`vo_vault_n` | 条目库密文信封按 1500 字符分块；`vo_vault_n` 是块数 | 密文 |
| `vo_vault` | 0.1.0 的单键格式，存在分块时不再读取，下次写入时清除 | 密文 |
| `vo_pin_set` | `"1"` 表示已设置 PIN | 否 |
| `vo_pin_len` | PIN 位数（6–12），解锁页据此决定满位提交 | 否 |
| `vo_pin_fail` | 连续 PIN 失败次数 | 否 |
| `vo_meta` | `{ version, createdAt, lastSyncAt, lastSyncCount, lastSyncError }` | 否 |
| `vo_recent` | 最近使用的条目 id（最多 5 个） | 否 |
| `vo_font_size` | 字体档位 `std` / `lg` / `xl` | 否 |

明文 Secret 不会写进任何存储键，只存在于解锁后的页面内存。

## 数据流

1. 用户把 Bitwarden 未加密导出、otpauth 链接或二维码交给手机端（`tools/bw2otpauth.py` 也能把导出转成 otpauth 列表）。手机端抽取 `login.totp` / URI，规范化成条目；三端（`protocol.js`、`bw2otpauth.py`、`OtpAuthParser.kt`）用同一套 id 规则与默认值。
2. 条目进手机后即可本机出码：列表每秒刷新，点按复制、长按看详情，详情里可编辑、删除、推送单条。
3. 「推送全部」用 `replace` 模式只发 `watch=true` 的条目；「推送此条」用 `merge` 只增改一条。载荷经 `interconnect` 到达手表（`WatchTransport`，默认剪贴板导出，放入小米穿戴 SDK 后启用直连）。
4. 手表端 `protocol.js` 校验后按模式合并；未设 PIN 时先要求设置 PIN，未解锁时收到载荷只记 `lastSyncError = locked`，不落盘明文。
5. 手表解锁后在内存里算出验证码；退到后台或切页就清空内存、重新上锁。手机端「读取手表」发 `velaotp.query`，手表用 `velaotp.state`（大数据时分片）回传，手机在 `Reconcile.merge` 里对账。

## Android 伴生端模块（`android-companion/app/src/main/java/dev/velaotp/app/`）

| 模块 | 职责 |
|---|---|
| `data/OtpAuthParser.kt` | 解析 `otpauth://` URI，默认值与校验规则同手表端、工具端一致 |
| `data/BitwardenImporter.kt` | 导入 Bitwarden 未加密 JSON 与 otpauth 文本，按 id 去重合并（保留原 watch / synced 字段） |
| `data/VaultDb.kt` | SQLiteOpenHelper（`velaotp.db` v1）：`entries(id, payload, pos, updated_at)` 与 `kv(k, v)` |
| `data/VaultRepository.kt` | 单例数据层：DEK 管理、PIN / 恢复码 / 设备 / 生物识别包裹（`kv.security`）、条目与快照的 AES-GCM 加解密、旧 SharedPreferences 迁移 |
| `data/CryptoBox.kt` | AES-256-GCM 信封（`v1:`）与 PBKDF2 派生（纯 JVM，可单测） |
| `data/DeviceKey.kt` | Android Keystore 设备包裹密钥（`d1:`），无应用锁时用 |
| `data/BiometricKey.kt` + `data/WrapBlob.kt` | Keystore 用户认证密钥（API 30+ per-use CryptoObject，API 28–29 30 秒时效；`b1:`）与 IV+密文打包（纯 JVM） |
| `data/AppLock.kt` | 应用锁门面 `AppLock` 与纯函数 `PinCrypto`（PIN / 恢复码校验、恢复码生成） |
| `data/BackupManager.kt` | 加密备份文件的编码与解码（PBKDF2 + AES-256-GCM，含条目 / 快照 / 主题） |
| `data/EntryCodec.kt`、`data/EntryStore.kt` | 条目 JSON 编解码；`EntryStore` 委托给 `VaultRepository`（保留旧 API） |
| `data/ThemeStore.kt` + `ui/Theme.kt` | 10 套 `ThemeSpec`（浅色 4 + 深色 6），默认 `day`；`VelaPalette` 用 Compose State 做运行时换肤 |
| `model/TotpEntry.kt` | 条目模型；`fingerprint()` 覆盖所有展示字段，`syncState` 由此派生四态 |
| `model/EntryFilter.kt` | 搜索与筛选（纯函数）：名称 / 账号 / 分类分词 + 状态 + 分类 |
| `otp/Totp.kt` | 本机 TOTP：Base32 + `javax.crypto` HMAC-SHA1/256/512，与手表端共用同一套 RFC 6238 向量 |
| `data/QrPayload.kt`、`ui/QrScanner.kt` | ZXing 本地解码二维码亮度平面；CameraX 取景 + 运行时申请 `CAMERA` |
| `ui/CompanionScreen.kt` | 三个 Tab、列表 / 搜索 / 分段筛选 / 分类胶囊、手表视图、对账操作、设置页、主题页、导入导出流程 |
| `ui/EntryDetail.kt` | 只读详情面板与独立的编辑对话框 |
| `ui/Pin.kt` | 锁屏门禁 `LockScreen`（PIN 键盘 + 指纹 / 图案按钮与自动验证）、`PinDialog`、恢复码重置对话框 |
| `ui/Biometric.kt` | `BiometricGate`：封装 androidx BiometricPrompt（`BIOMETRIC_STRONG | DEVICE_CREDENTIAL`） |
| `sync/SyncPayload.kt` | 协议 v1 载荷编码（纯 Kotlin） |
| `sync/WatchProtocol.kt` | `query` / `delete` 编码、`state` 解析与分片重组（`StateAssembler`） |
| `sync/Reconcile.kt` | 读取手表后的对账（纯函数）：一致 / 冲突 / 仅手表 / 漂移 / 仅本机残留 |
| `sync/WatchTransport.kt` | 传输接口、`ExportTransport`（剪贴板导出兜底）、`Transports` 反射加载 |
| `sync/XmsWatchTransport.kt`（`src/xms`） | 小米穿戴 SDK 直连：`sendMessage` 发送，`MessageApi.addListener` 接收回传；仅当 AAR 存在时参与编译 |

## 关键设计决策

| 决策 | 理由 |
|---|---|
| 手表端自己写 AES-256-CBC 而不是用 `@system.cipher` | 后者 AES 模式和编码没有在固件文档里约定，换固件有解不开的风险；自写实现可以用 Node 向量测试覆盖 |
| 同包名 `dev.velaotp.app` 用于 APK 与快应用 | `interconnect` 依赖同包名 + 同签名体系 |
| 手机端算码用 `javax.crypto` 而不是复用 JS 实现 | 平台自带 HMAC 更快，可以直接在 JVM 单测；两端共用 RFC 6238 向量保证同 secret、同时间必得同码 |
| 保留 `applicationId = dev.velaotp.app`，只改显示名 | 改包名会让直连推送再次报 `fingerprint verify failed` |
| 同步状态用内容指纹判断 | 推送成功时把 `fingerprint()` 写进 `synced`，之后改动任何展示字段（含置顶）都会失配，自动回到「待推送」，避免出现「已同步」但两边不一致 |
| `watch`、`synced` 不进协议 | `SyncPayload` 逐字段手写 JSON；手表端 `normalizeItem` 也忽略未知字段 |
| 剪贴板导出不算「已同步」 | 该通道无法确认送达，只有直连成功回调后才写 `synced` |
| 手机端列表「点按复制、长按详情」 | 验证器类应用里复制是高频动作（Google Authenticator、Aegis 都是点按复制），详情、编辑、推送是低频动作，放长按；列表上方给一行手势提示，复制时 Toast 带剩余秒数 |
| 应用锁 PIN 长度由用户自由决定，6–12 位 | 固定 6 位太弱，固定 12 位对多数人太重；界面用 12 个固定槽位加实时位数显示，避免「看起来只有 6 位」的误解 |
| 生物识别只做 DEK 的额外包裹，不替代 PIN | PIN 和恢复码的包裹始终有效，系统验证失败、指纹变更、换机时都能退回 PIN |
| 同步载荷明文过 BLE | 与社区既有实现同一信任域；端到端加密放进了路线图 |
| 手表 PIN 退后台即锁 | Vela 快应用没有系统级锁屏校验 API，只能由应用层把关 |
| 条目库分块存储 | 对 Vela KV 的单值长度上限做防御（0.2.0 的写入失败真因是另一处缺 IV，但分块保留了下来） |
| 扫码用 CameraX + ZXing core | 离线、不依赖 Google Play Services；解码核心做成纯 JVM 函数并用真实生成的二维码做单测 |
| 默认主题用浅色 | 手机系统默认多是浅色，第一次打开更不突兀；深色可在主题页一键切换 |

## 相关文档

- 协议字段与对账规则：[protocol.md](protocol.md)
- 密钥层级、隐私边界与威胁模型：[security.md](security.md)
- 构建、签名、模拟器与发布：[development.md](development.md)
- 面向用户的完整操作说明：[usage.md](usage.md)

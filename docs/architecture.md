# 架构

## 组件与职责

```
┌────────────────────────── Android 手机 ──────────────────────────┐
│  Bitwarden 导出 JSON / otpauth 文本                               │
│        │                                                          │
│        ▼                                                          │
│  android-companion  ── 解析、去重、本机算码、应用锁、条目编辑与同步状态  │
│        │  WatchTransport（XMS 穿戴 SDK，同包名 + 同签名）           │
└────────┼──────────────────────────────────────────────────────────┘
         │  system.interconnect（JSON 字符串）
         ▼
┌────────────────────── Redmi Watch 6（Vela 快应用） ───────────────┐
│  sync.js      校验载荷、合并条目、落盘（vault.enc，AES 密文）       │
│  vault.js     PIN 派生密钥、加解密、失败计数与自毁                  │
│  pages/lock   PIN 设置 / 解锁                                      │
│  pages/index  置顶 → 最近 → 全部（按分类）                          │
│  pages/detail 大码 + 环形/条形倒计时 + 置顶/删除                    │
│  pages/settings 修改 PIN、清空数据、协议版本                        │
└───────────────────────────────────────────────────────────────────┘
```

## 手表端模块

| 模块 | 职责 |
|---|---|
| `common/scripts/sha.js` | SHA-1 / SHA-256 / SHA-512 与 HMAC，纯 JS、字节数组输入输出 |
| `common/scripts/base32.js` | RFC 4648 Base32 解码（忽略空格、`-`、`=`，大小写不敏感） |
| `common/scripts/totp.js` | RFC 6238 TOTP：6/8 位、任意周期、SHA-1/256/512；以及 Steam 字母表特例 |
| `common/scripts/aes.js` | AES-256-CBC 加密/解密 + PKCS#7 |
| `common/scripts/vault.js` | KDF、加密封装、解锁校验、失败计数、自毁；`storage` 键约定 |
| `common/scripts/protocol.js` | 同步载荷校验与规范化（`velaotp.sync` / `velaotp.clear`） |
| `common/scripts/state.js` | 解锁会话内的条目排序（置顶/最近/分类）与使用记录 |

### 存储键（`@system.storage`）

| 键 | 内容 | 是否敏感 |
|---|---|---|
| `vo_vault_0..n-1` + `vo_vault_n` | 加密后的条目库（JSON 信封按 1500 字符分块；`vo_vault_n` 为块数） | 密文，可公开 |
| `vo_vault` | 0.1.0 的单键格式；存在块清单时不再读取，下次写入时清除 | 密文，可公开 |
| `vo_pin_fail` | 连续 PIN 失败次数 | 否 |
| `vo_meta` | `{ version, createdAt, lastSyncAt, lastSyncCount }` | 否 |
| `vo_recent` | 最近使用条目 id 列表（最多 5 个） | 否 |
| `vo_pin_set` | `"1"` 表示已设置 PIN | 否 |

**明文 Secret 不写入任何 storage 键**，只在解锁后的页面内存中存在。

## 数据流

1. 用户从 Bitwarden 导出未加密 JSON，经 `tools/bw2otpauth.py` 或 Android 伴生端导入，
   抽取 `login.totp`（`otpauth://` URI）→ 规范化条目。
2. 条目导入后即可在手机端本机出码（卡片每秒刷新，点卡片进入面板复制或编辑），也可由伴生端生成协议 v1 载荷，
   经 `interconnect` 发给手表快应用（同包名 `dev.velaotp.app`）。「推送全部」用 `replace` 只发送
   `watch=true` 的条目；条目面板的「推送此条」用 `merge` 只增改一条。
3. 手表端 `protocol.js` 校验后写入内存待落盘列表；若尚未设置 PIN，先提示设置 PIN 再保存
   （未设置前不允许写入明文）。
4. 之后每次解锁都在内存解密，退出/切后台即清空内存。

## Android 伴生端模块

| 模块 | 职责 |
|---|---|
| `data/OtpAuthParser.kt` | 解析 otpauth URI；默认值与校验规则同 `protocol.js` / `bw2otpauth.py`，id 规则三端一致 |
| `data/BitwardenImporter.kt` | 未加密导出 JSON、otpauth 文本导入，去重与按 id 合并 |
| `data/VaultDb.kt` | SQLiteOpenHelper（`velaotp.db` v1）：`entries(id, payload, pos, updated_at)` 与 `kv(k, v)`；schema 版本化供升级迁移 |\n| `data/VaultRepository.kt` | 单例数据层：DEK 管理、PIN/恢复码/设备密钥包裹（`security` kv）、条目 AES-GCM 加解密、快照、旧 SharedPreferences 迁移 |\n| `data/CryptoBox.kt` / `data/DeviceKey.kt` | AES-256-GCM 信封（`v1:`）与 PBKDF2；Android Keystore 设备包裹密钥（`d1:`） |
| `data/BiometricKey.kt` / `data/WrapBlob.kt` | Android Keystore 用户认证密钥（AES-256-GCM，per-use CryptoObject 或 30s 时效，包裹格式 `b1:`）；`WrapBlob` 通用的 IV+密文打包/解析（纯 JVM 可单测） | |\n| `data/BackupManager.kt` | 可移植加密备份文件（PBKDF2 + AES-256-GCM，含条目/快照/主题）编码与解码 |\n| `data/EntryCodec.kt`、`data/EntryStore.kt` | 条目 JSON 编解码；EntryStore 现委托给 VaultRepository（保留原 API） |
| `model/TotpEntry.kt` | 条目模型；`fingerprint()` 覆盖表盘展示的全部字段，`syncState` 派生 已同步 / 待推送 / 仅本机 |
| `model/EntryFilter.kt` | 手机端搜索与筛选（纯函数）：按名称/账号/分类分词匹配 + 状态/分类过滤 |
| `data/QrPayload.kt` | ZXing 本地解码二维码亮度平面 → otpauth URI → 新条目（watch=true、synced=""，未处理） |
| `ui/QrScanner.kt` | 全屏扫码：CameraX Preview + ImageAnalysis（Y 平面按旋转角校正后解码），运行时申请 CAMERA |
| `otp/Totp.kt` | 本机 TOTP：Base32 解码 + `javax.crypto` HMAC-SHA1/256/512（动态截断、6/8 位、任意周期），与手表端 `totp.js` 同一套 RFC 6238 向量 |
| `data/AppLock.kt` | 应用锁门面 `AppLock`：`PinCrypto` 纯函数（PIN/恢复码校验、恢复码生成）委托 `VaultRepository`（PIN/恢复码/设备/生物识别包裹） |\n| `data/ThemeStore.kt` + `ui/Theme.kt` | 10 套 `ThemeSpec`（浅色 4 + 深色 6），默认 `day` 浅色（未知 id 回退到默认）；`VelaPalette` 用 Compose State 支持运行时切换；`enableEdgeToEdge` 随深浅色更新系统栏图标；设置页仅一行入口，「主题」独立页两列预览网格（`ThemePage`） |
| `ui/CompanionScreen.kt` | 三个 Tab（验证码 / 手表 / 设置）、卡片列表与实时倒计时、推送状态机（全部 replace / 单条 merge / 清空） |
| `ui/EntrySheet.kt` | 条目面板：实时预览、编辑全部字段、同步开关、单条推送、删除 |
| `ui/Pin.kt` | 应用锁全屏门禁 `LockScreen`（PIN 键盘 + 指纹/图案解锁按钮与自动系统验证）与设置页 `PinDialog`（设置 / 修改 / 关闭；12 槽位圆点、实时位数、单位数确认按钮） |
| `ui/Biometric.kt` | `BiometricGate`：androidx BiometricPrompt 封装（`BIOMETRIC_STRONG | DEVICE_CREDENTIAL`，API<30 用 `BIOMETRIC_WEAK | DEVICE_CREDENTIAL`），开启绑定与解锁两种流程 | |
| `sync/SyncPayload.kt` | 协议 v1 编码（纯 Kotlin，无 Android 依赖，可 JVM 单测） |
| `sync/WatchProtocol.kt` | 双向协议：`velaotp.query` / `velaotp.delete` 编码，`velaotp.state` 解析（手表条目规范化后与手机同规则计算指纹），`velaotp.state.chunk` 分片重组（`StateAssembler`） |
| `sync/Reconcile.kt` | 读取手表后的对账（纯函数）：一致→已同步、同 id 不同内容→冲突、仅手表→可迁移、已推送但手表缺失→STALE→待推送、仅本机但手表仍有副本→提示 |
| `sync/WatchTransport.kt` | 传输接口、`ExportTransport`（剪贴板兜底，始终可用）、`Transports` 反射加载 |
| `sync/XmsWatchTransport.kt`（`src/xms`） | 小米穿戴 SDK 直连：`sendMessage` 发送 + `MessageApi.addListener` 接收手表回传（`velaotp.state`）；仅当 `app/libs/xms-wearable-lib_1.4_release.aar` 存在时参与编译 |

伴生端条目以明文存于手机应用私有目录：手机是既有可信终端（Bitwarden 本体也在此），静态加密的落点在手表端；
不要把手机端存储当作加密保险箱，也不要备份/共享该应用数据。

## 关键设计决策

| 决策 | 理由 |
|---|---|
| 加密用纯 JS AES-256-CBC 而非 `@system.cipher` | 后者 AES 模式/padding/编码未在固件文档中约定，换固件有解不开的风险；纯 JS 可被 Node 向量测试覆盖 |
| 同包名 `dev.velaotp.app` 用于 APK 与快应用 | `interconnect` 依赖同包名 + 同签名体系（社区验证结论） |
| 不申请 `fetch` 网络能力 | 减少攻击面；TOTP 离线可算 |
| PIN 退后台即锁 | Vela 快应用无系统级锁屏校验 API，只能应用层把关 |
| 载荷明文过 BLE | 与社区既有实现同信任域；端到端加密列入路线图 |
| 手机端算码用 `javax.crypto` 而非复用 JS | 平台自带 HMAC 更快且可直接在 JVM 单测；两端共用 RFC 6238 向量保证结果一致（同 secret/时间必得同码） |
| 保留 `applicationId = dev.velaotp.app`，只改显示名 | 改包名会破坏与 RPK 的同包名 + 同签名校验，直连推送会再次报 `fingerprint verify failed` |
| 同步状态用「内容指纹」而不是手动标记 | 推送成功时把 `fingerprint()` 写入 `synced`；之后改动任何展示字段（含置顶）都会让指纹失配 → 自动回到「待推送」，不会出现「已同步」却不一致的假象 |
| `watch`、`synced` 不进入协议 | `SyncPayload` 逐字段手写 JSON，手机侧字段不会泄漏到手表；手表端 `normalizeItem` 也忽略未知字段 |
| 剪贴板导出不算「已同步」 | 该通道无法确认送达，只有 `xms` 直连成功回调后才写入 `synced` |
| 条目库分块存储 | 防 Vela KV 单值长度限制（虽然 2026-12-29 的写入失败真因是 `sealWithMaster` 缺 IV，见 security.md） |
| 扫码用 CameraX + ZXing core | 全离线、不依赖 Google Play Services；解码的核心逻辑做成纯 JVM 函数并用真实生成的二维码做单测 |
| 手机端存储不加密（仅应用锁门禁） | 与 Bitwarden 同级信任模型：手机是既有可信终端；手表侧才做静态加密 |

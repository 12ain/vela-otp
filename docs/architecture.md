# 架构

## 组件与职责

```
┌────────────────────────── Android 手机 ──────────────────────────┐
│  Bitwarden 导出 JSON / otpauth 文本                               │
│        │                                                          │
│        ▼                                                          │
│  android-companion  ── 解析、去重、本机算码（RFC 6238）、生成同步载荷 │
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
| `vo_vault` | 加密后的条目库（JSON 信封，见 `vault.js`） | 密文，可公开 |
| `vo_pin_fail` | 连续 PIN 失败次数 | 否 |
| `vo_meta` | `{ version, createdAt, lastSyncAt, lastSyncCount }` | 否 |
| `vo_recent` | 最近使用条目 id 列表（最多 5 个） | 否 |
| `vo_pin_set` | `"1"` 表示已设置 PIN | 否 |

**明文 Secret 不写入任何 storage 键**，只在解锁后的页面内存中存在。

## 数据流

1. 用户从 Bitwarden 导出未加密 JSON，经 `tools/bw2otpauth.py` 或 Android 伴生端导入，
   抽取 `login.totp`（`otpauth://` URI）→ 规范化条目。
2. 条目导入后即可在手机端本机出码（列表每秒刷新，点击复制），也可由伴生端生成协议 v1 载荷，
   经 `interconnect` 发给手表快应用（同包名 `dev.velaotp.app`）。
3. 手表端 `protocol.js` 校验后写入内存待落盘列表；若尚未设置 PIN，先提示设置 PIN 再保存
   （未设置前不允许写入明文）。
4. 之后每次解锁都在内存解密，退出/切后台即清空内存。

## Android 伴生端模块

| 模块 | 职责 |
|---|---|
| `data/OtpAuthParser.kt` | 解析 otpauth URI；默认值与校验规则同 `protocol.js` / `bw2otpauth.py`，id 规则三端一致 |
| `data/BitwardenImporter.kt` | 未加密导出 JSON、otpauth 文本导入，去重与按 id 合并 |
| `data/EntryCodec.kt`、`data/EntryStore.kt` | 应用私有 SharedPreferences 中的明文 JSON 存储 |
| `otp/Totp.kt` | 本机 TOTP：Base32 解码 + `javax.crypto` HMAC-SHA1/256/512（动态截断、6/8 位、任意周期），与手表端 `totp.js` 同一套 RFC 6238 向量 |
| `sync/SyncPayload.kt` | 协议 v1 编码（纯 Kotlin，无 Android 依赖，可 JVM 单测） |
| `sync/WatchTransport.kt` | 传输接口、`ExportTransport`（剪贴板兜底，始终可用）、`Transports` 反射加载 |
| `sync/XmsWatchTransport.kt`（`src/xms`） | 小米穿戴 SDK 直连；仅当 `app/libs/xms-wearable-lib_1.4_release.aar` 存在时参与编译 |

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

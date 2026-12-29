# 安全模型

## 资产

1. **TOTP Secret**（高敏感）：拿到即可在有效期内生成验证码。
2. **PIN**：只用于本地派生密钥，不上传、不同步。
3. 手表上的条目元数据（issuer/account/分类）。

## 静态加密

```
salt   = 16 字节随机数
master = SHA-256 迭代 KDF：h0 = SHA-256(salt || pinUtf8)；hi = SHA-256(h(i-1))，默认 16 轮
encKey = SHA-256(master || 0x01)
macKey = SHA-256(master || 0x02)
iv     = 16 字节随机数（每次写入重新生成）
ct     = AES-256-CBC-PKCS7(encKey, iv, JSON(items))
mac    = HMAC-SHA256(macKey, "vo1|" + saltB64 + "|" + rounds + "|" + ivB64 + "|" + ctB64)
```

- 落盘信封：`{ "v": 1, "salt": b64, "rounds": 16, "iv": b64, "ct": b64, "mac": b64 }`，存入 `vo_vault`。
- 校验顺序：**先常数时间比对 MAC，再解密**（encrypt-then-MAC）。MAC 不符视为解锁失败，计入失败次数。
- `rounds` 随信封存储，便于以后升级参数而不破坏旧数据。
- **轮数为何不是几千**：Vela 快应用的 JS 引擎（QuickJS 解释执行）上，单次纯 JS SHA-256 在模拟器里约需 0.19 秒：
  实测 4096 轮冻结数分钟、64 轮仍需 12.2 秒（2026-12-29 Vela 5 模拟器）。默认 16 轮（模拟器约 3 秒、真机预计数百毫秒）
  是"解锁响应"与"离线成本"的折中，真正的防护边界见下方威胁模型。若真机标定更快，可调高 `KDF_ROUNDS`（信封自带 `rounds`）。

### 为什么自带 AES 实现

- Vela `@system.cipher` 的 `aes` 接口只声明 `action/text/key/iv/ivOffset/ivLen`，**未约定** AES 模式、
  padding、key/iv 与输出的编码（参考：`docs.luoxe.cn/docs/vela/features/system-cipher/`，非官方逆向文档）。
  密文一旦落盘，换固件解不开就意味着数据永久丢失。
- 自带实现可在 Node 端用 NIST SP 800-38A / FIPS-197 向量与 Node `crypto` 交叉验证，行为完全确定。
- 代价：性能不如原生；但条目库仅数 KB，实测开销可忽略（见 `watch-app/test/run.mjs` 输出）。

## PIN 策略（手表端）

- 6–12 位数字（默认 6 位）；设置时需二次确认。
- 打开应用即进入锁屏；`onHide` / `onDestroy` 清空内存中的明文条目并重新上锁。
- 连续 5 次 PIN 或 MAC 校验失败：删除 `vo_vault`、`vo_recent`，重置 `vo_pin_set`，需重新设置 PIN 并重新同步。

## 手机端应用锁与生物识别解锁

- 「启动时要求 PIN」：6–12 位数字，可自由选择长度（界面显示 12 个圆点槽位、实时位数与「确定·N位」）。
  本机 DEK（随机 256 位）由 PIN 派生的 KEK（PBKDF2-HMAC-SHA256 12 万轮）和恢复码派生的 KEK 包裹（AES-256-GCM），
  不落盘 PIN 或其哈希；锁定时内存中的 DEK 清零；离开超过 1 分钟返回需重新解锁。
- 可选的「指纹 / 图案解锁」（Android 8.0+，`minSdk 28`）：
  - 开启后，DEK 额外被一枚 Android Keystore 非导出 AES-256-GCM 密钥（别名 `velaotp_bio_wrap_v1`）包裹，
    存为 `security.bio.wrap = "b1:" + b64(12B IV || 密文+Tag)`。PIN / 恢复码包裹保持不变，PIN 始终可用。
  - 该 Keystore 密钥要求**用户认证**：Android 11+ 使用 per-use 认证（`setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG | AUTH_DEVICE_CREDENTIAL)`），
    每次加解密都必须通过 `BiometricPrompt` + `CryptoObject` 完成一次新的系统认证（指纹/面容，或锁屏图案/密码）；
    Android 10 及以下退化为 30 秒时效密钥（`setUserAuthenticationValidityDurationSeconds(30)`），系统提示通过后窗口期内可解密。
  - `BiometricPrompt` 允许 `BIOMETRIC_STRONG | DEVICE_CREDENTIAL`（Android 10 及以下为 `BIOMETRIC_WEAK | DEVICE_CREDENTIAL`），
    因此系统指纹或系统锁屏图案/密码任一验证通过即可解锁应用。
  - 录入新指纹/面容会使 Keystore 密钥失效（`KeyPermanentlyInvalidatedException`）：锁屏页提示「指纹信息已变更」并回退到 PIN；
    用 PIN 解锁后可在设置中重新开启（重新生成密钥并包裹当前 DEK）。
  - 修改 PIN、用恢复码重置 PIN 不改变 DEK，生物识别包裹保持有效；关闭应用锁或旧版锁迁移时删除 Keystore 密钥与包裹。
  - 换机/恢复备份不会带出该密钥，生物识别解锁在新机上不可用（显示为未开启），需重新开启。

## 威胁模型

| 场景 | 是否防护 | 说明 |
|---|---|---|
| 手表丢失/被短暂拿到，应用处于锁定态 | ✅ | 条目为 AES 密文，无 PIN 不可读 |
| 拾获者反复试 PIN | ✅（有限） | 5 次错误自毁；6 位 PIN 空间 10⁶，在线试错被 5 次上限阻断 |
| PIN 自动提交与「正在验证…」 | — | 仅 UI 反馈，不改变 KDF/自毁策略；`submitting` 防重入避免并发解锁尝试绕过失败计数 |\n| 拾获者拆机读取闪存后离线爆破 PIN | ⚠️ 弱 | 16 轮 SHA-256 对 GPU 几乎无成本，6 位数字 PIN 可被穷举。**请使用 8 位以上 PIN**，并接受「PIN 只防顺手牵羊」的定位；`rounds` 存于信封中，待真机标定性能后可调高 |
| 解锁状态下被肩窥 | ❌ | 屏幕可见即泄露，与所有手表验证器一致 |
| 截获手机→手表 BLE 同步载荷 | ❌ | v1 载荷为明文 JSON，信任域等同小米运动健康链路；端到端加密列入路线图 |
| 相机与二维码 | `CAMERA` 仅在打开扫一扫时申请；处理在本机进行，图像不上传；扫码结果若为 `otpauth://` 即按导入语义生成未处理条目 |
| 手表回传的状态消息 | ⚠️ | `velaotp.query` 的响应在手表**已解锁**时包含明文 Secret（与推送载荷同信任域，走 BLE + 穿戴服务）；锁定时只回 `locked:true`。手机将快照存于应用私有 SharedPreferences（与条目同目录、同样未加密） |
| 恢复代码泄露 | ⚠️ 中 | 12 位（约 60 bit）一次性展示；服务端只存归一化（去分隔符、大写）后的 PBKDF2 哈希，使用后立即换新 PIN 与新恢复代码；显示恢复代码时建议离线抄写或存入密码管理器 |\n| 手机端他人翻看 | ✅ 部分 | 「启动时要求 PIN」应用锁：PBKDF2-HMAC-SHA256 12 万轮派生 KEK 包裹 DEK，不存 PIN 哈希；离开超过 1 分钟返回需重输。可选「指纹 / 图案解锁」绑定 Android Keystore 用户认证密钥，通过系统 BiometricPrompt（指纹/面容或锁屏图案、密码）后解密 DEK；PIN 始终作为回退 |
| 手机本地数据库 | ✅ | SQLite 中条目与快照均为 AES-256-GCM 密文；DEK 在设 PIN 时由 PIN/恢复码派生 KEK 包裹（PBKDF2 12 万轮），可选再被 Keystore 生物识别密钥包裹；无 PIN 时由 Android Keystore 设备密钥包裹；锁定后内存 DEK 清零。系统级数据保护仍依赖 Android 沙箱与设备锁屏 |\n| 备份文件 | ✅ 取决于密码 | 导出文件使用用户设置的密码（PBKDF2-HMAC-SHA256 12 万轮）+ AES-256-GCM 加密，不含明文条目、PIN 或密钥材料；密码弱则文件弱 |\n| 卸载/换机 | — | 卸载会清空应用私有数据库，请用导出备份迁移；PIN 不随备份导出，新机重设 |\n| 手机端恶意应用读取 | ⚠️ | 伴生端数据存于应用私有目录；已 root 的设备不设防。本机复制验证码时在 Android 13+ 标记 `IS_SENSITIVE`（系统剪贴板预览不放明文），但剪贴板对输入法/前台应用仍可见，用完可覆盖 |
| 侧载被篡改的 `.rpk` / APK | ❌ | 只安装自行构建或可信来源的产物，核对构建哈希 |
| Bitwarden 导出文件泄露 | ❌ | 导出文件是明文全库，用完立即删除，不要放云盘/聊天记录 |
| 手表系统时间被改 | ⚠️ | TOTP 依赖系统时间；时间来自手机同步，未做额外校验 |

## 不做的事

- 不存密码、不存 Bitwarden 主密码、不存恢复码。
- 不申请 `fetch` 网络能力，手表端无任何出网代码。
- 不实现自动填充、不实现 Bitwarden 协议登录（解密只在手机/PC 上完成，见 `docs/architecture.md`）。

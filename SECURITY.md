# 安全策略

## 报告漏洞

请不要通过公开 Issue 报告安全问题。使用 GitHub 仓库的 Private vulnerability reporting（Security → Report a vulnerability），或直接联系维护者。

报告里请写清受影响版本、复现步骤和最小化的样本；**不要**附带真实的 TOTP Secret、验证码或 Bitwarden 导出文件。首次响应目标：3 个工作日内确认收到，7 个工作日内给出初步评估。

## 支持范围

| 组件 | 关注点 |
|---|---|
| `watch-app/`（`.rpk`） | PIN 锁绕过、静态加密、数据残留、协议解析越界 |
| `android-companion/` | 应用锁与生物识别绕过的实现问题、导入文件解析、本地存储、备份文件格式、同步载荷 |
| `tools/` | 导出文件的临时处理、输出路径 |

以下情况不属于漏洞，它们已经写在 [docs/security.md](docs/security.md) 的威胁模型里：

- 拆开手表读取闪存后离线爆破 6 位数字 PIN；
- 截获手机与手表之间 BLE 链路上的明文同步载荷；
- 安装被篡改的 `.rpk` / APK；
- 未锁定状态下被人看到屏幕；
- 已 root 的手机上其他应用能读到应用数据。

## 安全与隐私速览

- 两个应用都不联网：手机端 APK 只声明 `CAMERA`，没有 `INTERNET`；手表端只申请路由、存储、interconnect、prompt 四项能力。
- 手表端条目以 PIN 派生密钥加密（迭代 SHA-256，AES-256-CBC + HMAC-SHA256，encrypt-then-MAC），连续 5 次 PIN 错误清空全部数据。
- 手机端条目以随机 DEK 做 AES-256-GCM，DEK 由 PIN / 恢复码 / Android Keystore（设备密钥或用户认证密钥）包裹；锁定后内存中的 DEK 清零。
- 备份文件用备份密码派生密钥整包加密，不包含 PIN、恢复码或密钥材料。
- 完整的数据边界、密钥层级和参数见 [docs/security.md](docs/security.md)。

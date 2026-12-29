# 安全策略

## 报告漏洞

请**不要**通过公开 Issue 报告安全问题。使用 GitHub 仓库的 Private vulnerability reporting
（Security → Report a vulnerability），或直接联系维护者。请附上影响版本、复现步骤与最小化数据；
**不要**附真实的 TOTP Secret 或验证码。

首次响应目标：3 个工作日内确认收到，7 个工作日内给出初步评估。

## 支持范围

| 组件 | 说明 |
|---|---|
| `watch-app/`（`.rpk`） | 重点：PIN 锁绕过、静态加密、数据残留、协议解析越界 |
| `android-companion/` | 重点：导入文件解析、本地存储、同步载荷 |
| `tools/` | 重点：导出的临时文件处理、输出路径 |

以下情况**不属于**漏洞（已在 [docs/security.md](docs/security.md) 威胁模型中声明）：

- 攻击者能物理拆解手表并读取闪存后，离线暴力破解 6 位数字 PIN；
- 攻击者能截获手表与手机之间的 BLE 明文同步载荷（依赖小米运动健康链路）；
- 侧载了被篡改的 `.rpk` / APK；
- 未锁定手表时的肩窥。

## 安全设计速览

- 静态加密：PIN + 16 字节随机盐，迭代 SHA-256 派生主密钥，AES-256-CBC + HMAC-SHA256（encrypt-then-MAC）。
- 失败策略：连续 5 次 PIN 错误清空全部本地 TOTP 数据。
- 手表端不申请网络能力，不联网。
- 完整威胁模型与参数见 [docs/security.md](docs/security.md)。

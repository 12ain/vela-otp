# vela-otp · 腕上验证器

[![license](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
[![release](https://img.shields.io/github/v/release/12ain/vela-otp?label=release&color=0B7A68)](https://github.com/12ain/vela-otp/releases)
[![tests](https://img.shields.io/badge/tests-watch%2034%20%C2%B7%20android%2061%20%C2%B7%20tools%2016-brightgreen.svg)](#开发与测试)

把手表变成一台离线的 TOTP 验证器：抬腕就能看验证码，不用掏手机。

项目包含两个可以各自独立使用的应用，应用名都叫「腕上验证器」，包名同为 `dev.velaotp.app`（小米 `interconnect` 要求同包名、同签名才能互通）：

- **手表端**：Vela 快应用（`.rpk`），面向 Redmi Watch 6。PIN 锁定，条目在手表上加密存储，不联网。
- **手机端**：Android 伴生端（Kotlin + Jetpack Compose）。本身就是一个完整的验证器：本机算码、搜索筛选、扫码/文件导入、应用锁（PIN 与系统指纹/图案）、加密备份；也能通过小米穿戴 SDK 把条目推给手表，并回读手表上的条目做对账。

只放 TOTP，不放密码，不做自动填充。

## 截图

截图全部来自模拟器，条目、账号与密钥均为合成数据。

<table>
  <tr>
    <td align="center" width="33%"><img src="docs/images/phone-home-light.png" width="250" alt="手机端列表 浅色"/><br/>手机端列表（默认浅色）</td>
    <td align="center" width="33%"><img src="docs/images/phone-home-dark.png" width="250" alt="手机端列表 深色"/><br/>手机端列表（深色）</td>
    <td align="center" width="33%"><img src="docs/images/phone-detail.png" width="250" alt="长按查看详情"/><br/>长按条目：只读详情</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/images/phone-filter.png" width="250" alt="状态与分类筛选"/><br/>状态分段筛选 + 分类胶囊</td>
    <td align="center"><img src="docs/images/phone-themes.png" width="250" alt="主题页"/><br/>主题页（10 套，浅色在前）</td>
    <td align="center"><img src="docs/images/phone-settings.png" width="250" alt="设置页"/><br/>设置：应用锁与生物识别</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/images/phone-lock.png" width="250" alt="锁屏"/><br/>锁屏：PIN / 指纹 / 图案</td>
    <td align="center"><img src="docs/images/phone-pin-setup.png" width="250" alt="设置 PIN"/><br/>设置 PIN：6–12 位自由长度</td>
    <td align="center"><img src="docs/images/phone-recovery.png" width="250" alt="恢复代码"/><br/>一次性恢复代码</td>
  </tr>
</table>

<table>
  <tr>
    <td align="center" width="25%"><img src="docs/images/watch-lock.png" width="180" alt="手表锁屏"/><br/>手表锁屏</td>
    <td align="center" width="25%"><img src="docs/images/watch-list.png" width="180" alt="手表列表"/><br/>列表：置顶 / 最近 / 分类</td>
    <td align="center" width="25%"><img src="docs/images/watch-detail.png" width="180" alt="手表详情"/><br/>详情：大号验证码与倒计时</td>
    <td align="center" width="25%"><img src="docs/images/watch-settings.png" width="180" alt="手表设置"/><br/>设置：字体、修改 PIN、清空</td>
  </tr>
</table>

## 功能

### 手表端

- 打开即锁屏：PIN 6–12 位，满位数自动提交并先显示「正在验证…」；退到后台或切页即上锁。
- 连续 5 次 PIN 错误清空手表上的全部数据。
- 列表按 置顶 → 最近使用 → 分类 排列；详情页显示大号验证码、倒计时条、置顶与删除。
- 内置 SHA-1/256/512、HMAC、TOTP、AES-256-CBC，纯 JS 实现并做了向量测试。
- 字体三档：标准 / 大 / 超大。
- 不申请 `fetch` 等联网能力。

### 手机端

- 三个 Tab：验证码 / 手表 / 设置。
- 列表点按复制验证码（剪贴板标为敏感内容），长按打开只读详情；搜索支持名称、账号、分类分词匹配；状态筛选为单行分段控件，分类筛选为单行横滑胶囊。
- 新增条目：手动填写、扫二维码（CameraX + ZXing，本地解码）、导入 Bitwarden 未加密 JSON 或 otpauth 文本（文件 / 剪贴板）。
- 手表页：读取手表并逐条对账（一致 / 冲突三选 / 仅手表迁移或删除），推送单条（merge）或推送全部（replace），清空手表。
- 应用锁：6–12 位 PIN、一次性恢复代码、可选的系统指纹 / 图案解锁；离开超过 1 分钟回来需重新解锁。
- 10 套主题，默认浅色；独立主题页两列预览网格。
- 导出 / 导入加密备份文件（换机用）。

## 隐私与安全

这一节只讲使用者需要知道的结论；密码学参数、威胁模型和已知限制放在 [docs/security.md](docs/security.md)。

数据不出设备。手机端 APK 只声明了一个权限 `CAMERA`（扫一扫时才申请），没有 `INTERNET`，没有统计、崩溃上报或账号体系；手表端只使用 `system.router`、`system.storage`、`system.interconnect`、`system.prompt` 四项能力，代码里没有联网逻辑。你的 Secret 只存在于两台设备本地。

本地数据是这样保护的：

- 手表：条目库用 PIN 派生密钥做 AES-256-CBC + HMAC-SHA256（encrypt-then-MAC）加密后写入 `@system.storage`；明文 Secret 只在解锁后的内存里出现，切后台即清空。连续 5 次 PIN 错误清空本地数据。
- 手机：SQLite 里每条条目与手表快照都由随机 DEK 做 AES-256-GCM 加密。DEK 由谁包裹取决于你怎么锁它：设了 PIN 就由 PIN 和恢复码各自派生的 KEK 包裹（PBKDF2-HMAC-SHA256 12 万轮）；开了指纹 / 图案解锁就再交给 Android Keystore 的用户认证密钥；没设锁则由 Keystore 设备密钥包裹。
- 备份：导出的文件是 AES-256-GCM 密文，密钥来自你设的备份密码（PBKDF2 12 万轮），文件里没有明文条目、PIN 或密钥材料。

明文会出现在这些地方：解锁后的屏幕内容；手机与手表之间的同步载荷（v1 是明文 JSON，走小米穿戴服务 / BLE，信任域等同于小米运动健康）；复制到剪贴板的验证码（Android 13+ 标记 `IS_SENSITIVE`，但输入法仍然读得到，用完可以随手覆盖）；还有你自己导出的 Bitwarden 明文 JSON，用完请删除。

有几条边界最好提前知道：

- 手表 PIN 挡的是捡到手表的人。拆机读取闪存后，16 轮 KDF 扛不住离线爆破，建议用 8 位以上 PIN。
- 手机端数据在应用私有目录，已 root 的设备不设防。
- 卸载应用会清空手机私有数据库，换机或重装前先导出加密备份。
- 同步载荷还没做端到端加密（在路线图上），请自行确认链路可信。

报告漏洞请不要走公开 Issue，流程见 [SECURITY.md](SECURITY.md)；提交前删掉真实的 Secret 和验证码。

## 工作原理

```
Bitwarden 导出 / otpauth / 二维码
        │
        ▼
Android 伴生端（解析、去重、本机算码、应用锁、条目编辑、对账）
        │  system.interconnect（JSON，同包名 + 同签名）
        ▼
手表快应用（校验、AES 密文落盘、PIN 解锁、列表 / 详情 / 设置）
```

同步协议是 v1，手机到手表有 `velaotp.sync`、`velaotp.clear`、`velaotp.query`、`velaotp.delete`，手表回传 `velaotp.state`（超过约 900 字节时按 480 字节分片）。细节见 [docs/protocol.md](docs/protocol.md)，模块划分见 [docs/architecture.md](docs/architecture.md)。

## 安装与构建

```bash
git clone https://github.com/12ain/vela-otp.git
cd vela-otp
```

手表端与手机端共用同一个版本号（见根目录 `VERSION` 与 [CHANGELOG.md](CHANGELOG.md)），发版遵循语义化版本，规则见 [CONTRIBUTING.md](CONTRIBUTING.md#版本号与发布)。

### 环境要求

| 用途 | 需要 |
|---|---|
| 手表端测试 | Node.js ≥ 18 |
| 构建 `.rpk` | AIoT-IDE，或 `npm i -g aiot-toolkit`（项目内已声明 `aiot-toolkit 2.0.5`） |
| 侧载到手表 | Android 手机 + [AstroBox](https://astrobox.online)（或表盘自定义工具），手表已与手机配对 |
| 手机端构建 | JDK 17、Android SDK Platform 37、Gradle Wrapper（仓库自带） |
| 转换工具 | Python ≥ 3.9（仅标准库） |

### 手表端

```bash
cd watch-app
node test/run.mjs          # 算法与协议测试
npm install
npm run build              # 产出 dist/dev.velaotp.app.debug.*.rpk
```

用 AstroBox 把 `.rpk` 侧载到手表：手表进入「设置 → 我的设备 → 连接新手机」，AstroBox 添加设备并粘贴 AuthKey，然后在设备页的「快应用」里选择 `dist/*.rpk`。装好后出现在手表应用列表第二屏。详细步骤与真机验证清单见 [docs/development.md](docs/development.md)。

### 手机端

```bash
cd android-companion
./gradlew assembleRelease     # 发布包；调试用 assembleDebug
```

- 安装 `app/build/outputs/apk/release/app-release.apk` 即可使用（minSdk 28，Android 9+）。
- 直连手表需要小米穿戴 SDK：`xms-wearable-lib_1.4_release.aar` 不随仓库分发，自行放到 `android-companion/app/libs/` 后重新构建即可启用直连通道；不提供时手机端照常工作，只是没有「小米穿戴（直连）」传输选项，推送只能走剪贴板导出。
- 要让直连推送通过，APK 与 `.rpk` 必须同包名、同签名。仓库用 `bash scripts/gen-signing.sh` 生成一套两端共用的签名材料（已 gitignore，请自行备份）；换签名后两端都要卸载重装。

### 转换工具

```bash
python3 tools/bw2otpauth.py bitwarden-export.json --format otpauth -o otpauth.txt
python3 tools/bw2otpauth.py bitwarden-export.json --format sync -o sync.json
```

导出的 `otpauth.txt` / `sync.json` 含明文 Secret，用完请删除。

## 使用说明

三步上手：

1. 手机端打开「导入」或「＋ 新增」，把条目加进来（也可以先只用手表，在手表端设置 PIN 后等手机端推送）。
2. 手机端切换到「手表」页，选择传输通道，点「推送全部」。手表端解锁后条目就会出现。
3. 日常：手机列表点一下复制验证码，长按看详情；手表抬腕看列表，点条目看大号验证码。

完整说明见 [docs/usage.md](docs/usage.md)，覆盖导入方式、推送与对账、应用锁与恢复代码、指纹 / 图案解锁、备份与换机、常见问题。

## 仓库结构

```
vela-otp/
├── watch-app/            Vela 快应用（手表端，产出 .rpk）
│   ├── src/
│   │   ├── manifest.json 包名 dev.velaotp.app，designWidth device-width
│   │   ├── pages/        lock / index / detail / settings
│   │   └── common/scripts/  SHA、HMAC、TOTP、AES、vault、协议、会话
│   ├── test/             Node 端向量与协议测试
│   └── sign/             两端同源签名 PEM（生成产物，不提交）
├── android-companion/    Android 伴生端（Kotlin + Jetpack Compose）
│   ├── app/src/main/java/dev/velaotp/app/   data / model / otp / sync / ui
│   └── app/src/test/     JUnit 单测（TOTP、PIN、存储加密、协议、对账等）
├── tools/                bw2otpauth.py：Bitwarden 导出 JSON → otpauth / sync
├── tests/                tools 的 Python 单测
├── scripts/              check.sh（一键检查）、gen-signing.sh（同源签名）
├── docs/                 架构、协议、安全与隐私、开发指南、使用说明、截图
├── CONTRIBUTING.md
├── SECURITY.md
└── LICENSE
```

## 开发与测试

```bash
./scripts/check.sh                                   # 手表 34 项 + 工具 16 项 + 安卓 61 项 + debug 构建
cd watch-app && node test/run.mjs                    # 只跑手表端
python3 -m unittest discover -s tests -v             # 只跑转换工具
cd android-companion && ./gradlew testDebugUnitTest  # 只跑安卓端
```

改动前请读 [CONTRIBUTING.md](CONTRIBUTING.md)。提交记录使用 Conventional Commits；涉及加密参数、存储格式、协议的改动必须在 PR 里说明迁移方案并同步更新文档。

## 文档

| 文档 | 内容 |
|---|---|
| [docs/usage.md](docs/usage.md) | 使用说明：安装、导入、同步、应用锁、备份、FAQ |
| [docs/security.md](docs/security.md) | 隐私与安全：数据边界、密钥层级、威胁模型、已知限制 |
| [docs/architecture.md](docs/architecture.md) | 架构：模块划分、数据流、关键设计决策 |
| [docs/protocol.md](docs/protocol.md) | 同步协议 v1 的字段与对账规则 |
| [docs/development.md](docs/development.md) | 开发指南：构建、签名、模拟器、发布清单 |
| [CHANGELOG.md](CHANGELOG.md) | 版本变更记录（Keep a Changelog 格式） |
| [CONTRIBUTING.md](CONTRIBUTING.md) | 贡献流程、代码约定、版本号与发布 |
| [SECURITY.md](SECURITY.md) | 漏洞报告方式与支持范围 |

## 路线图与已知限制

- 同步载荷端到端加密：目前手机与手表之间的 JSON 是明文，靠穿戴服务链路保护。
- 手表端 KDF 轮数受限于 Vela JS 引擎速度（当前 16 轮），等真机性能标定后再调高。
- 只适配 Redmi Watch 6（432×514 方屏），其他 Vela 手表没有验证过。
- 手机端只支持 Android 9 及以上。
- 没有 iOS 端，也不打算做。

## 贡献与许可

欢迎 Issue 和 PR。提交前请确认不包含任何真实的 TOTP Secret、验证码、Bitwarden 导出文件或主密码；截图请用模拟器和演示数据重新拍摄。

代码以 [MIT 许可证](LICENSE) 发布。与 Bitwarden, Inc.、小米集团均无关联；文中出现的商标归各自权利人所有。

致谢：[aiot-toolkit](https://www.npmjs.com/package/aiot-toolkit)（Vela 快应用打包）、AndroidX CameraX、ZXing、androidx.biometric。

# 开发指南

## 目录

- `watch-app/`：Vela 快应用（JS，无运行时依赖）
- `android-companion/`：Android 伴生端（Kotlin + Compose）
- `tools/`：Python 转换脚本
- `tests/`：Python 单元测试

## 环境要求

| 用途 | 要求 |
|---|---|
| 手表端测试 | Node.js ≥ 18 |
| 构建 `.rpk` | AIoT-IDE（或 `npm i -g aiot-toolkit` 后使用 `aiot` 命令） |
| 侧载到手表 | Android 手机 + [AstroBox](https://astrobox.online)（或表盘自定义工具）；手表需先与手机配对 |
| 转换工具 | Python ≥ 3.9（仅标准库） |
| Android 构建 | JDK 17、Android SDK Platform 37（`compileSdk 37`，`targetSdk 36`）、Gradle Wrapper（仓库自带） |

## 手表端

```bash
cd watch-app
node test/run.mjs        # 算法与协议向量测试，不需要安装依赖
npm install              # 安装 aiot-toolkit（仅构建时需要）
npm run build            # 产出 dist/*.rpk
npm run release          # 产出发布版 .rpk
```

### 侧载到 Redmi Watch 6

1. 手表：设置 → 我的设备 → 连接新手机，保持配对模式；
2. 手机 AstroBox：添加设备 → 扫描 → 粘贴 AuthKey → 手表确认；
3. AstroBox 设备页 → 快应用 → 加号 → 选择 `dist/dev.velaotp.app.*.rpk`；
4. 手表应用列表第二屏找到 vela-otp，首次打开先设置 PIN。

### 真机验证清单（每次发版前）

- [ ] 首次启动进入 PIN 设置 → 二次确认 → 进入空列表页
- [ ] 应用列表第二屏可见图标，冷启动耗时 < 2s
- [ ] 432×514 方屏无裁切：锁屏数字键盘、列表三行、详情页大码
- [ ] 手机端发 `velaotp.sync` 后，列表出现条目且 `lastSyncAt` 更新
- [ ] 断连/重启后条目仍在，离线可算码，30s 边界刷新正确
- [ ] 切后台再回来需要重新输入 PIN
- [ ] 连续 5 次错误 PIN 后数据被清空并回到设置流程
- [ ] 修改 PIN 后旧 PIN 失效、条目保留
- [ ] 长列表（50 条）滚动流畅，`storage` 写入无超限报错
- [ ] interconnect 大包（50 条）可正常接收（如失败，记录实际上限并回写 `docs/protocol.md`）

## 转换工具

```bash
python3 tools/bw2otpauth.py bitwarden-export.json --format otpauth -o otpauth.txt
python3 tools/bw2otpauth.py bitwarden-export.json --format sync -o sync.json
python3 -m unittest discover -s tests -v
```

> 导出的 `otpauth.txt` / `sync.json` 含明文 Secret，用完请删除（`.gitignore` 已忽略常见命名）。

## Android 伴生端

```bash
cd android-companion
./gradlew testDebugUnitTest assembleDebug
```

- 传输通道：默认只有「导出同步载荷（剪贴板）」；把 `xms-wearable-lib_1.4_release.aar` 放到
  `android-companion/app/libs/` 后重新构建，`src/xms/java` 会参与编译，界面出现「小米穿戴服务（直连手表）」通道。
- 构建成功的判据：`app/build/outputs/apk/debug/app-debug.apk` 生成，`app/build/test-results/testDebugUnitTest/` 共 17 项通过。

- 小米穿戴 SDK（`xms-wearable-lib_1.4_release.aar`）**不随仓库分发**，需自行从小米开放平台获取并放到
  `android-companion/app/libs/`。缺失时项目仍可编译，`XmsWatchTransport` 自动降级为「导出同步载荷」模式。
- 正式同步需要：APK 包名与快应用包名一致（`dev.velaotp.app`）、同一签名体系，并在小米开放平台登记包名与签名。

## 发布流程

1. 更新 `watch-app/src/manifest.json` 的 `versionName` / `versionCode` 与 `android-companion` 的 `versionName` / `versionCode`；
2. 跑完三套测试；
3. 打 tag `vX.Y.Z`，附 `.rpk`、APK 与 SHA-256 校验和；
4. 在 Release Notes 中列出协议或存储格式变更。

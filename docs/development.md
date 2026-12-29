# 开发指南

## 目录

- `watch-app/`：Vela 快应用（JS，无运行时依赖）
- `android-companion/`：Android 伴生端（Kotlin + Jetpack Compose）
- `tools/`：Python 转换脚本
- `tests/`：Python 单元测试
- `scripts/`：`check.sh`（一键检查）、`gen-signing.sh`（同源签名）
- `docs/images/`：文档截图（模拟器 + 合成数据）

## 环境要求

| 用途 | 要求 |
|---|---|
| 手表端测试 | Node.js ≥ 18 |
| 构建 `.rpk` | AIoT-IDE，或 `npm i -g aiot-toolkit`（项目内声明 `aiot-toolkit 2.0.5`） |
| 侧载到手表 | Android 手机 + [AstroBox](https://astrobox.online)（或表盘自定义工具），手表需先与手机配对 |
| 转换工具 | Python ≥ 3.9（仅标准库） |
| Android 构建 | JDK 17、Android SDK Platform 37（`compileSdk 37`、`targetSdk 36`、`minSdk 28`）、Gradle Wrapper（仓库自带） |

## 一键检查

```bash
./scripts/check.sh              # 手表 34 项 + 工具 16 项 + 安卓 61 项 + debug 构建
SKIP_ANDROID=1 ./scripts/check.sh   # 没有 Android SDK 时跳过安卓部分
```

单独跑某一端：

```bash
cd watch-app && node test/run.mjs
python3 -m unittest discover -s tests -v
cd android-companion && ./gradlew testDebugUnitTest assembleDebug
```

## 手表端

```bash
cd watch-app
node test/run.mjs        # 算法与协议测试，不需要安装依赖
npm install              # 仅构建时需要
npm run build            # 产出 dist/dev.velaotp.app.debug.<版本>.rpk
npm run release          # 产出发布版 .rpk
```

### 侧载到 Redmi Watch 6

1. 手表：设置 → 我的设备 → 连接新手机，保持配对模式；
2. 手机 AstroBox：添加设备 → 扫描 → 粘贴 AuthKey → 手表确认；
3. AstroBox 设备页 → 快应用 → 加号 → 选择 `dist/*.rpk`；
4. 手表应用列表第二屏找到「腕上验证器」，首次打开先设置 PIN。

### 字体大小

Vela 快应用没有系统字号接口（`device.jidl` 的 `getInfo` 里没有 `fontScale`，manifest 也没有对应字段）。字体在应用内调节：设置页提供 标准（1.18，默认）/ 大（1.36）/ 超大（1.5），存在 `vo_font_size`，每个页面 `onShow` 时读取并通过内联 `font-size` 应用（`common/scripts/font.js`）。

## Android 伴生端

```bash
cd android-companion
./gradlew testDebugUnitTest assembleDebug
./gradlew assembleRelease
```

- 两个构建变体：`debug` 可以 `run-as` 注入调试数据（Compose 未优化，滑动偏慢）；`release` 性能好，但不能 `run-as`。调试注入数据前先装 debug，弄完再装回 release。
- 直连通道：把 `xms-wearable-lib_1.4_release.aar` 放到 `android-companion/app/libs/` 后重新构建，`src/xms/java` 会参与编译，界面出现「小米穿戴（直连）」通道。没有 AAR 时项目照常编译，只剩「剪贴板导出」。
- 小米穿戴 SDK 不随仓库分发，需要自行从小米开放平台获取。直连要求 APK 和快应用同包名、同签名，并在开放平台登记。

## 两端同源签名

小米 `interconnect` 只接受同包名、同签名的 APK 与 RPK。两边签名不一致时，直连会报 `fingerprint verify failed`。仓库用一份脚本生成两端共用的签名材料：

```bash
bash scripts/gen-signing.sh
# 产物（都已被 .gitignore 忽略，密码只打印一次，请自行备份）：
#   android-companion/keystore/velaotp.p12     -> Gradle signingConfigs.shared（keystore.properties）
#   watch-app/sign/{debug,release}/*.pem       -> aiot build 自动优先使用
```

核对两端指纹（输出应为同一个 SHA-256）：

```bash
openssl x509 -in watch-app/sign/debug/certificate.pem -noout -fingerprint -sha256
apksigner verify --print-certs android-companion/app/build/outputs/apk/debug/app-debug.apk | grep SHA-256
```

换签名后 Android 不允许覆盖安装，手表端也可能拒绝覆盖，**两端都需要先卸载再装**（手机数据会被清空，记得先导出备份）。

## 模拟器验证

### Vela 5 模拟器

AIoT-IDE 自带 `~/.vela/sdk`（模拟器 + 系统镜像）和 `~/.vela/vvd/Vela_Virtual_Device.vvd`（432×514）。`npx aiot start` 对旧虚拟设备可能报 "this emulator is unavailable"，可以直接用 adb 驱动：

```bash
# 启动（后台）；ADB 在 127.0.0.1:5555（emulator-5554），gRPC 在 8554
~/.vela/sdk/emulator/darwin-aarch64/emulator -vela -avd Vela_Virtual_Device -show-kernel \
  -qt-hide-window -qemu -device virtio-snd,bus=virtio-mmio-bus.2 -allow-host-audio -semihosting -smp 2
adb connect 127.0.0.1:5555

# 部署与启动（Vela 5：appDir=/data/app，pm install，am start）
adb -s emulator-5554 push dist/dev.velaotp.app.debug.<版本>.rpk /data/app/dev.velaotp.app.rpk
adb -s emulator-5554 shell pm install /data/app/dev.velaotp.app.rpk   # onInstallResult ... success 0
adb -s emulator-5554 shell am start dev.velaotp.app
```

- 应用日志混在模拟器 stdout 里（`[AIOTJS]` / `[FEATURE]`），没有可用的 `adb logcat`。
- 模拟器没有 `screencap`；截图走 gRPC `EmulatorController/getScreenshot`（端口 8554），`@aiot-toolkit/emulator` 里带 proto 文件。
- 刚启动的第一帧可能是黑的，再 `am start` 一次即可；`am stop` 可能触发 kernel panic，重启用 `adb shell reboot`；退出模拟器用 `pkill -9 -f "emulator -vela"`。
- 模拟器没有 `system.interconnect`，双向同步只能在真机上测。
- 模拟器上验证 PIN 输入：6 位 PIN 的按键中心坐标约为列 `86 / 216 / 346`、行 `201 / 267 / 333 / 398`（432×514 像素），输入后 KDF 需要十几秒才出结果。

### Android 模拟器（指纹 / 图案解锁）

- 创建 AVD：`avdmanager create avd -n vela_bio -k "system-images;android-35;google_apis;arm64-v8a" -d pixel_7`，启动时加 `-no-window -no-audio -no-snapshot -no-boot-anim -gpu swiftshader_indirect`。
- 模拟锁屏凭据：`adb shell locksettings set-pin 1234`；模拟指纹触摸：`adb emu finger touch 1`（先按系统设置向导录入一枚指纹：`am start -a android.settings.FINGERPRINT_ENROLL`）。
- `BiometricPrompt` 窗口带 `FLAG_SECURE`，`screencap` 截出来是全黑，但 `uiautomator dump` 能读它的文字，Toast 文本可以在 `dumpsys notification --noredact` 的 Toast Queue 里看到。
- 模拟器首启还没解锁时，`am start` 可能报 `Activity class does not exist`；先 `input keyevent 82` / 上滑解除 keyguard，或 `locksettings clear --old 1234`。
- 应用内确认按钮在 Compose 里没有 resource-id，写自动化脚本时按文本查 `uiautomator dump` 的 bounds 更稳。

## 文档与截图规范

- **截图必须来自模拟器，且使用合成数据**。不要用真机上的真实条目截图；也不要为了截图把真实数据导入模拟器。
- 合成数据的约定：名称用常见服务名，账号用 `demo-dev`、`ops-team`、`team-chat` 这类明显虚构的值（不要用真实邮箱），Secret 用公开测试密钥或随手编的合法 Base32（16–128 位，`A–Z2–7`）。
- 截图存到 `docs/images/`，命名 `phone-*.png` / `watch-*.png`；手机截图缩到长边 1600px 左右，控制仓库体积。
- 改动了界面或交互（按钮文案、手势、开关位置）时，同步更新 [usage.md](usage.md) 和对应截图；涉及加密、权限、存储的改动同步更新 [security.md](security.md)。

## 真机验证清单（发版前）

手表端：

- [ ] 首次启动进入 PIN 设置 → 二次确认 → 空列表页
- [ ] 应用列表第二屏能看到图标，冷启动 < 2s
- [ ] 432×514 无裁切：锁屏键盘、三行列表、详情页大码
- [ ] 手机端推送后列表出现条目，`lastSyncAt` 更新
- [ ] 断连 / 重启后条目仍在，离线出码，30s 边界刷新正确
- [ ] 切后台再回来要重新输入 PIN
- [ ] 连续 5 次错误 PIN 后数据清空，回到设置流程
- [ ] 修改 PIN 后旧 PIN 失效，条目保留
- [ ] 长列表（50 条）滚动流畅，`storage` 无写入报错
- [ ] 大包（50 条）推送能收到（超过上限时记录实际值并回写 `protocol.md`）

手机端：

- [ ] 导入 Bitwarden JSON / otpauth / 扫码 / 手动新增均可得到「未处理」条目
- [ ] 点按复制、长按详情、编辑后回到待推送
- [ ] 应用锁：设置 8 位以上 PIN、冷启动解锁、锁屏 1 分钟重新上锁、恢复码重置、关闭应用锁
- [ ] 指纹 / 图案解锁：开启、锁屏自动弹验证、取消后可用 PIN、录入新指纹后回退提示
- [ ] 导出备份 → 卸载重装 → 导入恢复（含同步状态与主题）
- [ ] 「读取手表」对账：一致 / 冲突三选 / 仅手表迁移 / 删除

## 发布流程

1. 跑 `./scripts/check.sh`（含 `scripts/version.sh check` 版本一致性校验和三端测试）；
2. 按 [CONTRIBUTING.md](../CONTRIBUTING.md) 的「版本号与发布」升级版本：`scripts/version.sh bump patch|minor|major`。脚本以根目录 `VERSION` 为唯一来源，同步更新 `watch-app/src/manifest.json`（`versionName`/`versionCode`）、`watch-app/package.json`、手表设置页的 `VERSION`、`android-companion/app/build.gradle.kts`（`versionName`/`versionCode`）、`CompanionScreen.kt` 的 `APP_VERSION` 和 `docs/usage.md` 的适用版本；`versionCode = MAJOR*10000 + MINOR*100 + PATCH` 由脚本计算，不要手改；
3. 在 `CHANGELOG.md` 顶部补本次条目（Added / Changed / Fixed / Security，格式参照 Keep a Changelog），提交并打附注标签 `git tag -a vX.Y.Z -m "vX.Y.Z"`，推送 `main` 与标签；
4. 构建 `.rpk` 与 `assembleRelease`，在 GitHub Releases 用变更日志当说明创建 Release，附 `.rpk`、APK 与 SHA-256；
5. Release Notes 里写明协议或存储格式的变化；界面有改动时更新 `docs/images/` 里的截图。

## 踩坑记录

**Vela 引擎与打包**

- `app.ux` 必须写成 `<script> export default {...} </script>`，裸 JS 会被编译成空脚本，启动即报 `TypeError ... 'style' of null`。
- 每个页面单独打包，模块级单例不跨页共享；会话状态挂在 `globalThis`（`session.js`）。
- 引擎是 QuickJS 解释执行：4096 轮纯 JS SHA-256 要几分钟，64 轮 12.2 秒，16 轮 3–5 秒；AES 用查表 MixColumns 后 13 条加密从约 170 秒降下来（模拟器数据）。
- `<scroll>` 里 `<div for>` 加条件子节点不渲染条目，列表要用 `<list>` + `<list-item for>` 并给固定高度（分组头 38、卡片 96）。
- 字体没有 `⌫` 字形，键盘用中文「删除」。
- `connect.send` 单条约 1 KB；`velaotp.state` 超过约 900 字节要按 480 字节分片发（`velaotp.state.chunk`）。
- `@system.storage` 容量官方没有文档，社区经验约 50 键 / 100 KB；条目库按 1500 字符分块。

**性能**

- 手表列表每秒整表重建会掉帧：改成 `computeSig()` 生成「code + expiring」指纹，只在翻转或 5 秒变色时重建 rows，每秒只更新标题栏「Ns 后刷新」。
- 手机端把每秒 tick 放进 `State<Long>`，只让代码和倒计时节点读它；debug 包本身偏慢，实测 6 轮快速滑动 debug 10.98% janky / p90 105ms，release 0.46% / p90 24ms。

**Android**

- 无 PIN 时的 `DeviceKey` 用 Keystore；个别环境 Keystore 不可用会在数据库里放一个随机密钥兜底。
- `assembleDebug` 与 `assembleRelease` 同签名可互相覆盖；主题、应用锁、备份、PIN 测试完记得恢复到想要的初始状态。
- 直连报 `you have registered`：`XmsWatchTransport` 会先 `removeListener` 再重试一次。
- 指纹 / 图案解锁的 Keystore 密钥在「仅指纹」的旧机型上会因录入新指纹失效；当前实现允许 `DEVICE_CREDENTIAL`，部分机型不会失效，失效路径依赖 `KeyPermanentlyInvalidatedException` 兜底。

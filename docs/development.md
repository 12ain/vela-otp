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

## 在 Vela 5 模拟器上验证（无 AIoT-IDE GUI 也可）

AIoT-IDE 自带 `~/.vela/sdk`（模拟器 + 系统镜像）与 `~/.vela/vvd/Vela_Virtual_Device.vvd`（REDMI Watch 5 / 432×514）。
`npx aiot start` 对旧版虚拟设备可能报 "this emulator is unavailable"；可直接用 adb 驱动：

```bash
# 1) 启动模拟器（后台），ADB 在 127.0.0.1:5555，gRPC 在 127.0.0.1:8554
~/.vela/sdk/emulator/darwin-aarch64/emulator -vela -avd Vela_Virtual_Device -show-kernel \
  -qt-hide-window -qemu -device virtio-snd,bus=virtio-mmio-bus.2 -allow-host-audio -semihosting -smp 2
adb connect 127.0.0.1:5555

# 2) 部署与启动（Vela 5 实例：appDir=/data/app，pm install，am start）
adb -s emulator-5554 push dist/dev.velaotp.app.debug.0.1.0.rpk /data/app/dev.velaotp.app.rpk
adb -s emulator-5554 shell pm install /data/app/dev.velaotp.app.rpk   # onInstallResult: ...(success 0)
adb -s emulator-5554 shell am start dev.velaotp.app

# 3) 日志与截图
#    应用日志直接混在模拟器 stdout 中（[AIOTJS]/[FEATURE]）；adb logcat 不可用
#    截图：模拟器 gRPC android.emulation.control.EmulatorController/getScreenshot（8554），
#    可用 @aiot-toolkit/emulator 自带的 proto（lib/static/proto/emulator_controller.proto）
#    模拟器无 screencap；`am stop` 可能触发 vappxms data abort 导致内核 panic，重启用 `adb shell reboot`
```

在模拟器上已确认的坑（真机同样适用）：

- `app.ux` 必须写成 `<script> export default {...} </script>`；裸 JS 会被编译成空脚本，启动即 `TypeError ... 'style' of null`。
- 每个页面被编成独立包，**模块级单例不跨页共享**；会话状态挂在 `globalThis`（见 `session.js`）。
- Vela 5 模拟器镜像**没有 `system.interconnect`** 能力：`sync.js` 用 try/catch 内的动态 `require` 可选加载，缺能力时应用照常离线可用。
- 模拟器（无硬件加速）上纯 JS KDF：4096 轮 >2 分钟、64 轮 12.2s、16 轮约 3–5s；真机预计快 5–10 倍，`KDF_ROUNDS` 可按真机实测调整。
- 0.2.0 字体三档（1.18/1.36/1.5）已用模拟器在锁屏、列表、设置页验证无裁切。
- 0.2.0 修复：`sealWithMaster` 缺 IV 导致解锁后写库必失败（见 security.md）；条目库改为分块写入（每块 1500 字符，`vo_vault_n` 为块数），`watch-app/test/run.mjs` 用 mock storage 覆盖。
- 0.3.0 伴生端：Tab 栏（验证码/手表/设置）、条目面板编辑、`watch`/`synced` 同步状态、单条 merge 推送、应用锁（PBKDF2 120k）。真机验证锁屏/解锁/三页签，`adb` 脚本测试后记得删除 `shared_prefs/velaotp_lock.xml`。
- 0.4.0（双向）：手表 0.3.0 新增 `velaotp.query`/`delete` 并以 `velaotp.state` 回传；手机 0.4.0 用 `MessageApi.addListener` 接收并渲染独立「手表」视图（对账、冲突、仅手表迁移）。**两端必须成对升级**：旧手表不会回应查询，旧手机忽略 state。Vela 模拟器无 `system.interconnect`，双向链路只能在真机验证：手机「手表」页点「读取手表」应提示「已读取手表 N 条」。
- 注入演示数据做截图时，**先备份 `shared_prefs/velaotp_entries.xml` 再覆盖，结束后原样还原并校验哈希**；该文件同时存有快照键 `snapshot_at` / `snapshot_items`。
- 0.3.2 手表端：列表滚动掉帧的主因是每秒 `this.rows = rows` 整表重建（Vela 对数组替换做全量 diff/布局）。现改为 `computeSig()` 生成「code+expiring」指纹，仅在与上次不同时重建 `rows`（每周期 1 次翻转 + 1 次 5s 变色，约 15 秒一次），每秒只更新标题旁固定宽度的「Ns 后刷新」文本（≤5s 变琥珀）。`<list-item type>` 帮助复用；`computeSig` 里的 `cachedTokenState` 在时间步内只做算术。
- PIN 自动提交：锁屏原逻辑已在满位数调用 `submit()`，但在真机/模拟器上 KDF 阻塞 JS 线程期间界面无反馈，用户会误以为要按「确定」。现由 `autoSubmit()` 先把提示改为「正在验证…/正在保存…」、延后 50ms 再执行 `submit(pinArg)`，并加 `submitting` 防重入；`确定` 键在自动提交模式下调暗作为兜底。确认输入步骤也在达到首次长度时自动提交。
- 圆角安全区：432×514 屏幕按表框弧度给 `.page` 增加顶部 ~30–34px、两侧 26–28px 内边距；Vela 下 `width:100%` 子元素会贴合内容宽度，卡片等保持 100% 即可（实测卡左右各留 26px）。
- 0.5.0 编译变体：`assembleDebug`（可 `run-as` 注入调试数据，Compose 未优化、滚动偏慢）与 `assembleRelease`（同签名可覆盖安装、性能好，但不可 `run-as`）。改数据前先装 debug，验证完再装回 release。
- 刷机/卸载会清空 `@system.storage`，手表 PIN 与条目库将丢失，需重新建库并推送。
- 0.7.0（数据层重构）：SharedPreferences → SQLite（`velaotp.db`）；条目/快照 AES-256-GCM 加密，DEK 由 PIN/恢复码或 Android Keystore 设备密钥包裹；旧 `velaotp_entries.xml` 在首次解锁后自动迁移并清空；主题存 DB（旧 `velaotp_ui` 迁移）。设置 → 数据 → 导出/导入加密备份（PBKDF2+AES-GCM，文件含条目/快照/主题）。卸载仍会清空私有 DB，跨机/重装用备份文件恢复。界面：10 套主题按深/浅分组；Tab 改胶囊 + 圆形图标；筛选 chip 改 FlowRow 换行；全 UI 圆角再收一档。真机验证：迁移 13 条、DB 内无明文、导出文件独立解密校验、PIN 设/解锁/关闭、锁屏与设置页截图。
- 0.4.0：`velaotp.state` 分片（480 字节/帧）解决读取手表超时（interconnect 单条约 1 KB）；手表四页均 `sync.attach`。手机端先 `startListening(onReady)` 注册成功后 `pullWatch` 才发查询（未就绪先排队；按钮显示「连接中…」）。`assembleDebug` 测试主题/恢复代码后记得切回 `assembleRelease` 安装。\n- 0.3.1 性能修复（实测数据来自 Vela 5 模拟器与真机 `dumpsys gfxinfo`）：
  - 手表列表空白的根因：`<scroll>` 内 `<div for>` + 条件子节点在 Vela 上不渲染条目，改为 `<list>` + `<list-item for>`（固定 `style="height: {{$item.h}}px"`，分组头 38、卡片 96）。
  - 手表卡顿的根因：`setInterval(1s)` 每次都全量重算 13 条 TOTP（模拟器单次 `refreshRows` 约 1.7s，线程被占满）。改为 `cachedTokenState` 按时间步缓存 + 完成后再排下一次的 `setTimeout`，详情页从 200ms 改为 1s。
  - 纯 JS AES 在模拟器上加密 13 条约 170s：MixColumns 改为 GF 乘法查表、ShiftRows 用常量置换，Base64 改数组 join。
  - 手机端滑动掉帧：把每秒 tick 放入 `State<Long>` 仅叶子（代码/倒计时）读取，卡片改用 `background+border` 无 `Surface`；**debug 构建本身慢**，发布用 `./gradlew assembleRelease`（同签名可覆盖 debug）。实测 6 轮快速滑动：debug 基线 10.98% janky / p90 105ms，优化后 release 0.46% / p90 24ms（release 不可 `run-as`，调试注入数据前需装回 debug 包）。
- 手表字体缺 `⌫` 字形（显示为方框），键盘用中文「删除」。

## 两端同源签名（直连推送 / interconnect 必需）

小米 `interconnect` 只接受 **同包名 + 同签名** 的 APK 与 RPK。两端签名不一致时，`xms-wearable-lib`
会报 `fingerprint verify failed`（表现为「权限查询失败：fingerprint verify failed」）。仓库用一份脚本生成两端共用密钥：

```bash
bash scripts/gen-signing.sh        # 生成 android keystore + watch-app/sign/*/*.pem，密码只打印一次，请备份
# 产物（均已 gitignore，不要提交）：
#   android-companion/keystore/velaotp.p12      -> Gradle signingConfigs.shared（keystore.properties）
#   watch-app/sign/{debug,release}/*.pem        -> aiot build 自动优先使用（日志里会打印 privatekeyPath）
```

核对两端指纹一致（应输出同一个 SHA-256）：

```bash
openssl x509 -in watch-app/sign/debug/certificate.pem -noout -fingerprint -sha256
apksigner verify --print-certs android-companion/app/build/outputs/apk/debug/app-debug.apk | grep SHA-256
```

注意：换签名后 Android 不允许覆盖安装、手环端也可能拒绝覆盖，**两端都要先卸载重装**（手机端本地条目会被清空，需重新导入 JSON）。
`xms-wearable-lib_1.4_release.aar` 不随仓库分发，自行放到 `android-companion/app/libs/` 即可参与编译
（`src/xms/java` 需同时加入 `kotlin.srcDir`，否则 AGP 9 内置 Kotlin 不会编译 `.kt`）。

## 字体大小

Vela 快应用 **没有提供系统字号接口**（`device.jidl` 的 `getInfo` 无 `fontScale` 字段，Vela manifest 也无 `textSizeAdjust`，
Vela 5 镜像里搜不到 fontScale 相关属性）。因此字体在应用内调节：设置页「字体大小」提供 标准(1.18，默认，即 0.1.0 的「大」) / 大(1.36) / 超大(1.5)，
存储于 `vo_font_size`，各页面在 `onShow` 读取后通过内联 `font-size` 应用（`common/scripts/font.js`）。

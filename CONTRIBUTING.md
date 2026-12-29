# 贡献指南

感谢关注 vela-otp。动手之前请先看 [docs/security.md](docs/security.md) 和 [docs/development.md](docs/development.md)。

## 行为准则

- 对事不对人。技术分歧拿可复现的证据说话：日志、测试向量、机型和固件版本。
- 任何 Issue、PR、截图、日志里都不要出现真实的 TOTP Secret、验证码、Bitwarden 导出文件或主密码。测试统一用 RFC 6238 附录 B 的公开测试密钥。

## 开发流程

1. 从 `main` 切分支，命名 `<type>/<简短描述>`，比如 `feat/watch-pin-lock`、`fix/totp-sha512-truncate`。
2. 小步提交，提交信息用 [Conventional Commits](https://www.conventionalcommits.org/zh-hans/)：`feat(watch): …`、`fix(companion): …`、`docs: …`、`test(tools): …`。只写改动本身，不要加 `Co-Authored-By:`、`Signed-off-by:`、`Generated with …` 之类的 trailer。
3. 提交 PR，标题按「合并后落在 `main` 上的那一条提交」来写。
4. 检查全绿后合并。

## 合并方式：只用 Squash and Merge

- 一律使用 Squash and Merge，不用 merge commit，也不用 rebase merge。
- 分支里的过程提交会被压成一条，所以 PR 标题就是 squash 后的提交标题（`<type>(<scope>): <摘要>`），PR 正文就是提交正文，要能独立说清改了什么、怎么验证的。
- 合并后删除源分支。

## 提交前必须执行的检查

```bash
./scripts/check.sh
```

它依次跑：手表端 `node test/run.mjs`（34 项）、转换工具 `python3 -m unittest discover -s tests`（16 项）、安卓端 `./gradlew testDebugUnitTest assembleDebug`（61 项）。

改到密码学、协议、存储格式时，PR 里要附上对应的测试向量或新增测试。

## 版本号与发布

版本号遵循[语义化版本 2.0.0](https://semver.org/lang/zh-CN/)，格式 `MAJOR.MINOR.PATCH`。手表端与 Android 端共用同一个版本号，根目录的 `VERSION` 文件是唯一来源，不要手改各处版本字段。

| 位 | 什么时候升 |
|---|---|
| `MAJOR` | 不兼容的变更（协议或存储格式不兼容且不提供迁移，用户必须手动处理） |
| `MINOR` | 向后兼容的新功能；`0.y.z` 阶段的不兼容改动也走这里，并写进变更日志 |
| `PATCH` | 向后兼容的缺陷修复，不带新功能 |

`versionCode` 不单独维护，由脚本按 `MAJOR * 10000 + MINOR * 100 + PATCH` 算出（0.9.0 → 900），写进 `watch-app/src/manifest.json` 与 `android-companion/app/build.gradle.kts`。

发版步骤：

1. 确认工作区干净，`./scripts/check.sh` 通过；
2. 用脚本升级版本号（同步 `VERSION`、manifest、package.json、手表设置页与手机端「关于」的版本常量、`docs/usage.md` 的适用版本）：
   ```bash
   scripts/version.sh bump patch   # 或 minor / major；也可以 set 指定版本
   scripts/version.sh check        # 校验各处一致
   ```
3. 在 `CHANGELOG.md` 顶部补本次条目，按 Added / Changed / Deprecated / Removed / Fixed / Security 分类，写法参照 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)：写清楚用户能看到的变化，不写空话；
4. 提交（如 `chore(release): v0.9.1`），打附注标签 `git tag -a v0.9.1 -m "v0.9.1"`，推送 `main` 和标签；
5. 在 GitHub Releases 用变更日志的条目创建 Release，附 `.rpk`、APK 与 SHA-256。正式版标签不带后缀；预发布用 `vX.Y.Z-rc.N` 并在 Release 上勾 Pre-release。

`scripts/check.sh` 会跑 `scripts/version.sh check`，版本字段不一致直接失败。

## 代码风格

- 2 空格缩进（Kotlin 4 空格），UTF-8，LF，文件末尾留换行（见 `.editorconfig`）。
- 手表端 JS：ES2017 子集。不要用 `Uint8Array`、`TextEncoder`、`BigInt` 这类 Vela 引擎不保证存在的 API，字节用普通数组表示，写法参考 `watch-app/src/common/scripts/` 现有模块。
- Android：Kotlin + Jetpack Compose。状态提到上层，业务逻辑尽量写成纯函数以便 JVM 单测。

## 文档与截图

- 改了界面文案、手势、开关位置或操作流程，同步更新 `docs/usage.md`；改了加密、权限、存储或协议，同步更新 `docs/security.md`、`docs/protocol.md`。
- **文档截图一律来自模拟器并使用合成数据**，不要把真机上的真实条目导进去截图，也不要用真实邮箱、真实服务账号。
- 合成数据示例：名称用 GitHub、AWS、Cloudflare 这类常见服务名，账号写 `demo-dev`、`ops-team`、`team-chat`，Secret 用公开测试密钥或随手编的合法 Base32（16–128 位，`A–Z2–7`）。
- 截图放在 `docs/images/`，手机端命名 `phone-*.png`，手表端 `watch-*.png`。手机截图长边缩到 1600px 左右再提交。

## 安全相关改动

涉及加密参数、KDF 轮数、存储格式、PIN 策略的改动属于破坏性变更，需要：

1. 在 PR 描述里写清迁移方案（旧数据怎么读，或者为什么必须清掉）；
2. 同步更新 `docs/security.md` 与 `docs/protocol.md`；
3. 提升 `vault` 版本号，不要悄悄改变已有字段的含义。

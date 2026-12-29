# 贡献指南

感谢参与 vela-otp。提交前请阅读本文件与 [docs/security.md](docs/security.md)。

## 行为准则

- 对事不对人；技术分歧用可复现的证据（日志、测试向量、机型/固件版本）说话。
- **任何 Issue、PR、截图、日志里都不得出现真实的 TOTP Secret、验证码、Bitwarden 导出文件或主密码。**
  测试一律使用 RFC 6238 附录 B 的公开测试密钥。

## 开发流程

1. 从 `main` 切分支，命名 `<type>/<简短描述>`，例如 `feat/watch-pin-lock`、`fix/totp-sha512-truncate`。
2. 小步提交，提交信息遵循 [Conventional Commits](https://www.conventionalcommits.org/zh-hans/)：
   `feat(watch): …`、`fix(companion): …`、`docs: …`、`test(tools): …`。
   - 只描述改动本身；**不得**追加 `Co-Authored-By:`、`Signed-off-by:`、`Generated with …` 等任何 trailer。
3. 提交 PR，标题按「合并后落在 `main` 上的那一条提交」来写（见下）。
4. CI/本地检查全绿后合并。

## 合并方式：只用 Squash and Merge

- **一律使用 Squash and Merge**，禁止 Create a merge commit，禁止 rebase merge。
- 因此分支内的过程提交会被压成一条：**PR 标题 = squash 后的提交标题**（`<type>(<scope>): <摘要>`），
  PR 描述正文 = squash 后的提交正文，需能独立说清整体改动与验证方式。
- 合并后删除源分支。

## 提交前必须执行的检查

| 范围 | 命令 |
|---|---|
| 手表端算法/协议 | `cd watch-app && node test/run.mjs` |
| 转换工具 | `python3 -m unittest discover -s tests -v` |
| Android 伴生端 | `cd android-companion && ./gradlew testDebugUnitTest assembleDebug` |

改到密码学、协议、存储格式时，必须在 PR 里附上对应测试向量或新增测试。

## 代码风格

- 2 空格缩进（Kotlin 4 空格），UTF-8，LF，文件末尾保留换行（见 `.editorconfig`）。
- 手表端 JS：ES2017 子集，避免依赖 `Uint8Array`/`TextEncoder`/`BigInt` 等 Vela 引擎不保证存在的 API，
  字节一律用普通数组表示（见 `watch-app/src/common/scripts/` 现有写法）。
- Android：Kotlin + Jetpack Compose，状态提升到 ViewModel/状态类，业务逻辑放纯函数便于单测。

## 安全相关改动

涉及加密参数、KDF 轮数、存储格式、PIN 策略的改动属于破坏性变更，需要：

1. 在 PR 描述里写明迁移方案（旧数据如何读取或提示清除）；
2. 同步更新 `docs/security.md` 与 `docs/protocol.md`；
3. 提升 `vault` 版本号，不静默改变既有字段语义。

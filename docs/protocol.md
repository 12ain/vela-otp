# 同步协议（v1）

手机伴生端与手表快应用之间经 Vela `system.interconnect` 传 UTF-8 JSON 字符串。写入类消息（`velaotp.sync`、`velaotp.clear`）没有回复，校验都在手表端完成，非法条目跳过而不是整包丢弃（`version` 不兼容除外）。0.3.0 手表 / 0.4.0 手机起增加了双向消息 `query`、`delete`、`state`，见第 5 节。

## 1. 消息类型

| `type` | 方向 | 语义 |
|---|---|---|
| `velaotp.sync` | 手机 → 手表 | 写入/更新条目集合 |
| `velaotp.clear` | 手机 → 手表 | 清空手表上的条目（可选同时重置 PIN） |

未知 `type`、未知字段一律忽略。`version` 大于 1 的载荷整体忽略并记录 `lastSyncError = "unsupported_version"`。

## 2. `velaotp.sync`

```json
{
  "type": "velaotp.sync",
  "version": 1,
  "sentAt": 1767225600000,
  "mode": "replace",
  "items": [
    {
      "id": "9f2c1b7a4e6d8035",
      "issuer": "GitHub",
      "account": "me@example.com",
      "secret": "JBSWY3DPEHPK3PXP",
      "algorithm": "SHA1",
      "digits": 6,
      "period": 30,
      "category": "开发",
      "pinned": true
    }
  ]
}
```

### 顶层字段

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `type` | string | 是 | 固定 `velaotp.sync` |
| `version` | number | 是 | 固定 `1` |
| `sentAt` | number | 否 | 发送端毫秒时间戳，写入 `vo_meta.lastSyncAt` |
| `mode` | string | 否 | `replace`（默认）：以本次 `items` 全量替换；`merge`：按 `id` 更新或追加 |
| `items` | array | 是 | 最多 200 条；整包 UTF-8 字节数上限 48 KB（超限整包拒绝，`lastSyncError = "payload_too_large"`） |

### 条目字段

| 字段 | 类型 | 必填 | 约束与默认值 |
|---|---|---|---|
| `id` | string | 否 | `[A-Za-z0-9_-]{1,32}`。缺省时手表端计算 `sha256(issuer + "\u0000" + account + "\u0000" + secret)` 的前 16 位十六进制 |
| `issuer` | string | 否 | ≤ 64 字符，默认 `"未命名"` |
| `account` | string | 否 | ≤ 96 字符，默认 `""` |
| `secret` | string | 是 | Base32（`A-Z2-7`），忽略空格/`-`/`=`，大小写不敏感；规范化后 16–128 字符 |
| `algorithm` | string | 否 | `SHA1`（默认）/ `SHA256` / `SHA512`；其他值该条跳过 |
| `digits` | number | 否 | `6`（默认）或 `8` |
| `period` | number | 否 | 15–120 的整数，默认 `30` |
| `category` | string | 否 | ≤ 32 字符，默认 `"默认"` |
| `pinned` | boolean | 否 | 默认 `false`；`replace` 模式下条目自带的 `pinned` 会覆盖本地置顶状态 |

`id` 在 `replace` 模式下用于保留「最近使用」关联：不在新集合中的 id 会被清理。

## 3. `velaotp.clear`

```json
{ "type": "velaotp.clear", "version": 1, "sentAt": 1767225600000, "includePin": false }
```

- 清空 `vo_vault`、`vo_recent`，`vo_pin_fail` 归零；`includePin: true` 时同时清除 `vo_pin_set`，手表回到首次设置流程。

## 4. 锁定态与错误记录

- 手表端只在**已解锁**时应用载荷；锁定状态下收到的消息不会落盘（避免明文 Secret 在未解锁时写入），
  仅在 `vo_meta.lastSyncError` 记录 `"locked"`，首页提示「上次推送时手表未解锁，请解锁后重新推送」。
- 其他可能的 `lastSyncError` 值：`unsupported_version`、`missing_items`、`bad_mode`、`bad_json`、
  `payload_too_large`、`too_many_items`、`storage_error`。

## 5. 双向链路（0.3.0 手表 + 0.4.0 手机）

手机 → 手表（xms `sendMessage`）新增两种消息；手表 → 手机（`interconnect` `connect.send`）新增一种：

| 类型 | 方向 | 字段 | 行为 |
|---|---|---|---|
| `velaotp.query` | 手机 → 手表 | `requestId` | 只读：手表回 `velaotp.state`。不修改 `lastSyncError`；锁定时也回复（`locked:true`，不含条目） |
| `velaotp.delete` | 手机 → 手表 | `requestId`, `ids[]` | 解锁后按 id 删除并落盘，随后回 `velaotp.state`；失败时记录 `storage_error` 并仍回 state |
| `velaotp.state` | 手表 → 手机 | `requestId`, `locked`, `items[]`, `meta{lastSyncAt,lastSyncError}` | 手机保存为手表视图快照（`snapshot_at` / `snapshot_items`），执行对账并刷新「手表」页。整条 JSON ≤ 900 字节时单帧发送 |
| `velaotp.state.chunk` | 手表 → 手机 | `requestId`, `index`, `total`, `data`（原始 JSON 的子串，≤480 UTF-8 字节） | 大状态分片回传（interconnect 单条消息约 1 KB 限制）；手机端 `WatchProtocol.StateAssembler` 按 requestId 重组后再按 `velaotp.state` 解析 |

兼容性：旧版手表（≤0.2.0）把 `query` / `delete` 当未知类型忽略——手机 8 秒超时并提示升级；旧版手机忽略 `velaotp.state` 与分片。0.4.0 起手表的 `sync.attach` 在锁屏/列表/详情/设置四个页面都会注册，锁屏时查询也能回 `locked:true`（不再超时）；分片按 480 字节切分、逐帧串行发送（success/fail 回调 + 90ms 超时兜底推进）。
`velaotp.state` 一次携带全部条目（明文，与 BLE 载荷同信任域），条目多时消息较大，实测 13 条约 3 KB。

对账规则（`Reconcile.merge`）：

| 手机 | 手表 | 结果 |
|---|---|---|
| 有，watch=true | 同 id 且指纹相同 | 手机条目记为已同步 |
| 有，watch=true | 同 id 但指纹不同 | **冲突**：提供 保留手机（→ 待推送）/ 采用手表（→ 已同步）/ 从手表移除（→ 仅本机） |
| 无 | 有 | **仅手表**：可迁移到手机（迁移后为已同步）或从手表删除 |
| 有，已推送过（synced 非空且非 STALE） | 无 | `synced = "stale"` → 待推送（漂移修复） |
| 有，watch=false（仅本机） | 仍有副本 | 提示；下次「推送全部」从手表移除 |
| 有，从未推送 | 无 | 保持未处理 |

## 6. 伴生端的推送模式

- **推送全部**：`mode: "replace"`，`items` 只包含勾选「同步到手表」的条目；手表端以该列表整体替换（手机上删除或改为「仅本机」的条目随之从手表移除）。
- **推送此条**：`mode: "merge"`，`items` 只含 1 条；只新增或更新该 id，不影响手表上其它条目。
- **清空手表**：`velaotp.clear`（`includePin: false`）。
- 成功送达后伴生端才把对应条目的内容指纹写入本地 `synced`；`watch`、`synced` 是手机侧字段，不会出现在载荷里。

## 7. 兼容性约定

- 新增可选字段不升版本；删除字段、改变既有字段语义必须升 `version`。
- 手表端实现见 `watch-app/src/common/scripts/protocol.js`，测试见 `watch-app/test/run.mjs`。
- 与社区既有 `BandTOTP` 载荷（`{ "list": [{ "name", "usr", "key" }] }`）**不兼容**，不要混用同一插件通道。

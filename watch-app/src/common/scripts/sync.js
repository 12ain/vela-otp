// Interconnect glue: receives sync payloads from the phone companion (docs/protocol.md).
// Messages are only applied while the vault is unlocked; otherwise the error is recorded in vo_meta.
//
// system.interconnect is OPTIONAL: some Vela images (e.g. the Vela 5 watch emulator) do not expose
// the feature. Loading it lazily inside try/catch keeps the rest of the app usable on such devices.

import * as protocol from './protocol'
import * as session from './session'
import * as store from './store'
import { pruneRecent } from './state'

let connection = null
let listener = null
let probeDone = false

const ERROR_TEXT = {
  locked: '上次推送时手表未解锁，请解锁后重新推送',
  unsupported_version: '手机端协议版本不兼容',
  payload_too_large: '同步数据过大，已拒绝',
  too_many_items: '条目数超过 200，已拒绝',
  bad_json: '同步数据格式错误',
  bad_payload: '同步数据格式错误',
  missing_items: '同步数据缺少条目',
  bad_mode: '同步模式不支持',
  storage_error: '手表存储写入失败',
  interconnect_error: '与手机的连接异常'
}

// Human readable text for an error code; storage errors may carry a platform code ("storage_error:5").
export function describeError(code) {
  if (!code) return ''
  const text = String(code)
  const sep = text.indexOf(':')
  const key = sep >= 0 ? text.slice(0, sep) : text
  const detail = sep >= 0 ? text.slice(sep + 1) : ''
  const base = ERROR_TEXT[key] || ('同步失败：' + key)
  return detail ? base + '（代码 ' + detail + '）' : base
}

function getConnection() {
  if (connection) return connection
  if (probeDone) return null
  probeDone = true
  try {
    // Dynamic require so a missing feature cannot break module evaluation of importing pages.
    const mod = require('@system.interconnect')
    const api = mod && mod.default ? mod.default : mod
    if (api && typeof api.instance === 'function') {
      connection = api.instance()
    }
  } catch (error) {
    connection = null
  }
  return connection
}

function extractPayload(raw) {
  if (raw == null) return null
  if (typeof raw === 'string') return raw
  if (typeof raw.data === 'string') return raw.data
  if (raw.data && typeof raw.data === 'object') return raw.data
  return null
}

function notify(payload) {
  if (listener) listener(payload || {})
}

// Sends one raw payload to the phone app (watch -> phone direction of interconnect).
// Some Vela builds do not fire `success`, so a short timeout advances the sequence anyway.
function sendRaw(text, done) {
  const conn = getConnection()
  if (!conn || typeof conn.send !== 'function') {
    if (done) done(false)
    return
  }
  let settled = false
  const finish = function (ok) {
    if (settled) return
    settled = true
    if (done) done(ok)
  }
  const fallback = setTimeout(function () { finish(true) }, 90)
  try {
    conn.send({
      data: text,
      success: function () {
        clearTimeout(fallback)
        finish(true)
      },
      fail: function () {
        clearTimeout(fallback)
        finish(false)
      }
    })
  } catch (error) {
    clearTimeout(fallback)
    finish(false)
  }
}

// Sends frames sequentially: a single velaotp.state when small, or numbered chunks when large.
function replySequence(messages) {
  let index = 0
  const next = function () {
    if (index >= messages.length) return
    const text = messages[index]
    index++
    sendRaw(text, function (ok) {
      if (!ok) {
        notify({ error: 'interconnect_error' })
        return
      }
      next()
    })
  }
  next()
}

// Answers a velaotp.query / velaotp.delete with the vault's current content (velaotp.state).
// Locked vaults only disclose the flag so the phone can prompt the user to unlock.
function replyState(requestId, locked) {
  if (locked) {
    replySequence(protocol.buildStateMessages([], {}, requestId, true))
    return
  }
  store.loadMeta(function (meta) {
    replySequence(protocol.buildStateMessages(session.getItems(), meta, requestId, false))
  })
}

function handleMessage(raw) {
  const message = protocol.parseMessage(extractPayload(raw))
  if (message.type === 'unknown') return
  if (message.type === 'invalid') {
    store.recordSyncError(message.reason)
    notify({ error: message.reason })
    return
  }
  if (message.type === 'query') {
    // Read-only: never touches lastSyncError, works whether locked or not.
    replyState(message.requestId, !session.isUnlocked())
    return
  }
  if (!session.isUnlocked()) {
    store.recordSyncError('locked')
    return
  }
  if (message.type === 'delete') {
    const result = protocol.applyDelete(session.getItems(), message.ids)
    store.updateItems(result.items, function (ok) {
      if (!ok) {
        store.recordSyncError('storage_error')
        notify({ error: 'storage_error' })
      }
      replyState(message.requestId, false)
    })
    return
  }
  if (message.type === 'clear') {
    if (message.includePin) {
      store.wipeAll(function () {
        notify({ reset: true })
      })
      return
    }
    store.clearItems(function () {
      store.saveMeta({ lastSyncAt: message.sentAt || Date.now(), lastSyncCount: 0, lastSyncError: '' }, function () {
        notify({})
      })
    })
    return
  }
  const applied = protocol.applySync(session.getItems(), message)
  store.updateItems(applied.items, function (ok, code) {
    const error = ok ? '' : ('storage_error' + (code == null || code === '' ? '' : ':' + code))
    store.getRecent(function (recent) {
      store.setRecent(pruneRecent(recent, applied.items), function () {
        store.saveMeta(
          {
            lastSyncAt: message.sentAt || Date.now(),
            lastSyncCount: applied.accepted,
            lastSyncError: error
          },
          function () {
            notify({ error: error })
          }
        )
      })
    })
  })
}

// Registers the interconnect listener and the refresh callback. Safe to call on every page show.
// Returns false when the platform has no interconnect feature (app still works offline).
export function attach(onUpdated) {
  listener = onUpdated
  const conn = getConnection()
  if (!conn) return false
  try {
    conn.onmessage = function (raw) {
      handleMessage(raw)
    }
    conn.onerror = function () {
      notify({ error: 'interconnect_error' })
    }
    return true
  } catch (error) {
    return false
  }
}

export function isAvailable() {
  return getConnection() !== null
}

export function detachListener() {
  listener = null
}

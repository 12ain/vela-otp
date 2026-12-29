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

function handleMessage(raw) {
  const message = protocol.parseMessage(extractPayload(raw))
  if (message.type === 'unknown') return
  if (message.type === 'invalid') {
    store.recordSyncError(message.reason)
    notify({ error: message.reason })
    return
  }
  if (!session.isUnlocked()) {
    store.recordSyncError('locked')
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
  store.updateItems(applied.items, function (ok) {
    store.getRecent(function (recent) {
      store.setRecent(pruneRecent(recent, applied.items), function () {
        store.saveMeta(
          {
            lastSyncAt: message.sentAt || Date.now(),
            lastSyncCount: applied.accepted,
            lastSyncError: ok ? '' : 'storage_error'
          },
          function () {
            notify({ error: ok ? '' : 'storage_error' })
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

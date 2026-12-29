// Interconnect glue: receives sync payloads from the phone companion (docs/protocol.md).
// Messages are only applied while the vault is unlocked; otherwise the error is recorded in vo_meta.

import interconnect from '@system.interconnect'
import * as protocol from './protocol'
import * as session from './session'
import * as store from './store'
import { pruneRecent } from './state'

let connection = null
let listener = null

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
export function attach(onUpdated) {
  listener = onUpdated
  try {
    if (!connection) connection = interconnect.instance()
    connection.onmessage = function (raw) {
      handleMessage(raw)
    }
    connection.onerror = function () {
      notify({ error: 'interconnect_error' })
    }
  } catch (error) {
    connection = null
  }
}

export function detachListener() {
  listener = null
}

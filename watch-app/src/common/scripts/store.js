// Storage layer: the only module that touches @system.storage for vault/meta state.
// Secret material is written exclusively as vault.js envelopes (AES-256-CBC + HMAC-SHA256).

import storage from '@system.storage'
import * as vault from './vault'
import * as session from './session'
import { base64ToBytes } from './bytes'

export const KEYS = {
  VAULT: 'vo_vault',
  VAULT_CHUNKS: 'vo_vault_n',
  PIN_SET: 'vo_pin_set',
  PIN_LEN: 'vo_pin_len',
  PIN_FAIL: 'vo_pin_fail',
  META: 'vo_meta',
  RECENT: 'vo_recent'
}

export const META_VERSION = 1

// The 2026-12-29 "storage_error" on the Redmi Watch 6 was a missing IV in vault.sealWithMaster
// (fixed in vault.js), not a size limit. Chunking is kept as hardening: a vault with 13 entries is
// ~5.4 KB and Vela's KV store has no documented per-value cap, so a future payload limit would fail
// the same way. The envelope is split across vo_vault_0..vo_vault_{n-1} with vo_vault_n holding the
// chunk count; `vo_vault` stays readable for vaults written by <= 0.1.0 and is cleared on next write.
export const VAULT_CHUNK_SIZE = 1500
const VAULT_CHUNK_PREFIX = 'vo_vault_'

function get(key, cb) {
  storage.get({
    key: key,
    default: '',
    success: function (value) {
      cb(value == null ? '' : String(value))
    },
    fail: function () {
      cb('')
    }
  })
}

function set(key, value, cb) {
  storage.set({
    key: key,
    value: String(value),
    success: function () {
      if (cb) cb(true)
    },
    fail: function (data, code) {
      if (cb) cb(false, code)
    }
  })
}

function readVaultRaw(cb) {
  get(KEYS.VAULT_CHUNKS, function (rawCount) {
    const count = parseInt(rawCount, 10)
    if (!isFinite(count) || count <= 0) {
      // No chunk manifest: either a legacy single-key vault or nothing at all.
      get(KEYS.VAULT, cb)
      return
    }
    const parts = []
    let index = 0
    const next = function () {
      if (index >= count) {
        cb(parts.join(''))
        return
      }
      get(VAULT_CHUNK_PREFIX + index, function (part) {
        parts.push(part)
        index++
        next()
      })
    }
    next()
  })
}

// Writes chunks first, then publishes the count, so a failed chunk write leaves the previous vault
// (and its count) untouched. Chunks left over from a larger previous vault are dropped.
function writeVaultRaw(text, cb) {
  const chunks = []
  for (let i = 0; i < text.length; i += VAULT_CHUNK_SIZE) {
    chunks.push(text.slice(i, i + VAULT_CHUNK_SIZE))
  }
  if (chunks.length === 0) chunks.push('')
  let index = 0
  const commit = function () {
    get(KEYS.VAULT_CHUNKS, function (rawPrev) {
      const prev = parseInt(rawPrev, 10) || 0
      const stale = []
      for (let i = chunks.length; i < prev; i++) stale.push(i)
      const dropNext = function (pos) {
        if (pos < stale.length) {
          set(VAULT_CHUNK_PREFIX + stale[pos], '', function () {
            dropNext(pos + 1)
          })
          return
        }
        set(KEYS.VAULT_CHUNKS, String(chunks.length), function (ok, code) {
          if (!ok) {
            if (cb) cb(false, code)
            return
          }
          // Legacy 0.1.0 single-key copy is no longer authoritative once the count is published.
          set(KEYS.VAULT, '', function () {
            if (cb) cb(true)
          })
        })
      }
      dropNext(0)
    })
  }
  const writeNext = function () {
    if (index >= chunks.length) {
      commit()
      return
    }
    set(VAULT_CHUNK_PREFIX + index, chunks[index], function (ok, code) {
      if (!ok) {
        if (cb) cb(false, code)
        return
      }
      index++
      writeNext()
    })
  }
  writeNext()
}

function removeVaultRaw(cb) {
  get(KEYS.VAULT_CHUNKS, function (rawPrev) {
    const prev = parseInt(rawPrev, 10) || 0
    const dropNext = function (i) {
      if (i < prev) {
        set(VAULT_CHUNK_PREFIX + i, '', function () {
          dropNext(i + 1)
        })
        return
      }
      set(KEYS.VAULT_CHUNKS, '', function () {
        set(KEYS.VAULT, '', function () {
          if (cb) cb()
        })
      })
    }
    dropNext(0)
  })
}

function readVaultEnvelope(cb) {
  readVaultRaw(function (raw) {
    if (!raw) {
      cb(null)
      return
    }
    try {
      cb(JSON.parse(raw))
    } catch (error) {
      cb(null)
    }
  })
}

export function getJSON(key, fallback, cb) {
  get(key, function (raw) {
    if (!raw) {
      cb(fallback)
      return
    }
    try {
      cb(JSON.parse(raw))
    } catch (error) {
      cb(fallback)
    }
  })
}

export function setJSON(key, value, cb) {
  set(key, JSON.stringify(value), cb)
}

export function loadMeta(cb) {
  getJSON(KEYS.META, {}, function (meta) {
    cb({
      version: META_VERSION,
      createdAt: meta.createdAt || 0,
      lastSyncAt: meta.lastSyncAt || 0,
      lastSyncCount: meta.lastSyncCount || 0,
      lastSyncError: meta.lastSyncError || ''
    })
  })
}

export function saveMeta(patch, cb) {
  loadMeta(function (current) {
    const next = {
      version: META_VERSION,
      createdAt: current.createdAt,
      lastSyncAt: current.lastSyncAt,
      lastSyncCount: current.lastSyncCount,
      lastSyncError: current.lastSyncError
    }
    for (const key in patch) {
      if (Object.prototype.hasOwnProperty.call(patch, key)) next[key] = patch[key]
    }
    setJSON(KEYS.META, next, function () {
      if (cb) cb(next)
    })
  })
}

export function isPinSet(cb) {
  get(KEYS.PIN_SET, function (value) {
    cb(value === '1')
  })
}

export function getPinLength(cb) {
  get(KEYS.PIN_LEN, function (value) {
    const n = parseInt(value, 10)
    cb(isFinite(n) && n >= vault.PIN_MIN && n <= vault.PIN_MAX ? n : 6)
  })
}

export function getRecent(cb) {
  getJSON(KEYS.RECENT, [], cb)
}

export function setRecent(ids, cb) {
  setJSON(KEYS.RECENT, ids, cb)
}

function resetFailCounter(cb) {
  set(KEYS.PIN_FAIL, '0', cb)
}

// Increments the failure counter; wipes everything when the limit is reached.
// cb({ wiped: true }) or cb({ wiped: false, remaining })
function registerFailure(cb) {
  get(KEYS.PIN_FAIL, function (raw) {
    const count = (parseInt(raw, 10) || 0) + 1
    if (count >= vault.MAX_FAILS) {
      wipeAll(function () {
        cb({ wiped: true, remaining: 0 })
      })
      return
    }
    set(KEYS.PIN_FAIL, String(count), function () {
      cb({ wiped: false, remaining: vault.MAX_FAILS - count })
    })
  })
}

// First-run: creates an empty vault protected by `pin` and opens a session.
export function createVault(pin, cb) {
  let envelope
  try {
    envelope = vault.seal([], pin)
  } catch (error) {
    cb({ ok: false, reason: 'internal' })
    return
  }
  const salt = base64ToBytes(envelope.salt)
  const master = vault.deriveMaster(pin, salt, envelope.rounds)
  writeVaultRaw(JSON.stringify(envelope), function (ok, code) {
    if (!ok) {
      cb({ ok: false, reason: 'storage_error', code: code })
      return
    }
    set(KEYS.PIN_LEN, String(pin.length), function () {
      set(KEYS.PIN_SET, '1', function () {
        resetFailCounter(function () {
          saveMeta({ createdAt: Date.now(), lastSyncAt: 0, lastSyncCount: 0, lastSyncError: '' }, function () {
            session.start([], master, salt, envelope.rounds)
            cb({ ok: true })
          })
        })
      })
    })
  })
}

// Attempts to unlock with `pin`. cb({ ok: true, items }) or cb({ ok: false, reason, remaining, wiped })
export function unlock(pin, cb) {
  readVaultEnvelope(function (envelope) {
    if (!envelope) {
      cb({ ok: false, reason: 'novault', remaining: vault.MAX_FAILS })
      return
    }
    let result
    if (!vault.isValidPin(pin)) {
      result = { ok: false, reason: 'invalid_pin' }
    } else {
      let salt = null
      try {
        salt = base64ToBytes(envelope.salt)
      } catch (error) {
        salt = null
      }
      if (!salt || salt.length !== vault.SALT_LEN || !isFinite(envelope.rounds)) {
        result = { ok: false, reason: 'malformed' }
      } else {
        const master = vault.deriveMaster(pin, salt, envelope.rounds)
        result = vault.openWithMaster(envelope, master)
        if (result.ok) {
          resetFailCounter()
          session.start(result.items, master, salt, envelope.rounds)
          cb({ ok: true, items: result.items })
          return
        }
      }
    }
    registerFailure(function (failure) {
      cb({
        ok: false,
        reason: result.reason,
        remaining: failure.remaining,
        wiped: failure.wiped
      })
    })
  })
}

// Re-encrypts the current session items and writes the envelope (new IV on every call).
export function persistSession(cb) {
  if (!session.isUnlocked()) {
    if (cb) cb(false)
    return
  }
  let envelope
  try {
    envelope = vault.sealWithMaster(session.getItems(), session.getMaster(), session.getSalt(), session.getRounds())
  } catch (error) {
    if (cb) cb(false)
    return
  }
  writeVaultRaw(JSON.stringify(envelope), function (ok, code) {
    if (cb) cb(ok, code)
  })
}

export function updateItems(items, cb) {
  session.setItems(items)
  persistSession(cb)
}

// Changes the PIN by re-sealing the in-memory items with the new PIN (no old-PIN check here;
// callers must have verified the old PIN first).
export function changePin(newPin, cb) {
  if (!session.isUnlocked()) {
    cb({ ok: false, reason: 'locked' })
    return
  }
  let envelope
  try {
    envelope = vault.seal(session.getItems(), newPin)
  } catch (error) {
    cb({ ok: false, reason: 'invalid_pin' })
    return
  }
  const salt = base64ToBytes(envelope.salt)
  const master = vault.deriveMaster(newPin, salt, envelope.rounds)
  writeVaultRaw(JSON.stringify(envelope), function (ok, code) {
    if (!ok) {
      cb({ ok: false, reason: 'storage_error', code: code })
      return
    }
    set(KEYS.PIN_LEN, String(newPin.length), function () {
      resetFailCounter(function () {
        session.start(session.getItems(), master, salt, envelope.rounds)
        cb({ ok: true })
      })
    })
  })
}

// Removes all entries but keeps PIN + vault shell (used by velaotp.clear).
export function clearItems(cb) {
  if (!session.isUnlocked()) {
    if (cb) cb(false)
    return
  }
  session.setItems([])
  persistSession(function () {
    set(KEYS.RECENT, '[]', function () {
      if (cb) cb(true)
    })
  })
}

// Removes vault data and PIN (used by self-destruct, settings reset and velaotp.clear includePin).
export function wipeAll(cb) {
  session.lock()
  const done = function () {
    set(KEYS.RECENT, '[]', function () {
      set(KEYS.META, '', function () {
        if (cb) cb(true)
      })
    })
  }
  removeVaultRaw(function () {
    set(KEYS.PIN_SET, '', function () {
      set(KEYS.PIN_LEN, '', function () {
        set(KEYS.PIN_FAIL, '0', done)
      })
    })
  })
}

export function recordSyncError(reason, cb) {
  saveMeta({ lastSyncError: reason }, cb)
}

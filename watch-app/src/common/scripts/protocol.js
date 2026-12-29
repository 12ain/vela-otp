// Sync protocol v1 validation (docs/protocol.md). Pure functions, unit-tested.

import { isValidBase32, normalizeBase32 } from './base32'
import { hashId } from './vault'

export const PROTOCOL_VERSION = 1
export const MAX_ITEMS = 200
export const MAX_PAYLOAD_BYTES = 48 * 1024

const ID_PATTERN = /^[A-Za-z0-9_-]{1,32}$/
const ALGORITHMS = ['SHA1', 'SHA256', 'SHA512']

function clip(value, max) {
  const text = String(value == null ? '' : value).trim()
  return text.length > max ? text.slice(0, max) : text
}

export function computeId(issuer, account, secret) {
  return hashId(String(issuer) + '\u0000' + String(account) + '\u0000' + normalizeBase32(secret))
}

// Returns a normalized item or null when the item must be skipped.
export function normalizeItem(raw) {
  if (!raw || typeof raw !== 'object') return null
  if (typeof raw.secret !== 'string' || !isValidBase32(raw.secret)) return null

  let algorithm = raw.algorithm == null ? 'SHA1' : String(raw.algorithm).toUpperCase()
  if (ALGORITHMS.indexOf(algorithm) < 0) return null

  let digits = raw.digits == null ? 6 : Number(raw.digits)
  if (digits !== 6 && digits !== 8) return null

  let period = raw.period == null ? 30 : Number(raw.period)
  if (!isFinite(period) || Math.floor(period) !== period || period < 15 || period > 120) return null

  const issuer = clip(raw.issuer, 64) || '未命名'
  const account = clip(raw.account, 96)
  const secret = normalizeBase32(raw.secret)
  const category = clip(raw.category, 32) || '默认'
  const pinned = raw.pinned === true
  let id = typeof raw.id === 'string' ? raw.id : ''
  if (!ID_PATTERN.test(id)) id = computeId(issuer, account, secret)

  return {
    id: id,
    issuer: issuer,
    account: account,
    secret: secret,
    algorithm: algorithm,
    digits: digits,
    period: period,
    category: category,
    pinned: pinned
  }
}

// input: JSON string (as delivered by interconnect) or already-parsed object.
// Returns one of:
//   { type: 'sync', sentAt, mode, items: [raw...] }
//   { type: 'clear', sentAt, includePin }
//   { type: 'unknown' } | { type: 'invalid', reason }
export function parseMessage(input) {
  let msg = input
  if (typeof input === 'string') {
    try {
      msg = JSON.parse(input)
    } catch (error) {
      return { type: 'invalid', reason: 'bad_json' }
    }
  }
  if (!msg || typeof msg !== 'object') return { type: 'invalid', reason: 'bad_payload' }
  if (msg.type === 'velaotp.clear') {
    if (msg.version !== PROTOCOL_VERSION) return { type: 'invalid', reason: 'unsupported_version' }
    return {
      type: 'clear',
      sentAt: Number(msg.sentAt) || 0,
      includePin: msg.includePin === true
    }
  }
  if (msg.type === 'velaotp.query') {
    if (msg.version !== PROTOCOL_VERSION) return { type: 'invalid', reason: 'unsupported_version' }
    return {
      type: 'query',
      requestId: clip(msg.requestId, 40),
      sentAt: Number(msg.sentAt) || 0
    }
  }
  if (msg.type === 'velaotp.delete') {
    if (msg.version !== PROTOCOL_VERSION) return { type: 'invalid', reason: 'unsupported_version' }
    if (!Array.isArray(msg.ids)) return { type: 'invalid', reason: 'missing_items' }
    if (msg.ids.length > MAX_ITEMS) return { type: 'invalid', reason: 'too_many_items' }
    return {
      type: 'delete',
      requestId: clip(msg.requestId, 40),
      ids: msg.ids.map(function (v) { return String(v) }),
      sentAt: Number(msg.sentAt) || 0
    }
  }
  if (msg.type !== 'velaotp.sync') return { type: 'unknown' }
  if (msg.version !== PROTOCOL_VERSION) return { type: 'invalid', reason: 'unsupported_version' }
  if (!Array.isArray(msg.items)) return { type: 'invalid', reason: 'missing_items' }
  const mode = msg.mode == null ? 'replace' : String(msg.mode)
  if (mode !== 'replace' && mode !== 'merge') return { type: 'invalid', reason: 'bad_mode' }
  const size = utf8ByteLength(JSON.stringify(msg))
  if (size > MAX_PAYLOAD_BYTES) return { type: 'invalid', reason: 'payload_too_large' }
  if (msg.items.length > MAX_ITEMS) return { type: 'invalid', reason: 'too_many_items' }
  return {
    type: 'sync',
    sentAt: Number(msg.sentAt) || 0,
    mode: mode,
    items: msg.items
  }
}

function stateByteLength(text) {
  let bytes = 0
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i)
    if (c < 0x80) bytes += 1
    else if (c < 0x800) bytes += 2
    else if (c >= 0xd800 && c <= 0xdbff) { bytes += 4; i++ }
    else bytes += 3
  }
  return bytes
}

// Applies a parsed 'sync' message to the current item list.
// Returns { items, accepted, skipped }.
export function applySync(current, payload) {
  const incoming = []
  const indexById = {}
  let skipped = 0
  for (let i = 0; i < payload.items.length; i++) {
    const item = normalizeItem(payload.items[i])
    if (!item) {
      skipped++
      continue
    }
    if (indexById[item.id] != null) {
      incoming[indexById[item.id]] = item
    } else {
      indexById[item.id] = incoming.length
      incoming.push(item)
    }
  }
  let items
  if (payload.mode === 'merge') {
    items = (current || []).slice()
    for (let i = 0; i < incoming.length; i++) {
      const item = incoming[i]
      let replaced = false
      for (let j = 0; j < items.length; j++) {
        if (items[j].id === item.id) {
          items[j] = item
          replaced = true
          break
        }
      }
      if (!replaced) items.push(item)
    }
    if (items.length > MAX_ITEMS) items = items.slice(0, MAX_ITEMS)
  } else {
    items = incoming
  }
  return { items: items, accepted: incoming.length, skipped: skipped }
}

// Removes the given ids from the vault (phone-initiated delete of a single entry in the watch
// view). Unknown ids are ignored. Returns { items, removed }.
export function applyDelete(current, ids) {
  const drop = {}
  for (let i = 0; i < ids.length; i++) drop[String(ids[i])] = true
  const kept = []
  let removed = 0
  const list = current || []
  for (let i = 0; i < list.length; i++) {
    if (drop[list[i].id]) removed++
    else kept.push(list[i])
  }
  return { items: kept, removed: removed }
}

// Message the watch sends back over interconnect so the phone can render the watch view
// (docs/protocol.md). When the vault is locked no items are disclosed, only the flag.
export function buildStateMessage(items, meta, requestId, locked) {
  return {
    type: 'velaotp.state',
    version: PROTOCOL_VERSION,
    sentAt: Date.now(),
    requestId: String(requestId || ''),
    locked: locked === true,
    items: locked === true ? [] : (items || []),
    meta: meta || {}
  }
}


// ---- watch -> phone state reply framing -------------------------------------------------------
// Xiaomi's watch<->phone interconnect link has a small per-message cap (community protocol notes
// keep single messages under ~1 KB). A full vault (13 entries ~2.5 KB JSON, more with CJK issuers)
// therefore failed to leave the watch silently, making phone-initiated "read watch" time out.
// Small states still go out as a single velaotp.state; larger ones are split into
// velaotp.state.chunk frames keyed by requestId and reassembled on the phone.
export const STATE_CHUNK_TYPE = 'velaotp.state.chunk'
export const STATE_CHUNK_BYTES = 480
const SINGLE_STATE_MAX_BYTES = 900

function utf8ByteLength(text) {
  let n = 0
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i)
    if (c < 0x80) n += 1
    else if (c < 0x800) n += 2
    else if (c >= 0xd800 && c <= 0xdbff) {
      // surrogate pair
      n += 4
      i++
    } else n += 3
  }
  return n
}

function splitByBytes(text, limit) {
  const out = []
  let start = 0
  let bytes = 0
  let i = 0
  while (i < text.length) {
    const c = text.charCodeAt(i)
    let step = 1
    let size = 1
    if (c >= 0xd800 && c <= 0xdbff) {
      step = 2
      size = 4
    } else if (c < 0x80) size = 1
    else if (c < 0x800) size = 2
    else size = 3
    if (bytes + size > limit && i > start) {
      out.push(text.slice(start, i))
      start = i
      bytes = 0
    }
    bytes += size
    i += step
  }
  if (start < text.length) out.push(text.slice(start))
  return out
}

export function buildStateMessages(items, meta, requestId, locked) {
  const state = buildStateMessage(items, meta, requestId, locked)
  const json = JSON.stringify(state)
  if (stateByteLength(json) <= SINGLE_STATE_MAX_BYTES) return [json]
  const parts = splitByBytes(json, STATE_CHUNK_BYTES)
  const rid = String(requestId || '')
  return parts.map(function (data, index) {
    return JSON.stringify({
      type: STATE_CHUNK_TYPE,
      version: PROTOCOL_VERSION,
      requestId: rid,
      index: index,
      total: parts.length,
      data: data
    })
  })
}

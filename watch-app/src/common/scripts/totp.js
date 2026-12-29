// RFC 6238 TOTP (HMAC-SHA1 / SHA256 / SHA512), 6 or 8 digits, arbitrary period.
// Byte arrays only; test vectors in watch-app/test/run.mjs.

import { hmacSha1, hmacSha256, hmacSha512 } from './sha'
import { decodeBase32 } from './base32'

export const ALGORITHMS = ['SHA1', 'SHA256', 'SHA512']

const HMACS = {
  SHA1: hmacSha1,
  SHA256: hmacSha256,
  SHA512: hmacSha512
}

function counterBytes(counter) {
  const high = Math.floor(counter / 4294967296)
  const low = counter % 4294967296
  return [
    (high >>> 24) & 0xff, (high >>> 16) & 0xff, (high >>> 8) & 0xff, high & 0xff,
    (low >>> 24) & 0xff, (low >>> 16) & 0xff, (low >>> 8) & 0xff, low & 0xff
  ]
}

function padLeft(value, length) {
  let out = value
  while (out.length < length) out = '0' + out
  return out
}

export function hotp(secret, counter, algorithm, digits) {
  const alg = algorithm || 'SHA1'
  const hmacFn = HMACS[alg]
  if (!hmacFn) throw new Error('unsupported algorithm: ' + alg)
  const key = typeof secret === 'string' ? decodeBase32(secret) : secret
  const digest = hmacFn(key, counterBytes(counter))
  const offset = digest[digest.length - 1] & 0x0f
  const binary =
    ((digest[offset] & 0x7f) << 24) |
    ((digest[offset + 1] & 0xff) << 16) |
    ((digest[offset + 2] & 0xff) << 8) |
    (digest[offset + 3] & 0xff)
  const otp = binary % Math.pow(10, digits || 6)
  return padLeft(String(otp), digits || 6)
}

export function generateTotp(secret, options) {
  const opts = options || {}
  const timestamp = opts.timestamp || Date.now()
  const period = opts.period || 30
  const digits = opts.digits || 6
  const algorithm = opts.algorithm || 'SHA1'
  const counter = Math.floor(Math.floor(timestamp / 1000) / period)
  return hotp(secret, counter, algorithm, digits)
}

export function groupCode(code) {
  if (code.length === 8) return code.slice(0, 4) + ' ' + code.slice(4)
  if (code.length === 6) return code.slice(0, 3) + ' ' + code.slice(3)
  return code
}

// Display state for a vault item at time `now` (ms). Pure function, unit-tested.
export function tokenState(item, now) {
  const timestamp = now || Date.now()
  const period = item.period || 30
  const digits = item.digits || 6
  const periodMs = period * 1000
  let code
  try {
    code = generateTotp(item.secret, {
      timestamp,
      period,
      digits,
      algorithm: item.algorithm || 'SHA1'
    })
  } catch (error) {
    code = '------'.slice(0, digits)
  }
  const remainingMs = periodMs - (timestamp % periodMs)
  return {
    code,
    grouped: groupCode(code),
    remaining: Math.ceil(remainingMs / 1000),
    progress: Math.round((remainingMs * 100) / periodMs),
    expiring: remainingMs <= 5000
  }
}

// Same shape as tokenState, but the HMAC is only recomputed when the time step (or the entry's
// secret/algorithm/digits/period) changes. `cache` is a plain object owned by the page.
// Why: on the Vela QuickJS engine one HMAC costs tens of ms; recomputing 13 entries every second
// saturated the JS thread and froze the list UI (measured 1.7 s per refreshRows on the emulator).
export function cachedTokenState(cache, item, now) {
  const timestamp = now || Date.now()
  const period = item.period || 30
  const digits = item.digits || 6
  const periodMs = period * 1000
  const step = Math.floor(timestamp / periodMs)
  const key = item.id || (item.issuer + '\u0000' + item.account) || 'x'
  const fp = String(item.secret) + '|' + (item.algorithm || 'SHA1') + '|' + digits + '|' + period
  let entry = cache[key]
  if (!entry || entry.step !== step || entry.fp !== fp) {
    const full = tokenState(item, timestamp)
    entry = { step: step, fp: fp, code: full.code, grouped: full.grouped }
    cache[key] = entry
  }
  const remainingMs = periodMs - (timestamp % periodMs)
  return {
    code: entry.code,
    grouped: entry.grouped,
    remaining: Math.ceil(remainingMs / 1000),
    progress: Math.round((remainingMs * 100) / periodMs),
    expiring: remainingMs <= 5000
  }
}

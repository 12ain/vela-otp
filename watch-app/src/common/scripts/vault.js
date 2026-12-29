// Vault cryptography: PIN KDF, encrypt-then-MAC envelope, constant-time MAC check.
// Pure functions (no @system.storage here) so they can be vector-tested under Node.
// Envelope v1 format and parameters are documented in docs/security.md.

import { sha256, hmacSha256 } from './sha'
import { aes256CbcEncrypt, aes256CbcDecrypt } from './aes'
import {
  utf8Encode, utf8Decode, bytesToBase64, base64ToBytes, bytesToHex
} from './bytes'

export const VAULT_VERSION = 1
// 16 rounds, not thousands: the Vela JS engine (QuickJS interpreter) needs ~0.2s per pure-JS
// SHA-256 on the unaccelerated watch emulator (~12s for 64 rounds, measured 2026-12-29), so larger
// counts freeze the UI on setup/unlock. A 6-digit PIN is offline-brute-forceable regardless (10^6
// candidates); see docs/security.md. `rounds` is stored in the envelope so it can be raised later.
export const KDF_ROUNDS = 16
export const SALT_LEN = 16
export const IV_LEN = 16
export const PIN_MIN = 6
export const PIN_MAX = 12
export const MAX_FAILS = 5

let randomCounter = 0

// Not a CSPRNG: mixes time, a counter and Math.random(), then hashes.
// Good enough for salt/IV uniqueness on a device without a crypto RNG API.
export function randomBytes(length) {
  const out = []
  while (out.length < length) {
    randomCounter = (randomCounter + 1) >>> 0
    const seed = utf8Encode(
      String(Date.now()) + ':' + randomCounter + ':' + String(Math.random()) + ':' + String(Math.random())
    )
    const block = sha256(seed)
    for (let i = 0; i < block.length && out.length < length; i++) out.push(block[i])
  }
  return out
}

export function isValidPin(pin) {
  if (typeof pin !== 'string') return false
  if (pin.length < PIN_MIN || pin.length > PIN_MAX) return false
  for (let i = 0; i < pin.length; i++) {
    const c = pin.charCodeAt(i)
    if (c < 0x30 || c > 0x39) return false
  }
  return true
}

export function deriveMaster(pin, salt, rounds) {
  let h = sha256(salt.concat(utf8Encode(pin)))
  for (let i = 1; i < rounds; i++) h = sha256(h)
  return h
}

export function deriveKeys(master) {
  return {
    encKey: sha256(master.concat([0x01])),
    macKey: sha256(master.concat([0x02]))
  }
}

export function constantTimeEqual(a, b) {
  if (a.length !== b.length) return false
  let diff = 0
  for (let i = 0; i < a.length; i++) diff |= a[i] ^ b[i]
  return diff === 0
}

function macInput(saltB64, rounds, ivB64, ctB64) {
  return utf8Encode('vo1|' + saltB64 + '|' + rounds + '|' + ivB64 + '|' + ctB64)
}

export function seal(items, pin, options) {
  if (!isValidPin(pin)) throw new Error('invalid pin')
  const opts = options || {}
  const rounds = opts.rounds || KDF_ROUNDS
  const salt = opts.salt || randomBytes(SALT_LEN)
  const master = deriveMaster(pin, salt, rounds)
  const iv = opts.iv || randomBytes(IV_LEN)
  return sealWithMaster(items, master, salt, rounds, iv)
}

// Re-seals with an already derived master key (used while unlocked, so the PIN need not be kept in memory).
// A fresh random IV is generated when the caller does not supply one (store.persistSession relies on
// this); passing iv=undefined into AES crashed every post-unlock save with "storage_error".
export function sealWithMaster(items, master, salt, rounds, iv) {
  const keys = deriveKeys(master)
  const nonce = iv || randomBytes(IV_LEN)
  const plaintext = utf8Encode(JSON.stringify(items))
  const ct = aes256CbcEncrypt(keys.encKey, nonce, plaintext)
  const saltB64 = bytesToBase64(salt)
  const ivB64 = bytesToBase64(nonce)
  const ctB64 = bytesToBase64(ct)
  const mac = hmacSha256(keys.macKey, macInput(saltB64, rounds, ivB64, ctB64))
  return {
    v: VAULT_VERSION,
    salt: saltB64,
    rounds: rounds,
    iv: ivB64,
    ct: ctB64,
    mac: bytesToBase64(mac)
  }
}

// Validates envelope shape and PIN format without key derivation.
function precheck(envelope, pin) {
  if (!envelope || typeof envelope !== 'object') return { ok: false, reason: 'malformed' }
  if (envelope.v !== VAULT_VERSION) return { ok: false, reason: 'unsupported_version' }
  if (typeof envelope.salt !== 'string' || typeof envelope.iv !== 'string' ||
      typeof envelope.ct !== 'string' || typeof envelope.mac !== 'string' ||
      typeof envelope.rounds !== 'number' || !isFinite(envelope.rounds) ||
      envelope.rounds < 1 || envelope.rounds > 1000000) {
    return { ok: false, reason: 'malformed' }
  }
  if (!isValidPin(pin)) return { ok: false, reason: 'invalid_pin' }
  return { ok: true }
}

// Returns { ok: true, items } or { ok: false, reason } — never throws on malformed input.
export function open(envelope, pin) {
  const pre = precheck(envelope, pin)
  if (!pre.ok) return pre
  let salt
  try {
    salt = base64ToBytes(envelope.salt)
  } catch (error) {
    return { ok: false, reason: 'malformed' }
  }
  if (salt.length !== SALT_LEN) return { ok: false, reason: 'malformed' }
  return openWithMaster(envelope, deriveMaster(pin, salt, envelope.rounds))
}

// Same as open() but with an already derived master key (avoids a second KDF pass on unlock).
export function openWithMaster(envelope, master) {
  if (!envelope || typeof envelope !== 'object' || envelope.v !== VAULT_VERSION) {
    return { ok: false, reason: 'malformed' }
  }
  let iv, ct, mac
  try {
    iv = base64ToBytes(envelope.iv)
    ct = base64ToBytes(envelope.ct)
    mac = base64ToBytes(envelope.mac)
  } catch (error) {
    return { ok: false, reason: 'malformed' }
  }
  if (iv.length !== IV_LEN || ct.length === 0 || ct.length % 16 !== 0) {
    return { ok: false, reason: 'malformed' }
  }
  const keys = deriveKeys(master)
  const expected = hmacSha256(keys.macKey, macInput(envelope.salt, envelope.rounds, envelope.iv, envelope.ct))
  if (!constantTimeEqual(expected, mac)) return { ok: false, reason: 'auth' }
  try {
    const plain = utf8Decode(aes256CbcDecrypt(keys.encKey, iv, ct))
    const items = JSON.parse(plain)
    if (!Array.isArray(items)) return { ok: false, reason: 'corrupt' }
    return { ok: true, items: items }
  } catch (error) {
    return { ok: false, reason: 'corrupt' }
  }
}

export function hashId(input) {
  return bytesToHex(sha256(utf8Encode(input))).slice(0, 16)
}

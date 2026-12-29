#!/usr/bin/env node
// Vector tests for watch-app/src/common/scripts. Zero dependencies, runs on Node >= 18:
//   cd watch-app && node test/run.mjs
// The scripts use ESM without a "type": "module" package.json (the Vela toolchain expects CJS
// package metadata), so modules are copied into test/.tmp/ with their own package.json.

import fs from 'node:fs'
import path from 'node:path'
import crypto from 'node:crypto'
import { fileURLToPath, pathToFileURL } from 'node:url'

const here = path.dirname(fileURLToPath(import.meta.url))
const srcDir = path.join(here, '..', 'src', 'common', 'scripts')
const tmpDir = path.join(here, '.tmp')

fs.rmSync(tmpDir, { recursive: true, force: true })
fs.mkdirSync(tmpDir, { recursive: true })
fs.writeFileSync(path.join(tmpDir, 'package.json'), '{"type":"module"}\n')
for (const name of fs.readdirSync(srcDir)) {
  if (!name.endsWith('.js')) continue
  // Vela quick-app code uses extensionless relative imports; Node ESM requires the extension.
  // @system.storage is replaced by an in-memory mock so the storage layer can be tested too.
  const code = fs.readFileSync(path.join(srcDir, name), 'utf8')
    .replace(/(from\s+['"])(\.{1,2}\/[^'"]+?)(['"])/g, (m, a, spec, b) => a + (spec.endsWith('.js') ? spec : spec + '.js') + b)
    .replace(/from\s+['"]@system\.storage['"]/g, "from './mock_storage.js'")
  fs.writeFileSync(path.join(tmpDir, name), code)
}
fs.writeFileSync(path.join(tmpDir, 'mock_storage.js'), `
const data = {}
const meta = { maxValueLength: 0, failWrites: false, writes: 0 }
export default {
  get(opts) {
    const v = Object.prototype.hasOwnProperty.call(data, opts.key) ? data[opts.key] : opts.default
    setTimeout(() => { if (opts.success) opts.success(v == null ? '' : v) }, 0)
  },
  set(opts) {
    meta.writes++
    const value = String(opts.value)
    if (meta.failWrites || (meta.maxValueLength > 0 && value.length > meta.maxValueLength)) {
      setTimeout(() => { if (opts.fail) opts.fail('mock', 5) }, 0)
      return
    }
    if (value === '') delete data[opts.key]
    else data[opts.key] = value
    setTimeout(() => { if (opts.success) opts.success() }, 0)
  },
  __reset(maxLen) {
    for (const k of Object.keys(data)) delete data[k]
    meta.maxValueLength = maxLen || 0
    meta.failWrites = false
    meta.writes = 0
  },
  __dump() { return Object.assign({}, data) },
  __meta: meta
}
`)

const load = (name) => import(pathToFileURL(path.join(tmpDir, name)).href)
const sha = await load('sha.js')
const aes = await load('aes.js')
const bytes = await load('bytes.js')
const b32 = await load('base32.js')
const totp = await load('totp.js')
const vault = await load('vault.js')
const protocol = await load('protocol.js')
const state = await load('state.js')

const hex = (arr) => Buffer.from(arr).toString('hex')
const fromHex = (h) => [...Buffer.from(h, 'hex')]
const ascii = (s) => [...Buffer.from(s, 'latin1')]

let passed = 0
let failed = 0
function test(name, fn) {
  try {
    fn()
    passed++
    console.log('  ok  ' + name)
  } catch (error) {
    failed++
    console.error('FAIL  ' + name + '\n      ' + (error && error.stack ? error.stack.split('\n').slice(0, 3).join('\n      ') : error))
  }
}
function eq(actual, expected, msg) {
  const a = typeof actual === 'string' ? actual : JSON.stringify(actual)
  const b = typeof expected === 'string' ? expected : JSON.stringify(expected)
  if (a !== b) throw new Error((msg || 'mismatch') + ': got ' + a + ', want ' + b)
}
function ok(cond, msg) {
  if (!cond) throw new Error(msg || 'assertion failed')
}
const nodeHash = (alg, buf) => crypto.createHash(alg).update(buf).digest('hex')
const nodeHmac = (alg, key, buf) => crypto.createHmac(alg, key).update(buf).digest('hex')

console.log('sha1 / sha256 / sha512')

test('FIPS 180-4 "abc" vectors', () => {
  eq(hex(sha.sha1(ascii('abc'))), 'a9993e364706816aba3e25717850c26c9cd0d89d')
  eq(hex(sha.sha256(ascii('abc'))), 'ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad')
  eq(hex(sha.sha512(ascii('abc'))), 'ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f')
})

test('empty-message vectors', () => {
  eq(hex(sha.sha1([])), nodeHash('sha1', Buffer.alloc(0)))
  eq(hex(sha.sha256([])), nodeHash('sha256', Buffer.alloc(0)))
  eq(hex(sha.sha512([])), nodeHash('sha512', Buffer.alloc(0)))
})

test('cross-check vs node:crypto across block boundaries (sha1/sha256/sha512)', () => {
  for (const len of [0, 1, 3, 55, 56, 57, 63, 64, 65, 111, 112, 113, 127, 128, 129, 200, 257, 1000]) {
    const msg = [...Buffer.alloc(len).map((_, i) => (i * 37 + len) & 0xff)]
    const buf = Buffer.from(msg)
    eq(hex(sha.sha1(msg)), nodeHash('sha1', buf), 'sha1 len ' + len)
    eq(hex(sha.sha256(msg)), nodeHash('sha256', buf), 'sha256 len ' + len)
    eq(hex(sha.sha512(msg)), nodeHash('sha512', buf), 'sha512 len ' + len)
  }
})

test('HMAC RFC 4231 test case 2 (key "Jefe")', () => {
  const key = ascii('Jefe')
  const data = ascii('what do ya want for nothing?')
  eq(hex(sha.hmacSha256(key, data)), '5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843')
  eq(hex(sha.hmacSha512(key, data)), '164b7a7bfcf819e2e395fbe73b56e0a387bd64222e831fd610270cd7ea2505549758bf75c05a994a6d034f65f8f0e6fdcaeab1a34d4a6b4b636e070a38bce737')
  eq(hex(sha.hmacSha1(key, data)), nodeHmac('sha1', Buffer.from(key), Buffer.from(data)))
})

test('HMAC with key longer than block size (RFC 4231 case 6)', () => {
  const key = [...Buffer.alloc(131, 0xaa)]
  const data = ascii('Test Using Larger Than Block-Size Key - Hash Key First')
  eq(hex(sha.hmacSha256(key, data)), '60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54')
  eq(hex(sha.hmacSha512(key, data)), '80b24263c7c1a3ebb71493c1dd7be8b49b46d1f41b4aeec1121b013783f8f3526b56d037e05f2598bd0fd2215d6a1e5295e64f73f63f0aec8b915a985d786598')
})

console.log('base32')

test('RFC 4648 base32 decode', () => {
  eq(hex(b32.decodeBase32('MZXW6YTBOI======')), hex(ascii('foobar')))
  eq(hex(b32.decodeBase32('gezd gnbv-gy3t qojq gezd gnbv gy3t qojq')), hex(ascii('12345678901234567890')))
  eq(b32.isValidBase32('JBSWY3DPEHPK3PXP'), true)
  eq(b32.isValidBase32('short'), false)
  eq(b32.isValidBase32('0189ABCDEF0189ABCDEF'), false)
})

console.log('TOTP (RFC 6238 Appendix B)')

const RFC_SECRETS = {
  SHA1: ascii('12345678901234567890'),
  SHA256: ascii('12345678901234567890123456789012'),
  SHA512: ascii('1234567890123456789012345678901234567890123456789012345678901234')
}
const RFC_VECTORS = {
  // [unix seconds, sha1, sha256, sha512] (8 digits)
  59: ['94287082', '46119246', '90693936'],
  1111111109: ['07081804', '68084774', '25091201'],
  1111111111: ['14050471', '67062674', '99943326'],
  1234567890: ['89005924', '91819424', '93441116'],
  2000000000: ['69279037', '90698825', '38618901'],
  20000000000: ['65353130', '77737706', '47863826']
}

test('RFC 6238 vectors, SHA1 / SHA256 / SHA512, 8 digits', () => {
  for (const seconds of Object.keys(RFC_VECTORS).map(Number)) {
    const counter = Math.floor(seconds / 30)
    eq(totp.hotp(RFC_SECRETS.SHA1, counter, 'SHA1', 8), RFC_VECTORS[seconds][0], 'sha1 @' + seconds)
    eq(totp.hotp(RFC_SECRETS.SHA256, counter, 'SHA256', 8), RFC_VECTORS[seconds][1], 'sha256 @' + seconds)
    eq(totp.hotp(RFC_SECRETS.SHA512, counter, 'SHA512', 8), RFC_VECTORS[seconds][2], 'sha512 @' + seconds)
  }
})

test('generateTotp accepts a Base32 secret and 6 digits (GitHub-style)', () => {
  const secret = 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ'
  const state1 = totp.tokenState({ secret, algorithm: 'SHA1', digits: 6, period: 30 }, 59 * 1000)
  eq(state1.code, '287082')
  eq(state1.grouped, '287 082')
  eq(state1.remaining, 1)
  ok(state1.expiring === true)
})

test('tokenState countdown and grouping for 8 digits', () => {
  const item = { secret: 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ', algorithm: 'SHA1', digits: 8, period: 60 }
  const st = totp.tokenState(item, 61 * 1000)
  eq(st.code.length, 8)
  eq(st.grouped.length, 9)
  eq(st.remaining, 59)
  eq(st.expiring, false)
})

console.log('AES-256-CBC')

const NIST_KEY = fromHex('603deb1015ca71be2b73aef0857d77811f352c073b6108d72d9810a30914dff4')
const NIST_IV = fromHex('000102030405060708090a0b0c0d0e0f')
const NIST_PT = fromHex('6bc1bee22e409f96e93d7e117393172aae2d8a571e03ac9c9eb76fac45af8e51')

test('NIST SP 800-38A F.2.5 AES-256-CBC first two blocks', () => {
  // Our CBC adds a full PKCS#7 block when the input is block aligned, so compare the prefix.
  const out = hex(aes.aes256CbcEncrypt(NIST_KEY, NIST_IV, NIST_PT))
  eq(out.slice(0, 64), 'f58c4c04d6e5f1ba779eabfb5f7bfbd69cfc4e967edb808d679f777bc6702c7d')
  eq(hex(aes.aes256CbcDecrypt(NIST_KEY, NIST_IV, fromHex(out))), hex(NIST_PT))
})

test('cross-check vs node:crypto aes-256-cbc + PKCS#7 for various lengths', () => {
  for (const len of [0, 1, 15, 16, 17, 31, 32, 33, 255, 1000]) {
    const key = crypto.randomBytes(32)
    const iv = crypto.randomBytes(16)
    const pt = crypto.randomBytes(len)
    const cipher = crypto.createCipheriv('aes-256-cbc', key, iv)
    const ref = Buffer.concat([cipher.update(pt), cipher.final()])
    const mine = aes.aes256CbcEncrypt([...key], [...iv], [...pt])
    eq(hex(mine), ref.toString('hex'), 'encrypt len ' + len)
    eq(hex(aes.aes256CbcDecrypt([...key], [...iv], mine)), pt.toString('hex'), 'decrypt len ' + len)
  }
})

console.log('bytes')

test('utf8 / base64 round-trips', () => {
  for (const s of ['', 'hello', '中文测试', 'emoji 😀✓', 'a'.repeat(300)]) {
    const enc = bytes.utf8Encode(s)
    eq(hex(enc), Buffer.from(s, 'utf8').toString('hex'), 'utf8 ' + s.slice(0, 8))
    eq(bytes.utf8Decode(enc), s)
    eq(bytes.bytesToBase64(enc), Buffer.from(enc).toString('base64'))
    eq(hex(bytes.base64ToBytes(Buffer.from(enc).toString('base64'))), hex(enc))
  }
})

console.log('vault')

const SAMPLE_ITEMS = [
  { id: 'a1', issuer: 'GitHub', account: 'me@example.com', secret: 'JBSWY3DPEHPK3PXP', algorithm: 'SHA1', digits: 6, period: 30, category: '开发', pinned: true },
  { id: 'b2', issuer: '银行', account: '', secret: 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ', algorithm: 'SHA256', digits: 8, period: 60, category: '默认', pinned: false }
]

test('seal/open round-trip, envelope is opaque', () => {
  const env = vault.seal(SAMPLE_ITEMS, '123456', { salt: new Array(16).fill(1), iv: new Array(16).fill(2) })
  eq(Object.keys(env).sort(), ['ct', 'iv', 'mac', 'rounds', 'salt', 'v'])
  ok(JSON.stringify(env).indexOf('GitHub') < 0, 'plaintext leaked into envelope')
  const opened = vault.open(env, '123456')
  eq(opened.ok, true)
  eq(opened.items, SAMPLE_ITEMS)
})

test('wrong PIN and tampered ciphertext fail MAC', () => {
  const env = vault.seal(SAMPLE_ITEMS, '123456')
  eq(vault.open(env, '654321'), { ok: false, reason: 'auth' })
  const ct = [...bytes.base64ToBytes(env.ct)]
  ct[0] ^= 0x01
  const tampered = Object.assign({}, env, { ct: bytes.bytesToBase64(ct) })
  eq(vault.open(tampered, '123456'), { ok: false, reason: 'auth' })
  const tamperedMac = Object.assign({}, env, { mac: bytes.bytesToBase64([...bytes.base64ToBytes(env.mac).map((b, i) => (i === 0 ? b ^ 1 : b))]) })
  eq(vault.open(tamperedMac, '123456'), { ok: false, reason: 'auth' })
})

test('malformed envelopes and PIN validation', () => {
  eq(vault.open(null, '123456'), { ok: false, reason: 'malformed' })
  eq(vault.open({ v: 2 }, '123456'), { ok: false, reason: 'unsupported_version' })
  eq(vault.isValidPin('12345'), false)
  eq(vault.isValidPin('1234567890123'), false)
  eq(vault.isValidPin('12a456'), false)
  eq(vault.isValidPin('123456'), true)
  eq(vault.isValidPin('12345678'), true)
})

test('vault performance sanity: seal + open 30 items under 2s in Node', () => {
  const items = []
  for (let i = 0; i < 30; i++) items.push(Object.assign({}, SAMPLE_ITEMS[0], { id: 'id' + i }))
  const t0 = Date.now()
  const env = vault.seal(items, '12345678')
  const res = vault.open(env, '12345678')
  const ms = Date.now() - t0
  ok(res.ok && res.items.length === 30)
  ok(ms < 2000, 'took ' + ms + 'ms')
  console.log('      seal+open (30 items, KDF_ROUNDS rounds): ' + ms + 'ms in Node')
})

console.log('protocol')

const SYNC = {
  type: 'velaotp.sync',
  version: 1,
  sentAt: 1700000000000,
  mode: 'replace',
  items: [
    { issuer: 'GitHub', account: 'me@example.com', secret: 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ', algorithm: 'SHA1', digits: 6, period: 30, category: '开发', pinned: true },
    { issuer: 'Cloud', account: 'ops', secret: 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ', algorithm: 'sha256', digits: 8, period: 60, extra: 'ignored' },
    { issuer: 'Bad', secret: 'not-base32' },
    { issuer: 'BadAlg', secret: 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ', algorithm: 'MD5' },
    { issuer: 'BadDigits', secret: 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ', digits: 7 },
    { issuer: 'BadPeriod', secret: 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ', period: 5 }
  ]
}

test('parseMessage accepts JSON string and object; rejects garbage', () => {
  const parsed = protocol.parseMessage(JSON.stringify(SYNC))
  eq(parsed.type, 'sync')
  eq(parsed.mode, 'replace')
  eq(parsed.items.length, 6)
  eq(protocol.parseMessage('{oops'), { type: 'invalid', reason: 'bad_json' })
  eq(protocol.parseMessage('{"type":"other","version":1}'), { type: 'unknown' })
  eq(protocol.parseMessage('{"type":"velaotp.sync","version":2,"items":[]}'), { type: 'invalid', reason: 'unsupported_version' })
  eq(protocol.parseMessage('{"type":"velaotp.sync","version":1}'), { type: 'invalid', reason: 'missing_items' })
  eq(protocol.parseMessage({ type: 'velaotp.clear', version: 1, includePin: true }), { type: 'clear', sentAt: 0, includePin: true })
})

test('applySync normalizes, skips invalid items and dedupes by id', () => {
  const parsed = protocol.parseMessage(SYNC)
  const res = protocol.applySync([], parsed)
  eq(res.accepted, 2)
  eq(res.skipped, 4)
  eq(res.items[0], {
    id: protocol.computeId('GitHub', 'me@example.com', 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ'),
    issuer: 'GitHub', account: 'me@example.com', secret: 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ',
    algorithm: 'SHA1', digits: 6, period: 30, category: '开发', pinned: true
  })
  eq(res.items[1].algorithm, 'SHA256')
  eq(res.items[1].digits, 8)
  eq(res.items[1].period, 60)
  eq(res.items[1].category, '默认')
  eq(res.items[1].pinned, false)
  eq(res.items[1].secret.length % 8, 0)
  const again = protocol.applySync([], protocol.parseMessage(JSON.stringify({ type: 'velaotp.sync', version: 1, items: [SYNC.items[0], SYNC.items[0]] })))
  eq(again.items.length, 1)
})

test('replace vs merge semantics', () => {
  const first = protocol.applySync([], protocol.parseMessage(JSON.stringify({ type: 'velaotp.sync', version: 1, items: [SYNC.items[0], SYNC.items[1]] }))).items
  const merge = protocol.applySync(first, protocol.parseMessage(JSON.stringify({
    type: 'velaotp.sync', version: 1, mode: 'merge',
    items: [{ issuer: 'New', secret: 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ' }]
  })))
  eq(merge.items.length, 3)
  const replaced = protocol.applySync(first, protocol.parseMessage(JSON.stringify({
    type: 'velaotp.sync', version: 1, mode: 'replace',
    items: [{ issuer: 'Only', secret: 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ' }]
  })))
  eq(replaced.items.length, 1)
  eq(replaced.items[0].issuer, 'Only')
})

test('payload size and item count limits', () => {
  const big = { type: 'velaotp.sync', version: 1, items: [Object.assign({}, SYNC.items[0], { account: 'x'.repeat(200) }) ] }
  for (let i = 0; i < 60; i++) big.items.push(Object.assign({}, big.items[0], { account: 'y'.repeat(1000) + i }))
  eq(protocol.parseMessage(JSON.stringify(big)).reason, 'payload_too_large')
  const many = { type: 'velaotp.sync', version: 1, items: new Array(201).fill(SYNC.items[0]) }
  eq(protocol.parseMessage(JSON.stringify(many)).reason, 'too_many_items')
})

test('velaotp.query / velaotp.delete parsing', () => {
  const q = protocol.parseMessage(JSON.stringify({ type: 'velaotp.query', version: 1, requestId: 'req-1' }))
  eq(q.type, 'query')
  eq(q.requestId, 'req-1')
  eq(protocol.parseMessage(JSON.stringify({ type: 'velaotp.query', version: 2 })).reason, 'unsupported_version')

  const d = protocol.parseMessage(JSON.stringify({ type: 'velaotp.delete', version: 1, requestId: 'req-2', ids: ['a', 'b'] }))
  eq(d.type, 'delete')
  eq(d.ids, ['a', 'b'])
  eq(d.requestId, 'req-2')
  eq(protocol.parseMessage(JSON.stringify({ type: 'velaotp.delete', version: 1 })).reason, 'missing_items')
})

test('applyDelete removes matching ids and keeps the rest', () => {
  const items = [{ id: 'a' }, { id: 'b' }, { id: 'c' }]
  const res = protocol.applyDelete(items, ['b', 'zzz'])
  eq(res.removed, 1)
  eq(res.items.map(i => i.id), ['a', 'c'])
  eq(items.length, 3)
})

test('buildStateMessage: locked hides items, unlocked echoes requestId and items', () => {
  const items = [{ id: 'a', issuer: 'GitHub' }]
  const locked = protocol.buildStateMessage(items, { lastSyncCount: 1 }, 'req-9', true)
  eq(locked.type, 'velaotp.state')
  eq(locked.version, 1)
  eq(locked.locked, true)
  eq(locked.items, [])
  eq(locked.requestId, 'req-9')
  const open = protocol.buildStateMessage(items, { lastSyncCount: 1 }, 'req-9', false)
  eq(open.locked, false)
  eq(open.items.length, 1)
  eq(open.items[0].issuer, 'GitHub')
})

test('velaotp.query / velaotp.delete parsing', () => {
  const q = protocol.parseMessage(JSON.stringify({ type: 'velaotp.query', version: 1, requestId: 'req-1' }))
  eq(q.type, 'query')
  eq(q.requestId, 'req-1')
  eq(protocol.parseMessage(JSON.stringify({ type: 'velaotp.query', version: 2 })).reason, 'unsupported_version')

  const d = protocol.parseMessage(JSON.stringify({ type: 'velaotp.delete', version: 1, requestId: 'req-2', ids: ['a', 'b'] }))
  eq(d.type, 'delete')
  eq(d.ids, ['a', 'b'])
  eq(d.requestId, 'req-2')
  eq(protocol.parseMessage(JSON.stringify({ type: 'velaotp.delete', version: 1 })).reason, 'missing_items')
})

test('applyDelete removes matching ids and keeps the rest', () => {
  const items = [{ id: 'a' }, { id: 'b' }, { id: 'c' }]
  const res = protocol.applyDelete(items, ['b', 'zzz'])
  eq(res.removed, 1)
  eq(res.items.map(i => i.id), ['a', 'c'])
  eq(items.length, 3)
})

test('buildStateMessage: locked hides items, unlocked echoes requestId and items', () => {
  const items = [{ id: 'a', issuer: 'GitHub' }]
  const locked = protocol.buildStateMessage(items, { lastSyncCount: 1 }, 'req-9', true)
  eq(locked.type, 'velaotp.state')
  eq(locked.version, 1)
  eq(locked.locked, true)
  eq(locked.items, [])
  eq(locked.requestId, 'req-9')
  const open = protocol.buildStateMessage(items, { lastSyncCount: 1 }, 'req-9', false)
  eq(open.locked, false)
  eq(open.items.length, 1)
  eq(open.items[0].issuer, 'GitHub')
})

test('buildStateMessages: small state stays one frame, large state is chunked and reassembles', () => {
  const small = protocol.buildStateMessages([], {}, 'r1', true)
  eq(small.length, 1)
  const smallObj = JSON.parse(small[0])
  eq(smallObj.type, 'velaotp.state')
  eq(smallObj.locked, true)

  const items = Array.from({ length: 13 }, (_, i) => ({
    id: 'id' + i,
    issuer: '服务' + i,
    account: 'user' + i + '@example.com',
    secret: 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ',
    algorithm: 'SHA1', digits: 6, period: 30, category: '工作', pinned: i === 0
  }))
  const frames = protocol.buildStateMessages(items, { lastSyncAt: 1, lastSyncCount: 13, lastSyncError: '' }, 'req-7', false)
  ok(frames.length > 1, 'expected chunking, got ' + frames.length)
  let joined = ''
  for (let i = 0; i < frames.length; i++) {
    const f = JSON.parse(frames[i])
    eq(f.type, 'velaotp.state.chunk')
    eq(f.requestId, 'req-7')
    eq(f.index, i)
    eq(f.total, frames.length)
    joined += f.data
    ok(frames[i].length < 900, 'frame too long: ' + frames[i].length)
  }
  const state = JSON.parse(joined)
  eq(state.items.length, 13)
  eq(state.items[12].issuer, '服务12')
  eq(state.items[0].pinned, true)
  eq(state.requestId, 'req-7')
})

console.log('state')

test('buildSections: pinned, recent, category groups without duplicates', () => {
  const items = [
    { id: '1', issuer: 'Zeta', category: '工作', pinned: false },
    { id: '2', issuer: 'Alpha', category: '工作', pinned: true },
    { id: '3', issuer: 'Beta', category: '个人', pinned: false },
    { id: '4', issuer: 'Gamma', category: '工作', pinned: false },
    { id: '5', issuer: 'Delta', category: '个人', pinned: false }
  ]
  const sec = state.buildSections(items, ['4', '2', '1', '9'])
  eq(sec.pinned.map(i => i.id), ['2'])
  eq(sec.recent.map(i => i.id), ['4', '1'])
  // 工作: 1 (Zeta) and 4 (Gamma) are already in recent; pinned 2 excluded -> no 工作 group left
  eq(sec.groups.map(g => g.category), ['个人'])
  eq(sec.groups[0].items.map(i => i.id), ['3', '5'])
  const all = state.buildSections(items, [])
  eq(all.pinned.map(i => i.id), ['2'])
  eq(all.recent.length, 0)
  eq(all.groups.map(g => g.category), ['工作', '个人'])
  eq(all.groups[0].items.map(i => i.id), ['4', '1'])
  eq(all.groups[1].items.map(i => i.id), ['3', '5'])
})

test('pushRecent / pruneRecent', () => {
  eq(state.pushRecent(['a', 'b', 'c'], 'b'), ['b', 'a', 'c'])
  eq(state.pushRecent(['a', 'b', 'c', 'd', 'e'], 'f'), ['f', 'a', 'b', 'c', 'd'])
  eq(state.pruneRecent(['a', 'x', 'b'], [{ id: 'a' }, { id: 'b' }]), ['a', 'b'])
})

test('cachedTokenState reuses the code within a time step and invalidates on rollover or entry change', () => {
  const cache = {}
  const item = { id: 'a', issuer: 'GitHub', account: 'u', secret: 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ', algorithm: 'SHA1', digits: 6, period: 30 }
  const t0 = 30_000
  const first = totp.cachedTokenState(cache, item, t0)
  eq(first.code, totp.tokenState(item, t0).code)
  ok(cache.a && cache.a.step === 1, 'cached at step 1')
  // 5 seconds later: same step, same cached object, countdown moved
  const cachedBefore = cache.a
  const later = totp.cachedTokenState(cache, item, t0 + 5_000)
  ok(cache.a === cachedBefore, 'cache object reused within the step')
  eq(later.grouped, first.grouped)
  eq(later.remaining, 25)
  eq(later.expiring, false)
  // next step recomputes
  const next = totp.cachedTokenState(cache, item, t0 + 30_000)
  ok(cache.a !== cachedBefore && cache.a.step === 2, 'cache replaced on rollover')
  eq(next.code, totp.tokenState(item, t0 + 30_000).code)
  // editing the entry (different secret) invalidates even inside the same step
  const edited = Object.assign({}, item, { secret: 'JBSWY3DPEHPK3PXP3HI7K4QN6FZ5C2TA' })
  const changed = totp.cachedTokenState(cache, edited, t0 + 30_000)
  eq(changed.code, totp.tokenState(edited, t0 + 30_000).code)
  ok(changed.code !== next.code)
  // entries are cached independently
  const multi = {}
  for (const id of ['x', 'y', 'z']) totp.cachedTokenState(multi, Object.assign({}, item, { id }), t0)
  eq(Object.keys(multi).sort(), ['x', 'y', 'z'])
})

console.log('storage layer')

const storageMock = (await load('mock_storage.js')).default
const store = await load('store.js')
const session = await load('session.js')

const cb1 = (invoke) => new Promise((resolve) => invoke((...args) => resolve(args)))
async function testAsync(name, fn) {
  try {
    await fn()
    passed++
    console.log('  ok  ' + name)
  } catch (error) {
    failed++
    console.error('FAIL  ' + name + '\n      ' + (error && error.stack ? error.stack.split('\n').slice(0, 4).join('\n      ') : error))
  }
}
const item = (i) => ({
  id: 'id' + i,
  issuer: 'Service ' + i,
  account: 'user' + i + '@example.com',
  secret: 'GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ',
  algorithm: 'SHA1', digits: 6, period: 30, category: '默认', pinned: false
})

// Simulates the Redmi Watch 6 failure: a single storage value longer than 4096 chars is rejected.
await testAsync('vault larger than one storage value is chunked and can be unlocked again', async () => {
  storageMock.__reset(4096)
  const created = (await cb1((cb) => store.createVault('123456', cb)))[0]
  eq(created.ok, true)
  const items = Array.from({ length: 40 }, (_, i) => item(i))
  const saved = (await cb1((cb) => store.updateItems(items, cb)))[0]
  eq(saved, true)
  const dump = storageMock.__dump()
  ok(dump.vo_vault_n === '6' || parseInt(dump.vo_vault_n, 10) >= 4, 'chunk count published: ' + dump.vo_vault_n)
  ok(!('vo_vault' in dump), 'legacy single key cleared after chunked write')
  for (const [k, v] of Object.entries(dump)) {
    if (/^vo_vault_\d+$/.test(k)) ok(v.length <= 1500, k + ' chunk too long: ' + v.length)
  }
  session.lock()
  const unlocked = (await cb1((cb) => store.unlock('123456', cb)))[0]
  eq(unlocked.ok, true)
  eq(unlocked.items.length, 40)
  eq(unlocked.items[39].issuer, 'Service 39')
})

await testAsync('legacy single-key vault written by 0.1.0 still unlocks', async () => {
  storageMock.__reset(0)
  const legacy = vault.seal([item(1), item(2)], '123456')
  const mock = storageMock.__dump()
  void mock
  // seed via a direct set on the mock (no chunk manifest present)
  await new Promise((resolve) => storageMock.set({ key: 'vo_vault', value: JSON.stringify(legacy), success: resolve }))
  session.lock()
  const unlocked = (await cb1((cb) => store.unlock('123456', cb)))[0]
  eq(unlocked.ok, true)
  eq(unlocked.items.length, 2)
})

await testAsync('failed chunk write keeps the previous vault and reports the platform code', async () => {
  storageMock.__reset(4096)
  await cb1((cb) => store.createVault('123456', cb))
  const first = Array.from({ length: 30 }, (_, i) => item(i))
  eq((await cb1((cb) => store.updateItems(first, cb)))[0], true)

  storageMock.__meta.failWrites = true
  const second = [item(99)]
  const failed = (await cb1((cb) => store.updateItems(second, cb)))
  eq(failed[0], false)
  eq(failed[1], 5)

  storageMock.__meta.failWrites = false
  session.lock()
  const unlocked = (await cb1((cb) => store.unlock('123456', cb)))[0]
  eq(unlocked.ok, true)
  eq(unlocked.items.length, 30)
  eq(unlocked.items[0].issuer, 'Service 0')
})

await testAsync('shrinking the vault drops stale chunks', async () => {
  storageMock.__reset(4096)
  await cb1((cb) => store.createVault('123456', cb))
  await cb1((cb) => store.updateItems(Array.from({ length: 40 }, (_, i) => item(i)), cb))
  const before = Object.keys(storageMock.__dump()).filter((k) => /^vo_vault_\d+$/.test(k)).length
  ok(before >= 4, 'expected multiple chunks before shrink, got ' + before)
  eq((await cb1((cb) => store.updateItems([item(1)], cb)))[0], true)
  const dump = storageMock.__dump()
  eq(dump.vo_vault_n, '1')
  const after = Object.keys(dump).filter((k) => /^vo_vault_\d+$/.test(k))
  eq(after, ['vo_vault_0'])
  session.lock()
  const unlocked = (await cb1((cb) => store.unlock('123456', cb)))[0]
  eq(unlocked.ok, true)
  eq(unlocked.items.length, 1)
})

console.log('\n' + passed + ' passed, ' + failed + ' failed')
if (failed > 0) process.exit(1)

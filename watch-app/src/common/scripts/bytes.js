// UTF-8, Base64, hex helpers — pure JS, byte arrays are plain arrays of 0..255.

export function utf8Encode(text) {
  const out = []
  const str = String(text)
  for (let i = 0; i < str.length; i++) {
    let code = str.charCodeAt(i)
    if (code >= 0xd800 && code <= 0xdbff && i + 1 < str.length) {
      const next = str.charCodeAt(i + 1)
      if (next >= 0xdc00 && next <= 0xdfff) {
        code = 0x10000 + ((code - 0xd800) << 10) + (next - 0xdc00)
        i++
      }
    }
    if (code < 0x80) {
      out.push(code)
    } else if (code < 0x800) {
      out.push(0xc0 | (code >> 6), 0x80 | (code & 0x3f))
    } else if (code < 0x10000) {
      out.push(0xe0 | (code >> 12), 0x80 | ((code >> 6) & 0x3f), 0x80 | (code & 0x3f))
    } else {
      out.push(
        0xf0 | (code >> 18),
        0x80 | ((code >> 12) & 0x3f),
        0x80 | ((code >> 6) & 0x3f),
        0x80 | (code & 0x3f)
      )
    }
  }
  return out
}

export function utf8Decode(bytes) {
  let out = ''
  let i = 0
  while (i < bytes.length) {
    const b0 = bytes[i++]
    let code
    if (b0 < 0x80) {
      code = b0
    } else if ((b0 & 0xe0) === 0xc0) {
      code = ((b0 & 0x1f) << 6) | (bytes[i++] & 0x3f)
    } else if ((b0 & 0xf0) === 0xe0) {
      code = ((b0 & 0x0f) << 12) | ((bytes[i++] & 0x3f) << 6) | (bytes[i++] & 0x3f)
    } else {
      code = ((b0 & 0x07) << 18) | ((bytes[i++] & 0x3f) << 12) | ((bytes[i++] & 0x3f) << 6) | (bytes[i++] & 0x3f)
    }
    if (code > 0xffff) {
      code -= 0x10000
      out += String.fromCharCode(0xd800 + (code >> 10), 0xdc00 + (code & 0x3ff))
    } else {
      out += String.fromCharCode(code)
    }
  }
  return out
}

const B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'

export function bytesToBase64(bytes) {
  const parts = []
  const len = bytes.length
  for (let i = 0; i < len; i += 3) {
    const b0 = bytes[i] & 0xff
    const b1 = i + 1 < len ? bytes[i + 1] & 0xff : 0
    const b2 = i + 2 < len ? bytes[i + 2] & 0xff : 0
    parts.push(
      B64[b0 >> 2] +
      B64[((b0 & 0x03) << 4) | (b1 >> 4)] +
      (i + 1 < len ? B64[((b1 & 0x0f) << 2) | (b2 >> 6)] : '=') +
      (i + 2 < len ? B64[b2 & 0x3f] : '=')
    )
  }
  return parts.join('')
}

const B64_LOOKUP = (function () {
  const t = {}
  for (let i = 0; i < B64.length; i++) t[B64[i]] = i
  return t
})()

export function base64ToBytes(text) {
  const clean = String(text).replace(/[\s=]/g, '')
  const out = []
  let buffer = 0
  let bits = 0
  for (let i = 0; i < clean.length; i++) {
    const idx = B64_LOOKUP[clean[i]]
    if (idx == null) throw new Error('invalid base64')
    buffer = (buffer << 6) | idx
    bits += 6
    if (bits >= 8) {
      bits -= 8
      out.push((buffer >> bits) & 0xff)
    }
  }
  return out
}

export function bytesToHex(bytes) {
  let out = ''
  for (let i = 0; i < bytes.length; i++) {
    const h = bytes[i].toString(16)
    out += h.length === 1 ? '0' + h : h
  }
  return out
}

export function concatBytes(a, b) {
  const out = a.slice()
  for (let i = 0; i < b.length; i++) out.push(b[i])
  return out
}

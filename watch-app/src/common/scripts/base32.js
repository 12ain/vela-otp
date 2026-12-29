// RFC 4648 Base32 decoding for TOTP secrets. Tolerates spaces, '-', '=' and lowercase.

const ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'

export function normalizeBase32(input) {
  return String(input == null ? '' : input)
    .toUpperCase()
    .replace(/[\s=_\-]/g, '')
}

export function isValidBase32(input) {
  const clean = normalizeBase32(input)
  if (clean.length < 16 || clean.length > 128) return false
  for (let i = 0; i < clean.length; i++) {
    if (ALPHABET.indexOf(clean[i]) < 0) return false
  }
  return true
}

export function decodeBase32(input) {
  const clean = normalizeBase32(input)
  const bytes = []
  let acc = 0
  let accBits = 0
  for (let i = 0; i < clean.length; i++) {
    const idx = ALPHABET.indexOf(clean[i])
    if (idx < 0) throw new Error('invalid base32 character')
    acc = ((acc << 5) | idx) & 0xfff
    accBits += 5
    if (accBits >= 8) {
      accBits -= 8
      bytes.push((acc >> accBits) & 0xff)
    }
  }
  return bytes
}

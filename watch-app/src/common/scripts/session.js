// In-memory session shared by all pages of one quick-app run.
// Holds decrypted items and the derived master key only while unlocked; never persisted.

export const LOCK_TIMEOUT_MS = 60000

let state = {
  items: null,
  master: null,
  salt: null,
  rounds: 0,
  lastActiveAt: 0,
  selectedId: '',
  pinChangeRequested: false,
  notice: ''
}

export function isUnlocked() {
  return state.items !== null
}

export function start(items, master, salt, rounds) {
  state.items = items || []
  state.master = master
  state.salt = salt
  state.rounds = rounds
  state.lastActiveAt = Date.now()
}

export function getItems() {
  return state.items || []
}

export function setItems(items) {
  state.items = items || []
  state.lastActiveAt = Date.now()
}

export function getMaster() {
  return state.master
}

export function getSalt() {
  return state.salt
}

export function getRounds() {
  return state.rounds
}

export function touch() {
  state.lastActiveAt = Date.now()
}

// Returns true when the session was expired and has just been locked.
export function lockIfExpired(now) {
  if (!isUnlocked()) return false
  const ts = now || Date.now()
  if (ts - state.lastActiveAt > LOCK_TIMEOUT_MS) {
    lock()
    return true
  }
  state.lastActiveAt = ts
  return false
}

export function lock() {
  state.items = null
  state.master = null
  state.salt = null
  state.rounds = 0
  state.lastActiveAt = 0
  state.selectedId = ''
}

export function getSelectedId() {
  return state.selectedId
}

export function setSelectedId(id) {
  state.selectedId = id
}

export function requestPinChange() {
  state.pinChangeRequested = true
}

export function consumePinChange() {
  const flag = state.pinChangeRequested
  state.pinChangeRequested = false
  return flag
}

export function setNotice(message) {
  state.notice = message
}

export function popNotice() {
  const message = state.notice
  state.notice = ''
  return message
}

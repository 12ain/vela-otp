// Font size preference for the watch app.
// Vela JS apps do not expose the system font scale (device.getInfo() has no fontScale field and the
// Vela manifest has no textSizeAdjust), so sizes are user-adjustable inside the app instead.
// Every page loads the chosen level in onShow and scales its font sizes through local `fs` values.

import storage from '@system.storage'

export const FONT_KEY = 'vo_font_size'
export const DEFAULT_FONT_ID = 'big'

export const FONT_LEVELS = [
  { id: 'std', label: '标准', scale: 1.0 },
  { id: 'big', label: '大', scale: 1.18 },
  { id: 'xl', label: '超大', scale: 1.36 }
]

export function scaleFor(id) {
  for (let i = 0; i < FONT_LEVELS.length; i++) {
    if (FONT_LEVELS[i].id === id) return FONT_LEVELS[i].scale
  }
  return 1.18
}

export function getFontId(cb) {
  storage.get({
    key: FONT_KEY,
    default: DEFAULT_FONT_ID,
    success: function (value) {
      cb(value || DEFAULT_FONT_ID)
    },
    fail: function () {
      cb(DEFAULT_FONT_ID)
    }
  })
}

export function setFontId(id, cb) {
  storage.set({
    key: FONT_KEY,
    value: id,
    success: function () {
      if (cb) cb(true)
    },
    fail: function () {
      if (cb) cb(false)
    }
  })
}

export function px(base, scale) {
  return Math.round(base * (scale || 1.18))
}

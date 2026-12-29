// Presentation helpers: sections (pinned / recent / grouped by category) and recency.
// Pure functions, unit-tested.

export const MAX_RECENT = 5
export const VISIBLE_RECENT = 3

export function pushRecent(recentIds, id) {
  const next = [id]
  const list = recentIds || []
  for (let i = 0; i < list.length && next.length < MAX_RECENT; i++) {
    if (list[i] !== id) next.push(list[i])
  }
  return next
}

// Drops recents that no longer exist in the vault.
export function pruneRecent(recentIds, items) {
  const alive = {}
  for (let i = 0; i < items.length; i++) alive[items[i].id] = true
  const out = []
  const list = recentIds || []
  for (let i = 0; i < list.length; i++) {
    if (alive[list[i]]) out.push(list[i])
  }
  return out
}

function byIssuer(a, b) {
  const x = String(a.issuer || '').toLowerCase()
  const y = String(b.issuer || '').toLowerCase()
  if (x < y) return -1
  if (x > y) return 1
  return 0
}

// Returns { pinned: [item], recent: [item], groups: [{ category, items: [item] }] }
// `recentIds` is ordered most-recent-first; pinned items are not repeated in recent/groups.
export function buildSections(items, recentIds) {
  const list = items || []
  const pinned = []
  const pinnedIds = {}
  const others = []
  for (let i = 0; i < list.length; i++) {
    if (list[i].pinned) {
      pinned.push(list[i])
      pinnedIds[list[i].id] = true
    } else {
      others.push(list[i])
    }
  }
  pinned.sort(byIssuer)

  const byId = {}
  for (let i = 0; i < others.length; i++) byId[others[i].id] = others[i]

  const recent = []
  const recentIdsUsed = {}
  const recentList = recentIds || []
  for (let i = 0; i < recentList.length && recent.length < VISIBLE_RECENT; i++) {
    const item = byId[recentList[i]]
    if (item && !pinnedIds[item.id]) {
      recent.push(item)
      recentIdsUsed[item.id] = true
    }
  }

  const groups = []
  const groupIndex = {}
  for (let i = 0; i < others.length; i++) {
    const item = others[i]
    if (recentIdsUsed[item.id]) continue
    const category = item.category || '默认'
    if (groupIndex[category] == null) {
      groupIndex[category] = groups.length
      groups.push({ category: category, items: [] })
    }
    groups[groupIndex[category]].items.push(item)
  }
  for (let i = 0; i < groups.length; i++) groups[i].items.sort(byIssuer)

  return { pinned: pinned, recent: recent, groups: groups }
}

export function findItem(items, id) {
  for (let i = 0; i < (items || []).length; i++) {
    if (items[i].id === id) return items[i]
  }
  return null
}

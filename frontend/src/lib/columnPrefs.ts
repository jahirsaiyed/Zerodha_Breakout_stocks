/**
 * Reads a visible-keys list from localStorage, falling back to defaults when the value is
 * missing, unreadable, or malformed. A stored value that parses to a recognized (even empty)
 * array of keys is trusted as-is — including "the user hid everything" — rather than being
 * treated as equivalent to no stored value at all.
 */
export function loadVisibleKeys<T extends string>(storageKey: string, allKeys: readonly T[], defaults: readonly T[]): T[] {
  try {
    const raw = localStorage.getItem(storageKey)
    if (!raw) return [...defaults]
    const parsed: unknown = JSON.parse(raw)
    if (!Array.isArray(parsed)) return [...defaults]
    // A stored empty array is a deliberate "hide everything" choice — trust it.
    // A non-empty stored array that filters down to zero valid keys is stale/corrupted
    // (e.g. an old app version's keys), not user intent — fall back to defaults instead.
    if (parsed.length === 0) return []
    const valid = parsed.filter((k): k is T => typeof k === 'string' && (allKeys as readonly string[]).includes(k))
    return valid.length > 0 ? [...new Set(valid)] : [...defaults]
  } catch {
    return [...defaults]
  }
}

export function saveVisibleKeys(storageKey: string, keys: readonly string[]): void {
  try {
    localStorage.setItem(storageKey, JSON.stringify(keys))
  } catch {
    // localStorage unavailable (private browsing, quota, etc.) — preference just won't persist
  }
}

/**
 * Reads a full column order (every key, none hidden) from localStorage. Unknown and duplicate
 * keys are dropped. When columns were added after the order was saved, the saved order is kept
 * and each new column is slotted in after the column that precedes it in `defaults` (or first,
 * if it leads the defaults), so adding a column never wipes a user's arrangement. Nothing
 * recognisable saved → defaults. A reorder-only list has no "hide everything" concept.
 */
export function loadColumnOrder<T extends string>(storageKey: string, allKeys: readonly T[], defaults: readonly T[]): T[] {
  try {
    const raw = localStorage.getItem(storageKey)
    if (!raw) return [...defaults]
    const parsed: unknown = JSON.parse(raw)
    if (!Array.isArray(parsed)) return [...defaults]
    const valid = parsed.filter((k): k is T => typeof k === 'string' && (allKeys as readonly string[]).includes(k))
    const order = [...new Set(valid)]
    if (order.length === 0) return [...defaults]
    defaults.forEach((key, i) => {
      if (order.includes(key)) return
      const before = i === 0 ? -1 : order.indexOf(defaults[i - 1])
      order.splice(before + 1, 0, key)
    })
    return order
  } catch {
    return [...defaults]
  }
}

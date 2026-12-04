import { describe, it, expect, beforeEach } from 'vitest'
import { loadColumnOrder } from '../lib/columnPrefs'

const KEY = 'test.columns'
const ALL = ['a', 'b', 'c', 'd'] as const

beforeEach(() => localStorage.clear())

describe('loadColumnOrder', () => {
  it('returns defaults when nothing is saved or the value is unreadable', () => {
    expect(loadColumnOrder(KEY, ALL, ALL)).toEqual(['a', 'b', 'c', 'd'])
    localStorage.setItem(KEY, 'not json')
    expect(loadColumnOrder(KEY, ALL, ALL)).toEqual(['a', 'b', 'c', 'd'])
  })

  it('restores a complete saved order', () => {
    localStorage.setItem(KEY, JSON.stringify(['d', 'c', 'b', 'a']))
    expect(loadColumnOrder(KEY, ALL, ALL)).toEqual(['d', 'c', 'b', 'a'])
  })

  it('keeps a saved order when a column is added later, slotting the new one after its default neighbour', () => {
    // Saved before 'c' existed; user had moved 'd' to the front.
    localStorage.setItem(KEY, JSON.stringify(['d', 'a', 'b']))
    expect(loadColumnOrder(KEY, ALL, ALL)).toEqual(['d', 'a', 'b', 'c'])
  })

  it('puts a new first-in-defaults column at the front', () => {
    localStorage.setItem(KEY, JSON.stringify(['c', 'b', 'd']))
    expect(loadColumnOrder(KEY, ALL, ALL)).toEqual(['a', 'c', 'b', 'd'])
  })

  it('drops unknown and duplicate keys from a saved order', () => {
    localStorage.setItem(KEY, JSON.stringify(['b', 'zzz', 'b', 'a', 'c', 'd']))
    expect(loadColumnOrder(KEY, ALL, ALL)).toEqual(['b', 'a', 'c', 'd'])
  })

  it('falls back to defaults when no saved key is still known', () => {
    localStorage.setItem(KEY, JSON.stringify(['old1', 'old2']))
    expect(loadColumnOrder(KEY, ALL, ALL)).toEqual(['a', 'b', 'c', 'd'])
  })
})

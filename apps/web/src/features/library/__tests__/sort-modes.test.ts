import { describe, expect, it } from 'vitest'

import { nextSidebarSort, sortSidebarItems, type SidebarSortableItem } from '../sort-modes'

function item(name: string, bookCount: number, createdAt: number, updatedAt: number, pinned = false): SidebarSortableItem {
  return { name, bookCount, createdAt, updatedAt, pinned }
}

describe('nextSidebarSort', () => {

  it('never stores a direction for manual, from any state', () => {
    expect(nextSidebarSort({ mode: 'name', dir: 'desc' }, 'manual')).toEqual({ mode: 'manual' })
    expect(nextSidebarSort(undefined, 'manual')).toEqual({ mode: 'manual' })
  })
})

describe('sortSidebarItems', () => {
  const items = [
    item('B shelf', 3, 300, 500),
    item('a shelf', 10, 100, 300),
    item('C shelf', 3, 200, 400),
  ]

  it('returns the exact array (manual rank) for manual and undefined', () => {
    expect(sortSidebarItems(items, undefined)).toBe(items)
    expect(sortSidebarItems(items, { mode: 'manual' })).toBe(items)
  })

  it('sorts by bookCount, ties keep manual order (stable)', () => {
    const desc = sortSidebarItems(items, { mode: 'bookCount' })
    expect(desc.map((i) => i.name)).toEqual(['a shelf', 'B shelf', 'C shelf'])
    const asc = sortSidebarItems(items, { mode: 'bookCount', dir: 'asc' })
    // B/C tie at 3: original relative order preserved by Array#sort stability
    expect(asc.map((i) => i.name)).toEqual(['B shelf', 'C shelf', 'a shelf'])
  })

  it('leads pinned items in every mode, ordered by the same rules within each group', () => {
    const withPins = [
      item('B shelf', 3, 300, 500),
      item('a shelf', 10, 100, 300, true),
      item('C shelf', 3, 200, 400, true),
    ]
    // manual: pinned group first, server order within groups
    expect(sortSidebarItems(withPins, undefined).map((i) => i.name)).toEqual(['a shelf', 'C shelf', 'B shelf'])
    // name desc applies inside both groups
    expect(sortSidebarItems(withPins, { mode: 'name', dir: 'desc' }).map((i) => i.name)).toEqual(['C shelf', 'a shelf', 'B shelf'])
    // no pins at all → plain mode sorting unchanged, manual still identity
    expect(sortSidebarItems(items, { mode: 'name' }).map((i) => i.name)).toEqual(['a shelf', 'B shelf', 'C shelf'])
    expect(sortSidebarItems(items, undefined)).toBe(items)
  })
})

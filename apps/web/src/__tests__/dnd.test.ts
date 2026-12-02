import { describe, expect, it } from 'vitest'

import type { ShelfListItem } from '@bookdock/shared'

import { applyShelfOrder } from '../features/library/dnd'

function shelf(id: string, name: string): ShelfListItem {
  return { id, userId: 'u1', name, sortOrder: 0, createdAt: 0, updatedAt: 0, pinned: false, bookCount: 0 }
}

describe('dnd helpers', () => {

  it('reorders the base list by the override', () => {
    const base = [shelf('a', 'A'), shelf('b', 'B'), shelf('c', 'C')]
    expect(applyShelfOrder(base, ['c', 'a', 'b']).map((s) => s.id)).toEqual(['c', 'a', 'b'])
  })

  it('falls back to the base list when the override does not cover every shelf', () => {
    const base = [shelf('a', 'A'), shelf('b', 'B')]
    // A shelf created elsewhere refetched into the base but not the override.
    expect(applyShelfOrder([...base, shelf('c', 'C')], ['b', 'a']).map((s) => s.id)).toEqual(['a', 'b', 'c'])
  })
})

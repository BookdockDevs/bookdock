import { describe, expect, it } from 'vitest'

import { emptyClientOrganization } from '../../../../packages/shared/src/client-reading'

import { matchingIDs, project, reorderDeviceDirectory, updateDeviceValue } from './native-catalog'

describe('native catalog membership', () => {
  it('combines shared-library category and tag filters using canonical paths', () => {
    const rows = [
      { id: 'tagged-child', membership: { categoryPath: ['Fiction', 'Adventure'], tags: ['Favorites'] } },
      { id: 'untagged-child', membership: { categoryPath: ['Fiction', 'Adventure'], tags: [] } },
      { id: 'tagged-root', membership: { categoryPath: ['Fiction'], tags: ['Favorites'] } },
      { id: 'tagged-other', membership: { categoryPath: ['History', 'Adventure'], tags: ['Favorites'] } },
      { id: 'uncategorized', membership: { tags: ['Favorites'] } },
    ]
    expect(matchingIDs(rows, { categoryPath: ['Fiction'] })).toEqual(['tagged-child', 'untagged-child', 'tagged-root'])
    expect(matchingIDs(rows, { categoryPath: ['Fiction'], tag: 'Favorites', directCategory: true })).toEqual(['tagged-root'])
    expect(matchingIDs(rows, { categoryPath: ['Fiction', 'Adventure'], tag: 'Favorites', directCategory: true })).toEqual(['tagged-child'])
    expect(matchingIDs(rows, { categoryPath: [], tag: 'Favorites', directCategory: true })).toEqual(['uncategorized'])
  })
})

describe('native directory management', () => {
  it('moves a category branch with its preferences and retains them after clearing', () => {
    const snapshot = {
      organization: emptyClientOrganization(),
      membership: {
        first: { categoryPath: ['Fiction', 'Adventure'], tags: ['Favorite'] },
        second: { categoryPath: ['Fiction'], tags: [] },
        other: { categoryPath: ['History', 'Adventure'], tags: [] },
      },
    }
    updateDeviceValue(snapshot, 'category', ['Fiction', 'Adventure'], { pinned: true }, 1)
    updateDeviceValue(snapshot, 'category', ['Fiction'], { name: 'Stories' }, 2)
    expect(snapshot.membership.first.categoryPath).toEqual(['Stories', 'Adventure'])
    expect(snapshot.membership.second.categoryPath).toEqual(['Stories'])
    expect(snapshot.membership.other.categoryPath).toEqual(['History', 'Adventure'])
    expect(snapshot.organization.valueState).toMatchObject([{ value: '["Stories","Adventure"]', pinned: true }])

    updateDeviceValue(snapshot, 'category', ['Stories', 'Adventure'], { name: 'Adventure', parentPath: null }, 3)
    expect(snapshot.membership.first.categoryPath).toEqual(['Adventure'])
    updateDeviceValue(snapshot, 'category', ['Adventure'], { clear: true }, 4)
    expect(snapshot.membership.first).toEqual({ categoryPath: null, tags: ['Favorite'] })
    expect(snapshot.organization.valueState).toMatchObject([{ value: '["Adventure"]', pinned: true }])
    expect(snapshot.organization.version).toBe(4)
  })

  it('rejects collisions and a third category level without rewriting memberships', () => {
    const snapshot = {
      organization: emptyClientOrganization(),
      membership: {
        first: { categoryPath: ['Fiction', 'Adventure'], tags: ['Favorite'] },
        other: { categoryPath: ['History'], tags: ['Read'] },
      },
    }
    const original = structuredClone(snapshot)
    expect(updateDeviceValue(snapshot, 'category', ['Fiction'], { name: 'History' }, 1)).toEqual({ conflict: true })
    expect(updateDeviceValue(snapshot, 'tag', 'Favorite', { name: 'Read' }, 1)).toEqual({ conflict: true })
    expect(() => updateDeviceValue(snapshot, 'category', ['Fiction'], { parentPath: ['History'] }, 1)).toThrow()
    expect(snapshot).toEqual(original)
  })

  it('restores a hidden tag and applies saved orders to shelves, categories and tags', () => {
    const snapshot = {
      organization: {
        ...emptyClientOrganization(),
        shelves: ['desk', 'nightstand'].map((id, sortOrder) => ({
          id, name: id, sortOrder, pinned: false, hidden: false, createdAt: 0, updatedAt: 0,
        })),
      },
      membership: {
        first: { shelfId: 'desk', categoryPath: ['Fiction'], tags: ['Favorite'] },
        second: { shelfId: 'nightstand', categoryPath: ['History'], tags: ['Read'] },
      },
    }
    const rows = Object.entries(snapshot.membership).map(([id, membership]) => ({ id, membership }))
    updateDeviceValue(snapshot, 'tag', 'Favorite', { hidden: true }, 1)
    expect(project(snapshot.organization, rows).visibleIDs).toEqual(['second'])
    expect(project(snapshot.organization, rows, true).tags.find((tag) => tag.name === 'Favorite')?.hidden).toBe(true)
    updateDeviceValue(snapshot, 'tag', 'Favorite', { hidden: false }, 2)
    reorderDeviceDirectory(snapshot.organization, 'shelf', ['nightstand', 'desk'], 3)
    reorderDeviceDirectory(snapshot.organization, 'category', ['["History"]', '["Fiction"]'], 3)
    reorderDeviceDirectory(snapshot.organization, 'tag', ['Read', 'Favorite'], 3)
    const visible = project(snapshot.organization, rows)
    expect(visible.visibleIDs).toEqual(['first', 'second'])
    expect(visible.shelves.map((shelf) => shelf.id)).toEqual(['nightstand', 'desk'])
    expect(visible.categories.map((category) => category.name)).toEqual(['History', 'Fiction'])
    expect(visible.tags.map((tag) => tag.name)).toEqual(['Read', 'Favorite'])
  })
})

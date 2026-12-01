import { describe, expect, it } from 'vitest'

import { matchingIDs } from './native-catalog'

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

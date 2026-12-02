import { describe, expect, it } from 'vitest'

import { libraryUrlCorrection, vanishedFilterCorrection } from '../features/library/library-filters'

/**
 * A shared library's list cannot filter or sort by anything that describes a
 * reader's relationship to a book. Accepting such a parameter and then ignoring
 * it is the failure mode here: the URL says one thing and the screen does
 * another, with nothing to notice it by.
 */
describe('libraryUrlCorrection', () => {
  const clean = { readStatus: null, sortBy: 'title', sortOrder: 'asc' as const }

  it('drops read status, which belongs to books someone owns', () => {
    expect(libraryUrlCorrection({ ...clean, readStatus: 'reading' }))
      .toEqual({ status: undefined })
  })

  it('corrects every offender in one pass', () => {
    expect(libraryUrlCorrection({ readStatus: 'finished', sortBy: 'progress', sortOrder: 'asc' }))
      .toEqual({ status: undefined, sortBy: 'createdAt', sortOrder: 'desc' })
  })

  it('is idempotent, so the correction cannot loop', () => {
    const once = libraryUrlCorrection({ readStatus: 'reading', sortBy: 'progress', sortOrder: 'asc' })
    const settled = { readStatus: null, sortBy: 'createdAt', sortOrder: 'desc' as const }
    expect(libraryUrlCorrection(settled)).toEqual({})
    expect(Object.keys(once).length).toBeGreaterThan(0)
  })
})

/**
 * A shelf or tag can leave the sidebar while the URL still names it: hidden
 * again, unhidden, or deleted. The server keeps filtering by an id the reader
 * can no longer see or click, so the list sits at zero with no way out short of
 * editing the URL by hand. Clearing the filter is the only honest state.
 */
describe('vanishedFilterCorrection', () => {
  const taxonomy = { shelfIds: ['shelf-a', 'shelf-b'], categoryIds: ['category-a'], tagIds: ['tag-a'] }

  it('clears a shelf that is no longer in the sidebar', () => {
    // Hiding it again, unhiding it, or deleting it all end up here.
    expect(vanishedFilterCorrection({ shelfId: 'shelf-gone', tagId: null, ...taxonomy }))
      .toEqual({ shelf: undefined })
  })

  it('exempts the virtual uncategorized row, which is never in the shelf list', () => {
    expect(vanishedFilterCorrection({ shelfId: 'none', tagId: null, ...taxonomy })).toEqual({})
  })

  it('clears a vanished category independently from a shelf', () => {
    expect(vanishedFilterCorrection({ shelfId: null, categoryId: 'category-gone', tagId: null, ...taxonomy }))
      .toEqual({ category: undefined, categoryScope: undefined })
  })

  it('exempts the virtual uncategorized category row', () => {
    expect(vanishedFilterCorrection({ shelfId: null, categoryId: 'none', tagId: null, ...taxonomy })).toEqual({})
  })
})

import { describe, expect, it } from 'vitest'

import { libraryUrlCorrection, resolveLibrarySort, vanishedFilterCorrection } from '../features/library/library-filters'

/**
 * A shared library's list cannot filter or sort by anything that describes a
 * reader's relationship to a book. Accepting such a parameter and then ignoring
 * it is the failure mode here: the URL says one thing and the screen does
 * another, with nothing to notice it by.
 */
describe('libraryUrlCorrection', () => {
  const clean = { readStatus: null, sortBy: 'title' }

  it('drops read status, which belongs to books someone owns', () => {
    expect(libraryUrlCorrection({ ...clean, readStatus: 'reading' }))
      .toEqual({ status: undefined })
  })

  it('corrects every offender in one pass', () => {
    expect(libraryUrlCorrection({ readStatus: 'finished', sortBy: 'progress' }))
      .toEqual({ status: undefined, sortBy: undefined, sortOrder: undefined })
  })

  it('keeps deletion sorting in shared trash', () => {
    expect(libraryUrlCorrection({ ...clean, sortBy: 'deletedAt', trash: true })).toEqual({})
  })
})

describe('resolveLibrarySort', () => {
  it('uses the catalog preference when a linked sort is unsupported', () => {
    expect(resolveLibrarySort({ sortBy: 'lastReadAt', sortOrder: 'desc' }, { field: 'title' }, true, false))
      .toEqual({ sortBy: 'title', sortOrder: 'asc' })
  })

  it('honors a valid URL override and keeps trash separate from the saved sort', () => {
    const preference = { field: 'title', dir: 'desc' } as const
    expect(resolveLibrarySort({ sortBy: 'author', sortOrder: 'asc' }, preference, true, false))
      .toEqual({ sortBy: 'author', sortOrder: 'asc' })
    expect(resolveLibrarySort({}, preference, true, true)).toEqual({ sortBy: 'deletedAt', sortOrder: 'desc' })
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

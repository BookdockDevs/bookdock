import { describe, expect, it } from 'vitest'

import { emptyClientOrganization } from '../../../../packages/shared/src/client-reading'

import { collectThemeFontRefs, matchingIDs, normalizeThemeLibrary, remapThemeCss, project, reorderDeviceDirectory, ruleGroupCount, sortBookIDs, sortCatalogBookIDs, themeCssIssues, themeHighlightIssue, updateDeviceValue } from './native-catalog'

describe('native theme drafts', () => {
  it('retains the first 32 CSS images across a library round trip', () => {
    const assets = Array.from({ length: 33 }, (_, i) => ({ id: 'device-' + i, name: i + '.png' }))
    const css = [{ id: 'card', name: 'Images', contentCss: '', uiCss: '', assets }]
    const library = JSON.stringify({ version: 3, palettes: [], css, highlights: [], themes: [] })
    const saved = JSON.parse(normalizeThemeLibrary(normalizeThemeLibrary(library)))
    expect(saved.css[0].assets).toEqual(assets.slice(0, 32))
  })

  it('rewrites device dependencies without replacing similarly named resources', () => {
    const css = 'p { font-family: "bd-font:device-a"; background-image: url("bd-asset:device-wall2"); }'
    const result = remapThemeCss(css, { 'device-wall': 'other' }, { 'device-a': 'account' })
    expect(collectThemeFontRefs(result)).toEqual(['account'])
    expect(result).toContain('bd-asset:device-wall2')
    expect(remapThemeCss(result, { 'device-wall2': 'new' }, {})).toContain('bd-asset:new')
  })

  it('only accepts images in the edited card manifest', () => {
    const css = 'p { background-image: url("bd-asset:device-wall"); }'
    expect(themeCssIssues(css, ['device-wall'])).toEqual([])
    expect(themeCssIssues(css, [])).not.toEqual([])
    expect(themeCssIssues('p { background: url(https://example.org/a.png) }', [])).not.toEqual([])
  })

  it('counts valid regex captures for the native editor with the shared limit', () => {
    const count = (pattern: string) => ruleGroupCount({ pattern, isRegex: true })
    expect(count('(?:x)(a)(?<second>b)')).toBe(2)
    expect(count('(')).toBe(0)
    expect(count('(a)'.repeat(33))).toBe(33)
    expect(count('(a)'.repeat(260))).toBe(256)
  })

  it('checks group indices against the actual pattern', () => {
    const rule = { id: 'a', name: 'A', enabled: true, isRegex: true, pattern: '(abc)', groups: [{ index: 1, style: {} }] }
    expect(themeHighlightIssue(rule)).toBe('')
    expect(themeHighlightIssue({ ...rule, pattern: 'abc' })).toBe('group')
    expect(themeHighlightIssue({ ...rule, pattern: '(' })).not.toBe('')
  })
})

describe('native catalog membership', () => {
  it('matches books without shelves and uses pinyin with a stable empty-last sort', () => {
    expect(matchingIDs([{ id: 'outside', membership: {} }, { id: 'inside', membership: { shelfId: 's1' } }],
      { shelfId: 'none' })).toEqual(['outside'])
    expect(sortBookIDs([{ id: 'z', text: '张' }, { id: 'w', text: '王' }, { id: 'empty' }], 'asc'))
      .toEqual(['w', 'z', 'empty'])
    expect(sortCatalogBookIDs([
      { id: 'old-unread', createdAt: 500, lastReadAt: null, pinned: false },
      { id: 'read-early', createdAt: 100, lastReadAt: 1000, pinned: false },
      { id: 'new-unread', createdAt: 1500, lastReadAt: null, pinned: false },
      { id: 'pinned-old', createdAt: 200, lastReadAt: null, pinned: true },
    ], 'lastReadAt', 'desc')).toEqual(['pinned-old', 'new-unread', 'read-early', 'old-unread'])
  })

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

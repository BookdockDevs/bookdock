import { beforeEach, describe, expect, it } from 'vitest'

import { DEFAULT_SHARE_CARD_PREFS, loadShareCardPrefs } from '../features/reader/components/share/card-prefs'

describe('loadShareCardPrefs', () => {
  beforeEach(() => localStorage.clear())

  it('falls back to defaults on corrupt JSON', () => {
    localStorage.setItem('bd-share-card-prefs', '{oops')
    expect(loadShareCardPrefs()).toEqual(DEFAULT_SHARE_CARD_PREFS)
  })

  it('falls back per-field on unknown values', () => {
    localStorage.setItem(
      'bd-share-card-prefs',
      JSON.stringify({ template: 'hologram', font: 'kaiti', background: 'plaid', brand: 'hologram' }),
    )
    expect(loadShareCardPrefs()).toEqual({
      template: DEFAULT_SHARE_CARD_PREFS.template,
      font: 'kaiti',
      cjkFont: DEFAULT_SHARE_CARD_PREFS.cjkFont,
      background: DEFAULT_SHARE_CARD_PREFS.background,
      brand: DEFAULT_SHARE_CARD_PREFS.brand,
    })
  })

  it('defaults cjkFont for prefs saved before the field existed', () => {
    localStorage.setItem('bd-share-card-prefs', JSON.stringify({ template: 'ink', font: 'kaiti', background: 'navy' }))
    expect(loadShareCardPrefs().cjkFont).toBe(DEFAULT_SHARE_CARD_PREFS.cjkFont)
  })

  it('falls back to the default font on empty or non-string values', () => {
    localStorage.setItem('bd-share-card-prefs', JSON.stringify({ font: '' }))
    expect(loadShareCardPrefs().font).toBe(DEFAULT_SHARE_CARD_PREFS.font)
    localStorage.setItem('bd-share-card-prefs', JSON.stringify({ font: 42 }))
    expect(loadShareCardPrefs().font).toBe(DEFAULT_SHARE_CARD_PREFS.font)
  })
})

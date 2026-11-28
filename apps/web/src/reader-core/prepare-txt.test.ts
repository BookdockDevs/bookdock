// @vitest-environment node
import { describe, expect, it } from 'vitest'

import { prepareLocalTxt } from './prepare-txt'

describe('native TXT rules', () => {
  it('stores the selected rules and derives chapters without changing normalized text', async () => {
    const text = 'SECTION A\nFirst\nSECTION B\nSecond\n'
    const selection = {
      patterns: [{ level: 1, regex: '^SECTION [A-Z]$', replacement: null, enabled: true }],
      label: 'Sections', auto: false,
    }
    const result = await prepareLocalTxt(new Blob([text]), 'Book.txt', 'Book', 'revision', selection)
    expect(result.source.ruleSelection).toEqual(selection)
    expect(result.source.chapters.map(chapter => chapter.title)).toEqual(['SECTION A', 'SECTION B'])
    const baseline = await prepareLocalTxt(new Blob([text]), 'Book.txt', 'Book', 'baseline')
    expect(await result.normalizedText.text()).toBe(await baseline.normalizedText.text())
    expect(result.publication.size).toBeGreaterThan(100)
  })
})

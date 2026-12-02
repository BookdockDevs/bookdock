import { describe, expect, it } from 'vitest'

import { EXCERPT_MAX_CHARS, excerptParagraphs, shareFileName, truncateExcerpt } from '../features/reader/components/share/share-text'

describe('truncateExcerpt', () => {

  it('truncates over-limit text with an ellipsis', () => {
    const out = truncateExcerpt('a'.repeat(EXCERPT_MAX_CHARS + 10))
    expect(out).toBe(`${'a'.repeat(EXCERPT_MAX_CHARS)}……`)
  })

  it('does not split surrogate pairs', () => {
    const text = '😀'.repeat(EXCERPT_MAX_CHARS + 1)
    const out = truncateExcerpt(text)
    expect(out).toBe(`${'😀'.repeat(EXCERPT_MAX_CHARS)}……`)
  })
})

describe('excerptParagraphs', () => {

  it('normalizes CRLF and drops empty paragraphs', () => {
    expect(excerptParagraphs('第一段。\r\n\r\n第二段。')).toEqual(['第一段。', '第二段。'])
    expect(excerptParagraphs('\n\n第一段。\n\n')).toEqual(['第一段。'])
  })
})

describe('shareFileName', () => {
  const date = new Date(2026, 7, 9)

  it('strips filesystem-hostile characters', () => {
    expect(shareFileName('a/b\\c:d*e?f"g<h>i|j', date)).toBe('书摘-abcdefghij-20260809.png')
  })

  it('falls back when the title sanitizes to nothing', () => {
    expect(shareFileName('???', date)).toBe('书摘-book-20260809.png')
  })
})

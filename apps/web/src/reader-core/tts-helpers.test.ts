import { describe, expect, it } from 'vitest'

import { builtInReadingThemes } from './reading-palettes'
import {
  pickVisibleTtsStartIndex,
  resolveTtsHighlightStyle,
  selectTtsPrefetchWindow,
  shouldRevealTtsSegment,
  type ViewportRect,
} from './tts-helpers'

const PAGE_VIEWPORT: ViewportRect = { left: 0, top: 0, right: 390, bottom: 844 }

describe('pickVisibleTtsStartIndex', () => {
  it('skips a cross-page sentence that started on the previous page and picks the first visible sentence', () => {
    const candidates: ViewportRect[][] = [
      [
        { left: -370, top: 760, right: -20, bottom: 788 },
        { left: 16, top: 44, right: 180, bottom: 72 },
      ],
      [
        { left: 184, top: 44, right: 374, bottom: 72 },
        { left: 16, top: 80, right: 240, bottom: 108 },
      ],
    ]
    expect(pickVisibleTtsStartIndex(candidates, PAGE_VIEWPORT)).toBe(1)
  })

  it('skips a sentence clipped above the viewport in scroll mode', () => {
    const candidates: ViewportRect[][] = [
      [
        { left: 16, top: -24, right: 374, bottom: 4 },
        { left: 16, top: 8, right: 210, bottom: 36 },
      ],
      [
        { left: 16, top: 44, right: 374, bottom: 72 },
      ],
    ]
    expect(pickVisibleTtsStartIndex(candidates, PAGE_VIEWPORT)).toBe(1)
  })

  it('keeps index 0 when the first sentence starts cleanly at the top edge', () => {
    const candidates: ViewportRect[][] = [
      [{ left: 0, top: 0, right: 390, bottom: 28 }],
      [{ left: 0, top: 36, right: 390, bottom: 64 }],
    ]
    expect(pickVisibleTtsStartIndex(candidates, PAGE_VIEWPORT)).toBe(0)
  })

  it('falls back to a single giant cross-page sentence that fills the whole page', () => {
    const candidates: ViewportRect[][] = [
      [
        { left: -370, top: 760, right: -20, bottom: 788 },
        { left: 16, top: 44, right: 374, bottom: 800 },
      ],
      [
        { left: 406, top: 44, right: 764, bottom: 72 },
      ],
    ]
    expect(pickVisibleTtsStartIndex(candidates, PAGE_VIEWPORT)).toBe(0)
  })
})

describe('shouldRevealTtsSegment', () => {
  it('stays put when the opening line is inside the viewport', () => {
    const rects: ViewportRect[] = [
      { left: 16, top: 780, right: 374, bottom: 808 },
      { left: 406, top: 44, right: 600, bottom: 72 },
    ]
    expect(shouldRevealTtsSegment(rects, PAGE_VIEWPORT)).toBe(false)
  })

  it('does not flip backward for a cross-page sentence that continues on the current page', () => {
    const rects: ViewportRect[] = [
      { left: -370, top: 760, right: -20, bottom: 788 },
      { left: 16, top: 44, right: 374, bottom: 72 },
    ]
    expect(shouldRevealTtsSegment(rects, PAGE_VIEWPORT)).toBe(false)
  })

  it('navigates forward when the sentence is on the next page', () => {
    const rects: ViewportRect[] = [
      { left: 406, top: 44, right: 764, bottom: 72 },
    ]
    expect(shouldRevealTtsSegment(rects, PAGE_VIEWPORT)).toBe(true)
  })

  it('navigates when the sentence is completely off-screen behind the viewport', () => {
    const rects: ViewportRect[] = [
      { left: -370, top: 44, right: -20, bottom: 72 },
    ]
    expect(shouldRevealTtsSegment(rects, PAGE_VIEWPORT)).toBe(true)
  })
})

describe('resolveTtsHighlightStyle', () => {
  it('produces distinct multiply highlights for light/eye-care palettes and screen highlights for dark palettes', () => {
    const paper = resolveTtsHighlightStyle(builtInReadingThemes[0]!.colors)
    const sepia = resolveTtsHighlightStyle(builtInReadingThemes[2]!.colors)
    const night = resolveTtsHighlightStyle(builtInReadingThemes[3]!.colors)

    expect(paper.blendMode).toBe('multiply')
    expect(sepia.blendMode).toBe('multiply')
    expect(night.blendMode).toBe('screen')

    expect(paper.sentenceColor).not.toBe(sepia.sentenceColor)
    expect(paper.sentenceColor).not.toBe(paper.wordColor)
    expect(night.sentenceColor).not.toBe(night.wordColor)
    expect(paper.wordOpacity).toBeGreaterThan(paper.sentenceOpacity)
    expect(night.wordOpacity).toBeGreaterThan(night.sentenceOpacity)
  })

  it('falls back safely for non-hex CSS colors', () => {
    const style = resolveTtsHighlightStyle({ bg: 'rgb(16, 16, 16)', fg: 'white' })
    expect(style.blendMode).toBe('screen')
    expect(style.sentenceColor).toMatch(/^#[0-9a-f]{6}$/i)
    expect(style.wordColor).toMatch(/^#[0-9a-f]{6}$/i)
  })
})

describe('selectTtsPrefetchWindow', () => {
  it('expands up to maxSegments for short dialogue sentences', () => {
    const short = Array.from({ length: 12 }, (_, i) => ({ text: `好${i}。` }))
    expect(selectTtsPrefetchWindow(short)).toHaveLength(8)
  })

  it('stops at minSegments when sentences are already long', () => {
    const long = Array.from({ length: 6 }, () => ({ text: '长'.repeat(150) }))
    expect(selectTtsPrefetchWindow(long)).toHaveLength(2)
  })

  it('accumulates until the target character budget is reached for medium prose', () => {
    const medium = Array.from({ length: 8 }, () => ({ text: '中'.repeat(55) }))
    expect(selectTtsPrefetchWindow(medium)).toHaveLength(4)
  })
})

import { describe, expect, it } from 'vitest'

import { noteEditorPosition } from '../features/reader/components/note-editor-position'

const VIEWPORT = { width: 1280, height: 800 }
const SCROLL_SIZE = { width: 560, height: 300 }
const PAGE_SIZE = { width: 400, height: 340 }
const MARGIN = 12
const GAP = 14

describe('selection-fragment editor placement', () => {
  it('avoids multi-line fragments inside the reading viewport', () => {
    const rects = [{ left: 340, top: 250, width: 540, height: 30 }, { left: 340, top: 290, width: 200, height: 30 }]
    const pos = noteEditorPosition(rects[1], 'scroll', { width: 400, height: 200 }, VIEWPORT, {
      rects, bounds: { left: 320, top: 40, width: 640, height: 700 }, backward: false, focusX: 540,
    })
    expect(pos.left).toBeGreaterThanOrEqual(320)
    expect(pos.left + pos.width!).toBeLessThanOrEqual(960)
    for (const rect of rects) {
      const overlap = Math.max(0, Math.min(pos.left + pos.width!, rect.left + rect.width) - Math.max(pos.left, rect.left))
        * Math.max(0, Math.min(pos.top + 200, rect.top + rect.height) - Math.max(pos.top, rect.top))
      expect(overlap).toBe(0)
    }
  })

  it('fits a narrow keyboard-reduced viewport and hides misleading arrows', () => {
    const bounds = { left: 0, top: 100, width: 320, height: 160 }
    const rect = { left: 20, top: 150, width: 270, height: 30 }
    const pos = noteEditorPosition(rect, 'page', { width: 296, height: 380 }, VIEWPORT, {
      bounds, rects: [rect], backward: true, focusX: 20,
    })
    expect(pos.top).toBeGreaterThanOrEqual(bounds.top)
    expect(pos.top + pos.maxHeight!).toBeLessThanOrEqual(bounds.top + bounds.height)
    expect(pos.left + pos.width!).toBeLessThanOrEqual(320)
    expect(pos.arrowOffset).toBeNull()
  })
})

describe('noteEditorPosition — scroll mode (stacked)', () => {

  it('flips above the selection when space below is tight', () => {
    const rect = { left: 360, top: 700, width: 200, height: 40 }
    const pos = noteEditorPosition(rect, 'scroll', SCROLL_SIZE, VIEWPORT)
    expect(pos.placement).toBe('above')
    expect(pos.top).toBe(rect.top - GAP - SCROLL_SIZE.height)
  })

  it('shrinks the bubble when neither side fully fits', () => {
    const rect = { left: 360, top: 100, width: 200, height: 40 }
    const pos = noteEditorPosition(rect, 'scroll', SCROLL_SIZE, { width: 1280, height: 400 })
    expect(pos.placement).toBe('below')
    expect(pos.maxHeight).toBe(400 - MARGIN - (rect.top + rect.height) - GAP)
    expect(pos.top + pos.maxHeight!).toBeLessThanOrEqual(400 - MARGIN)
  })
})

describe('noteEditorPosition — page mode (sideways)', () => {

  it('pops out to the left when the left side has more room', () => {
    const rect = { left: 980, top: 300, width: 200, height: 40 }
    const pos = noteEditorPosition(rect, 'page', PAGE_SIZE, VIEWPORT)
    expect(pos.placement).toBe('left')
    expect(pos.left).toBe(rect.left - GAP - PAGE_SIZE.width)
  })

  it('clamps the arrow inside the bubble bottom near the viewport bottom', () => {
    const rect = { left: 100, top: 760, width: 200, height: 30 }
    const pos = noteEditorPosition(rect, 'page', PAGE_SIZE, VIEWPORT)
    expect(pos.placement).toBe('right')
    expect(pos.top + PAGE_SIZE.height).toBeLessThanOrEqual(VIEWPORT.height - MARGIN)
    expect(pos.arrowOffset).toBe(PAGE_SIZE.height - 24)
  })

  it('falls back to stacked placement when neither side fits', () => {
    const rect = { left: 300, top: 300, width: 680, height: 40 }
    const pos = noteEditorPosition(rect, 'page', PAGE_SIZE, VIEWPORT)
    expect(pos.placement).toBe('below')
    expect(pos.top).toBe(rect.top + rect.height + GAP)
  })
})

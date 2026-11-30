import { describe, expect, it } from 'vitest'

import {
  footnotePopupContentHeight,
  footnotePopupMaxHeight,
  footnotePopupPosition,
} from '../footnote-popup'

describe('footnote popup layout', () => {
  it('keeps an anchored popup inside the viewport and flips above when needed', () => {
    const position = footnotePopupPosition(
      { left: 320, top: 560, width: 20, height: 20 },
      { width: 400, height: 300 },
      { width: 800, height: 640 },
    )

    expect(position.placement).toBe('above')
    expect(position.left).toBe(130)
    expect(position.top).toBe(252)
  })

  it('caps desktop height compactly and retains a usable minimum on short viewports', () => {
    expect(footnotePopupMaxHeight(1000)).toBe(360)
    expect(footnotePopupMaxHeight(600)).toBe(300)
    expect(footnotePopupMaxHeight(300)).toBe(150)
    expect(footnotePopupMaxHeight(100)).toBe(120)
  })

  it('adapts total height to loading placeholder, short content, and max cap', () => {
    expect(footnotePopupContentHeight(null, 360)).toBe(104)
    expect(footnotePopupContentHeight(18, 360)).toBe(88)
    expect(footnotePopupContentHeight(140, 360)).toBe(180)
    expect(footnotePopupContentHeight(900, 360)).toBe(360)
  })
})

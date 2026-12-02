import { fireEvent, render, screen } from '@testing-library/react'
import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from 'vitest'

import DescriptionSection from '../features/library/components/book-detail/DescriptionSection'

const longText = '这是一段足够长的简介，用来验证收起状态下只有四行可见。'.repeat(12)

/**
 * jsdom reports zero for both heights, so the clamp never looks like it cuts
 * anything off. A pair of prototype getters stands in for real layout and lets
 * each test decide whether the blurb overflows.
 */
let overflowing = true

describe('description block', () => {
  const originalScroll = Object.getOwnPropertyDescriptor(HTMLElement.prototype, 'scrollHeight')
  const originalClient = Object.getOwnPropertyDescriptor(HTMLElement.prototype, 'clientHeight')

  beforeAll(() => {
    Object.defineProperty(HTMLElement.prototype, 'scrollHeight', {
      configurable: true,
      get: () => (overflowing ? 220 : 80),
    })
    Object.defineProperty(HTMLElement.prototype, 'clientHeight', {
      configurable: true,
      get: () => 88,
    })
  })

  afterEach(() => {
    overflowing = true
  })

  afterAll(() => {
    if (originalScroll) Object.defineProperty(HTMLElement.prototype, 'scrollHeight', originalScroll)
    if (originalClient) Object.defineProperty(HTMLElement.prototype, 'clientHeight', originalClient)
  })

  it('treats a click that ends a text selection as selection, not expansion', () => {
    const selection = { toString: () => '选中的文字' } as unknown as Selection
    const spy = vi.spyOn(window, 'getSelection').mockReturnValue(selection)
    render(<DescriptionSection text={longText} />)
    const text = screen.getByText(longText)

    fireEvent.click(text)
    expect(text).toHaveClass('max-h-[5.6875rem]')
    spy.mockRestore()
  })

  it('keeps right-click wired to the field editor', () => {
    const onEdit = vi.fn()
    render(<DescriptionSection text={longText} onEdit={onEdit} />)
    fireEvent.contextMenu(screen.getByText(longText))
    expect(onEdit).toHaveBeenCalledTimes(1)
  })
})

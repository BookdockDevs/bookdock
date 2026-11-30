import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { FootnotePopup } from '../features/reader/components/FootnotePopup'
import type { FootnoteEntry } from '../features/reader/types'

function entry(overrides: Partial<FootnoteEntry> = {}): FootnoteEntry {
  const view = document.createElement('div')
  view.textContent = '脚注内容'
  return {
    id: 1,
    href: 'chapter-1.xhtml#note-1',
    type: 'footnote',
    hidden: true,
    view,
    anchorRect: { left: 100, top: 120, width: 20, height: 20 },
    canGoBack: false,
    ...overrides,
  }
}

describe('FootnotePopup', () => {
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('adopts the temporary view and closes from Escape, close button, or outside click', () => {
    const onClose = vi.fn()
    const note = entry()
    const { unmount } = render(
      <FootnotePopup entry={note} onBack={vi.fn()} onClose={onClose} />,
    )

    expect(screen.getByTestId('footnote-popup')).toContainHTML('脚注内容')

    fireEvent.keyDown(window, { key: 'Escape' })
    expect(onClose).toHaveBeenCalledTimes(1)

    fireEvent.click(screen.getByRole('button', { name: 'Close note' }))
    expect(onClose).toHaveBeenCalledTimes(2)

    fireEvent.click(document.body)
    expect(onClose).toHaveBeenCalledTimes(3)
    unmount()
  })

  it('keeps popup visually hidden while onMount is pending and reveals once ready', () => {
    const note = entry()
    const onMount = vi.fn(() => expect(note.view).toBeInTheDocument())
    const { rerender } = render(
      <FootnotePopup entry={{ ...note, onMount }} onBack={vi.fn()} onClose={vi.fn()} />,
    )

    expect(onMount).toHaveBeenCalledOnce()
    expect(screen.getByTestId('footnote-popup')).toHaveAttribute('aria-busy', 'true')
    expect(screen.getByTestId('footnote-popup')).not.toBeVisible()
    expect(screen.queryByRole('button', { name: 'Copy note' })).not.toBeInTheDocument()

    rerender(<FootnotePopup entry={note} onBack={vi.fn()} onClose={vi.fn()} />)
    expect(screen.getByTestId('footnote-popup')).toHaveAttribute('aria-busy', 'false')
    expect(screen.getByTestId('footnote-popup')).toBeVisible()
    expect(screen.getByRole('button', { name: 'Copy note' })).toBeInTheDocument()
  })

  it('shows back navigation for nested footnotes', () => {
    const onBack = vi.fn()
    const onClose = vi.fn()
    const original = entry()
    const nested = entry({ id: 2, canGoBack: true })
    const { rerender } = render(<FootnotePopup entry={original} onBack={onBack} onClose={onClose} />)
    const parent = original.view.parentElement
    rerender(<FootnotePopup entry={nested} onBack={onBack} onClose={onClose} />)
    expect(original.view.parentElement).toBe(parent)
    expect(original.view).not.toBeVisible()

    fireEvent.click(screen.getByRole('button', { name: 'Previous note' }))
    expect(onBack).toHaveBeenCalledTimes(1)
    rerender(<FootnotePopup entry={original} onBack={onBack} onClose={onClose} />)
    expect(original.view).toBeVisible()
  })

  it('copies footnote text to clipboard and supports jumping to source when href is present', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined)
    Object.defineProperty(navigator, 'clipboard', {
      value: { writeText },
      configurable: true,
    })
    const onNavigate = vi.fn()
    const note = entry({ href: 'chapter-2.xhtml#fn-3' })
    const { rerender } = render(
      <FootnotePopup entry={note} onBack={vi.fn()} onClose={vi.fn()} onNavigate={onNavigate} />,
    )

    fireEvent.click(screen.getByRole('button', { name: 'Copy note' }))
    expect(writeText).toHaveBeenCalledWith('脚注内容')
    await waitFor(() => {
      expect(screen.getByRole('button', { name: 'Copied' })).toBeInTheDocument()
    })

    fireEvent.click(screen.getByRole('button', { name: 'Go to note location' }))
    expect(onNavigate).toHaveBeenCalledWith('chapter-2.xhtml#fn-3')

    rerender(
      <FootnotePopup entry={entry({ id: 3, href: '' })} onBack={vi.fn()} onClose={vi.fn()} onNavigate={onNavigate} />,
    )
    expect(screen.queryByRole('button', { name: 'Go to note location' })).not.toBeInTheDocument()
  })
})

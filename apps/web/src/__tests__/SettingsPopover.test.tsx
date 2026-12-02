import { describe, it, expect, vi } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { SettingsPopover } from '../features/reader/components/SettingsPopover'

describe('SettingsPopover', () => {

  it('keeps settings open when a selection toolbar action is clicked', () => {
    const onClose = vi.fn()
    const onHighlight = vi.fn()
    render(
      <>
        <SettingsPopover open onClose={onClose}>settings</SettingsPopover>
        <div data-reader-selection-toolbar>
          <button onClick={onHighlight}>Highlight selection</button>
        </div>
      </>,
    )
    fireEvent.click(screen.getByRole('button', { name: 'Highlight selection' }))
    expect(onHighlight).toHaveBeenCalledOnce()
    expect(onClose).not.toHaveBeenCalled()
  })

  it('keeps settings open when an action inside a toast is clicked', () => {
    const onClose = vi.fn()
    const onUndo = vi.fn()
    render(
      <>
        <SettingsPopover open onClose={onClose}>settings</SettingsPopover>
        <div data-toast-id="toast-1">
          <button onClick={onUndo}>Undo</button>
        </div>
      </>,
    )
    fireEvent.click(screen.getByRole('button', { name: 'Undo' }))
    expect(onUndo).toHaveBeenCalledOnce()
    expect(onClose).not.toHaveBeenCalled()
  })
})

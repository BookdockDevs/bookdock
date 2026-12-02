import { describe, it, expect, vi } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { ToolDock } from '../features/reader/components/ToolDock'
import { LocalReaderContext, type LocalReaderSession } from '../features/reading-data/reader-source-context'

describe('ToolDock', () => {

  it('keeps the AI assistant tab available for device-local books', () => {
    const local = { namespace: 'local:device:b1', bookId: 'b1' } as LocalReaderSession
    render(
      <LocalReaderContext.Provider value={local}>
        <ToolDock activeNavTab="toc" sidebarOpen={true} locked={false} onNavTab={vi.fn()} onToggleLock={vi.fn()} />
      </LocalReaderContext.Provider>
    )

    expect(screen.getByTitle('AI 助手')).toBeInTheDocument()
  })

  it('toggles lock state when clicking the lock button', () => {
    const onNavTab = vi.fn()
    const onToggleLock = vi.fn()

    render(
      <ToolDock activeNavTab="toc" sidebarOpen={true} locked={false} onNavTab={onNavTab} onToggleLock={onToggleLock} />
    )

    fireEvent.click(screen.getByTitle('固定工具栏'))
    expect(onToggleLock).toHaveBeenCalled()
  })
})

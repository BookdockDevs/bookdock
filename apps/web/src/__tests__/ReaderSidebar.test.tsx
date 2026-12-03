import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent, act, waitFor } from '@testing-library/react'
import { forwardRef, useImperativeHandle } from 'react'

import { useReaderState } from '../features/reader/state/reader-state'
import { useUiStore } from '../stores/ui.store'
import { ReaderSidebar } from '../features/reader/components/ReaderSidebar'
import { LocalReaderContext, type LocalReaderSession } from '../features/reading-data/reader-source-context'

const saveScrollMock = vi.hoisted(() => vi.fn())

vi.mock('../features/reader/components/NavigationPanel', () => ({
  NavigationPanel: forwardRef(function NavigationPanelStub(_props: object, ref: React.Ref<unknown>) {
    useImperativeHandle(ref, () => ({ saveScroll: saveScrollMock }))
    return <div data-testid="navigation-panel" />
  }),
}))

let coarsePointer = false

function dockEl(container: HTMLElement) {
  return container.querySelector('[data-testid="reader-tool-dock"]') as HTMLElement
}

function renderSidebar(chromePinned = false) {
  return render(<ReaderSidebar bookId="b1" onStatsTabOpen={vi.fn()} chromePinned={chromePinned} guestReadOnly={false} />)
}

beforeEach(() => {
  vi.clearAllMocks()
  saveScrollMock.mockClear()
  window.localStorage.clear()
  window.matchMedia = vi.fn().mockImplementation((query: string) => ({
    matches: query === '(pointer: coarse)' ? coarsePointer : false,
    media: query,
    onchange: null,
    addEventListener: vi.fn(),
    removeEventListener: vi.fn(),
    addListener: vi.fn(),
    removeListener: vi.fn(),
    dispatchEvent: vi.fn(),
  })) as unknown as typeof window.matchMedia
  act(() => {
    useReaderState.setState({ sidebarOpen: false, activeNavTab: 'toc' })
    useUiStore.setState({
      toolbarLocked: false,
      readingThemeMode: 'system',
      systemTheme: 'light',
      readingThemeId: 'paper',
      lightReadingThemeId: 'paper',
    })
  })
})

describe('ReaderSidebar on touch devices', () => {
  beforeEach(() => {
    coarsePointer = true
  })

  it('shows a backdrop with the panel and closes only the panel on backdrop tap', () => {
    act(() => useReaderState.setState({ sidebarOpen: true }))
    const { container } = renderSidebar(true)
    fireEvent.click(screen.getByTestId('sidebar-backdrop'))
    expect(useReaderState.getState().sidebarOpen).toBe(false)
    expect(dockEl(container)).toHaveClass('opacity-100')
  })
})

describe('ReaderSidebar on pointer devices', () => {
  beforeEach(() => {
    coarsePointer = false
  })

  it('honors the persisted toolbar lock', () => {
    act(() => useUiStore.setState({ toolbarLocked: true }))
    renderSidebar(false)
    expect(screen.getByRole('button', { name: '取消固定工具栏' })).toHaveAttribute('aria-pressed', 'true')
  })

  it('does not save a hidden panel position when opening the sidebar', () => {
    renderSidebar(false)
    fireEvent.click(screen.getByTitle('目录'))
    expect(saveScrollMock).not.toHaveBeenCalled()
  })

  it.each(['pointerup', 'pointercancel', 'lostpointercapture'])('ends resizing on %s and ignores later movement', (endEvent) => {
    act(() => {
      useUiStore.setState({ toolbarLocked: true })
      useReaderState.setState({ sidebarOpen: true })
      useUiStore.getState().setSidebarWidth(288)
    })
    renderSidebar(false)
    const handle = screen.getByTestId('reader-sidebar-resize-handle')
    const capture = vi.fn()
    handle.setPointerCapture = capture
    const pointer = (type: string, clientX: number, button = 0) => {
      const event = new MouseEvent(type, { bubbles: true, cancelable: true, clientX, button })
      Object.defineProperty(event, 'pointerId', { value: 1 })
      fireEvent(handle, event)
    }

    pointer('pointerdown', 288, 2)
    expect(capture).not.toHaveBeenCalled()
    pointer('pointerdown', 288)
    expect(capture).toHaveBeenCalledWith(1)
    pointer('pointermove', 328)
    pointer(endEvent, 328)
    expect(useUiStore.getState().sidebarWidth).toBe(328)
    pointer('pointermove', 400)
    expect(useUiStore.getState().sidebarWidth).toBe(328)
    fireEvent.doubleClick(handle)
    expect(useUiStore.getState().sidebarWidth).toBe(288)
  })

  it('summons dock when hovering along the floating dock corridor and ignores header zone', async () => {
    const { container } = renderSidebar(false)
    // Header zone (y < 48): does not summon floating dock to protect header back button
    fireEvent.pointerEnter(dockEl(container), { clientY: 24 })
    expect(dockEl(container)).toHaveClass('opacity-0', 'pointer-events-none')

    // Floating dock corridor where TOC button lives (y = 80): summons dock
    fireEvent.pointerEnter(dockEl(container), { clientY: 80 })
    await waitFor(() => expect(dockEl(container)).toHaveClass('opacity-100'))

    // Moving down into lower reading zone (y > 380): collapses dock
    fireEvent.pointerMove(dockEl(container), { clientY: 500 })
    expect(dockEl(container)).toHaveClass('opacity-0', 'pointer-events-none')

    // Re-entering floating dock corridor: summons dock
    fireEvent.pointerMove(dockEl(container), { clientY: 80 })
    await waitFor(() => expect(dockEl(container)).toHaveClass('opacity-100'))

    // Leaves dock: collapses
    fireEvent.pointerLeave(dockEl(container))
    expect(dockEl(container)).toHaveClass('opacity-0', 'pointer-events-none')
  })

  it('ignores iframe selection and drag movement, then allows a fresh hover after dismissal', async () => {
    const { container } = renderSidebar(false)
    act(() => useReaderState.setState({ sidebarOpen: true }))
    fireEvent.click(screen.getByTitle('目录'))
    expect(useReaderState.getState().sidebarOpen).toBe(false)

    fireEvent.pointerMove(window, { clientX: 100, clientY: 420, buttons: 0 })
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 350))
    })

    fireEvent(window, new CustomEvent('reader-pointermove', {
      detail: { clientX: 20, clientY: 100, buttons: 0, hasSelection: true },
    }))
    expect(dockEl(container)).toHaveClass('opacity-0', 'pointer-events-none')
    fireEvent(window, new CustomEvent('reader-pointermove', {
      detail: { clientX: 20, clientY: 100, buttons: 1, hasSelection: false },
    }))
    expect(dockEl(container)).toHaveClass('opacity-0', 'pointer-events-none')

    fireEvent(window, new CustomEvent('reader-pointermove', {
      detail: { clientX: 20, clientY: 100, buttons: 0, hasSelection: false },
    }))
    await waitFor(() => expect(dockEl(container)).toHaveClass('opacity-100'))

    fireEvent.pointerLeave(dockEl(container))
  })

  it('keeps floating island open on outside clicks and only toggles closed via active dock button', () => {
    act(() => useReaderState.setState({ sidebarOpen: true, activeNavTab: 'toc' }))
    renderSidebar(false)

    // Outside clicks (reading surface, body, modals, toolbar) do NOT dismiss on desktop
    fireEvent.pointerDown(document.body)
    expect(useReaderState.getState().sidebarOpen).toBe(true)

    // Only clicking the active dock icon explicitly toggles it closed
    const tocBtn = screen.getByTitle('目录')
    fireEvent.click(tocBtn)
    expect(useReaderState.getState().sidebarOpen).toBe(false)
  })

  it('adjusts floating island height with bottom resize handle and resets on double click', () => {
    act(() => {
      useReaderState.setState({ sidebarOpen: true, activeNavTab: 'toc' })
    })
    renderSidebar(false)
    const bottomHandle = screen.getByTestId('reader-sidebar-resize-handle-bottom')
    const capture = vi.fn()
    bottomHandle.setPointerCapture = capture
    const pointer = (type: string, clientY: number, button = 0) => {
      const event = new MouseEvent(type, { bubbles: true, cancelable: true, clientY, button })
      Object.defineProperty(event, 'pointerId', { value: 1 })
      fireEvent(bottomHandle, event)
    }

    pointer('pointerdown', 400)
    expect(capture).toHaveBeenCalledWith(1)
    pointer('pointermove', 480)
    pointer('pointerup', 480)
    expect(localStorage.getItem('bd-floating-sidebar-height')).not.toBeNull()

    fireEvent.doubleClick(bottomHandle)
    expect(localStorage.getItem('bd-floating-sidebar-height')).toBeNull()
  })

  it('adjusts width and height with corner resize handle and resets on double click', () => {
    act(() => {
      useReaderState.setState({ sidebarOpen: true, activeNavTab: 'toc' })
    })
    renderSidebar(false)
    const cornerHandle = screen.getByTestId('reader-sidebar-resize-handle-corner')
    const capture = vi.fn()
    cornerHandle.setPointerCapture = capture
    const pointer = (type: string, clientX: number, clientY: number) => {
      const event = new MouseEvent(type, { bubbles: true, cancelable: true, clientX, clientY, button: 0 })
      Object.defineProperty(event, 'pointerId', { value: 1 })
      fireEvent(cornerHandle, event)
    }

    pointer('pointerdown', 300, 400)
    expect(capture).toHaveBeenCalledWith(1)
    pointer('pointermove', 350, 450)
    pointer('pointerup', 350, 450)

    fireEvent.doubleClick(cornerHandle)
    expect(useUiStore.getState().sidebarWidth).toBe(288)
    expect(localStorage.getItem('bd-floating-sidebar-height')).toBeNull()
  })
})



describe('source-aware statistics entry', () => {
  it('opens the existing statistics tab for local reading', async () => {
    coarsePointer = false
    const onStatsTabOpen = vi.fn()
    const local = { ref: { scope: { kind: 'local', vaultId: 'device' }, bookId: 'b1' }, bookId: 'b1', namespace: 'local:device:b1' } as LocalReaderSession
    render(<LocalReaderContext.Provider value={local}><ReaderSidebar bookId="b1" onStatsTabOpen={onStatsTabOpen} chromePinned guestReadOnly={false} /></LocalReaderContext.Provider>)
    fireEvent.click(screen.getAllByTitle('数据')[0])
    expect(useReaderState.getState().activeNavTab).toBe('stats')
    expect(useReaderState.getState().sidebarOpen).toBe(true)
    await waitFor(() => expect(onStatsTabOpen).toHaveBeenCalledTimes(1))
  })
  it('retains the remote guest restriction on private statistics', () => {
    coarsePointer = false
    render(<ReaderSidebar bookId="b1" onStatsTabOpen={vi.fn()} chromePinned guestReadOnly />)
    expect(screen.queryByTitle('数据')).not.toBeInTheDocument()
  })
})


import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render as testingRender, screen, fireEvent, waitFor, act, within } from '@testing-library/react'

vi.mock('@/hooks/useTranslation', () => ({ useTranslation: () => (key: string) => key }))

import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import type { ReactElement } from 'react'

function render(element: ReactElement) {
  const client = new QueryClient({ defaultOptions: { mutations: { retry: false } } })
  return testingRender(element, { wrapper: ({ children }) => <QueryClientProvider client={client}>{children}</QueryClientProvider> })
}

import type { AnnotationRes } from '@bookdock/shared'

import { useReaderState } from '../features/reader/state/reader-state'
import { SelectionToolbar } from '../features/reader/components/SelectionToolbar'
import { popupPosition } from '../features/reader/components/annotation-colors'
import { RendererContext } from '../features/reader/hooks/useReaderApi'
import { useUiStore } from '@/stores/ui.store'
import { LocalReaderContext, type LocalReaderSession } from '@/features/reading-data/reader-source-context'

const createMutate = vi.fn()
const updateMutate = vi.fn()
const deleteMutate = vi.fn()
let annotationsData: AnnotationRes[] = []

vi.mock('../features/reader/hooks/useAnnotations', () => ({
  useAnnotations: () => ({ data: { data: annotationsData } }),
  useCreateAnnotation: () => ({ mutateAsync: createMutate }),
  useUpdateAnnotation: () => ({ mutateAsync: updateMutate, isPending: false }),
  useDeleteAnnotation: () => ({ mutateAsync: deleteMutate }),
}))

vi.mock('../features/reader/hooks/useAiQuickCommands', () => ({
  useAiQuickCommands: () => ({
    commands: [
      { id: 'explain', name: '解释内容', prompt: '解释：{SELTEXT}' },
      { id: 'chapter', name: '总结章节', prompt: '总结：{CHAPTER}' },
      { id: 'custom', name: '自定义指令', prompt: '处理：{SELPARA}' },
    ],
  }),
}))

const RECT = { left: 100, top: 300, width: 200, height: 40 }

const ANNOTATION: AnnotationRes = {
  id: 'a1',
  bookId: 'b1',
  cfiRange: 'epubcfi(/6/4!/2)',
  cfiAnchor: null,
  type: 'highlight',
  color: 'yellow',
  style: 'underline',
  text: '划线文本',
  note: null,
  chapter: null,
  createdAt: 0,
  updatedAt: 0,
}

function setSelection(cfiRange = 'epubcfi(/6/4!/2)') {
  act(() => useReaderState.setState({ selection: { cfiRange, text: '划线文本', rect: RECT } }))
}

function setIdeaSelection(cfiRange = 'epubcfi(/6/4!/2)') {
  act(() => useReaderState.setState({ selection: { cfiRange, text: '划线文本', rect: RECT, isIdea: true } }))
}

beforeEach(() => {
  vi.clearAllMocks()
  window.localStorage.clear()
  useUiStore.setState({ ideaDisplayMode: 'modal' })
  annotationsData = []
  createMutate.mockResolvedValue({ data: ANNOTATION })
  updateMutate.mockResolvedValue({})
  deleteMutate.mockResolvedValue({})
})

afterEach(() => {
  useReaderState.setState({ selection: null, aiContext: null, aiPendingCommand: null, noteEditorRange: null, translationTarget: null })
})

describe('SelectionToolbar', () => {
  it('follows scroll without publishing selection state and hands utilities the live position', () => {
    useUiStore.setState({ readingMode: 'scroll' })
    setSelection()
    const snapshot = useReaderState.getState().selection!
    let follow: (deltaY: number, visible: boolean) => void = () => {}
    const stop = vi.fn()
    const followSelectionScroll = vi.fn((callback: typeof follow) => { follow = callback; return stop })
    const view = render(<RendererContext.Provider value={{ renderer: { followSelectionScroll, clearSelection: vi.fn() } as never }}>
      <SelectionToolbar bookId="b1" />
    </RendererContext.Provider>)
    const toolbar = screen.getByTitle('annotation.copy').closest('[data-reader-selection-toolbar]') as HTMLElement
    const left = toolbar.style.left
    act(() => follow(-20, true))
    expect(toolbar.style.transform).toBe('translateY(-20px)')
    expect(toolbar.style.left).toBe(left)
    expect(useReaderState.getState().selection).toBe(snapshot)
    act(() => follow(-800, false))
    expect(toolbar.style.visibility).toBe('hidden')
    act(() => follow(-30, true))
    expect(toolbar.style.visibility).toBe('')
    expect(toolbar.style.transform).toBe('translateY(-30px)')
    fireEvent.click(screen.getByTitle('translation.title'))
    expect(useReaderState.getState().translationTarget?.rect?.top).toBe(RECT.top - 30)
    expect(stop).toHaveBeenCalled()
    view.unmount()
  })

  it.each(['dictionary', 'translation'])('keeps %s available for local selection without treating it as a remote book', (utility) => {
    setSelection()
    const snapshot = useReaderState.getState().selection
    render(<LocalReaderContext.Provider value={{ namespace: 'local:device:book', bookId: 'b1', sourceAvailable: true } as LocalReaderSession}><SelectionToolbar bookId="b1" /></LocalReaderContext.Provider>)
    fireEvent.click(screen.getByTitle(`${utility}.title`))
    expect(utility === 'dictionary' ? useReaderState.getState().dictionaryTarget : useReaderState.getState().translationTarget).toBe(snapshot)
    expect(useReaderState.getState().selection).toBeNull()
    useReaderState.setState({ dictionaryTarget: null })
  })

  it('hands the selected word to the dictionary card before dismissing the toolbar', () => {
    setSelection()
    const snapshot = useReaderState.getState().selection
    render(<SelectionToolbar bookId="b1" />)
    fireEvent.click(screen.getByTitle('dictionary.title'))
    expect(useReaderState.getState().dictionaryTarget).toBe(snapshot)
    expect(useReaderState.getState().selection).toBeNull()
    useReaderState.setState({ dictionaryTarget: null })
  })
  it('hands the selected passage to the translation card before dismissing the toolbar', () => {
    setSelection()
    const snapshot = useReaderState.getState().selection
    render(<SelectionToolbar bookId="b1" />)
    fireEvent.click(screen.getByTitle('translation.title'))
    expect(useReaderState.getState().translationTarget).toBe(snapshot)
    expect(useReaderState.getState().selection).toBeNull()
  })
  it('stores the raw selection text with paragraph breaks when creating a highlight', async () => {
    act(() => useReaderState.setState({
      selection: { cfiRange: 'epubcfi(/6/4!/2)', text: '第一段 第二段', rawText: '第一段\n\n第二段', rect: RECT },
    }))
    render(<SelectionToolbar bookId="b1" />)
    fireEvent.click(screen.getByTitle('annotation.drawHighlight'))
    await waitFor(() => expect(createMutate).toHaveBeenCalledTimes(1))
    expect(createMutate.mock.calls[0][0].text).toBe('第一段\n\n第二段')
  })

  it('keeps the complete rawText beyond the former 800-character cap', async () => {
    act(() => useReaderState.setState({
      selection: { cfiRange: 'epubcfi(/6/4!/2)', text: 'x'.repeat(800), rawText: 'y'.repeat(900), rect: RECT },
    }))
    render(<SelectionToolbar bookId="b1" />)
    fireEvent.click(screen.getByTitle('annotation.drawHighlight'))
    await waitFor(() => expect(createMutate).toHaveBeenCalledTimes(1))
    expect(createMutate.mock.calls[0][0].text).toBe('y'.repeat(900))
  })

  it('stores the raw selection text when creating a note', async () => {
    act(() => useReaderState.setState({
      selection: { cfiRange: 'epubcfi(/6/4!/2)', text: '第一段 第二段', rawText: '第一段\n\n第二段', rect: RECT },
    }))
    render(<SelectionToolbar bookId="b1" />)
    fireEvent.click(screen.getByTitle('annotation.writeNote'))
    await waitFor(() => expect(screen.getByPlaceholderText('annotation.notePlaceholder')).toBeInTheDocument())
    fireEvent.change(screen.getByPlaceholderText('annotation.notePlaceholder'), { target: { value: '我的想法' } })
    fireEvent.click(screen.getByRole('button', { name: 'annotation.publish' }))
    await waitFor(() => expect(createMutate).toHaveBeenCalledTimes(1))
    expect(createMutate.mock.calls[0][0].text).toBe('第一段\n\n第二段')
  })

  it('keeps a fresh selection mounted while opening the note editor', async () => {
    const deselect = vi.fn()
    setSelection()
    render(
      <RendererContext.Provider value={{ renderer: { deselect } as never }}>
        <SelectionToolbar bookId="b1" />
      </RendererContext.Provider>,
    )

    fireEvent.click(screen.getByTitle('annotation.writeNote'))

    await waitFor(() => expect(screen.getByPlaceholderText('annotation.notePlaceholder')).toBeInTheDocument())
    expect(deselect).not.toHaveBeenCalled()
    expect(useReaderState.getState().selection).not.toBeNull()
  })

  it('hides an offscreen selection bubble without clearing its selection', () => {
    setSelection()
    const view = render(<SelectionToolbar bookId="b1" />)
    expect(screen.getByTitle('annotation.drawHighlight')).toBeInTheDocument()

    act(() => useReaderState.setState({ selection: { ...useReaderState.getState().selection!, visible: false } }))
    expect(screen.queryByTitle('annotation.drawHighlight')).not.toBeInTheDocument()
    expect(useReaderState.getState().selection?.cfiRange).toBe('epubcfi(/6/4!/2)')

    act(() => useReaderState.setState({ selection: { ...useReaderState.getState().selection!, rect: RECT, visible: true } }))
    expect(screen.getByTitle('annotation.drawHighlight')).toBeInTheDocument()
    view.unmount()
  })

  it('shows all enabled AI commands and hands a selected command to the AI panel', () => {
    act(() => useReaderState.setState({
      selection: {
        cfiRange: 'epubcfi(/6/4!/2)',
        text: '划线文本',
        rawText: '划线文本',
        paragraphText: '包含划线文本的段落',
        chapterIndex: 2,
        chapterTitle: '第三章',
        rect: RECT,
      },
      currentChapter: '当前章节',
      currentChapterIndex: 1,
    }))
    render(<SelectionToolbar bookId="b1" />)

    expect(screen.getByTitle('reader.aiChatSelection')).toBeInTheDocument()
    fireEvent.click(screen.getByTitle('reader.aiQuickCommands'))
    expect(screen.getByRole('menuitem', { name: '解释内容' })).toBeInTheDocument()
    expect(screen.getByRole('menuitem', { name: '总结章节' })).toBeInTheDocument()
    expect(screen.getByRole('menuitem', { name: '自定义指令' })).toBeInTheDocument()
    expect(screen.getByRole('menuitem', { name: '解释内容' }).querySelector('svg')).toBeNull()

    fireEvent.click(screen.getByRole('menuitem', { name: '解释内容' }))
    expect(useReaderState.getState()).toMatchObject({
      selection: null,
      activeNavTab: 'ai',
      sidebarOpen: true,
      aiPendingCommand: { id: 'explain', name: '解释内容', prompt: '解释：{SELTEXT}' },
      aiContext: expect.objectContaining({ chapterIndex: 2, chapterTitle: '第三章', paragraphText: '包含划线文本的段落' }),
    })
  })

  it('opens AI chat with the selection without running a quick command', () => {
    act(() => useReaderState.setState({
      selection: {
        cfiRange: 'epubcfi(/6/4!/2)',
        text: '划线文本',
        chapterIndex: 2,
        chapterTitle: '第三章',
        rect: RECT,
      },
      aiPendingCommand: { id: 'old', name: '旧指令', prompt: '不应发送的旧指令' },
    }))
    render(<SelectionToolbar bookId="b1" />)

    fireEvent.click(screen.getByTitle('reader.aiChatSelection'))

    expect(useReaderState.getState()).toMatchObject({
      selection: null,
      activeNavTab: 'ai',
      sidebarOpen: true,
      aiPendingCommand: null,
      aiContext: expect.objectContaining({ text: '划线文本', chapterIndex: 2, chapterTitle: '第三章' }),
    })
  })

  it('prevents duplicate highlight submissions while saving', async () => {
    let resolve!: (value: { data: AnnotationRes }) => void
    createMutate.mockReturnValue(new Promise<{ data: AnnotationRes }>((done) => { resolve = done }))
    setSelection()
    render(<SelectionToolbar bookId="b1" />)
    const button = screen.getByTitle('annotation.drawHighlight')
    fireEvent.click(button)
    fireEvent.click(button)
    expect(createMutate).toHaveBeenCalledOnce()
    expect(button).toBeDisabled()
    await act(async () => { resolve({ data: ANNOTATION }) })
  })

  it('does not apply an old highlight response to a new selection', async () => {
    let resolve!: (value: { data: AnnotationRes }) => void
    createMutate.mockReturnValue(new Promise<{ data: AnnotationRes }>((done) => { resolve = done }))
    setSelection()
    render(<SelectionToolbar bookId="b1" />)
    fireEvent.click(screen.getByTitle('annotation.drawHighlight'))
    setSelection('epubcfi(/6/8!/2)')
    await act(async () => { resolve({ data: ANNOTATION }) })
    expect(screen.getByTitle('annotation.drawHighlight')).toBeInTheDocument()
    expect(useReaderState.getState().selection?.cfiRange).toBe('epubcfi(/6/8!/2)')
  })

  it('restyles and deletes an existing annotation', async () => {
    annotationsData = [ANNOTATION]
    setSelection(ANNOTATION.cfiRange)
    render(<SelectionToolbar bookId="b1" />)
    fireEvent.click(screen.getByTitle('annotation.colorRed'))
    await waitFor(() => expect(updateMutate).toHaveBeenCalledWith({ id: 'a1', body: { color: 'red' } }))
    fireEvent.click(screen.getByTitle('annotation.deleteHighlight'))
    await waitFor(() => expect(deleteMutate).toHaveBeenCalledWith('a1'))
    await waitFor(() => expect(useReaderState.getState().selection).toBeNull())
  })

  it('creates a highlight alongside the idea from the multi-idea overlay instead of converting it', async () => {
    annotationsData = [
      { ...ANNOTATION, id: 'n1', type: 'note', note: '想法一' },
      { ...ANNOTATION, id: 'n2', type: 'note', note: '想法二' },
    ]
    setIdeaSelection(ANNOTATION.cfiRange)
    render(<SelectionToolbar bookId="b1" />)
    fireEvent.click(screen.getByTitle('annotation.drawHighlight'))
    await waitFor(() => expect(createMutate).toHaveBeenCalledTimes(1))
    expect(createMutate.mock.calls[0][0]).toMatchObject({ type: 'highlight', cfiRange: 'epubcfi(/6/4!/2)' })
    expect(updateMutate).not.toHaveBeenCalled()
  })

  it('opens the idea popover when clicking an idea marker even if a highlight exists on the same range', () => {
    annotationsData = [
      ANNOTATION,
      { ...ANNOTATION, id: 'a2', type: 'note', note: '我的想法内容' },
    ]
    setIdeaSelection(ANNOTATION.cfiRange)
    render(<SelectionToolbar bookId="b1" />)
    expect(screen.getByText('我的想法内容')).toBeInTheDocument()
    expect(screen.queryByTitle('annotation.deleteHighlight')).toBeNull()
  })

  it('opens the highlight toolbar when drag-selecting text that overlaps 4+ ideas and a highlight', () => {
    annotationsData = [
      ANNOTATION,
      { ...ANNOTATION, id: 'n1', type: 'note', note: '想法一' },
      { ...ANNOTATION, id: 'n2', type: 'note', note: '想法二' },
      { ...ANNOTATION, id: 'n3', type: 'note', note: '想法三' },
      { ...ANNOTATION, id: 'n4', type: 'note', note: '想法四' },
    ]
    setSelection(ANNOTATION.cfiRange)
    render(<SelectionToolbar bookId="b1" />)
    expect(screen.getByTitle('annotation.deleteHighlight')).toBeInTheDocument()
    expect(screen.queryByText('想法一')).toBeNull()
  })

  it('creates a separate idea annotation from the highlight bubble only on publish', async () => {
    window.localStorage.setItem('bd-reader-highlight-style', JSON.stringify({ colors: { squiggly: 'red' }, style: 'squiggly' }))
    annotationsData = [ANNOTATION]
    setSelection(ANNOTATION.cfiRange)
    render(<SelectionToolbar bookId="b1" />)
    fireEvent.click(screen.getByTitle('annotation.writeNote'))
    await waitFor(() => expect(screen.getByPlaceholderText('annotation.notePlaceholder')).toBeInTheDocument())
    // opening the editor must not persist anything yet
    expect(createMutate).not.toHaveBeenCalled()
    // the editor marks its range so the reader can draw the dashed underline
    expect(useReaderState.getState().noteEditorRange).toBe('epubcfi(/6/4!/2)')
    fireEvent.change(screen.getByPlaceholderText('annotation.notePlaceholder'), { target: { value: '我的想法' } })
    fireEvent.click(screen.getByRole('button', { name: 'annotation.publish' }))
    await waitFor(() => expect(createMutate).toHaveBeenCalledTimes(1))
    expect(createMutate.mock.calls[0][0]).toMatchObject({ type: 'note', color: 'amber', style: 'underline', cfiRange: 'epubcfi(/6/4!/2)', note: '我的想法' })
    expect(updateMutate).not.toHaveBeenCalled()
    expect(useReaderState.getState().noteEditorRange).toBeNull()
  })

  it('creates a new idea from the multi-idea overlay instead of editing the existing one', async () => {
    annotationsData = [
      { ...ANNOTATION, id: 'n1', type: 'note', note: '想法一' },
      { ...ANNOTATION, id: 'n2', type: 'note', note: '想法二' },
    ]
    setIdeaSelection(ANNOTATION.cfiRange)
    render(<SelectionToolbar bookId="b1" />)
    fireEvent.click(screen.getByTitle('annotation.writeNote'))
    await waitFor(() => expect(screen.getByPlaceholderText('annotation.notePlaceholder')).toBeInTheDocument())
    fireEvent.change(screen.getByPlaceholderText('annotation.notePlaceholder'), { target: { value: '再补一条' } })
    fireEvent.click(screen.getByRole('button', { name: 'annotation.publish' }))
    await waitFor(() => expect(createMutate).toHaveBeenCalledTimes(1))
    expect(createMutate.mock.calls[0][0]).toMatchObject({ type: 'note', cfiRange: 'epubcfi(/6/4!/2)', note: '再补一条' })
    expect(updateMutate).not.toHaveBeenCalled()
  })

  it('keeps the idea popover open after copying the note', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined)
    Object.assign(navigator, { clipboard: { writeText } })
    annotationsData = [{ ...ANNOTATION, type: 'note', note: '我的想法内容' }]
    setIdeaSelection(ANNOTATION.cfiRange)
    render(<SelectionToolbar bookId="b1" />)
    fireEvent.click(screen.getByTitle('annotation.copy'))
    await waitFor(() => expect(writeText).toHaveBeenCalledWith('我的想法内容'))
    expect(screen.getByText('我的想法内容')).toBeInTheDocument()
  })

  it('opens the popover for a single idea and opens the full list directly for 2+ ideas', () => {
    annotationsData = [{ ...ANNOTATION, id: 'n1', type: 'note', note: '想法一' }]
    setIdeaSelection(ANNOTATION.cfiRange)
    const { rerender } = render(<SelectionToolbar bookId="b1" />)
    expect(document.querySelector('[data-reader-idea]')).not.toBeNull()
    expect(screen.getByText('想法一')).toBeInTheDocument()

    // 2+ ideas open the full overlay list directly
    annotationsData = [
      { ...ANNOTATION, id: 'n1', type: 'note', note: '想法一' },
      { ...ANNOTATION, id: 'n2', type: 'note', note: '想法二' },
    ]
    rerender(<SelectionToolbar bookId="b1" />)
    expect(screen.getByText('想法一')).toBeInTheDocument()
    expect(screen.getByText('想法二')).toBeInTheDocument()
    expect(document.querySelector('[data-reader-idea]')).toBeNull()
  })

  it('opens the popover first for a single idea in sidebar mode and reserves sidebar space only after escalating', () => {
    useUiStore.setState({ ideaDisplayMode: 'sidebar' })
    annotationsData = [{ ...ANNOTATION, id: 'n1', type: 'note', note: '想法一' }]
    setIdeaSelection(ANNOTATION.cfiRange)
    const { unmount } = render(<SelectionToolbar bookId="b1" />)
    expect(document.querySelector('[data-reader-idea]')).not.toBeNull()
    expect(useReaderState.getState().ideaSidebarOpen).toBe(false)

    fireEvent.click(screen.getByLabelText('annotation.openIdeaDetail'))
    expect(document.querySelector('[data-reader-idea]')).toBeNull()
    expect(useReaderState.getState().ideaSidebarOpen).toBe(true)

    unmount()
    expect(useReaderState.getState().ideaSidebarOpen).toBe(false)
  })

  it('opens IdeaOverlay directly when an idea is opened without an inline anchor (e.g. from NotesPanel)', () => {
    annotationsData = [{ ...ANNOTATION, id: 'n1', type: 'note', note: '来自笔记面板的想法' }]
    act(() => useReaderState.setState({
      selection: { cfiRange: ANNOTATION.cfiRange, text: '划线文本', isIdea: true },
    }))
    render(<SelectionToolbar bookId="b1" />)
    expect(document.querySelector('[data-reader-idea]')).toBeNull()
    expect(screen.getByText('来自笔记面板的想法')).toBeInTheDocument()
  })

  it('discards a brand-new idea on cancel without persisting anything', async () => {
    setSelection()
    render(<SelectionToolbar bookId="b1" />)
    fireEvent.click(screen.getByTitle('annotation.writeNote'))
    await waitFor(() => expect(screen.getByPlaceholderText('annotation.notePlaceholder')).toBeInTheDocument())
    expect(useReaderState.getState().noteEditorRange).toBe('epubcfi(/6/4!/2)')
    fireEvent.keyDown(document.body, { key: 'Escape' })
    // the draft was never sent, so cancel needs no delete either
    expect(createMutate).not.toHaveBeenCalled()
    expect(deleteMutate).not.toHaveBeenCalled()
    // cancelling must dismiss the toolbar too, not just the editor
    await waitFor(() => expect(useReaderState.getState().selection).toBeNull())
    expect(useReaderState.getState().noteEditorRange).toBeNull()
  })

  it('keeps an existing idea when its editor is cancelled from the popover', async () => {
    annotationsData = [{ ...ANNOTATION, type: 'note', note: '已有想法' }]
    setIdeaSelection(ANNOTATION.cfiRange)
    render(<SelectionToolbar bookId="b1" />)
    fireEvent.click(screen.getByTitle('annotation.editNote'))
    await waitFor(() => expect(screen.getByPlaceholderText('annotation.notePlaceholder')).toBeInTheDocument())
    expect(useReaderState.getState().noteEditorRange).toBe('epubcfi(/6/4!/2)')
    fireEvent.keyDown(document.body, { key: 'Escape' })
    await waitFor(() => expect(screen.queryByPlaceholderText('annotation.notePlaceholder')).toBeNull())
    expect(deleteMutate).not.toHaveBeenCalled()
    await waitFor(() => expect(useReaderState.getState().selection).toBeNull())
    expect(useReaderState.getState().noteEditorRange).toBeNull()
  })

  it('stays open on the remaining idea when other ideas remain at the range after deletion', async () => {
    const note1 = { ...ANNOTATION, id: 'n1', type: 'note' as const, note: '想法一' }
    const note2 = { ...ANNOTATION, id: 'n2', type: 'note' as const, note: '想法二' }
    annotationsData = [note1, note2]
    setIdeaSelection(ANNOTATION.cfiRange)
    const { rerender } = render(<SelectionToolbar bookId="b1" />)
    fireEvent.click(screen.getAllByLabelText('annotation.openIdeaDetail')[0])
    expect(screen.getByTitle('annotation.editNote')).toBeInTheDocument()
    fireEvent.click(screen.getByTitle('reader.delete'))
    fireEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'reader.delete' }))
    await waitFor(() => expect(deleteMutate).toHaveBeenCalledWith('n1'))
    // Simulate the annotations refetch after deletion: only note2 remains
    annotationsData = [note2]
    rerender(<SelectionToolbar bookId="b1" />)
    expect(screen.getByText('想法二')).toBeInTheDocument()
    expect(useReaderState.getState().selection).not.toBeNull()
  })

  it('closes the popover when the last idea at the range is deleted', async () => {
    annotationsData = [{ ...ANNOTATION, type: 'note', note: '唯一想法' }]
    setIdeaSelection(ANNOTATION.cfiRange)
    render(<SelectionToolbar bookId="b1" />)
    fireEvent.click(screen.getByTitle('reader.delete'))
    fireEvent.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'reader.delete' }))
    await waitFor(() => expect(deleteMutate).toHaveBeenCalledWith('a1'))
    await waitFor(() => expect(useReaderState.getState().selection).toBeNull())
  })

  it('clamps caret and bar positions within bounds on narrow mobile viewports', () => {
    const originalInnerWidth = window.innerWidth
    try {
      window.innerWidth = 320
      const pos = popupPosition({ left: 300, top: 200, width: 80, height: 20 }, 356, 44)
      expect(pos.left).toBeGreaterThanOrEqual(8)
      expect(pos.left).toBeLessThanOrEqual(320 - 8)
      // Caret must be clamped within effective width bounds
      expect(pos.caretLeft).toBeLessThanOrEqual(320 - 16 - 16)
      expect(pos.caretLeft).toBeGreaterThanOrEqual(16)
    } finally {
      window.innerWidth = originalInnerWidth
    }
  })

  it('keeps delete action available on existing highlight even if highlight action is hidden', () => {
    annotationsData = [ANNOTATION]
    act(() => {
      useUiStore.setState({
        selectionToolbarOrder: ['highlight', 'translate', 'copy'],
        selectionToolbarHidden: ['highlight'],
      })
    })
    setSelection(ANNOTATION.cfiRange)
    render(<SelectionToolbar bookId="b1" />)
    expect(screen.getByTitle('annotation.deleteHighlight')).toBeInTheDocument()
  })
})

vi.mock('../features/reader/hooks/useIdeas', () => ({
  useIdeaComposer: () => ({ data: { data: { eligible: false, sourceReadable: false, defaultVisibility: 'private', revisionId: null } } }),
  useReaderIdeas: () => ({ data: { data: [] }, isError: false }),
  useIdeaDiscussion: () => ({ isPending: true }),
  useIdeaAction: () => ({ isPending: false }),
  useToggleIdeaLike: () => ({ mutate: vi.fn() }),
}))

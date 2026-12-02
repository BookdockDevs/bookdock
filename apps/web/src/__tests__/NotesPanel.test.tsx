import { describe, it, expect, vi, beforeEach } from 'vitest'
import { act, render as testingRender, screen, fireEvent } from '@testing-library/react'

import { QueryClient, QueryClientProvider } from '@tanstack/react-query'

vi.mock('@/hooks/useTranslation', () => ({ useTranslation: () => (key: string) => key }))
import type { ReactElement } from 'react'

function render(element: ReactElement) {
  const client = new QueryClient({ defaultOptions: { mutations: { retry: false } } })
  return testingRender(element, { wrapper: ({ children }) => <QueryClientProvider client={client}>{children}</QueryClientProvider> })
}

import type { AnnotationRes } from '@bookdock/shared'

import { useReaderApi } from '../features/reader/hooks/useReaderApi'
import { useReaderState } from '../features/reader/state/reader-state'
import { NotesPanel } from '../features/reader/components/NotesPanel'

const display = vi.fn()

vi.mock('../features/reader/hooks/useReaderApi', () => ({
  useReaderApi: vi.fn(),
}))

const deleteMutate = vi.fn()
const updateMutate = vi.fn()

vi.mock('../features/reader/hooks/useAnnotations', () => ({
  useDeleteAnnotation: () => ({ mutate: deleteMutate }),
  useUpdateAnnotation: () => ({ mutate: updateMutate }),
}))

vi.mock('@/api/hooks/reading-records', async (importOriginal) => {
  const original = await importOriginal<typeof import('@/api/hooks/reading-records')>()
  return { ...original, useBookReadingRecords: () => ({ data: undefined }) }
})

function makeAnnotation(overrides: Partial<AnnotationRes>): AnnotationRes {
  return {
    id: 'x',
    bookId: 'book-1',
    cfiRange: 'cfi:0',
    cfiAnchor: null,
    type: 'highlight',
    color: 'yellow',
    style: 'underline',
    text: '',
    note: null,
    chapter: null,
    chapterHref: null,
    createdAt: 0,
    updatedAt: 0,
    ...overrides,
  }
}

const ANNOTATIONS: AnnotationRes[] = [
  makeAnnotation({ id: 'h1', cfiRange: 'cfi:1', text: '直线划线甲', color: 'yellow', style: 'underline', chapter: '第一章', createdAt: 1000 }),
  makeAnnotation({ id: 'h2', cfiRange: 'cfi:2', text: '波浪划线乙', color: 'red', style: 'squiggly', chapter: '第二章', createdAt: 2000 }),
  makeAnnotation({ id: 'n1', cfiRange: 'cfi:3', type: 'note', text: '想法原文丙', note: '我的想法丙', color: 'blue', style: 'highlight', chapter: '第一章', createdAt: 3000 }),
  makeAnnotation({ id: 'b1', cfiRange: 'cfi:4', cfiAnchor: 'cfi-anchor', type: 'bookmark', text: '书签丁', chapter: '第二章', createdAt: 4000 }),
  makeAnnotation({ id: 'h3', cfiRange: 'cfi:5', text: '无章节划线', color: 'green', style: 'highlight', chapter: null, createdAt: 5000 }),
]

function renderPanel(onClose = vi.fn(), sort: 'chapter' | 'chapter-desc' | 'time-desc' | 'time-asc' = 'chapter') {
  return render(
    <NotesPanel items={ANNOTATIONS} total={ANNOTATIONS.length} sort={sort} onClose={onClose} chapterOrder={[{ label: '第一章', href: 'chapter:1' }, { label: '第二章', href: 'chapter:2' }]} bookId="book-1" />,
  )
}

describe('bookmark cards', () => {
  // A bookmark always captures 80 characters, so its card has to be able to
  // show them and has to offer the same expand affordance the other kinds have.
  beforeEach(() => {
    vi.mocked(useReaderApi).mockReturnValue({
      renderer: { display, pushPopupGuard: vi.fn(), popPopupGuard: vi.fn() },
    })
    display.mockClear()
    deleteMutate.mockClear()
    updateMutate.mockClear()
  })

  const LONG = '他走进屋子看见桌上放着一封信信封上没有任何署名窗外传来巷口小贩的叫卖声'
    + '他停在门口犹豫了很久最终还是没有伸手去拿而是转身走向窗边看着外面熙攘的人群和暮色中的屋檐'
  expect(LONG.length).toBe(79)

  function renderOne(overrides: Partial<AnnotationRes>, sort: 'chapter' | 'time-desc' = 'time-desc') {
    const item = makeAnnotation({ id: 'bm', type: 'bookmark', cfiAnchor: 'cfi-anchor', ...overrides })
    return render(
      <NotesPanel items={[item]} total={1} sort={sort} onClose={vi.fn()} chapterOrder={[{ label: '第三章', href: 'chapter:3' }]} bookId="book-1" />,
    )
  }

  it('shows bookmark context independently of the renamed title', () => {
    renderOne({ text: 'Renamed title', contextText: 'First paragraph\n\nSecond paragraph' })
    expect(screen.getByText('Renamed title')).toBeTruthy()
    const context = screen.getByText(/First paragraph/)
    const block = context.closest('p')!
    expect(Array.from(block.querySelectorAll('[data-note-paragraph]')).map((el) => el.textContent)).toEqual(['First paragraph', 'Second paragraph'])
  })

  it('renders single clean excerpt without duplicating prefix title when bookmark is not renamed', () => {
    renderOne({
      text: '清晨的阳光透过窗棂洒在书桌上，微风轻轻吹拂着窗纱',
      contextText: '清晨的阳光透过窗棂洒在书桌上，微风轻轻吹拂着窗纱，屋子里弥漫着淡淡的花香与草木气息…',
    })
    const elements = screen.getAllByText(/清晨的阳光透过窗棂洒在书桌上/)
    expect(elements).toHaveLength(1)
  })
})

describe('NotesPanel', () => {
  beforeEach(() => {
    vi.mocked(useReaderApi).mockReturnValue({
      renderer: { display, pushPopupGuard: vi.fn(), popPopupGuard: vi.fn() },
    })
    display.mockClear()
    deleteMutate.mockClear()
    updateMutate.mockClear()
  })

  it('groups items by chapter in book order with uncategorized last', () => {
    const { container } = renderPanel()
    const headers = Array.from(container.querySelectorAll('.font-semibold')).map((el) => el.textContent)
    expect(headers).toEqual(['第一章', '第二章', 'reader.uncategorized'])
    expect(screen.getByText('直线划线甲')).toBeInTheDocument()
    expect(screen.getByText('我的想法丙')).toBeInTheDocument()
    expect(screen.getByText('书签丁')).toBeInTheDocument()
  })

  it('waits for chapter order before showing chapter-grouped notes', () => {
    render(
      <NotesPanel
        items={ANNOTATIONS}
        total={ANNOTATIONS.length}
        sort="chapter"
        chapterOrder={[]}
        chapterOrderReady={false}
        bookId="book-1"
      />,
    )
    expect(screen.getByText('reader.loading')).toBeInTheDocument()
    expect(screen.queryByText('直线划线甲')).toBeNull()
  })

  it('keeps duplicate chapter labels in separate groups when hrefs differ', () => {
    const first = makeAnnotation({ id: 'duplicate-1', cfiRange: 'cfi:27-1', text: '第一次同名章节', chapter: '第二十七章', chapterHref: 'chapter:first-27' })
    const second = makeAnnotation({ id: 'duplicate-2', cfiRange: 'cfi:27-2', text: '第二次同名章节', chapter: '第二十七章', chapterHref: 'chapter:second-27' })
    render(
      <NotesPanel
        items={[first, second]}
        total={2}
        sort="chapter"
        chapterOrder={[{ label: '第二十七章', href: 'chapter:first-27' }, { label: '第二十七章', href: 'chapter:second-27' }]}
        bookId="book-1"
      />,
    )
    expect(screen.getAllByRole('button', { name: '第二十七章' })).toHaveLength(2)
    expect(screen.getByText('第一次同名章节')).toBeInTheDocument()
    expect(screen.getByText('第二次同名章节')).toBeInTheDocument()
  })

  it('navigates on click and keeps the panel open on pointer devices', () => {
    const onClose = vi.fn()
    renderPanel(onClose)
    fireEvent.click(screen.getByText('直线划线甲').closest('.group')!.querySelector('button[aria-label="annotation.jumpToSource"]')!)
    expect(display).toHaveBeenCalledWith('cfi:1')
    expect(onClose).not.toHaveBeenCalled()
    // bookmarks navigate by their persisted restore position
    fireEvent.click(screen.getByText('书签丁').closest('.group')!.querySelector('button[aria-label="annotation.jumpToSource"]')!)
    expect(display).toHaveBeenCalledWith('cfi:4')
  })

  it('clicking idea quote navigates to cfi while clicking idea body opens detail overlay', () => {
    const onClose = vi.fn()
    renderPanel(onClose)
    useReaderState.getState().setSelection(null)
    display.mockClear()

    // Clicking idea body opens idea overlay without navigating; no comments means initialDetailId is omitted
    fireEvent.click(screen.getByLabelText('annotation.openIdeaDetail'))
    expect(display).not.toHaveBeenCalled()
    expect(useReaderState.getState().selection).toEqual({
      cfiRange: 'cfi:3',
      text: '想法原文丙',
      isIdea: true,
    })

    // Clicking idea quote navigates to cfi
    display.mockClear()
    fireEvent.click(screen.getByText('想法原文丙').closest('div.ml-7')!.querySelector('button[aria-label="annotation.jumpToSource"]')!)
    expect(display).toHaveBeenCalledWith('cfi:3')
    expect(onClose).not.toHaveBeenCalled()
  })

  it('opens idea detail with initialDetailId only when idea has comments and is shared', () => {
    const withComments = makeAnnotation({
      id: 'nc',
      cfiRange: 'cfi:10',
      type: 'note',
      text: '有评论的想法',
      note: '想法内容',
      visibility: 'shared',
      commentCount: 3,
    })
    render(
      <NotesPanel items={[withComments]} total={1} sort="chapter" bookId="book-1" chapterOrder={[{ label: '第一章', href: 'chapter:1' }]} />,
    )
    useReaderState.getState().setSelection(null)
    fireEvent.click(screen.getByLabelText('annotation.openIdeaDetail'))
    expect(useReaderState.getState().selection).toEqual({
      cfiRange: 'cfi:10',
      text: '有评论的想法',
      initialDetailId: 'nc',
      isIdea: true,
    })
  })

  it('renames a bookmark via the context menu', () => {
    renderPanel()
    fireEvent.contextMenu(screen.getByText('书签丁'))
    fireEvent.click(screen.getByText('annotation.rename'))
    const textarea = screen.getByPlaceholderText('annotation.renamePlaceholder')
    fireEvent.change(textarea, { target: { value: '我的书签' } })
    fireEvent.keyDown(textarea, { key: 'Enter', ctrlKey: true })
    expect(updateMutate).toHaveBeenCalledWith({ id: 'b1', body: { text: '我的书签' } }, expect.objectContaining({ onSuccess: expect.any(Function), onError: expect.any(Function) }))
  })

  it('edits an idea note inline via the hover pencil', () => {
    renderPanel()
    fireEvent.click(screen.getByTitle('annotation.editNote'))
    const textarea = screen.getByPlaceholderText('annotation.notePlaceholder')
    fireEvent.change(textarea, { target: { value: '新的想法' } })
    fireEvent.keyDown(textarea, { key: 'Enter', ctrlKey: true })
    expect(updateMutate).toHaveBeenCalledWith({ id: 'n1', body: { note: '新的想法', visibility: undefined, imageIds: [], draftId: expect.any(String) } }, expect.objectContaining({ onSuccess: expect.any(Function), onError: expect.any(Function) }))
  })

  it('retains the draft on failed save and closes only after a successful retry', () => {
    renderPanel()
    fireEvent.click(screen.getByTitle('annotation.editNote'))
    const textarea = screen.getByPlaceholderText('annotation.notePlaceholder')
    fireEvent.change(textarea, { target: { value: 'Retry-safe draft' } })
    fireEvent.click(screen.getByText('annotation.save'))
    act(() => updateMutate.mock.calls.at(-1)![1].onError(new Error('Offline')))
    expect(textarea).toHaveValue('Retry-safe draft')
    expect(screen.getByRole('alert')).toHaveTextContent('annotation.editSaveFailed')
    fireEvent.click(screen.getByText('annotation.save'))
    act(() => updateMutate.mock.calls.at(-1)![1].onSuccess())
    expect(screen.queryByPlaceholderText('annotation.notePlaceholder')).toBeNull()
  })

  it('does not save an emptied inline edit', () => {
    renderPanel()
    fireEvent.click(screen.getByTitle('annotation.rename'))
    const textarea = screen.getByPlaceholderText('annotation.renamePlaceholder')
    fireEvent.change(textarea, { target: { value: '   ' } })
    fireEvent.keyDown(textarea, { key: 'Enter', ctrlKey: true })
    expect(updateMutate).not.toHaveBeenCalled()
    expect(screen.getByText('书签丁')).toBeInTheDocument()
  })

  it('clears custom bookmark title when saved with an empty value', () => {
    const item = makeAnnotation({ id: 'bm-custom', type: 'bookmark', text: '自定义标题', contextText: '这是一段正文内容' })
    render(
      <NotesPanel items={[item]} total={1} sort="chapter" onClose={vi.fn()} chapterOrder={[]} bookId="book-1" />,
    )
    fireEvent.click(screen.getByTitle('annotation.rename'))
    const textarea = screen.getByPlaceholderText('annotation.renamePlaceholder')
    expect(textarea).toHaveValue('自定义标题')
    fireEvent.change(textarea, { target: { value: '' } })
    fireEvent.click(screen.getByText('annotation.save'))
    expect(updateMutate).toHaveBeenCalledWith({ id: 'bm-custom', body: { text: '' } }, expect.objectContaining({ onSuccess: expect.any(Function), onError: expect.any(Function) }))
  })

  it('deletes any item via the context menu', () => {
    renderPanel()
    fireEvent.contextMenu(screen.getByText('直线划线甲'))
    expect(screen.queryByText('annotation.rename')).toBeNull()
    fireEvent.click(screen.getByText('reader.delete'))
    expect(deleteMutate).toHaveBeenCalledWith('h1', expect.objectContaining({ onError: expect.any(Function) }))
  })

  it('closes the context menu on a content-click relayed from the reading area', () => {
    renderPanel()
    fireEvent.contextMenu(screen.getByText('直线划线甲'))
    expect(screen.getByText('annotation.copy')).toBeInTheDocument()
    fireEvent(document, new CustomEvent('content-click', { bubbles: true }))
    expect(screen.queryByText('annotation.copy')).toBeNull()
  })

  it('shows expand toggle for long highlights and toggles expand state', () => {
    const longText = '这是一段超过六十五个字符的长文本划线，在阅读器侧栏中需要支持就地展开查看全文，而不是只能点击跳转。'.repeat(2)
    const longItem = makeAnnotation({ id: 'long-1', cfiRange: 'cfi:long', text: longText })
    render(<NotesPanel items={[longItem]} total={1} sort="chapter" chapterOrder={[]} bookId="book-1" />)
    const expandBtn = screen.getByText('annotation.expand')
    expect(expandBtn).toBeInTheDocument()
    fireEvent.click(expandBtn)
    expect(screen.getByText('annotation.collapse')).toBeInTheDocument()
  })
})

vi.mock('../features/reader/hooks/useIdeas', () => ({
  useIdeaComposer: () => ({ data: { data: { eligible: false, sourceReadable: false, defaultVisibility: 'private', revisionId: null } } }),
  useReaderIdeas: () => ({ data: { data: [] }, isError: false }),
  useIdeaDiscussion: () => ({ isPending: true }),
  useIdeaAction: () => ({ isPending: false }),
}))

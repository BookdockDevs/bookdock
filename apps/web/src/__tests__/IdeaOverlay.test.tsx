import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { render as testingRender, screen, fireEvent, act } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import type { ReactElement } from 'react'

vi.mock('@/hooks/useTranslation', () => ({ useTranslation: () => (key: string) => key }))

function render(element: ReactElement) {
  const client = new QueryClient({ defaultOptions: { mutations: { retry: false } } })
  return testingRender(element, { wrapper: ({ children }) => <QueryClientProvider client={client}>{children}</QueryClientProvider> })
}

import type { AnnotationRes } from '@bookdock/shared'

vi.mock('@tanstack/react-router', () => ({
  Link: ({ children, to, search, onClick, className }: { children: React.ReactNode; to: string; search?: { userId?: string }; onClick?: React.MouseEventHandler<HTMLAnchorElement>; className?: string }) => (
    <a href={`${to}${search?.userId ? `?userId=${search.userId}` : ''}`} onClick={onClick} className={className}>{children}</a>
  ),
}))

import { IdeaOverlay, type IdeaEntry } from '../features/reader/components/IdeaOverlay'
import { useUiStore } from '../stores/ui.store'

function makeAnnotation(overrides?: Partial<AnnotationRes>): AnnotationRes {
  return {
    id: 'ann1',
    bookId: 'book1',
    cfiRange: 'epubcfi(/6/2!/4/2/1:0,/4/2/1:10)',
    cfiAnchor: null,
    type: 'note',
    color: 'yellow',
    style: 'highlight',
    text: 'quote text',
    note: 'a thought',
    chapter: null,
    createdAt: 1720000000000,
    updatedAt: 1720000000000,
    ...overrides,
  }
}

function renderOverlay(props?: Partial<Parameters<typeof IdeaOverlay>[0]>) {
  const entry: IdeaEntry = { annotation: makeAnnotation(), authorId: 'u1', authorName: 'Reader', own: true }
  return render(
    <IdeaOverlay bookId="book1"
      entries={[entry]}
      quoteText="quote text"
      onCopyQuote={vi.fn()}
      onHighlight={vi.fn()}
      onWriteNote={vi.fn()}
      onAiChat={vi.fn()}
      onShareQuote={vi.fn()}
      onSearch={vi.fn()}
      onCopyNote={vi.fn()}
      onShareNote={vi.fn()}
      onEdit={vi.fn()}
      onDelete={vi.fn()}
      onClose={vi.fn()}
      {...props}
    />,
  )
}

describe('IdeaOverlay', () => {
  beforeEach(() => {
    useUiStore.getState().setIdeaDisplayMode('modal')
  })

  afterEach(() => {
    delete (HTMLElement.prototype as { scrollHeight?: number }).scrollHeight
    delete (HTMLElement.prototype as { clientHeight?: number }).clientHeight
  })

  it('links the idea author from both the card and detail header without opening the idea', () => {
    renderOverlay()

    const cardAuthor = screen.getByRole('link', { name: 'Reader' })
    expect(cardAuthor).toHaveAttribute('href', '/profile?userId=u1')
    fireEvent.click(cardAuthor)
    expect(screen.queryByText(/annotation\.publishedAt/)).not.toBeInTheDocument()

    fireEvent.click(screen.getByLabelText('annotation.openIdeaDetail'))
    const detailAuthor = screen.getByRole('link', { name: 'Reader' })
    expect(detailAuthor).toHaveAttribute('href', '/profile?userId=u1')
  })

  it('refreshes the selected idea avatar and actions when entries change', () => {
    const entry: IdeaEntry = { annotation: makeAnnotation(), authorAvatarKey: 'ab/old.gif', own: true }
    const onShareNote = vi.fn()
    const props = {
      entries: [entry], onCopyQuote: vi.fn(), onHighlight: vi.fn(), onWriteNote: vi.fn(), onAiChat: vi.fn(),
      onShareQuote: vi.fn(), onSearch: vi.fn(), onCopyNote: vi.fn(), onShareNote, onEdit: vi.fn(), onDelete: vi.fn(), onClose: vi.fn(),
    }
    const { rerender } = render(<IdeaOverlay bookId="book1" {...props} />)
    fireEvent.click(screen.getByLabelText('annotation.openIdeaDetail'))
    const updated = { ...entry, authorAvatarKey: 'cd/new.gif' }
    rerender(<IdeaOverlay bookId="book1" {...props} entries={[updated]} />)
    expect(document.querySelector('img')).toHaveAttribute('src', '/api/v1/avatars/cd/new.gif')
    fireEvent.click(screen.getByTitle('annotation.share'))
    expect(onShareNote).toHaveBeenCalledWith(updated)
    rerender(<IdeaOverlay bookId="book1" {...props} entries={[{ ...updated, authorAvatarKey: null }]} />)
    expect(document.querySelector('img')).toBeNull()
  })

  it('jumps to source text when the detail quote block is clicked', () => {
    const onJump = vi.fn()
    renderOverlay({ onJump, initialDetailId: 'ann1' })
    const quoteBlock = screen.getByRole('button', { name: 'annotation.jumpToSource' })
    fireEvent.click(quoteBlock)
    expect(onJump).toHaveBeenCalledTimes(1)
  })

  it('triggers like toggle directly from the idea card action button', () => {
    const onToggleLike = vi.fn()
    renderOverlay({ onToggleLike })
    const likeBtn = screen.getByTitle('comment.like')
    fireEvent.click(likeBtn)
    expect(onToggleLike).toHaveBeenCalledTimes(1)
  })

  it('supports in-situ idea creation in sidebar mode', async () => {
    useUiStore.getState().setIdeaDisplayMode('sidebar')
    const onSaveIdea = vi.fn().mockResolvedValue(undefined)
    renderOverlay({ onSaveIdea })

    const trigger = screen.getByText('annotation.writeNote')
    act(() => {
      fireEvent.click(trigger)
    })

    const textarea = screen.getByLabelText('annotation.notePlaceholder')
    act(() => {
      fireEvent.change(textarea, { target: { value: 'My inline thought' } })
    })

    const publishBtn = screen.getByText('annotation.publish')
    await act(async () => {
      fireEvent.click(publishBtn)
    })

    expect(onSaveIdea).toHaveBeenCalledWith('My inline thought', 'private', expect.objectContaining({ imageIds: [], draftId: expect.any(String) }))
    useUiStore.getState().setIdeaDisplayMode('modal')
  })

  it('handles stepped Escape key in sidebar mode', () => {
    useUiStore.getState().setIdeaDisplayMode('sidebar')
    const onClose = vi.fn()
    renderOverlay({ onClose })

    // Step 1: Open inline discussion
    const openBtn = screen.getByLabelText('annotation.openIdeaDetail')
    fireEvent.click(openBtn)
    expect(screen.getByLabelText('annotation.collapse')).toBeInTheDocument()

    // Escape collapses discussion first, does not call onClose
    fireEvent.keyDown(window, { key: 'Escape' })
    expect(screen.getByLabelText('annotation.openIdeaDetail')).toBeInTheDocument()
    expect(onClose).not.toHaveBeenCalled()

    // Step 2: Next Escape closes sidebar
    fireEvent.keyDown(window, { key: 'Escape' })
    expect(onClose).toHaveBeenCalledTimes(1)

    useUiStore.getState().setIdeaDisplayMode('modal')
  })
})

vi.mock('../features/reader/hooks/useIdeas', () => ({
  useIdeaComposer: () => ({ data: { data: { eligible: false, sourceReadable: false, defaultVisibility: 'private', revisionId: null } } }),
  useReaderIdeas: () => ({ data: { data: [] }, isError: false }),
  useIdeaDiscussion: () => ({ isPending: true }),
  useIdeaAction: () => ({ isPending: false }),
}))

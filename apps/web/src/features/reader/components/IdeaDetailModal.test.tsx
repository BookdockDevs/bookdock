import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { AnnotationRes } from '@bookdock/shared'

import { useReaderState } from '@/features/reader/state/reader-state'

import IdeaDetailModal from './IdeaDetailModal'

const mocks = vi.hoisted(() => ({
  navigate: vi.fn(),
  locationAvailable: true,
  own: true,
  canDelete: true,
  updateMutate: vi.fn(),
  deleteMutate: vi.fn(),
}))
vi.mock('@tanstack/react-router', async () => ({
  ...(await import('@/__tests__/mocks/router-link')),
  useNavigate: () => mocks.navigate,
}))

vi.mock('@/hooks/useTranslation', () => ({ useTranslation: () => (key: string) => key }))
vi.mock('./IdeaDiscussionPanel', () => ({ default: () => <div>Retained discussion</div> }))
vi.mock('./share/ShareCardDialog', () => ({ default: ({ fallbackTitle }: { fallbackTitle?: string }) => <div>Share card: {fallbackTitle}</div> }))
vi.mock('../hooks/useAnnotations', () => ({
  useAnnotations: () => ({ data: undefined, isPending: false, isError: false }),
  useUpdateAnnotation: () => ({ mutate: mocks.updateMutate, isPending: false }),
  useDeleteAnnotation: () => ({ mutate: mocks.deleteMutate, isPending: false }),
}))
vi.mock('../hooks/useIdeas', () => ({
  useIdeaAction: () => ({ mutate: vi.fn() }),
  useIdeaComposer: () => ({ data: { data: { eligible: true, sourceReadable: true, defaultVisibility: 'private', revisionId: null } } }),
  useIdeaDiscussion: () => ({ data: { data: { idea: {
    annotation: { id: 'idea', bookId: 'book', type: 'note', text: 'Retained quotation', note: 'Retained idea', cfiRange: 'cfi', createdAt: 1, updatedAt: 1 } as AnnotationRes,
    author: { id: 'author', name: 'Writer', avatarKey: null }, own: mocks.own, canDelete: mocks.canDelete,
    liked: false, likeCount: 0, commentCount: 0, locationAvailable: mocks.locationAvailable,
  } } }, isPending: false, isError: false }),
}))

describe('retained idea detail', () => {
  beforeEach(() => {
    mocks.locationAvailable = true
    mocks.own = true
    mocks.canDelete = true
    mocks.updateMutate.mockReset()
    mocks.deleteMutate.mockReset()
    useReaderState.setState({ shareTarget: null })
  })

  it('returns an activity idea jump to the same profile filter and history entry', () => {
    const readerReturn = { to: '/profile' as const, sourceHistoryIndex: 3, search: { userId: 'reader-1', activity: 'idea' as const } }
    mocks.navigate.mockReset()
    render(<QueryClientProvider client={new QueryClient()}><IdeaDetailModal ideaId="idea" bookVersionId="book" title="Book" theme="app" readerReturn={readerReturn} onClose={vi.fn()} /></QueryClientProvider>)

    fireEvent.click(screen.getByRole('button', { name: 'annotation.jumpToSource' }))

    const [navigation] = mocks.navigate.mock.calls[0] as [{ state: (previous: object) => object; search: { annotation: string }; params: { id: string } }]
    expect(navigation.params).toEqual({ id: 'book' })
    expect(navigation.search).toEqual({ annotation: 'idea' })
    expect(navigation.state({})).toEqual({ readerReturn })
  })

  it.each([true, false])('keeps the detail readable and gates the original quotation on source availability: %s', (sourceAvailable) => {
    render(<QueryClientProvider client={new QueryClient()}><IdeaDetailModal ideaId="idea" bookVersionId="book" title="Book" theme="app" sourceAvailable={sourceAvailable} onClose={vi.fn()} /></QueryClientProvider>)
    expect(screen.getByText('Retained idea')).toBeInTheDocument()
    expect(screen.getByText('Retained quotation')).toBeInTheDocument()
    expect(screen.getByText('Retained discussion')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'annotation.jumpToSource' }) !== null).toBe(sourceAvailable)
  })

  it('keeps retained detail readable but blocks a jump when the current source is not readable', () => {
    mocks.locationAvailable = false
    render(<QueryClientProvider client={new QueryClient()}><IdeaDetailModal ideaId="idea" bookVersionId="book" title="Book" theme="app" onClose={vi.fn()} /></QueryClientProvider>)

    expect(screen.getByText('Retained idea')).toBeInTheDocument()
    expect(screen.getByText('Retained quotation')).toBeInTheDocument()
    expect(screen.getByText('Retained discussion')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'annotation.jumpToSource' })).not.toBeInTheDocument()
  })

  it('provides self-contained edit, share, and delete actions for own ideas when callbacks are omitted', () => {
    const onClose = vi.fn()
    mocks.deleteMutate.mockImplementation((_id, options?: { onSuccess?: () => void }) => options?.onSuccess?.())
    render(<QueryClientProvider client={new QueryClient()}><IdeaDetailModal ideaId="idea" bookVersionId="book" title="Book" theme="app" onClose={onClose} /></QueryClientProvider>)

    // Self-contained share opens ShareCardDialog
    fireEvent.click(screen.getByTitle('annotation.share'))
    expect(screen.getByText('Share card: Book')).toBeInTheDocument()

    // Self-contained edit opens inline editor and saves
    fireEvent.click(screen.getByTitle('annotation.editNote'))
    const textarea = screen.getByPlaceholderText('annotation.notePlaceholder')
    fireEvent.change(textarea, { target: { value: 'Updated idea' } })
    fireEvent.click(screen.getByRole('button', { name: 'annotation.save' }))
    expect(mocks.updateMutate).toHaveBeenCalledWith(
      expect.objectContaining({ id: 'idea', body: expect.objectContaining({ note: 'Updated idea' }) }),
      expect.any(Object),
    )

    // Exit edit mode and test delete confirmation
    fireEvent.click(screen.getByRole('button', { name: 'annotation.cancel' }))
    fireEvent.click(screen.getByTitle('reader.delete'))
    expect(screen.getByText('archive.deleteIdeaTitle')).toBeInTheDocument()
    const deleteButtons = screen.getAllByRole('button', { name: 'reader.delete' })
    fireEvent.click(deleteButtons[deleteButtons.length - 1])
    expect(mocks.deleteMutate).toHaveBeenCalledWith('idea', expect.any(Object))
    expect(onClose).toHaveBeenCalled()
  })

  it('shows only delete (not edit or share) for another user idea when canDelete is true', () => {
    mocks.own = false
    mocks.canDelete = true
    render(<QueryClientProvider client={new QueryClient()}><IdeaDetailModal ideaId="idea" bookVersionId="book" title="Book" theme="app" onClose={vi.fn()} /></QueryClientProvider>)

    expect(screen.queryByTitle('annotation.editNote')).not.toBeInTheDocument()
    expect(screen.queryByTitle('annotation.share')).not.toBeInTheDocument()
    expect(screen.getByTitle('reader.delete')).toBeInTheDocument()
  })

  it('hides edit, share, and delete when viewer is neither owner nor moderator', () => {
    mocks.own = false
    mocks.canDelete = false
    render(<QueryClientProvider client={new QueryClient()}><IdeaDetailModal ideaId="idea" bookVersionId="book" title="Book" theme="app" onClose={vi.fn()} /></QueryClientProvider>)

    expect(screen.queryByTitle('annotation.editNote')).not.toBeInTheDocument()
    expect(screen.queryByTitle('annotation.share')).not.toBeInTheDocument()
    expect(screen.queryByTitle('reader.delete')).not.toBeInTheDocument()
  })
})

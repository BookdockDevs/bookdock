import { describe, it, expect, vi, beforeEach } from 'vitest'
import { act, render, screen, fireEvent } from '@testing-library/react'
import type { AnnotationRes, ContentFile } from '@bookdock/shared'

vi.mock('@/hooks/useTranslation', () => ({
  useTranslation: () => (key: string, params?: Record<string, unknown>) =>
    params ? `${key}:${JSON.stringify(params)}` : key,
}))

vi.mock('@tanstack/react-router', () => ({
  Link: ({ children, to, search, onClick, className }: { children: React.ReactNode; to: string; search?: { userId?: string }; onClick?: React.MouseEventHandler<HTMLAnchorElement>; className?: string }) => (
    <a href={`${to}${search?.userId ? `?userId=${search.userId}` : ''}`} onClick={onClick} className={className}>{children}</a>
  ),
}))

import { useUiStore } from '@/stores/ui.store'
import { RendererContext } from '../features/reader/hooks/useReaderApi'
import { IdeaPopover } from '../features/reader/components/IdeaPopover'
import type { IdeaEntry } from '../features/reader/components/IdeaOverlay'

const TARGET = {
  cfiRange: 'epubcfi(/6/4!/2)',
  text: '原文内容',
  rect: { left: 120, top: 240, width: 180, height: 24 },
}

function makeNote(overrides?: Partial<AnnotationRes>): AnnotationRes {
  return {
    id: 'n1',
    bookId: 'b1',
    cfiRange: TARGET.cfiRange,
    cfiAnchor: null,
    type: 'note',
    color: 'amber',
    style: 'underline',
    text: TARGET.text,
    note: '一条简短的想法',
    chapter: '第1章',
    createdAt: Date.now() - 120_000,
    updatedAt: Date.now() - 120_000,
    ...overrides,
  }
}

function makeImage(id: string): ContentFile {
  return {
    id,
    name: `${id}.png`,
    mimeType: 'image/png',
    size: 1024,
    url: `/api/v1/content-files/${id}`,
    width: 100,
    height: 100,
    createdAt: 0,
  }
}

function renderPopover(props?: Partial<Parameters<typeof IdeaPopover>[0]>) {
  const entry: IdeaEntry = { annotation: makeNote(), authorId: 'u1', authorName: '自己', own: true }
  const handlers = {
    onEdit: vi.fn(),
    onCopy: vi.fn(),
    onShare: vi.fn(),
    onDelete: vi.fn(),
    onWriteOwnIdea: vi.fn(),
    onOpenDetail: vi.fn(),
    onClose: vi.fn(),
  }
  const view = render(
    <IdeaPopover
      target={TARGET}
      entry={entry}
      local={false}
      {...handlers}
      {...props}
    />,
  )
  return { ...view, ...handlers, entry }
}

beforeEach(() => {
  vi.clearAllMocks()
})

describe('IdeaPopover', () => {
  it('omits header and detail bar for a single short private own idea', () => {
    renderPopover()
    expect(screen.getByText('一条简短的想法')).toBeInTheDocument()
    expect(screen.getByTitle('annotation.editNote')).toBeInTheDocument()
    expect(screen.getByTitle('annotation.copy')).toBeInTheDocument()
    expect(screen.getByTitle('annotation.share')).toBeInTheDocument()
    expect(screen.getByTitle('reader.delete')).toBeInTheDocument()
    expect(screen.queryByText('annotation.viewDetail')).toBeNull()
  })

  it('shows detail entry with stats when a shared idea has likes or comments', () => {
    const entry: IdeaEntry = {
      annotation: makeNote({ visibility: 'shared' }),
      own: true,
      likeCount: 3,
      commentCount: 2,
    }
    const { onOpenDetail } = renderPopover({ entry })
    const detailBtn = screen.getByText('annotation.popoverStats:{"likes":3,"comments":2}')
    fireEvent.click(detailBtn)
    expect(onOpenDetail).toHaveBeenCalledWith(entry)
  })

  it('shows write-my-idea and author link for friend ideas', () => {
    const friendEntry: IdeaEntry = {
      annotation: makeNote({ id: 'f1', visibility: 'shared', note: '书友的批注' }),
      authorId: 'u2',
      authorName: '林远',
      own: false,
      likeCount: 0,
      commentCount: 0,
    }
    const { onWriteOwnIdea, onOpenDetail } = renderPopover({ entry: friendEntry })
    expect(screen.getByRole('link', { name: '林远' })).toHaveAttribute('href', '/profile?userId=u2')
    expect(screen.queryByTitle('annotation.editNote')).toBeNull()
    fireEvent.click(screen.getByText('annotation.writeMyIdea'))
    expect(onWriteOwnIdea).toHaveBeenCalledTimes(1)
    fireEvent.click(screen.getByText('annotation.viewDetail'))
    expect(onOpenDetail).toHaveBeenCalledWith(friendEntry)
  })

  it('caps image thumbnails at 3 and opens detail on overflow badge click', () => {
    const images = [makeImage('i1'), makeImage('i2'), makeImage('i3'), makeImage('i4'), makeImage('i5')]
    const entry: IdeaEntry = {
      annotation: makeNote({ images }),
      own: true,
    }
    const { onOpenDetail } = renderPopover({ entry })
    expect(screen.getAllByRole('img')).toHaveLength(3)
    const overflow = screen.getByText('+2')
    fireEvent.click(overflow)
    expect(onOpenDetail).toHaveBeenCalledWith(entry)
  })

  it('follows scroll via translateY in scroll mode and closes when the anchor leaves the viewport', () => {
    useUiStore.setState({ readingMode: 'scroll' })
    let follow: (deltaY: number, visible: boolean) => void = () => {}
    const stop = vi.fn()
    const followSelectionScroll = vi.fn((callback: typeof follow) => {
      follow = callback
      callback(0, true)
      return stop
    })
    const onClose = vi.fn()
    const entry: IdeaEntry = { annotation: makeNote(), authorId: 'u1', authorName: '自己', own: true }
    const view = render(
      <RendererContext.Provider value={{ renderer: { on: vi.fn(() => () => {}), followSelectionScroll } as never }}>
        <IdeaPopover
          target={TARGET}
          entry={entry}
          local={false}
          onEdit={vi.fn()}
          onCopy={vi.fn()}
          onShare={vi.fn()}
          onDelete={vi.fn()}
          onWriteOwnIdea={vi.fn()}
          onOpenDetail={vi.fn()}
          onClose={onClose}
        />
      </RendererContext.Provider>,
    )

    expect(followSelectionScroll).toHaveBeenCalledWith(expect.any(Function), TARGET.cfiRange)
    const popup = document.querySelector('[data-reader-idea]') as HTMLElement
    act(() => follow(-36, true))
    expect(popup.style.transform).toBe('translateY(-36px)')
    expect(onClose).not.toHaveBeenCalled()

    act(() => follow(-420, false))
    expect(onClose).toHaveBeenCalledTimes(1)

    view.unmount()
    expect(stop).toHaveBeenCalled()
    useUiStore.setState({ readingMode: 'page' })
  })
})

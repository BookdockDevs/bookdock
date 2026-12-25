import { beforeEach, describe, it, expect, vi } from 'vitest'
import type { ReactNode } from 'react'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { ReaderHeader } from '../features/reader/components/ReaderHeader'
import { IDLE_TTS_STATE, TtsSessionContext } from '../features/reader/hooks/tts-session-context'
import { AutoReadingSessionContext, IDLE_AUTO_READING_STATE } from '../features/reader/hooks/auto-reading-session-context'
import type { AutoReadingController } from '../features/reader/lib/auto-reading'
import type { TtsController } from '../features/reader/lib/tts-controller'

const { mockReaderGo, mockReaderNavigate, mockReaderLocation } = vi.hoisted(() => ({
  mockReaderGo: vi.fn(),
  mockReaderNavigate: vi.fn(),
  mockReaderLocation: { state: {} as { __TSR_index?: number; readerReturn?: { to: '/profile'; sourceHistoryIndex?: number; search?: { userId?: string; activity?: 'all' | 'idea' | 'review' } } } },
}))

vi.mock('@/hooks/useTranslation', () => ({
  useTranslation: () => (key: string) => key,
}))

vi.mock('@tanstack/react-router', () => ({
  Link: ({ children, onClick, ['aria-label']: ariaLabel }: { children: ReactNode; onClick?: React.MouseEventHandler<HTMLAnchorElement>; 'aria-label'?: string }) => <a href="/" aria-label={ariaLabel} onClick={onClick}>{children}</a>,
  useNavigate: () => mockReaderNavigate,
  useLocation: () => mockReaderLocation,
  useRouter: () => ({
    history: {
      canGoBack: () => false,
      back: vi.fn(),
      go: mockReaderGo,
    },
  }),
}))

describe('ReaderHeader', () => {
  beforeEach(() => {
    mockReaderNavigate.mockReset()
    mockReaderGo.mockReset()
    mockReaderLocation.state = {}
  })

  it('returns to the profile source recorded on reader entry', () => {
    mockReaderLocation.state = { __TSR_index: 2, readerReturn: { to: '/profile', sourceHistoryIndex: 1, search: { userId: 'reader', activity: 'idea' } } }
    render(<ReaderHeader title="测试书籍" visible />)

    fireEvent.click(screen.getByRole('link', { name: 'reader.backToPrevious' }))

    expect(mockReaderGo).toHaveBeenCalledWith(-1)
    expect(mockReaderNavigate).not.toHaveBeenCalled()
  })

  it('uses the toolbar estimate as a fallback for the page header and footer', () => {
    const { rerender } = render(<ReaderHeader visible estimatedMinutes={8} />)

    expect(screen.getByText('readingGoals.minutesOnly')).toBeInTheDocument()
    rerender(<ReaderHeader visible estimatedMinutes={8} chapterTimeInMarginals />)
    expect(screen.queryByText('readingGoals.minutesOnly')).not.toBeInTheDocument()
    rerender(<ReaderHeader visible estimatedMinutes={8} chapterTimeInMarginals={false} />)
    expect(screen.getByText('readingGoals.minutesOnly')).toBeInTheDocument()
  })

  it('notifies onAutoReadingStart when auto reading begins so the reader can unpin the chrome', async () => {
    const start = vi.fn(async () => {})
    const onAutoReadingStart = vi.fn()
    render(
      <AutoReadingSessionContext.Provider
        value={{ controller: { start } as unknown as AutoReadingController, state: IDLE_AUTO_READING_STATE }}
      >
        <ReaderHeader
          title="测试书籍"
          visible
          autoReadingOpen
          onToggleAutoReading={vi.fn()}
          onAutoReadingStart={onAutoReadingStart}
        />
      </AutoReadingSessionContext.Provider>,
    )

    fireEvent.click(screen.getByText('reader.autoReadingStart'))
    expect(start).toHaveBeenCalledTimes(1)
    await waitFor(() => expect(onAutoReadingStart).toHaveBeenCalledTimes(1))
  })

  it('notifies onTtsStart synchronously when TTS begins so the reader can unpin the chrome', () => {
    const start = vi.fn(async () => {})
    const onTtsStart = vi.fn()
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(
      <QueryClientProvider client={queryClient}>
        <TtsSessionContext.Provider
          value={{ controller: { start } as unknown as TtsController, state: IDLE_TTS_STATE }}
        >
          <ReaderHeader
            title="测试书籍"
            visible
            ttsOpen
            onToggleTts={vi.fn()}
            onTtsStart={onTtsStart}
          />
        </TtsSessionContext.Provider>
      </QueryClientProvider>,
    )

    fireEvent.click(screen.getByText('reader.ttsPlay'))
    expect(start).toHaveBeenCalledTimes(1)
    expect(onTtsStart).toHaveBeenCalledTimes(1)
  })

  it('stops click propagation to prevent triggering page turns', () => {
    const onParentClick = vi.fn()
    const { container } = render(
      <div onClick={onParentClick}>
        <ReaderHeader title="测试书籍" visible />
      </div>,
    )
    const header = container.querySelector('header')!
    fireEvent.click(header)
    expect(onParentClick).not.toHaveBeenCalled()
  })
})
vi.mock('@/features/notifications/components/NotificationBell', () => ({ default: () => null }))

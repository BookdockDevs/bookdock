import { fireEvent, render, screen, within } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('@/hooks/useTranslation', () => ({ useTranslation: () => (key: string) => key }))

import type { ReadingLedgerRes } from '@bookdock/shared'

import StatsPanel from '@/features/reader/components/StatsPanel'

const state = vi.hoisted(() => ({
  ledger: null as ReadingLedgerRes | null,
  bookProgress: null as number | null,
  error: false,
  pending: false,
  statsPending: false,
  sessionsPending: false,
  statsVersion: 1,
  sessionsVersion: 1,
  retry: vi.fn(),
}))
const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })

function renderPanel(bookId = 'b1') {
  return render(<QueryClientProvider client={queryClient}><StatsPanel bookId={bookId} /></QueryClientProvider>)
}
vi.mock('@/api/hooks/reading-records', async (original) => ({
  ...await original<typeof import('@/api/hooks/reading-records')>(),
  useReadingLedger: () => ({ data: { data: state.ledger }, isPending: state.pending, isError: state.error, isFetching: false, refetch: state.retry }),
  useDeleteSession: () => ({ mutateAsync: vi.fn(), isPending: false }),
  useBookReadingLedgerStats: () => ({
    data: state.statsPending ? undefined : { data: { dataVersion: state.statsVersion, totalSeconds: state.ledger?.totalSeconds ?? 0, totalWordsRead: 0, wordState: 'known', readingDays: state.ledger?.totalSeconds ? 2 : 0, daily: [], hourly: [], legacyDaily: [] } },
    isPending: state.statsPending,
    refetch: state.retry, isFetching: false,
  }),
  useBookReadingSessions: () => ({
    data: state.sessionsPending ? undefined : { pages: [{ data: { dataVersion: state.sessionsVersion, items: state.ledger?.sessions ?? [], nextCursor: null, hasMore: false } }] },
    isPending: state.sessionsPending,
    hasNextPage: false, fetchNextPage: vi.fn(), isFetchingNextPage: false, refetch: state.retry, isFetching: false,
  }),
}))
vi.mock('@tanstack/react-router', () => ({ Link: ({ children, search, to, ...props }: { children: React.ReactNode; to: string; search: unknown }) => <a href={to} data-search={JSON.stringify(search)} {...props}>{children}</a> }))
vi.mock('@/features/library/hooks', () => ({
  useBook: () => ({ data: state.bookProgress !== null ? { data: { progress: state.bookProgress } } : null, isPending: false, isError: false }),
}))
vi.mock('@/features/reader/components/AddRecordDialog', () => ({ default: () => <div data-testid="quick-add" /> }))

beforeEach(() => {
  vi.clearAllMocks()
  queryClient.clear()
  state.bookProgress = null
  state.error = false
  state.pending = false
  state.statsPending = false
  state.sessionsPending = false
  state.statsVersion = 1
  state.sessionsVersion = 1
  state.ledger = {
    bookId: 'b1', dataVersion: 1, title: 'A book', author: 'An author', sourceAvailable: true, currentRoundId: 'r2', coverage: 0.25, totalSeconds: 9000,
    legacyCoverage: true, legacyDaily: [{ date: '2026-10-16', durationSeconds: 3600 }], legacyIntervals: [[0, 0.1]], legacyWordCount: 10000,
    rounds: [
      { id: 'r2', ordinal: 2, status: 'reading', startedAt: Date.parse('2026-10-18T10:00:00Z'), endedAt: null, coverage: 0.25, totalSeconds: 120, wordCount: 10000, legacyCoverage: false },
      { id: 'r1', ordinal: 1, status: 'finished', startedAt: Date.parse('2026-10-16T10:00:00Z'), endedAt: Date.parse('2026-10-17T10:00:00Z'), coverage: 1, totalSeconds: 8880, wordCount: 10000, legacyCoverage: true },
    ],
    sessions: [{ id: 's1', roundId: 'r2', source: 'auto', date: '2026-10-18', startedAt: null, endedAt: null, durationSeconds: 120, startFraction: 0, endFraction: 0.25, wordCount: 10000, coverage: [[0, 0.25]], fragments: [], timezone: 'Asia/Shanghai' }],
  }
})

describe('reader statistics overview', () => {
  it('shows combined history without exposing reading rounds', () => {
    renderPanel()
    expect(within(screen.getByText('reader.statsProgress').parentElement!).getByText('25%')).toBeInTheDocument()
    expect(within(screen.getByText('reader.statsReadingDays').parentElement!).getByText('2')).toBeInTheDocument()
    expect(screen.getByText(/readingData.roundOrdinal/)).toBeInTheDocument()
    expect(screen.queryByText('readingData.legacyHint')).not.toBeInTheDocument()
    expect(screen.queryByText('reader.statsTrend30')).not.toBeInTheDocument()
    expect(screen.getByText('reader.detailRecords')).toBeInTheDocument()
  })

  it('offers the shared quick entry', () => {
    renderPanel()
    fireEvent.click(screen.getByText('reader.detailAdd'))
    expect(screen.getByTestId('quick-add')).toBeInTheDocument()
  })

  it('renders only the empty state when reading history is empty', () => {
    state.bookProgress = 38.3
    state.ledger!.coverage = 0.35
    state.ledger!.coverageIntervals = [[0, 0.35]]
    state.ledger!.totalSeconds = 0
    state.ledger!.legacyDaily = []
    state.ledger!.legacyIntervals = []
    state.ledger!.rounds = []
    state.ledger!.sessions = []
    renderPanel()
    expect(screen.getByText('reader.statsEmptyTitle')).toBeInTheDocument()
    expect(screen.getByText('reader.statsEmptyDesc')).toBeInTheDocument()
    expect(screen.queryByText('reader.statsProgress')).not.toBeInTheDocument()
    expect(screen.queryByText('reader.statsTotalTime')).not.toBeInTheDocument()
    expect(screen.queryByText('38.3%')).not.toBeInTheDocument()
  })

  it('uses an explicit retry state when the ledger cannot be loaded', () => {
    const resetQueries = vi.spyOn(queryClient, 'resetQueries')
    state.error = true
    renderPanel()
    expect(screen.queryByText('reader.statsProgress')).not.toBeInTheDocument()
    fireEvent.click(screen.getByRole('button'))
    expect(state.retry).toHaveBeenCalledTimes(2)
    expect(resetQueries).toHaveBeenCalledTimes(1)
  })

  it('renders a card-shaped skeleton while ledger data is pending', () => {
    state.pending = true
    renderPanel()
    expect(screen.getByTestId('stats-loading-skeleton')).toBeInTheDocument()
    expect(screen.queryByText('reader.statsProgress')).not.toBeInTheDocument()
  })

  it('keeps the previous consistent snapshot visible while a newer dataVersion loads, and resets on book switch', () => {
    const { rerender } = renderPanel('b1')
    expect(within(screen.getByText('reader.statsProgress').parentElement!).getByText('25%')).toBeInTheDocument()

    // Ledger advances to dataVersion 2 while stats/sessions for version 2 are still pending
    state.ledger = { ...state.ledger!, dataVersion: 2, coverage: 0.5, totalSeconds: 10800 }
    state.statsPending = true
    state.sessionsPending = true
    rerender(<QueryClientProvider client={queryClient}><StatsPanel bookId="b1" /></QueryClientProvider>)

    expect(screen.queryByTestId('stats-loading-skeleton')).not.toBeInTheDocument()
    expect(within(screen.getByText('reader.statsProgress').parentElement!).getByText('25%')).toBeInTheDocument()

    // Version 2 finishes loading
    state.statsPending = false
    state.sessionsPending = false
    state.statsVersion = 2
    state.sessionsVersion = 2
    rerender(<QueryClientProvider client={queryClient}><StatsPanel bookId="b1" /></QueryClientProvider>)
    expect(within(screen.getByText('reader.statsProgress').parentElement!).getByText('50%')).toBeInTheDocument()

    // Switching to another book clears the previous book's snapshot
    state.pending = true
    rerender(<QueryClientProvider client={queryClient}><StatsPanel bookId="b2" /></QueryClientProvider>)
    expect(screen.getByTestId('stats-loading-skeleton')).toBeInTheDocument()
  })
})


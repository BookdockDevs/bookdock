import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { afterEach, describe, it, expect, vi, beforeEach } from 'vitest'
import { render as baseRender, screen, fireEvent } from '@testing-library/react'
import i18n from '../i18n/i18n'

import Stats from '../features/stats/Stats'
import { useAuthStore } from '../stores/auth.store'
import { localDateString, usePreviousReadingSummary, useReadingByTag, useReadingDaily, useReadingHourly, useReadingSummary } from '@/api/hooks/reading-records'
import { eachDay, periodRange } from '../features/stats/date-utils'
import { useUiStore } from '../stores/ui.store'

vi.mock('@/api/hooks/reading-records', async (importOriginal) => {
  const original = await importOriginal<typeof import('@/api/hooks/reading-records')>()
  return {
    ...original,
    useReadingSummary: vi.fn(),
    usePreviousReadingSummary: vi.fn(),
    useReadingDaily: vi.fn(),
    useReadingByTag: vi.fn(),
    useReadingHourly: vi.fn(),
  }
})

vi.mock('@/features/archive/hooks', () => ({
  useArchiveOverview: vi.fn(() => ({
    data: { data: { counts: { highlights: 10, bookmarks: 5, ideas: 3, reviews: 2, total: 20 }, totalBooks: 5 } },
    isLoading: false,
    isError: false,
  })),
  usePreviousArchiveOverview: vi.fn(() => ({
    data: undefined,
    isLoading: false,
    isError: false,
  })),
  useLocalArchiveBook: vi.fn(() => ({ data: false, isPending: false, isError: false })),
}))

// The page header uses Link for the back button; no router is mounted here.
vi.mock('@tanstack/react-router', () => ({
  Link: ({ children, to, ...props }: { children: React.ReactNode; to?: string }) => (
    <a href={to} {...props}>
      {children}
    </a>
  ),
  useNavigate: () => vi.fn(),
  useRouter: () => ({
    history: {
      canGoBack: () => false,
      back: vi.fn(),
    },
  }),
}))

const SUMMARY = {
  totalSeconds: 7384,
  totalBooks: 5,
  totalDays: 12,
  todaySeconds: 600,
  currentStreak: 4,
  longestStreak: 9,
  weekSeconds: 3600,
  prevWeekSeconds: 1800,
  monthSeconds: 7200,
  prevMonthSeconds: 5400,
  totalWordsRead: 12345,
  scope: { totalSeconds: 7384, totalDays: 12, totalBooks: 5, totalWordsRead: 12345, finishedBooks: 2, longestStreak: 2 },
}

// The stats locale keys are managed separately; pin them to identity values so
// assertions stay stable no matter how the locale files evolve.
const STATS_KEYS = [
  'title',
  'readingTrend',
  'today',
  'streak',
  'streakCurrent',
  'streakLongest',
  'totalTime',
  'totalDays',
  'totalBooks',
  'totalNotes',
  'avgReadingTime',
  'finishedBooks',
  'totalWords',
  'days',
  'week',
  'month',
  'year',
  'prevPeriod',
  'nextPeriod',
  'yearHeatmap',
  'hourDistribution',
  'tagDistribution',
  'emptyTags',
  'durationHours',
  'durationMinutes',
  'durationSeconds',
]

type Mock = ReturnType<typeof vi.fn>

describe('Stats page', () => {
  const today = new Date()
  const weekRange = periodRange('week', today)
  const weekDays = eachDay(weekRange.from, weekRange.to).map((d) => localDateString(d))
  const dataDay = weekDays[2]
  const otherDataDay = weekDays[3]

  const DAILY = [
    { date: dataDay, durationSeconds: 3661 },
    { date: otherDataDay, durationSeconds: 600 },
  ]

  beforeEach(async () => {
    useAuthStore.setState({ user: { id: 'reader', username: 'reader', role: 'member' } })
    vi.clearAllMocks()
    i18n.addResourceBundle(
      'zh-CN',
      'translation',
      { stats: Object.fromEntries(STATS_KEYS.map((k) => [k, `stats.${k}`])) },
      true,
      true,
    )
    await i18n.changeLanguage('zh-CN')
    ;(useReadingSummary as Mock).mockReturnValue({ data: { data: SUMMARY } })
    ;(usePreviousReadingSummary as Mock).mockReturnValue({ data: undefined, isLoading: false })
    ;(useReadingDaily as Mock).mockImplementation((from?: string, to?: string) => ({
      data: { data: DAILY.filter((d) => (!from || d.date >= from) && (!to || d.date <= to)) },
    }))
    ;(useReadingHourly as Mock).mockImplementation(() => ({
      data: { data: [{ hour: 21, durationSeconds: 1200 }] },
    }))
    ;(useReadingByTag as Mock).mockReturnValue({ data: { data: [] } })
  })

  afterEach(() => {
    useUiStore.setState({ showStatsPeriodComparison: true })
    localStorage.removeItem('bd-stats-period-comparison')
  })

  it('hides period comparisons and disables previous-period reads when switched off', () => {
    ;(usePreviousReadingSummary as Mock).mockReturnValue({ data: { data: SUMMARY } })
    render(<Stats period="week" range={weekRange} />)

    expect(screen.getAllByText(/较上周/).length).toBeGreaterThan(0)
    fireEvent.click(screen.getByRole('button', { name: '阅读数据设置' }))
    const toggle = screen.getByRole('switch', { name: '显示同期对比' })
    expect(toggle).toHaveAttribute('aria-checked', 'true')
    fireEvent.click(toggle)

    expect(toggle).toHaveAttribute('aria-checked', 'false')
    expect(screen.queryByText(/较上周/)).not.toBeInTheDocument()
    expect(screen.getByText('stats.totalTime')).toBeInTheDocument()
    expect(usePreviousReadingSummary).toHaveBeenLastCalledWith(undefined, undefined, undefined)
    expect(localStorage.getItem('bd-stats-period-comparison')).toBe('false')
  })

  it('drills into a day when its bar is clicked', () => {
    render(<Stats />)
    fireEvent.click(screen.getByTestId(`bar-${dataDay}`))
    expect(useReadingHourly).toHaveBeenCalledWith(dataDay, dataDay)
    expect(useReadingByTag).toHaveBeenCalledWith(dataDay, dataDay)
    expect(screen.getByText('stats.tagDistribution')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '返回周期' })).toBeInTheDocument()
  })

  it('drills from a year month bar into month view', () => {
    render(<Stats />)
    fireEvent.click(screen.getByText('stats.year'))
    const monthBar = screen.getByTestId(`bar-month-${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}`)
    fireEvent.click(monthBar)
    expect(screen.getByText(`${today.getFullYear()}.${today.getMonth() + 1}`)).toBeInTheDocument()
  })

  it('uses lifetime scope for all history and queries hourly and tag distributions', () => {
    render(<Stats />)
    fireEvent.click(screen.getByRole('button', { name: '全部' }))
    expect(useReadingSummary).toHaveBeenLastCalledWith(undefined, undefined, Intl.DateTimeFormat().resolvedOptions().timeZone)
    // Fixture days come from the current week, which can straddle a year boundary.
    expect(screen.getByTestId(`bar-year-${dataDay.slice(0, 4)}`)).toBeInTheDocument()
    expect(useReadingByTag).toHaveBeenLastCalledWith(undefined, undefined)
    expect(useReadingHourly).toHaveBeenLastCalledWith(undefined, undefined)
    expect(screen.getByText('stats.streakCurrent')).toBeInTheDocument()
  })

  it('clears a selected day back to the active period for every reading query', () => {
    render(<Stats />)
    fireEvent.click(screen.getByTestId(`bar-${dataDay}`))
    expect(useReadingSummary).toHaveBeenLastCalledWith(dataDay, dataDay, Intl.DateTimeFormat().resolvedOptions().timeZone)
    expect(useReadingHourly).toHaveBeenLastCalledWith(dataDay, dataDay)
    expect(useReadingByTag).toHaveBeenLastCalledWith(dataDay, dataDay)
    fireEvent.click(screen.getByRole('button', { name: '返回周期' }))
    expect(useReadingSummary).toHaveBeenLastCalledWith(localDateString(weekRange.from), localDateString(weekRange.to), Intl.DateTimeFormat().resolvedOptions().timeZone)
    expect(useReadingHourly).toHaveBeenLastCalledWith(localDateString(weekRange.from), localDateString(weekRange.to))
    expect(useReadingByTag).toHaveBeenLastCalledWith(localDateString(weekRange.from), localDateString(weekRange.to))
  })

  it('keeps controlled period and day state with the parent until the parent changes props', () => {
    const onPeriodChange = vi.fn()
    const onShift = vi.fn()
    const onSelectDate = vi.fn()
    render(<Stats period="week" range={weekRange} selectedDate={null} onPeriodChange={onPeriodChange} onShift={onShift} onSelectDate={onSelectDate} />)
    fireEvent.click(screen.getByText('stats.month'))
    expect(onPeriodChange).toHaveBeenCalledWith('month')
    fireEvent.click(screen.getByLabelText('stats.prevPeriod'))
    expect(onShift).toHaveBeenCalledWith(-1)
    fireEvent.click(screen.getByTestId(`bar-${dataDay}`))
    expect(onSelectDate).toHaveBeenCalledWith(dataDay)
    expect(useReadingHourly).toHaveBeenLastCalledWith(localDateString(weekRange.from), localDateString(weekRange.to))
    expect(useReadingByTag).toHaveBeenLastCalledWith(localDateString(weekRange.from), localDateString(weekRange.to))
  })

  it('keeps a day selected within all history bounded and delegates clearing it to the parent', () => {
    const onSelectDate = vi.fn()
    render(<Stats period="all" range={periodRange('all', today)} selectedDate={dataDay} onSelectDate={onSelectDate} />)
    expect(useReadingSummary).toHaveBeenLastCalledWith(dataDay, dataDay, Intl.DateTimeFormat().resolvedOptions().timeZone)
    expect(useReadingHourly).toHaveBeenLastCalledWith(dataDay, dataDay)
    expect(useReadingByTag).toHaveBeenLastCalledWith(dataDay, dataDay)
    fireEvent.click(screen.getByRole('button', { name: '返回周期' }))
    expect(onSelectDate).toHaveBeenCalledWith('')
  })

  it('does not show lifetime values as period facts when a scoped summary is missing', () => {
    ;(useReadingSummary as Mock).mockReturnValue({ data: { data: { ...SUMMARY, scope: undefined } } })
    render(<Stats period="week" range={weekRange} />)
    expect(screen.queryByText('12 stats.days')).not.toBeInTheDocument()
    expect(screen.queryByText('4 stats.days')).not.toBeInTheDocument()
    expect(screen.getAllByText('—')).toHaveLength(7)
  })
})
vi.mock('@/features/notifications/components/NotificationBell', () => ({ default: () => null }))

function render(ui: React.ReactNode) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return baseRender(ui, {
    wrapper: ({ children }) => <QueryClientProvider client={client}>{children}</QueryClientProvider>,
  })
}

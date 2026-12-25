import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'

import type { ReadingGoalsConfig, ReadingRecordSummaryRes } from '@bookdock/shared'

import i18n from '@/i18n/i18n'
import * as readingRecordsApi from '@/api/hooks/reading-records'
import * as libraryHooks from '@/features/library/hooks'

import ReadingGoalsCard from '../ReadingGoalsCard'

vi.mock('@/api/hooks/reading-records', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/hooks/reading-records')>()
  return {
    ...actual,
    useReadingSummary: vi.fn(),
    useReadingDaily: vi.fn(() => ({ data: { data: [] } })),
  }
})

vi.mock('@/features/library/hooks', () => ({
  useReadingGoals: vi.fn(),
  useUpdateReadingGoals: vi.fn(),
}))

function mockGoals(goals: ReadingGoalsConfig, isReady = true) {
  vi.mocked(libraryHooks.useReadingGoals).mockReturnValue({ goals, isReady })
}

function mockSummary(summary?: Partial<ReadingRecordSummaryRes>, yearFinishedBooks?: number) {
  vi.mocked(readingRecordsApi.useReadingSummary).mockImplementation((from) => {
    if (from) {
      return {
        data: yearFinishedBooks === undefined ? undefined : { data: { scope: { finishedBooks: yearFinishedBooks } } as ReadingRecordSummaryRes },
      } as never
    }
    return {
      data: summary ? { data: summary as ReadingRecordSummaryRes } : undefined,
    } as never
  })
}

describe('ReadingGoalsCard', () => {
  const mutate = vi.fn()

  beforeEach(async () => {
    vi.clearAllMocks()
    await i18n.changeLanguage('zh-CN')
    vi.mocked(libraryHooks.useUpdateReadingGoals).mockReturnValue({ mutate } as never)
  })

  it('renders setup prompt when no goals are configured and opens dialog on action click', () => {
    mockGoals({})
    mockSummary({ todaySeconds: 0, weekSeconds: 0 })

    render(<ReadingGoalsCard />)

    expect(screen.getByText('设定阅读目标')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: '开始设置' }))

    expect(screen.getByRole('dialog')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('switch', { name: '每日阅读时长' }))
    fireEvent.click(screen.getByRole('button', { name: '保存' }))

    expect(mutate).toHaveBeenCalledWith({
      dailyMinutes: 30,
      weeklyMinutes: null,
      yearlyBooks: null,
    })
  })

  it('renders primary arc metric and secondary goal strips without querying yearly stats unless enabled', () => {
    mockGoals({ dailyMinutes: 30, weeklyMinutes: 240 })
    mockSummary({ todaySeconds: 1800, weekSeconds: 7200 })

    render(<ReadingGoalsCard />)

    expect(screen.getByText('今日阅读')).toBeInTheDocument()
    expect(screen.getByText('已达标')).toBeInTheDocument()
    expect(screen.getByText('本周')).toBeInTheDocument()
    expect(screen.getByText('2 小时')).toBeInTheDocument()
    expect(screen.getByText('/ 4 小时')).toBeInTheDocument()
    expect(readingRecordsApi.useReadingSummary).toHaveBeenCalledWith(
      undefined,
      undefined,
      expect.any(String),
      { enabled: true },
    )
    expect(readingRecordsApi.useReadingSummary).toHaveBeenCalledWith(
      expect.stringMatching(/^\d{4}-01-01$/),
      expect.stringMatching(/^\d{4}-\d{2}-\d{2}$/),
      expect.any(String),
      { enabled: false },
    )
  })

  it('renders yearly finished books when yearly goal is active and allows editing from the corner button', () => {
    mockGoals({ dailyMinutes: 30, weeklyMinutes: 240, yearlyBooks: 24 })
    mockSummary({ todaySeconds: 900, weekSeconds: 10800, currentStreak: 4 }, 8)

    render(<ReadingGoalsCard />)

    expect(screen.getByText('年度')).toBeInTheDocument()
    expect(screen.getByText('8 本')).toBeInTheDocument()
    expect(screen.getByText('/ 24 本')).toBeInTheDocument()
    expect(screen.getByText('本周趋势')).toBeInTheDocument()
    expect(screen.getByText('连续 4 天')).toBeInTheDocument()

    fireEvent.click(screen.getByRole('button', { name: '设置阅读目标' }))
    expect(screen.getByRole('dialog')).toBeInTheDocument()
  })

  it('renders skeleton placeholders with aria-busy while summary metrics are loading', () => {
    mockGoals({ dailyMinutes: 30, yearlyBooks: 12 })
    mockSummary(undefined, undefined)

    const { container } = render(<ReadingGoalsCard />)

    expect(container.querySelector('[aria-busy="true"]')).toBeInTheDocument()
    expect(screen.getByText('目标 30 分钟')).toBeInTheDocument()
    expect(screen.queryByText('--')).toBeNull()
  })

  it('rounds remaining duration up to whole minutes so current plus remaining matches target', () => {
    mockGoals({ dailyMinutes: 30 })
    mockSummary({ todaySeconds: 95, weekSeconds: 95, currentStreak: 1 })

    render(<ReadingGoalsCard />)

    expect(screen.getByText('1 分钟')).toBeInTheDocument()
    expect(screen.getByText('还差 29 分钟')).toBeInTheDocument()
  })

  it('shows real completion percentage and overflow tick when exceeding target', () => {
    mockGoals({ dailyMinutes: 5, yearlyBooks: 2 })
    mockSummary({ todaySeconds: 480, weekSeconds: 480, currentStreak: 1 }, 3)

    render(<ReadingGoalsCard />)

    expect(screen.getByText('8 分钟')).toBeInTheDocument()
    expect(screen.getByText('160%')).toBeInTheDocument()
    expect(screen.getByText('已达标')).toBeInTheDocument()
  })

  it('aligns percentage with displayed whole minutes so 5m54s against 5m does not show 118%', () => {
    mockGoals({ dailyMinutes: 5 })
    mockSummary({ todaySeconds: 354, weekSeconds: 354, currentStreak: 1 })

    render(<ReadingGoalsCard />)

    expect(screen.getByText('5 分钟')).toBeInTheDocument()
    expect(screen.getByText('已达标')).toBeInTheDocument()
    expect(screen.queryByText('118%')).toBeNull()
  })

  it('never rounds incomplete progress up to 100%', () => {
    mockGoals({ dailyMinutes: 5 })
    mockSummary({ todaySeconds: 299, weekSeconds: 299, currentStreak: 1 })

    render(<ReadingGoalsCard />)

    expect(screen.getByText('4 分钟')).toBeInTheDocument()
    expect(screen.getByText('还差 1 分钟')).toBeInTheDocument()
    expect(screen.getByText('80%')).toBeInTheDocument()
    expect(screen.queryByText('100%')).toBeNull()
  })
})

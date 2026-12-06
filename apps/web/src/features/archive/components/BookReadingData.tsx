import { useMemo, useRef, useState } from 'react'

import { useQueryClient } from '@tanstack/react-query'

import type { ReadingCompletion, ReadingLedgerSession, ReadingRange } from '@bookdock/shared'

import { localDateString, readingRecordBookKey, useBookReadingSessions, useDeleteReadingCompletion, useDeleteSession, useReadingBookOverview, useReadingLedgerRecovery, useUpdateReadingCompletion } from '@/api/hooks/reading-records'
import ConfirmDialog from '@/components/ui/ConfirmDialog'
import QueryErrorState from '@/components/ui/QueryErrorState'
import AddRecordDialog from '@/features/reader/components/AddRecordDialog'
import HourDistributionView from '@/features/stats/components/HourDistributionView'
import { useTranslation } from '@/hooks/useTranslation'
import { formatDuration } from '@/lib/format-duration'

import BookReadingTrendChart from './BookReadingTrendChart'
import CompletionMilestoneCard from './CompletionMilestoneCard'
import ReadingSessionCard from './ReadingSessionCard'
import { useBook } from '@/features/library/hooks'
import { useLocalReader } from '@/features/reading-data/reader-source-context'
import { getAuthSessionRevision } from '@/stores/auth.store'

interface BookReadingDataProps { bookId: string; onDeleted?: () => void; range?: ReadingRange; onSelectDate?: (date: string | null) => void }

export default function BookReadingData({ bookId, range, onSelectDate }: BookReadingDataProps) {
  const _ = useTranslation()
  const local = useLocalReader()
  const overviewQuery = useReadingBookOverview(bookId, range)
  const overview = overviewQuery.data?.data
  const dataVersion = overview?.dataVersion
  const ledger = overview?.ledger
  const initialSessions = overview?.sessions
  const sessionsQuery = useBookReadingSessions(bookId, range, dataVersion, {
    initialData: initialSessions ? {
      pages: [{ data: initialSessions }],
      pageParams: [undefined],
    } : undefined,
    enabled: Boolean(overview),
  })
  const deleteMutation = useDeleteSession()
  const updateCompletionMutation = useUpdateReadingCompletion(bookId)
  const deleteCompletionMutation = useDeleteReadingCompletion(bookId)
  const queryClient = useQueryClient()
  const [localSelectedDate, setSelectedDate] = useState<string | null>(null)
  const selectedDate = onSelectDate ? range?.from === range?.to ? range?.from ?? null : null : localSelectedDate
  const effectiveRange = useMemo(() => (selectedDate ? { ...range, from: selectedDate, to: selectedDate } : range), [range, selectedDate])
  const bounded = Boolean(effectiveRange?.from || effectiveRange?.to)
  const [editingSession, setEditingSession] = useState<ReadingLedgerSession | null>(null)
  const [deletingSession, setDeletingSession] = useState<ReadingLedgerSession | null>(null)
  const [deletingCompletion, setDeletingCompletion] = useState<ReadingCompletion | null>(null)
  const [addRecordOpen, setAddRecordOpen] = useState(false)
  const [deletingBusy, setDeletingBusy] = useState(false)
  const sourceScope = local?.namespace ?? `remote:${getAuthSessionRevision()}`
  const scopeKey = `${sourceScope}:${bookId}:${range?.from ?? ''}:${range?.to ?? ''}:${range?.timezone ?? ''}`
  const activeScopeRef = useRef(scopeKey)
  activeScopeRef.current = scopeKey
  const [previousScope, setPreviousScope] = useState(scopeKey)
  if (previousScope !== scopeKey) {
    setPreviousScope(scopeKey)
    setSelectedDate(null)
    setEditingSession(null)
    setDeletingSession(null)
    setDeletingCompletion(null)
    setAddRecordOpen(false)
    setDeletingBusy(false)
  }
  const completions = useMemo(() => ledger?.completions ?? [], [ledger?.completions])
  const completionOrdinalById = useMemo(() => {
    const ordered = [...completions].sort((a, b) => a.completedAt - b.completedAt || a.createdAt - b.createdAt)
    return new Map(ordered.map((item, index) => [item.id, index + 1]))
  }, [completions])
  const completionsByDate = useMemo(() => {
    const map = new Map<string, ReadingCompletion[]>()
    for (const item of completions) {
      const date = localDateString(new Date(item.completedAt))
      if (effectiveRange?.from && date < effectiveRange.from) continue
      if (effectiveRange?.to && date > effectiveRange.to) continue
      map.set(date, [...(map.get(date) ?? []), item])
    }
    return map
  }, [completions, effectiveRange?.from, effectiveRange?.to])
  const statsVersionMismatch = Boolean(dataVersion !== undefined && overview?.stats?.dataVersion !== undefined && overview.stats.dataVersion !== dataVersion)
  const sessionsVersionStable = useMemo(() => {
    const pages = sessionsQuery.data?.pages ?? []
    const pageVersion = pages[0]?.data.dataVersion
    return pageVersion !== undefined && pages.length > 0 && pages.every((page) => page.data.dataVersion === pageVersion)
      && (dataVersion === undefined || pageVersion === dataVersion)
  }, [dataVersion, sessionsQuery.data])
  const sessionsVersionMismatch = Boolean(dataVersion !== undefined && (sessionsQuery.data?.pages ?? []).length > 0 && !sessionsVersionStable)
  const hasVersionMismatch = statsVersionMismatch || sessionsVersionMismatch

  const recovery = useReadingLedgerRecovery(bookId, hasVersionMismatch, range)

  const handleRetry = () => {
    recovery.retry()
    void overviewQuery.refetch()
    void queryClient.resetQueries({ queryKey: readingRecordBookKey('ledger-sessions', bookId, local?.namespace) })
  }
  const stats = statsVersionMismatch ? undefined : overview?.stats
  const sessions = useMemo(() => {
    const pages = sessionsQuery.data?.pages ?? []
    if (pages.length > 0) {
      return sessionsVersionStable ? pages.flatMap((page) => page.data.items) : pages[0]?.data.items ?? []
    }
    return initialSessions?.items ?? []
  }, [sessionsQuery.data, sessionsVersionStable, initialSessions])
  const includeLegacy = true
  const distribution = useMemo(() => {
    const result = {
      days: new Map<string, number>(),
      hours: Array.from({ length: 24 }, () => 0),
      hourDays: Array.from({ length: 24 }, () => new Set<string>()),
    }
    for (const day of stats?.daily ?? []) result.days.set(day.date, day.durationSeconds)
    for (const item of stats?.hourly ?? []) {
      result.hours[item.hour] = item.durationSeconds
      result.hourDays[item.hour] = new Set(Array.from({ length: item.days }, (_, index) => String(index)))
    }
    return result
  }, [stats?.daily, stats?.hourly])
  const hourBars = useMemo(() => {
    return Array.from({ length: 24 }, (_, hour) => ({
      hour,
      seconds: distribution.hours[hour] ?? 0,
      days: distribution.hourDays[hour]?.size ?? (distribution.hours[hour] > 0 ? 1 : 0),
    }))
  }, [distribution.hours, distribution.hourDays])
  const dailyTrendPoints = useMemo(() => {
    return (stats?.daily ?? []).filter((day) => day.durationSeconds >= 60).map((day) => ({
      date: day.date,
      seconds: day.durationSeconds,
      progressPercent: day.cumulativeCoverage === null ? null : Number((day.progressDelta * 100).toFixed(1)),
    }))
  }, [stats?.daily])
  const totalSeconds = stats?.totalSeconds ?? 0
  const referenceDurationSeconds = stats?.referenceDurationSeconds ?? 0
  const undatedDurationSeconds = stats?.undatedDurationSeconds ?? 0
  const datedTotalSeconds = (stats?.daily ?? []).reduce((sum, day) => sum + day.durationSeconds, 0)
  const coverage = stats?.daily.at(-1)?.cumulativeCoverage ?? ledger?.coverage ?? 0
  const bookQuery = useBook(bookId, local?.ref ?? null)
  const book = bookQuery.data?.data
  const latestProgress = useMemo(() => {
    if (book?.progress != null) {
      return Number(book.progress.toFixed(2))
    }
    return coverage > 0 ? Number((coverage * 100).toFixed(2)) : null
  }, [book?.progress, coverage])
  const estimates = useMemo(() => ({ remainingSeconds: stats?.remainingSeconds ?? null }), [stats?.remainingSeconds])
  const readingDays = [...distribution.days.values()].filter((seconds) => seconds >= 60).length
  const averageSeconds = readingDays > 0 ? datedTotalSeconds / readingDays : null
  const groups = useMemo(() => {
    const result = new Map<string, ReadingLedgerSession[]>()
    for (const session of sessions) {
      const contributionDates = session.contributionDates ?? [session.date]
      if (selectedDate && !contributionDates.includes(selectedDate)) continue
      const displayDate = selectedDate ?? contributionDates.at(-1) ?? session.date
      result.set(displayDate, [...(result.get(displayDate) ?? []), session])
    }
    for (const day of stats?.daily ?? []) if (!selectedDate || day.date === selectedDate) result.set(day.date, result.get(day.date) ?? [])
    for (const date of completionsByDate.keys()) result.set(date, result.get(date) ?? [])
    return [...result].sort(([a], [b]) => b.localeCompare(a))
  }, [sessions, selectedDate, stats?.daily, completionsByDate])
  const visibleGroups = groups
  function changeDate(date: string | null) {
    if (onSelectDate) onSelectDate(date)
    else setSelectedDate(date)
    setEditingSession(null)
    setDeletingSession(null)
  }
  const card = 'rounded-3xl border border-stone-200/80 bg-white p-5 shadow-xs dark:border-stone-800 dark:bg-stone-900'

  const totalWords = stats?.totalWordsRead ?? null
  const totalWordsDisplay = totalWords === null ? '—' : totalWords.toLocaleString()

  const earliestDate = useMemo(() => {
    return ledger?.earliestDate ?? null
  }, [ledger?.earliestDate])

  const progressiveSessions = useMemo(() => {
    return sessions.filter((s) => (s.coverage && s.coverage.length > 0) || (s.endFraction != null && s.startFraction != null && s.endFraction > s.startFraction))
  }, [sessions])

  const progressiveReadingDays = useMemo(() => {
    const dates = new Set<string>()
    for (const s of progressiveSessions) dates.add(s.date)
    for (const d of stats?.daily ?? []) {
      if ((d.progressDelta ?? 0) > 0) dates.add(d.date)
    }
    return dates.size
  }, [progressiveSessions, stats?.daily])

  const dailyCoveragePercent = useMemo(() => {
    const days = progressiveReadingDays > 0 ? progressiveReadingDays : readingDays
    if (!days || coverage <= 0) return null
    return (coverage * 100) / days
  }, [progressiveReadingDays, readingDays, coverage])

  const progressiveDurationSeconds = useMemo(() => {
    if (progressiveSessions.length > 0) {
      return progressiveSessions.reduce((sum, s) => sum + s.durationSeconds, 0)
    }
    const dailyProgressive = (stats?.daily ?? []).filter((d) => (d.progressDelta ?? 0) > 0)
    if (dailyProgressive.length > 0) {
      return dailyProgressive.reduce((sum, d) => sum + d.durationSeconds, 0)
    }
    const hasExternalDuration = (stats?.referenceDurationSeconds ?? 0) > 0 || (stats?.undatedDurationSeconds ?? 0) > 0 || ledger?.importSource != null
    if (!hasExternalDuration && coverage > 0) {
      return datedTotalSeconds
    }
    return 0
  }, [progressiveSessions, stats?.daily, stats?.referenceDurationSeconds, stats?.undatedDurationSeconds, ledger?.importSource, coverage, datedTotalSeconds])

  const secondsPerPercent = useMemo(() => {
    if (progressiveDurationSeconds <= 0 || coverage <= 0) return null
    return progressiveDurationSeconds / (coverage * 100)
  }, [progressiveDurationSeconds, coverage])

  const wordsDurationSeconds = useMemo(() => {
    const wordSessions = sessions.filter((s) => s.wordCount !== null && (s.coverage && s.coverage.length > 0))
    if (wordSessions.length > 0) {
      return wordSessions.reduce((sum, s) => sum + s.durationSeconds, 0)
    }
    const dailyWithWords = (stats?.daily ?? []).filter((d) => d.totalWordsRead !== null && d.totalWordsRead > 0)
    if (dailyWithWords.length > 0) {
      return dailyWithWords.reduce((sum, d) => sum + d.durationSeconds, 0)
    }
    return progressiveDurationSeconds
  }, [sessions, stats?.daily, progressiveDurationSeconds])

  const secondsPerThousandWords = useMemo(() => {
    if (wordsDurationSeconds <= 0 || totalWords === null || totalWords <= 0) return null
    return (wordsDurationSeconds / totalWords) * 1000
  }, [wordsDurationSeconds, totalWords])

  const remainingDays = useMemo(() => {
    if (estimates.remainingSeconds === null || !averageSeconds || averageSeconds <= 0) return null
    return Math.ceil(estimates.remainingSeconds / averageSeconds)
  }, [estimates.remainingSeconds, averageSeconds])

  function formatPercent(value: number): string {
    const rounded = Number(value.toFixed(2))
    return `${rounded}%`
  }

  function formatDetailedDuration(seconds: number | null): string {
    if (seconds === null || seconds <= 0 || !Number.isFinite(seconds)) return '—'
    const total = Math.round(seconds)
    const h = Math.floor(total / 3600)
    const m = Math.floor((total % 3600) / 60)
    const s = total % 60
    if (h > 0) return _('stats.durationHours', { h, m })
    return _('readingData.minuteSecond', { m, s })
  }

  const ringIntervals = useMemo(() => {
    return ledger?.coverageIntervals ?? []
  }, [ledger?.coverageIntervals])

  const isFinished = ledger?.readStatus === 'finished' || book?.readStatus === 'finished'
  const completionDateSet = useMemo(() => {
    return new Set(completions.map((item) => localDateString(new Date(item.completedAt))))
  }, [completions])
  const latestCompletionDate = completions[0] ? localDateString(new Date(completions[0].completedAt)).replace(/-/g, '.') : null

  const calendarItems = useMemo(() => {
    const dates = [...distribution.days.keys()].sort()
    const currentMonth = localDateString().slice(0, 7)
    const startMonth = dates[0]?.slice(0, 7) ?? currentMonth
    const endMonth = dates.at(-1)?.slice(0, 7) ?? currentMonth
    const latestMonth = endMonth > currentMonth ? endMonth : currentMonth
    const [startYear, startM] = startMonth.split('-').map(Number)
    const [endYear, endM] = latestMonth.split('-').map(Number)

    const activeMonths = new Set(dates.map((d) => d.slice(0, 7)))
    activeMonths.add(startMonth)
    activeMonths.add(endMonth)

    const items: Array<{
      key: string
      isGap?: boolean
      gapCount?: number
      month?: string
      year?: number
      monthNum?: number
      label?: string
    }> = []

    let curY = startYear
    let curM = startM
    let gapMonths = 0

    while (curY < endYear || (curY === endYear && curM <= endM)) {
      const mStr = `${curY}-${String(curM).padStart(2, '0')}`
      const hasActivity = activeMonths.has(mStr)

      if (!hasActivity) {
        gapMonths++
      } else {
        if (gapMonths > 2) {
          items.push({
            key: `gap-${mStr}`,
            isGap: true,
            gapCount: gapMonths,
          })
        } else {
          for (let g = gapMonths; g > 0; g--) {
            let backM = curM - g
            let backY = curY
            while (backM <= 0) {
              backM += 12
              backY--
            }
            const backStr = `${backY}-${String(backM).padStart(2, '0')}`
            const prevItem = items.filter((it) => !it.isGap).at(-1)
            const isFirstOrNewYear = !prevItem || prevItem.year !== backY
            items.push({
              key: backStr,
              month: backStr,
              year: backY,
              monthNum: backM,
              label: isFirstOrNewYear ? backStr : _('readingData.monthLabel', { n: backM }),
            })
          }
        }
        gapMonths = 0
        const prevItem = items.filter((it) => !it.isGap).at(-1)
        const isFirstOrNewYear = !prevItem || prevItem.year !== curY
        items.push({
          key: mStr,
          month: mStr,
          year: curY,
          monthNum: curM,
          label: isFirstOrNewYear ? mStr : _('readingData.monthLabel', { n: curM }),
        })
      }

      curM++
      if (curM > 12) {
        curM = 1
        curY++
      }
    }

    if (gapMonths > 2) {
      items.push({
        key: 'gap-end',
        isGap: true,
        gapCount: gapMonths,
      })
    }
    return items
  }, [distribution.days, _])

  const dialogs = <>
    {addRecordOpen && ledger?.sourceAvailable && (
      <AddRecordDialog
        bookId={bookId}
        variant="default"
        onClose={() => setAddRecordOpen(false)}
      />
    )}
    {editingSession && (
      <AddRecordDialog
        bookId={bookId}
        variant="default"
        editingSession={editingSession}
        onClose={() => setEditingSession(null)}
      />
    )}
    {deletingCompletion && (
      <ConfirmDialog
        title={_('settings.confirmDeleteTitle')}
        message={_('readingData.completionDeleteConfirm')}
        confirmLabel={_('reader.sessionDelete')}
        errorFallback="readingData.completionActionFailed"
        confirmDisabled={deletingBusy}
        onClose={() => { if (!deletingBusy) setDeletingCompletion(null) }}
        onConfirm={async () => {
          setDeletingBusy(true)
          try {
            await deleteCompletionMutation.mutateAsync(deletingCompletion.id)
            if (activeScopeRef.current === scopeKey) setDeletingCompletion(null)
          } finally {
            if (activeScopeRef.current === scopeKey) setDeletingBusy(false)
          }
        }}
      />
    )}
    {deletingSession && (
      <ConfirmDialog
        title={_('settings.confirmDeleteTitle')}
        message={_('reader.sessionDeleteConfirm')}
        confirmLabel={_('reader.sessionDelete')}
        errorFallback="reader.sessionActionFailed"
        confirmDisabled={deletingBusy}
        onClose={() => { if (!deletingBusy) setDeletingSession(null) }}
        onConfirm={async () => {
          setDeletingBusy(true)
          try {
            await deleteMutation.mutateAsync(deletingSession.clientMembers ? { id: deletingSession.id, clientMembers: deletingSession.clientMembers } : deletingSession.id)
            if (activeScopeRef.current === scopeKey) setDeletingSession(null)
          } finally {
            if (activeScopeRef.current === scopeKey) setDeletingBusy(false)
          }
        }}
      />
    )}

  </>

  if (hasVersionMismatch && recovery.failed) {
    return <><QueryErrorState isRetrying={overviewQuery.isFetching || sessionsQuery.isFetching} onRetry={handleRetry} />{dialogs}</>
  }
  if (hasVersionMismatch || overviewQuery.isPending) return <><div role="status" className="h-48 animate-pulse rounded-3xl bg-stone-500/10" />{dialogs}</>
  if (overviewQuery.isError || !ledger) {
    return <><QueryErrorState isRetrying={overviewQuery.isFetching || sessionsQuery.isFetching} onRetry={handleRetry} />{dialogs}</>
  }

  return (
    <>
    <div className="flex flex-col gap-5">
      {!bounded ? (
        <div className="rounded-3xl border border-stone-200/80 bg-white p-5 shadow-xs dark:border-stone-800 dark:bg-stone-900">
          <div className="grid grid-cols-1 items-center gap-6 sm:grid-cols-[auto_1fr] sm:gap-8">
            {/* Left: Circular Progress Ring with segmented intervals */}
            <div className="flex flex-col items-center justify-center gap-2">
              <div className="relative flex h-32 w-32 items-center justify-center">
                <svg className="h-full w-full -rotate-90" viewBox="0 0 100 100">
                  <circle cx="50" cy="50" r="42" strokeWidth="8" className="stroke-stone-100 dark:stroke-stone-800" fill="none" />
                  {ringIntervals.map(([start, end], idx) => {
                    const dash = Math.max(0, (end - start) * 263.8938)
                    const offset = -start * 263.8938
                    return (
                      <circle
                        key={`${start}-${end}-${idx}`}
                        cx="50" cy="50" r="42" strokeWidth="8"
                        strokeDasharray={`${dash} 263.8938`}
                        strokeDashoffset={offset}
                        strokeLinecap="round"
                        className="stroke-emerald-500 transition-all duration-700 ease-out dark:stroke-emerald-400"
                        fill="none"
                      />
                    )
                  })}
                </svg>
                <div className="absolute inset-0 flex flex-col items-center justify-center text-center">
                  <span className="text-xl font-bold tabular-nums tracking-tight text-stone-900 dark:text-stone-50">
                    {latestProgress === null ? '—' : formatPercent(latestProgress)}
                  </span>
                </div>
              </div>
              {(completions.length > 0 || isFinished) && (
                <span className="inline-flex items-center rounded-full bg-emerald-50 px-2.5 py-0.5 text-xs font-medium text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-300">
                  {completions.length > 1
                    ? _('readingData.completedCount', { n: completions.length })
                    : _('readingData.status.finished')}
                </span>
              )}
            </div>

            {/* Right: Key Stats Matrix */}
            <div className="grid grid-cols-2 gap-4 border-t border-stone-100 pt-4 sm:border-t-0 sm:border-l sm:border-stone-100 sm:pl-8 sm:pt-0 dark:border-stone-800">
              <div>
                <div className="text-xs text-stone-500 dark:text-stone-400">{_('readingData.duration')}</div>
                <div className="mt-1 text-2xl font-bold tabular-nums tracking-tight text-stone-900 dark:text-stone-50">
                  {formatDuration(totalSeconds, _)}
                </div>
                {referenceDurationSeconds > 0 && <p className="mt-1 text-[10px] text-stone-500 dark:text-stone-400">{_('stats.referenceDuration', { defaultValue: '累计参考' })} · {formatDuration(referenceDurationSeconds, _)}</p>}
                {undatedDurationSeconds > 0 && <p className="mt-1 text-[10px] text-stone-500 dark:text-stone-400">{_('readingData.undatedDuration', { defaultValue: '其中无日期' })} · {formatDuration(undatedDurationSeconds, _)}</p>}
              </div>
              <div>
                <div className="text-xs text-stone-500 dark:text-stone-400">{_('readingData.days')}</div>
                <div className="mt-1 text-2xl font-bold tabular-nums tracking-tight text-stone-900 dark:text-stone-50">
                  {readingDays}
                </div>
              </div>
              <div>
                <div className="text-xs text-stone-500 dark:text-stone-400">{_('readingData.words')}</div>
                <div className="mt-1 text-2xl font-bold tabular-nums tracking-tight text-stone-900 dark:text-stone-50">
                  {totalWordsDisplay}
                </div>
              </div>
              <div>
                <div className="text-xs text-stone-500 dark:text-stone-400">{_('readingData.startDate')}</div>
                <div className="mt-1 text-2xl font-bold tabular-nums tracking-tight text-stone-900 dark:text-stone-50">
                  {earliestDate ? earliestDate.replace(/-/g, '.') : '—'}
                </div>
              </div>
            </div>
          </div>

          {/* Reading Analysis */}
          <div className="mt-6 border-t border-stone-100 pt-5 dark:border-stone-800">
            <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
              <div>
                <div className="text-xs text-stone-500 dark:text-stone-400">{_('readingData.avgDailyDuration')}</div>
                <div className="mt-1 text-base font-bold tabular-nums text-stone-900 dark:text-stone-100">
                  {averageSeconds === null ? '—' : formatDuration(averageSeconds, _)}
                </div>
              </div>
              <div>
                <div className="text-xs text-stone-500 dark:text-stone-400">{_('readingData.avgDailyProgress')}</div>
                <div className="mt-1 text-base font-bold tabular-nums text-stone-900 dark:text-stone-100">
                  {dailyCoveragePercent !== null ? formatPercent(dailyCoveragePercent) : '—'}
                </div>
              </div>
              <div>
                <div className="text-xs text-stone-500 dark:text-stone-400">{_('readingData.avgPerPercent')}</div>
                <div className="mt-1 text-base font-bold tabular-nums text-stone-900 dark:text-stone-100">
                  {formatDetailedDuration(secondsPerPercent)}
                </div>
              </div>
              <div>
                <div className="text-xs text-stone-500 dark:text-stone-400">{_('readingData.avgPerThousandWords')}</div>
                <div className="mt-1 text-base font-bold tabular-nums text-stone-900 dark:text-stone-100">
                  {formatDetailedDuration(secondsPerThousandWords)}
                </div>
              </div>
            </div>

            {/* Bottom Estimate Sentence */}
            <div className="mt-4 border-t border-stone-100 pt-3 text-xs text-stone-500 dark:border-stone-800/80 dark:text-stone-400">
              {isFinished || coverage >= 1 ? (
                <span className="font-medium text-emerald-600 dark:text-emerald-400">
                  {_('readingData.completedHint')}
                  {latestCompletionDate ? ` · ${latestCompletionDate}` : ''}
                </span>
              ) : remainingDays !== null && estimates.remainingSeconds !== null ? (
                <span>
                  {_('readingData.estimatePrefix')}
                  <strong className="mx-1 font-semibold text-blue-600 dark:text-blue-400">{remainingDays}</strong>
                  {_('readingData.estimateDaysUnit')}
                  {_('readingData.estimateTimePrefix')}
                  <strong className="mx-1 font-semibold text-blue-600 dark:text-blue-400">
                    {formatDuration(estimates.remainingSeconds, _)}
                  </strong>
                </span>
              ) : (
                <span>{_('readingData.estimateNeedMore')}</span>
              )}
            </div>
          </div>
        </div>
      ) : (
        <div className="rounded-3xl border border-stone-200/80 bg-white p-5 shadow-xs dark:border-stone-800 dark:bg-stone-900">
          <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
            <div>
              <div className="text-xs text-stone-500 dark:text-stone-400">{_('readingData.duration')}</div>
              <div className="mt-1 text-xl font-bold tabular-nums text-stone-900 dark:text-stone-50">
                {formatDuration(totalSeconds, _)}
              </div>
              {referenceDurationSeconds > 0 && <p className="mt-1 text-[10px] text-stone-500 dark:text-stone-400">{_('stats.referenceDuration', { defaultValue: '累计参考' })} · {formatDuration(referenceDurationSeconds, _)}</p>}
              {undatedDurationSeconds > 0 && <p className="mt-1 text-[10px] text-stone-500 dark:text-stone-400">{_('readingData.undatedDuration', { defaultValue: '其中无日期' })} · {formatDuration(undatedDurationSeconds, _)}</p>}
            </div>
            <div>
              <div className="text-xs text-stone-500 dark:text-stone-400">{_('readingData.days')}</div>
              <div className="mt-1 text-xl font-bold tabular-nums text-stone-900 dark:text-stone-50">
                {String(readingDays)}
              </div>
            </div>
            <div>
              <div className="text-xs text-stone-500 dark:text-stone-400">{_('readingData.words')}</div>
              <div className="mt-1 text-xl font-bold tabular-nums text-stone-900 dark:text-stone-50">
                {totalWordsDisplay}
              </div>
            </div>
            <div>
              <div className="text-xs text-stone-500 dark:text-stone-400">{_('readingData.startDate')}</div>
              <div className="mt-1 text-xl font-bold tabular-nums text-stone-900 dark:text-stone-50">
                {earliestDate ? earliestDate.replace(/-/g, '.') : '—'}
              </div>
            </div>
          </div>
        </div>
      )}
    <section className={card}>
      <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-base font-semibold text-stone-900 dark:text-stone-100">
          {_('readingData.calendar')}
        </h3>
        {selectedDate && (
          <button
            type="button"
            onClick={() => changeDate(null)}
            className="text-xs font-medium text-blue-600 hover:text-blue-500 dark:text-blue-400"
          >
            {_('readingData.clearDate', { date: selectedDate })}
          </button>
        )}
      </div>

      {/* Horizontal Multi-Month Scrollable Track / Single-Month Adaptive Grid */}
      {(() => {
        const isSingleMonth = calendarItems.length === 1
        return (
          <>
            <div
              className={
                isSingleMonth
                  ? 'w-full'
                  : 'flex gap-6 overflow-x-auto pb-3 pt-1 scrollbar-thin'
              }
            >
              {calendarItems.map((item) => {
                if (item.isGap) {
                  return (
                    <div
                      key={item.key}
                      className="flex shrink-0 items-center justify-center px-2 text-xs text-stone-400 dark:text-stone-600"
                    >
                      <div className="flex flex-col items-center gap-1 border-x border-dashed border-stone-200 px-3 py-6 dark:border-stone-800">
                        <span className="text-[10px]">···</span>
                        <span className="text-[11px] whitespace-nowrap">
                          {_('readingData.monthGap', { n: item.gapCount ?? 0 })}
                        </span>
                        <span className="text-[10px]">···</span>
                      </div>
                    </div>
                  )
                }

                const { month: itemMonth, label, year, monthNum } = item
                const daysInMonth = new Date(year!, monthNum!, 0).getDate()
                const firstWeekday = (new Date(`${itemMonth}-01T12:00:00`).getDay() + 6) % 7

                return (
                  <div
                    key={itemMonth}
                    className={isSingleMonth ? 'w-full' : 'min-w-[216px] shrink-0'}
                  >
                    <div className="mb-2.5 flex items-center justify-between">
                      <span
                        className={
                          isSingleMonth
                            ? 'text-sm font-semibold text-stone-700 dark:text-stone-200'
                            : 'text-xs font-semibold text-stone-700 dark:text-stone-200'
                        }
                      >
                        {label}
                      </span>
                    </div>
                    <div
                      className={`mb-2 grid grid-cols-7 text-center text-stone-400 dark:text-stone-500 ${
                        isSingleMonth
                          ? 'text-xs font-medium'
                          : 'gap-1 text-[10px]'
                      }`}
                    >
                      <span>一</span>
                      <span>二</span>
                      <span>三</span>
                      <span>四</span>
                      <span>五</span>
                      <span>六</span>
                      <span>日</span>
                    </div>
                    <div
                      className={`grid grid-cols-7 ${
                        isSingleMonth ? 'gap-y-2 sm:gap-y-3' : 'gap-1'
                      }`}
                    >
                      {Array.from({ length: firstWeekday }, (_blank, i) => (
                        <span
                          key={`blank-${i}`}
                          className={
                            isSingleMonth
                              ? 'mx-auto flex h-9 w-9 sm:h-10 sm:w-10'
                              : 'h-7 w-7'
                          }
                        />
                      ))}
                      {Array.from({ length: daysInMonth }, (_day, i) => {
                        const dayNum = i + 1
                        const date = `${itemMonth}-${String(dayNum).padStart(2, '0')}`
                        const seconds = distribution.days.get(date) ?? 0
                        const isReadingDay = seconds >= 60
                        const isStart = date === earliestDate
                        const isEnd = completionDateSet.has(date)

                        let cellClass = 'text-stone-400 dark:text-stone-600 font-normal'
                        if (isStart) {
                          cellClass = 'bg-teal-500 text-white font-bold shadow-xs'
                        } else if (isEnd) {
                          cellClass = 'bg-amber-500 text-white font-bold shadow-xs'
                        } else if (isReadingDay) {
                          cellClass = 'bg-blue-600 text-white font-medium'
                        }

                        return (
                          <div
                            key={date}
                            aria-label={String(dayNum)}
                            title={
                              isStart
                                ? `${date} (开始日期) · ${formatDuration(seconds, _)}`
                                : isEnd
                                  ? `${date} (读完日期) · ${formatDuration(seconds, _)}`
                                  : isReadingDay
                                    ? `${date} · ${formatDuration(seconds, _)}`
                                    : date
                            }
                            className={`relative flex items-center justify-center rounded-lg tabular-nums cursor-default select-none transition-all ${
                              isSingleMonth
                                ? 'mx-auto h-9 w-9 text-xs sm:h-10 sm:w-10 sm:rounded-xl sm:text-sm'
                                : 'h-7 w-7 text-xs'
                            } ${cellClass}`}
                          >
                            {isStart ? 'S' : isEnd ? 'E' : dayNum}
                          </div>
                        )
                      })}
                    </div>
                  </div>
                )
              })}
            </div>

            {/* Legend */}
            <div className="mt-5 flex flex-wrap items-center gap-6 border-t border-stone-100 pt-3 text-xs text-stone-500 dark:border-stone-800/80 dark:text-stone-400">
              <span className="flex items-center gap-1.5">
                <span className="inline-flex h-4 w-4 items-center justify-center rounded bg-teal-500 text-[10px] font-bold text-white">
                  S
                </span>
                {_('readingData.legendStart')}
              </span>
              <span className="flex items-center gap-1.5">
                <span className="inline-flex h-4 w-4 items-center justify-center rounded bg-amber-500 text-[10px] font-bold text-white">
                  E
                </span>
                {_('readingData.legendEnd')}
              </span>
            </div>
          </>
        )
      })()}
    </section>
    <BookReadingTrendChart
      points={dailyTrendPoints}
      className={card}
    />
    <HourDistributionView
      bars={hourBars}
      prefix="本书"
      emptyText="本书暂无阅读时段记录"
      className={card}
    />
    <section className={card}>
      <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-base font-semibold text-stone-900 dark:text-stone-100">{_('reader.detailRecords')}</h3>
        {ledger?.sourceAvailable && (
          <button
            type="button"
            onClick={() => setAddRecordOpen(true)}
            className="inline-flex h-8 items-center gap-1.5 rounded-xl border border-stone-200/90 bg-white px-3 text-xs font-medium text-stone-600 transition-colors hover:border-stone-300 hover:bg-stone-50 hover:text-stone-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-stone-400/60 dark:border-stone-700/80 dark:bg-stone-900/80 dark:text-stone-300 dark:hover:border-stone-600 dark:hover:bg-stone-800 dark:hover:text-stone-100 cursor-pointer"
          >
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <path d="M12 5v14M5 12h14" />
            </svg>
            {_('reader.detailAdd')}
          </button>
        )}
      </div>

      {!groups.length && <p className="py-8 text-center text-sm text-stone-400 dark:text-stone-500">{distribution.days.size > 0 ? _('readingData.durationFactsOnly', { defaultValue: '此档案仅包含汇总时长，暂无细分阅读流水' }) : _('readingData.noRecords')}</p>}

      <div className="flex flex-col gap-3">
        {visibleGroups.map(([date, records]) => {
          const legacySec = includeLegacy ? (stats?.legacyDaily ?? []).find((day) => day.date === date)?.durationSeconds : undefined
          const dayCompletions = completionsByDate.get(date) ?? []
          return (
            <div key={date} className="flex flex-col gap-2.5">
              {dayCompletions.map((completion) => (
                <CompletionMilestoneCard
                  key={completion.id}
                  completion={completion}
                  ordinal={completionOrdinalById.get(completion.id)}
                  totalCompletions={completions.length}
                  busy={updateCompletionMutation.isPending || deleteCompletionMutation.isPending}
                  onUpdate={async (id, completedAt) => {
                    await updateCompletionMutation.mutateAsync({ id, completedAt })
                  }}
                  onDelete={(item) => setDeletingCompletion(item)}
                />
              ))}
              {legacySec !== undefined && legacySec > 0 && (
                <div className="rounded-xl border border-dashed border-stone-200/80 px-3.5 py-2 text-xs text-stone-500 dark:border-stone-800 dark:text-stone-400">
                  {date} · {_('readingData.legacyDuration', { duration: formatDuration(legacySec, _) })}
                </div>
              )}
              {records.map((session) => (
                <ReadingSessionCard
                  key={session.id}
                  session={session}
                  totalWordCount={ledger?.contentWordCount ?? ledger?.legacyWordCount ?? undefined}
                  onEdit={(s) => setEditingSession(s)}
                  onDelete={(s) => setDeletingSession(s)}
                  variant="default"
                />
              ))}
            </div>
          )
        })}
      </div>

          {sessionsVersionStable && sessionsQuery.hasNextPage && (
        <div className="mt-4 flex justify-center">
          <button
            type="button"
            onClick={() => void sessionsQuery.fetchNextPage()}
            disabled={sessionsQuery.isFetchingNextPage}
            className="inline-flex items-center gap-1.5 rounded-xl border border-stone-200/90 bg-white px-4 py-2 text-xs font-medium text-stone-600 shadow-2xs transition-colors hover:border-stone-300 hover:bg-stone-50 hover:text-stone-900 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-stone-400/60 dark:border-stone-700/80 dark:bg-stone-900/80 dark:text-stone-300 dark:hover:border-stone-600 dark:hover:bg-stone-800 dark:hover:text-stone-100 cursor-pointer"
          >
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <path d="m6 9 6 6 6-6" />
            </svg>
            <span>{_('reader.sessionLoadMore')}</span>
          </button>
        </div>
      )}
    </section>

    </div>
    {dialogs}
    </>
  )
}

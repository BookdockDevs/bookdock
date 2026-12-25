import { useEffect, useMemo, useState, useSyncExternalStore } from 'react'

import { computeBookGoalProgress, computeDurationGoalProgress, type ReadingGoalsConfig, type ReadingRecordDailyItem } from '@bookdock/shared'

import { localDateString, useReadingDaily, useReadingSummary } from '@/api/hooks/reading-records'
import { Button } from '@/components/ui/Button'
import { SlidersIcon } from '@/features/settings/components/row-icons'
import { periodRange } from '@/features/stats/date-utils'
import { useTranslation } from '@/hooks/useTranslation'
import { formatDuration } from '@/lib/format-duration'
import { getSessionEpoch, onSessionScopeChange } from '@/lib/session-scope'
import { cn } from '@/lib/utils'

import { useReadingGoals } from '../hooks'
import ReadingGoalsDialog from './ReadingGoalsDialog'

interface ReadingGoalMetric {
  kind: 'daily' | 'weekly' | 'yearlyBooks'
  label?: string
  heroTitle: string
  currentText: string
  targetText: string
  remainingText: string
  ratio: number
  clampedRatio: number
  percent: number
  hasProgress: boolean
  isCompleted: boolean
  isOverflow: boolean
  isPending: boolean
}

function buildMetrics(
  goals: ReadingGoalsConfig,
  todaySeconds: number | undefined,
  weekSeconds: number | undefined,
  yearlyFinishedBooks: number | undefined,
  _: ReturnType<typeof useTranslation>,
): ReadingGoalMetric[] {
  const items: ReadingGoalMetric[] = []

  if (typeof goals.dailyMinutes === 'number' && goals.dailyMinutes > 0) {
    const targetSeconds = goals.dailyMinutes * 60
    const pending = todaySeconds === undefined
    const current = todaySeconds ?? 0
    const progress = computeDurationGoalProgress(pending ? 0 : current, goals.dailyMinutes)
    items.push({
      kind: 'daily',
      heroTitle: _('readingGoals.dailyHero'),
      currentText: formatDuration(current, _),
      targetText: formatDuration(targetSeconds, _),
      remainingText: progress.isCompleted
        ? _('readingGoals.met')
        : _('readingGoals.remainingTime', { remaining: formatDuration(progress.remainingDisplaySeconds, _) }),
      ratio: progress.ratio,
      clampedRatio: progress.clampedRatio,
      percent: progress.percent,
      hasProgress: !pending && progress.hasProgress,
      isCompleted: !pending && progress.isCompleted,
      isOverflow: !pending && progress.isOverflow,
      isPending: pending,
    })
  }

  if (typeof goals.weeklyMinutes === 'number' && goals.weeklyMinutes > 0) {
    const targetSeconds = goals.weeklyMinutes * 60
    const pending = weekSeconds === undefined
    const current = weekSeconds ?? 0
    const progress = computeDurationGoalProgress(pending ? 0 : current, goals.weeklyMinutes)
    items.push({
      kind: 'weekly',
      label: _('readingGoals.weeklyLabel'),
      heroTitle: _('readingGoals.weeklyHero'),
      currentText: formatDuration(current, _),
      targetText: formatDuration(targetSeconds, _),
      remainingText: progress.isCompleted
        ? _('readingGoals.met')
        : _('readingGoals.remainingTime', { remaining: formatDuration(progress.remainingDisplaySeconds, _) }),
      ratio: progress.ratio,
      clampedRatio: progress.clampedRatio,
      percent: progress.percent,
      hasProgress: !pending && progress.hasProgress,
      isCompleted: !pending && progress.isCompleted,
      isOverflow: !pending && progress.isOverflow,
      isPending: pending,
    })
  }

  if (typeof goals.yearlyBooks === 'number' && goals.yearlyBooks > 0) {
    const targetBooks = goals.yearlyBooks
    const pending = yearlyFinishedBooks === undefined
    const current = yearlyFinishedBooks ?? 0
    const progress = computeBookGoalProgress(pending ? 0 : current, targetBooks)
    items.push({
      kind: 'yearlyBooks',
      label: _('readingGoals.yearlyLabel'),
      heroTitle: _('readingGoals.yearlyHero'),
      currentText: _('readingGoals.booksTarget', { count: current }),
      targetText: _('readingGoals.booksTarget', { count: targetBooks }),
      remainingText: progress.isCompleted
        ? _('readingGoals.achieved')
        : _('readingGoals.remainingBooks', { count: progress.remainingCount }),
      ratio: progress.ratio,
      clampedRatio: progress.clampedRatio,
      percent: progress.percent,
      hasProgress: !pending && progress.hasProgress,
      isCompleted: !pending && progress.isCompleted,
      isOverflow: !pending && progress.isOverflow,
      isPending: pending,
    })
  }

  return items
}

function GoalArcSvg({
  ratio,
  percent,
  hasProgress,
  isPending,
  isCompleted,
  isOverflow,
}: {
  ratio: number
  percent: number
  hasProgress: boolean
  isPending: boolean
  isCompleted: boolean
  isOverflow: boolean
}) {
  const radius = 40
  const cx = 52
  const cy = 49
  const arcLength = Math.PI * radius
  const hasArc = !isPending && hasProgress

  // Normal (0..100%) arc geometry
  const visibleRatio = hasArc ? Math.max(0.03, Math.min(1, ratio)) : 0
  const dashOffset = arcLength * (1 - visibleRatio)

  // Overflow (>100%) dynamic target tick: draw two clean butt-capped arc
  // segments separated by a crisp gap, with rounded end caps only at the outer
  // left/right terminals so no round-cap stub ever bleeds across the tick.
  const targetFraction = isOverflow ? Math.max(0.16, Math.min(0.86, 1 / ratio)) : 1
  const gapAngle = 0.065 // ~2.6px clean gap on r=40
  const tickAngle = Math.PI * (1 - targetFraction)
  const baseEndAngle = Math.min(Math.PI - 0.05, tickAngle + gapAngle / 2)
  const overStartAngle = Math.max(0.05, tickAngle - gapAngle / 2)
  const pt = (angle: number) => `${(cx + radius * Math.cos(angle)).toFixed(2)} ${(cy - radius * Math.sin(angle)).toFixed(2)}`
  const baseArcPath = `M 12 49 A ${radius} ${radius} 0 0 1 ${pt(baseEndAngle)}`
  const overArcPath = `M ${pt(overStartAngle)} A ${radius} ${radius} 0 0 1 92 49`

  return (
    <div className="relative flex h-[56px] w-[104px] shrink-0 items-end justify-center">
      <svg width="104" height="56" viewBox="0 0 104 56" fill="none" className="overflow-visible" aria-hidden="true">
        {!isOverflow ? (
          <>
            <path
              d="M 12 49 A 40 40 0 0 1 92 49"
              stroke="currentColor"
              strokeWidth="6.5"
              strokeLinecap="round"
              className={cn(
                'text-stone-200/85 dark:text-stone-700/70',
                isPending && 'animate-pulse motion-reduce:animate-none',
              )}
            />
            {hasArc && (
              <path
                d="M 12 49 A 40 40 0 0 1 92 49"
                stroke="currentColor"
                strokeWidth="6.5"
                strokeLinecap="round"
                strokeDasharray={arcLength}
                strokeDashoffset={dashOffset}
                className="text-stone-800 transition-[stroke-dashoffset] duration-500 ease-out dark:text-stone-200"
              />
            )}
          </>
        ) : (
          <>
            {/* Completed base target segment (mid-dark stone, clearly filled) */}
            <circle cx={12} cy={49} r={3.25} fill="currentColor" className="text-stone-500 dark:text-stone-400" />
            <path
              d={baseArcPath}
              stroke="currentColor"
              strokeWidth="6.5"
              strokeLinecap="butt"
              className="text-stone-500 dark:text-stone-400"
            />
            {/* Overflow segment (deep ink) */}
            <path
              d={overArcPath}
              stroke="currentColor"
              strokeWidth="6.5"
              strokeLinecap="butt"
              className="text-stone-900 dark:text-stone-100"
            />
            <circle cx={92} cy={49} r={3.25} fill="currentColor" className="text-stone-900 dark:text-stone-100" />
          </>
        )}
      </svg>
      <div className="pointer-events-none absolute inset-x-0 bottom-0.5 flex items-center justify-center">
        {isPending ? (
          <span className="h-3.5 w-8 animate-pulse rounded bg-stone-200/75 motion-reduce:animate-none dark:bg-stone-700/60" />
        ) : isOverflow ? (
          <span className="text-xs font-semibold tabular-nums text-stone-900 dark:text-stone-100">{percent}%</span>
        ) : isCompleted ? (
          <span className="flex h-5 w-5 items-center justify-center rounded-full bg-stone-100 text-stone-700 dark:bg-stone-800 dark:text-stone-200">
            <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="3" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
              <polyline points="20 6 9 17 4 12" />
            </svg>
          </span>
        ) : (
          <span className="text-xs font-semibold tabular-nums text-stone-700 dark:text-stone-200">{percent}%</span>
        )}
      </div>
    </div>
  )
}

function SecondaryGoalItem({ metric }: { metric: ReadingGoalMetric }) {
  const isOverflow = metric.isOverflow
  const widthPct = metric.isPending ? 0 : metric.hasProgress ? Math.max(4, metric.clampedRatio * 100) : 0
  const targetPct = isOverflow ? Math.max(14, Math.min(88, (1 / metric.ratio) * 100)) : 100

  return (
    <div className="min-w-0 space-y-1">
      <div className="flex items-baseline justify-between gap-2">
        <span className="shrink-0 text-xs font-medium text-stone-600 dark:text-stone-300">
          {metric.label}
        </span>

        <div className="flex shrink-0 items-baseline gap-1 text-xs tabular-nums">
          {metric.isPending ? (
            <span className="inline-block h-3.5 w-10 animate-pulse rounded bg-stone-200/75 align-middle motion-reduce:animate-none dark:bg-stone-700/60" />
          ) : (
            <span className="font-medium text-stone-900 dark:text-stone-100">
              {metric.currentText}
            </span>
          )}
          <span className="text-[11px] text-stone-400 dark:text-stone-500">/ {metric.targetText}</span>
        </div>
      </div>

      <div
        className={cn(
          'relative flex h-1.5 w-full overflow-hidden rounded-full bg-stone-200/80 dark:bg-stone-700/65',
          metric.isPending && 'animate-pulse motion-reduce:animate-none',
        )}
      >
        {isOverflow ? (
          <>
            <div
              className="h-full bg-stone-500 transition-[width] duration-500 ease-out dark:bg-stone-400"
              style={{ width: `${targetPct}%` }}
            />
            <div className="h-full w-[2px] shrink-0 bg-white dark:bg-stone-900" />
            <div className="h-full flex-1 bg-stone-900 dark:bg-stone-100" />
          </>
        ) : !metric.isPending && metric.hasProgress ? (
          <div
            className={cn(
              'h-full rounded-full transition-[width] duration-500 ease-out',
              metric.isCompleted
                ? 'bg-stone-900 dark:bg-stone-100'
                : 'bg-stone-700 dark:bg-stone-300',
            )}
            style={{ width: `${widthPct}%` }}
          />
        ) : null}
      </div>
    </div>
  )
}

function WeeklyRhythmStrip({
  weekStart,
  today,
  dailyItems,
  dailyTargetSeconds,
  currentStreak,
}: {
  weekStart: Date
  today: string
  dailyItems: ReadingRecordDailyItem[] | undefined
  dailyTargetSeconds: number | null
  currentStreak: number
}) {
  const _ = useTranslation()
  const weekdayLabels = _('readingGoals.weekdayShort').split(',')

  const days = useMemo(() => {
    const byDate = new Map<string, number>()
    for (const item of dailyItems ?? []) {
      byDate.set(item.date, item.durationSeconds)
    }
    return Array.from({ length: 7 }, (_, idx) => {
      const d = new Date(weekStart)
      d.setDate(weekStart.getDate() + idx)
      const dateStr = localDateString(d)
      const seconds = byDate.get(dateStr) ?? 0
      return {
        date: dateStr,
        label: weekdayLabels[idx] ?? '',
        seconds,
        isToday: dateStr === today,
        isFuture: dateStr > today,
        metTarget: dailyTargetSeconds !== null && seconds >= dailyTargetSeconds,
      }
    })
  }, [dailyItems, dailyTargetSeconds, today, weekStart, weekdayLabels])

  const hasWeekActivity = days.some((d) => d.seconds > 0)
  const peakSeconds = Math.max(...days.map((d) => d.seconds), 0)
  const maxSeconds = dailyTargetSeconds !== null
    ? Math.max(Math.round(dailyTargetSeconds * 1.15), peakSeconds)
    : Math.max(peakSeconds, 60)
  const targetLineBottomPx = dailyTargetSeconds !== null && hasWeekActivity
    ? Math.round(14 + (Math.min(92, Math.max(18, (dailyTargetSeconds / maxSeconds) * 100)) / 100) * 34)
    : null

  return (
    <div className="hidden min-w-[240px] flex-1 flex-col justify-between lg:flex lg:max-w-[360px]">
      <div className="mb-1.5 flex items-baseline justify-between gap-3">
        <span className="text-[11px] font-medium text-stone-400 dark:text-stone-500">
          {_('readingGoals.weeklyRhythm')}
        </span>
        {currentStreak > 0 && (
          <span className="text-[11px] font-medium tabular-nums text-stone-500 dark:text-stone-400">
            {_('readingGoals.streakDays', { n: currentStreak })}
          </span>
        )}
      </div>

      <div className="relative grid grid-cols-7 items-end gap-1.5">
        {targetLineBottomPx !== null && (
          <div
            aria-hidden="true"
            className="pointer-events-none absolute inset-x-0 border-t border-dashed border-stone-300/80 dark:border-stone-600/70"
            style={{ bottom: `${targetLineBottomPx}px` }}
          />
        )}

        {days.map((day) => {
          const heightPct = day.seconds > 0 ? Math.max(14, Math.min(100, (day.seconds / maxSeconds) * 100)) : 0
          const tooltip = `${day.date} · ${formatDuration(day.seconds, _)}`
          return (
            <div key={day.date} title={tooltip} className="flex flex-col items-center gap-1">
              <div className="flex h-[34px] w-4 items-end justify-center">
                {day.seconds > 0 ? (
                  <div
                    className={cn(
                      'w-full rounded-t-[3px] rounded-b-[1px] transition-[height] duration-500 ease-out',
                      day.metTarget
                        ? 'bg-stone-800 dark:bg-stone-200'
                        : day.isToday
                          ? 'bg-stone-600 dark:bg-stone-400'
                          : 'bg-stone-400/70 dark:bg-stone-500/75',
                    )}
                    style={{ height: `${heightPct}%` }}
                  />
                ) : (
                  <div
                    className={cn(
                      'h-[3px] w-full rounded-full',
                      day.isFuture
                        ? 'bg-stone-100 dark:bg-stone-800/70'
                        : 'bg-stone-200/85 dark:bg-stone-700/70',
                    )}
                  />
                )}
              </div>
              <span
                className={cn(
                  'text-[10px] leading-none tabular-nums',
                  day.isToday
                    ? 'font-semibold text-stone-900 dark:text-stone-100'
                    : 'text-stone-400 dark:text-stone-500',
                )}
              >
                {day.label}
              </span>
            </div>
          )
        })}
      </div>
    </div>
  )
}

export default function ReadingGoalsCard() {
  const _ = useTranslation()
  const epoch = useSyncExternalStore(onSessionScopeChange, getSessionEpoch)
  const [dialogEpoch, setDialogEpoch] = useState<number | null>(null)
  const { goals, isReady: goalsReady } = useReadingGoals()

  const dailyTargetSeconds = typeof goals.dailyMinutes === 'number' && goals.dailyMinutes > 0 ? goals.dailyMinutes * 60 : null
  const hasDailyOrWeekly =
    dailyTargetSeconds !== null ||
    (typeof goals.weeklyMinutes === 'number' && goals.weeklyMinutes > 0)
  const hasYearly = typeof goals.yearlyBooks === 'number' && goals.yearlyBooks > 0
  const hasAnyGoal = hasDailyOrWeekly || hasYearly

  const timezone = Intl.DateTimeFormat().resolvedOptions().timeZone
  const [now, setNow] = useState(() => new Date())
  useEffect(() => {
    let timer: number
    function updateDate() {
      window.clearTimeout(timer)
      const current = new Date()
      setNow(current)
      const midnight = new Date(current)
      midnight.setHours(24, 0, 0, 0)
      timer = window.setTimeout(updateDate, midnight.getTime() - current.getTime())
    }

    updateDate()
    window.addEventListener('focus', updateDate)
    window.addEventListener('pageshow', updateDate)
    function onVisibilityChange() {
      if (!document.hidden) updateDate()
    }
    document.addEventListener('visibilitychange', onVisibilityChange)
    return () => {
      window.clearTimeout(timer)
      window.removeEventListener('focus', updateDate)
      window.removeEventListener('pageshow', updateDate)
      document.removeEventListener('visibilitychange', onVisibilityChange)
    }
  }, [])
  const today = localDateString(now)
  const yearFrom = `${today.slice(0, 4)}-01-01`
  const weekRange = useMemo(() => periodRange('week', now), [now])
  const weekFrom = localDateString(weekRange.from)
  const weekTo = localDateString(weekRange.to)

  const summaryQuery = useReadingSummary(undefined, undefined, timezone, { enabled: goalsReady && hasAnyGoal })
  const yearSummaryQuery = useReadingSummary(yearFrom, today, timezone, { enabled: goalsReady && hasYearly })
  const weekDailyQuery = useReadingDaily(weekFrom, weekTo, { enabled: goalsReady && hasAnyGoal })

  const metrics = useMemo(
    () =>
      buildMetrics(
        goals,
        summaryQuery.data?.data.todaySeconds,
        summaryQuery.data?.data.weekSeconds,
        yearSummaryQuery.data?.data.scope?.finishedBooks,
        _,
      ),
    [goals, summaryQuery.data?.data.todaySeconds, summaryQuery.data?.data.weekSeconds, yearSummaryQuery.data?.data.scope?.finishedBooks, _],
  )

  if (!goalsReady) return null

  const primary = metrics[0]
  const secondary = metrics.slice(1)

  return (
    <section className="mb-8" aria-label={_('readingGoals.title')}>
      {!hasAnyGoal ? (
        <div className="flex flex-wrap items-center justify-between gap-4 rounded-xl bg-white px-4 py-3.5 shadow-sm ring-1 ring-stone-200/70 sm:px-5 dark:bg-stone-900/90 dark:ring-white/10">
          <div className="flex min-w-0 items-center gap-4">
            <svg width="46" height="26" viewBox="0 0 46 26" fill="none" className="shrink-0 text-stone-300 dark:text-stone-600" aria-hidden="true">
              <path
                d="M 4 23 A 19 19 0 0 1 42 23"
                stroke="currentColor"
                strokeWidth="3.2"
                strokeLinecap="round"
                strokeDasharray="4 5.5"
              />
            </svg>
            <div className="min-w-0">
              <p className="text-sm font-medium text-stone-900 dark:text-stone-100">{_('readingGoals.setupTitle')}</p>
              <p className="truncate text-xs text-stone-500 dark:text-stone-400">{_('readingGoals.setupSubtitle')}</p>
            </div>
          </div>

          <Button type="button" variant="secondary" size="sm" onClick={() => setDialogEpoch(epoch)}>
            {_('readingGoals.setupAction')}
          </Button>
        </div>
      ) : primary ? (
        <div
          aria-busy={metrics.some((m) => m.isPending) || undefined}
          className="relative rounded-xl bg-white px-4 py-4 shadow-sm ring-1 ring-stone-200/70 sm:px-5 sm:py-4 dark:bg-stone-900/90 dark:ring-white/10"
        >
          <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between sm:gap-6">
            {/* Primary goal */}
            <div className="flex shrink-0 flex-col items-center gap-2 text-center sm:flex-row sm:items-center sm:gap-4 sm:text-left">
              <GoalArcSvg
                ratio={primary.ratio}
                percent={primary.percent}
                hasProgress={primary.hasProgress}
                isPending={primary.isPending}
                isCompleted={primary.isCompleted}
                isOverflow={primary.isOverflow}
              />

              <div className="min-w-0 space-y-0.5">
                <p className="text-xs font-medium text-stone-500 dark:text-stone-400">
                  {primary.heroTitle}
                </p>
                <div className={cn(
                  'flex flex-wrap items-baseline justify-center gap-x-2.5 gap-y-0.5 sm:justify-start',
                  secondary.length > 0 && 'sm:flex-col sm:gap-y-0.5',
                )}>
                  {primary.isPending ? (
                    <div className="my-0.5 h-6 w-20 animate-pulse rounded-md bg-stone-200/75 motion-reduce:animate-none sm:h-7 dark:bg-stone-700/60" />
                  ) : (
                    <p className="text-xl font-semibold leading-tight tracking-tight tabular-nums text-stone-900 sm:text-2xl dark:text-stone-100">
                      {primary.currentText}
                    </p>
                  )}
                  <p
                    title={_('readingGoals.targetLabel', { target: primary.targetText })}
                    className="text-xs tabular-nums text-stone-500 dark:text-stone-400"
                  >
                    {primary.isPending || !primary.hasProgress
                      ? _('readingGoals.targetLabel', { target: primary.targetText })
                      : primary.remainingText}
                  </p>
                </div>
              </div>
            </div>

            {/* Secondary goals */}
            {secondary.length > 0 && (
              <>
                <div className="hidden h-11 w-px shrink-0 bg-stone-200/70 sm:block dark:bg-white/10" aria-hidden="true" />
                <div className="flex min-w-0 flex-1 flex-col justify-center gap-2.5 border-t border-stone-200/70 pt-3.5 sm:max-w-[300px] sm:border-t-0 sm:pt-0 dark:border-white/10">
                  {secondary.map((metric) => (
                    <SecondaryGoalItem key={metric.kind} metric={metric} />
                  ))}
                </div>
              </>
            )}

            {/* Desktop 7-day weekly reading rhythm */}
            <div className="hidden h-11 w-px shrink-0 bg-stone-200/70 lg:block dark:bg-white/10" aria-hidden="true" />
            <WeeklyRhythmStrip
              weekStart={weekRange.from}
              today={today}
              dailyItems={weekDailyQuery.data?.data}
              dailyTargetSeconds={dailyTargetSeconds}
              currentStreak={summaryQuery.data?.data.currentStreak ?? 0}
            />

            <button
              type="button"
              onClick={() => setDialogEpoch(epoch)}
              aria-label={_('readingGoals.configure')}
              title={_('readingGoals.configure')}
              className="absolute right-2.5 top-2.5 flex h-8 w-8 shrink-0 items-center justify-center rounded-lg text-stone-400 transition-colors hover:bg-stone-100 hover:text-stone-700 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-stone-400/60 sm:static dark:text-stone-500 dark:hover:bg-stone-800 dark:hover:text-stone-200"
            >
              <SlidersIcon size={15} />
            </button>
          </div>
        </div>
      ) : null}

      {dialogEpoch === epoch && (
        <ReadingGoalsDialog
          initialGoals={goals}
          onClose={() => setDialogEpoch(null)}
        />
      )}
    </section>
  )
}

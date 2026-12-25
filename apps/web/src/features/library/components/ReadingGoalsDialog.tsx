import { useState, type ReactNode } from 'react'

import { READING_GOAL_BOUNDS, type ReadingGoalsConfig } from '@bookdock/shared'

import { Button } from '@/components/ui/Button'
import Modal from '@/components/ui/Modal'
import Toggle from '@/components/ui/Toggle'
import { useTranslation } from '@/hooks/useTranslation'
import { cn } from '@/lib/utils'

import { useUpdateReadingGoals } from '../hooks'

interface ReadingGoalsDialogProps {
  initialGoals: ReadingGoalsConfig
  onClose: () => void
}

const NUMBER_INPUT_CLASS =
  'h-8 bg-transparent text-center text-xs font-medium tabular-nums text-stone-900 outline-none [appearance:textfield] [&::-webkit-inner-spin-button]:appearance-none [&::-webkit-outer-spin-button]:appearance-none dark:text-stone-100'

function clampAndSnap(value: number, min: number, max: number, step: number): number {
  const clamped = Math.min(max, Math.max(min, Math.round(value)))
  const snapped = Math.round(clamped / step) * step
  return Math.min(max, Math.max(min, snapped))
}

function StepperButton({
  onClick,
  disabled,
  label,
  children,
}: {
  onClick: () => void
  disabled?: boolean
  label: string
  children: ReactNode
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      disabled={disabled}
      aria-label={label}
      className="flex h-8 w-7 items-center justify-center text-stone-500 transition-colors hover:bg-stone-100 hover:text-stone-900 disabled:pointer-events-none disabled:opacity-35 dark:text-stone-400 dark:hover:bg-stone-800 dark:hover:text-stone-100"
    >
      {children}
    </button>
  )
}

function DurationStepper({
  minutes,
  onChange,
  min,
  max,
  step,
  maxHours,
}: {
  minutes: number
  onChange: (nextMinutes: number) => void
  min: number
  max: number
  step: number
  maxHours: number
}) {
  const _ = useTranslation()
  const hours = Math.floor(minutes / 60)
  const remMinutes = minutes % 60
  const [hoursDraft, setHoursDraft] = useState<string | null>(null)
  const [minutesDraft, setMinutesDraft] = useState<string | null>(null)

  function commitParts(nextHoursRaw: string | null, nextRemRaw: string | null) {
    const parsedH = nextHoursRaw !== null ? Number(nextHoursRaw) : hours
    const parsedM = nextRemRaw !== null ? Number(nextRemRaw) : remMinutes
    const safeHours = Math.min(maxHours, Math.max(0, Number.isFinite(parsedH) ? Math.floor(parsedH) : hours))
    const safeRem = safeHours === maxHours ? 0 : Math.min(59, Math.max(0, Number.isFinite(parsedM) ? Math.floor(parsedM) : remMinutes))
    setHoursDraft(null)
    setMinutesDraft(null)
    onChange(clampAndSnap(safeHours * 60 + safeRem, min, max, step))
  }

  return (
    <div className="inline-flex items-center overflow-hidden rounded-lg border border-stone-200 bg-white dark:border-stone-700 dark:bg-stone-900">
      <StepperButton
        onClick={() => {
          setHoursDraft(null)
          setMinutesDraft(null)
          onChange(clampAndSnap(minutes - step, min, max, step))
        }}
        disabled={minutes <= min}
        label={_('readingGoals.decrease')}
      >
        <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" aria-hidden="true">
          <line x1="5" y1="12" x2="19" y2="12" />
        </svg>
      </StepperButton>
      <div className="flex items-center border-x border-stone-200/80 px-1 dark:border-stone-700/80">
        <input
          type="number"
          min={0}
          max={maxHours}
          value={hoursDraft ?? String(hours)}
          onFocus={(e) => {
            setHoursDraft(String(hours))
            e.currentTarget.select()
          }}
          onChange={(e) => setHoursDraft(e.target.value)}
          onBlur={() => commitParts(hoursDraft, minutesDraft)}
          onKeyDown={(e) => {
            if (e.key === 'Enter') e.currentTarget.blur()
          }}
          aria-label={_('readingGoals.hoursUnit')}
          className={cn(NUMBER_INPUT_CLASS, 'w-8')}
        />
        <span className="pr-1 text-[11px] text-stone-400 dark:text-stone-500">{_('readingGoals.hoursUnit')}</span>
        <input
          type="number"
          min={0}
          max={60 - step}
          disabled={hours >= maxHours && hoursDraft === null}
          value={minutesDraft ?? String(remMinutes)}
          onFocus={(e) => {
            setMinutesDraft(String(remMinutes))
            e.currentTarget.select()
          }}
          onChange={(e) => setMinutesDraft(e.target.value)}
          onBlur={() => commitParts(hoursDraft, minutesDraft)}
          onKeyDown={(e) => {
            if (e.key === 'Enter') e.currentTarget.blur()
          }}
          aria-label={_('readingGoals.minutesUnit')}
          className={cn(NUMBER_INPUT_CLASS, 'w-8 disabled:opacity-40')}
        />
        <span className="pr-1 text-[11px] text-stone-400 dark:text-stone-500">{_('readingGoals.minutesUnit')}</span>
      </div>
      <StepperButton
        onClick={() => {
          setHoursDraft(null)
          setMinutesDraft(null)
          onChange(clampAndSnap(minutes + step, min, max, step))
        }}
        disabled={minutes >= max}
        label={_('readingGoals.increase')}
      >
        <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" aria-hidden="true">
          <line x1="12" y1="5" x2="12" y2="19" />
          <line x1="5" y1="12" x2="19" y2="12" />
        </svg>
      </StepperButton>
    </div>
  )
}

function BooksStepper({
  books,
  onChange,
  min,
  max,
}: {
  books: number
  onChange: (nextBooks: number) => void
  min: number
  max: number
}) {
  const _ = useTranslation()
  const [draft, setDraft] = useState<string | null>(null)

  function commit() {
    if (draft === null) return
    const parsed = Number(draft)
    setDraft(null)
    if (Number.isFinite(parsed) && draft.trim() !== '') {
      onChange(clampAndSnap(parsed, min, max, 1))
    }
  }

  return (
    <div className="inline-flex items-center overflow-hidden rounded-lg border border-stone-200 bg-white dark:border-stone-700 dark:bg-stone-900">
      <StepperButton
        onClick={() => {
          setDraft(null)
          onChange(Math.max(min, books - 1))
        }}
        disabled={books <= min}
        label={_('readingGoals.decrease')}
      >
        <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" aria-hidden="true">
          <line x1="5" y1="12" x2="19" y2="12" />
        </svg>
      </StepperButton>
      <div className="flex items-center border-x border-stone-200/80 px-1 dark:border-stone-700/80">
        <input
          type="number"
          min={min}
          max={max}
          value={draft ?? String(books)}
          onFocus={(e) => {
            setDraft(String(books))
            e.currentTarget.select()
          }}
          onChange={(e) => setDraft(e.target.value)}
          onBlur={commit}
          onKeyDown={(e) => {
            if (e.key === 'Enter') e.currentTarget.blur()
          }}
          aria-label={_('readingGoals.yearlySetting')}
          className={cn(NUMBER_INPUT_CLASS, 'w-11')}
        />
        <span className="pr-1 text-[11px] text-stone-400 dark:text-stone-500">{_('readingGoals.booksUnit')}</span>
      </div>
      <StepperButton
        onClick={() => {
          setDraft(null)
          onChange(Math.min(max, books + 1))
        }}
        disabled={books >= max}
        label={_('readingGoals.increase')}
      >
        <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" aria-hidden="true">
          <line x1="12" y1="5" x2="12" y2="19" />
          <line x1="5" y1="12" x2="19" y2="12" />
        </svg>
      </StepperButton>
    </div>
  )
}

function GoalRow({
  title,
  enabled,
  onToggle,
  editor,
}: {
  title: string
  enabled: boolean
  onToggle: (next: boolean) => void
  editor: ReactNode
}) {
  return (
    <div className="flex min-h-[56px] flex-wrap items-center justify-between gap-3 px-4 py-2.5">
      <span className="min-w-0 truncate text-sm font-medium text-stone-900 dark:text-stone-100">{title}</span>

      <div className="ml-auto flex shrink-0 items-center gap-3">
        {enabled && editor}
        <Toggle checked={enabled} onChange={onToggle} ariaLabel={title} />
      </div>
    </div>
  )
}

export default function ReadingGoalsDialog({ initialGoals, onClose }: ReadingGoalsDialogProps) {
  const _ = useTranslation()
  const updateGoals = useUpdateReadingGoals(onClose)

  const [dailyEnabled, setDailyEnabled] = useState(() => typeof initialGoals.dailyMinutes === 'number' && initialGoals.dailyMinutes > 0)
  const [dailyMinutes, setDailyMinutes] = useState(() =>
    clampAndSnap(
      initialGoals.dailyMinutes ?? READING_GOAL_BOUNDS.dailyMinutes.default,
      READING_GOAL_BOUNDS.dailyMinutes.min,
      READING_GOAL_BOUNDS.dailyMinutes.max,
      READING_GOAL_BOUNDS.dailyMinutes.step,
    ),
  )

  const [weeklyEnabled, setWeeklyEnabled] = useState(() => typeof initialGoals.weeklyMinutes === 'number' && initialGoals.weeklyMinutes > 0)
  const [weeklyMinutes, setWeeklyMinutes] = useState(() =>
    clampAndSnap(
      initialGoals.weeklyMinutes ?? READING_GOAL_BOUNDS.weeklyMinutes.default,
      READING_GOAL_BOUNDS.weeklyMinutes.min,
      READING_GOAL_BOUNDS.weeklyMinutes.max,
      READING_GOAL_BOUNDS.weeklyMinutes.step,
    ),
  )

  const [yearlyEnabled, setYearlyEnabled] = useState(() => typeof initialGoals.yearlyBooks === 'number' && initialGoals.yearlyBooks > 0)
  const [yearlyBooks, setYearlyBooks] = useState(() =>
    clampAndSnap(
      initialGoals.yearlyBooks ?? READING_GOAL_BOUNDS.yearlyBooks.default,
      READING_GOAL_BOUNDS.yearlyBooks.min,
      READING_GOAL_BOUNDS.yearlyBooks.max,
      READING_GOAL_BOUNDS.yearlyBooks.step,
    ),
  )

  function handleSave() {
    updateGoals.mutate({
      dailyMinutes: dailyEnabled ? dailyMinutes : null,
      weeklyMinutes: weeklyEnabled ? weeklyMinutes : null,
      yearlyBooks: yearlyEnabled ? yearlyBooks : null,
    })
  }

  return (
    <Modal
      title={_('readingGoals.title')}
      onClose={updateGoals.isPending ? () => {} : onClose}
      hideClose={updateGoals.isPending}
      size="default"
      footer={(
        <div className="flex w-full items-center justify-end gap-2">
          <Button type="button" variant="secondary" size="sm" onClick={onClose} disabled={updateGoals.isPending}>
            {_('library.cancel')}
          </Button>
          <Button type="button" variant="primary" size="sm" onClick={handleSave} disabled={updateGoals.isPending} aria-busy={updateGoals.isPending}>
            {_(updateGoals.isPending ? 'readingGoals.saving' : 'readingGoals.save')}
          </Button>
        </div>
      )}
    >
      <fieldset disabled={updateGoals.isPending} className="min-w-0">
        <div className="divide-y divide-stone-200/70 overflow-hidden rounded-xl border border-stone-200/80 bg-stone-50/50 dark:divide-stone-800 dark:border-stone-800 dark:bg-stone-800/30">
          <GoalRow
            title={_('readingGoals.dailySetting')}
            enabled={dailyEnabled}
            onToggle={setDailyEnabled}
            editor={(
              <DurationStepper
                minutes={dailyMinutes}
                onChange={setDailyMinutes}
                min={READING_GOAL_BOUNDS.dailyMinutes.min}
                max={READING_GOAL_BOUNDS.dailyMinutes.max}
                step={READING_GOAL_BOUNDS.dailyMinutes.step}
                maxHours={6}
              />
            )}
          />

          <GoalRow
            title={_('readingGoals.weeklySetting')}
            enabled={weeklyEnabled}
            onToggle={setWeeklyEnabled}
            editor={(
              <DurationStepper
                minutes={weeklyMinutes}
                onChange={setWeeklyMinutes}
                min={READING_GOAL_BOUNDS.weeklyMinutes.min}
                max={READING_GOAL_BOUNDS.weeklyMinutes.max}
                step={READING_GOAL_BOUNDS.weeklyMinutes.step}
                maxHours={42}
              />
            )}
          />

          <GoalRow
            title={_('readingGoals.yearlySetting')}
            enabled={yearlyEnabled}
            onToggle={setYearlyEnabled}
            editor={(
              <BooksStepper
                books={yearlyBooks}
                onChange={setYearlyBooks}
                min={READING_GOAL_BOUNDS.yearlyBooks.min}
                max={READING_GOAL_BOUNDS.yearlyBooks.max}
              />
            )}
          />
        </div>

        <p className="mt-2.5 px-1 text-[11px] leading-relaxed text-stone-400 dark:text-stone-500">
          {_('readingGoals.yearlyHint')}
        </p>
      </fieldset>
    </Modal>
  )
}

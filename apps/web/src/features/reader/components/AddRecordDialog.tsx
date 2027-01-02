import { useMemo, useRef, useState } from 'react'

import type { ReadingLedgerSession, ReadingRecordConflictDetails, ReadingRecordCreateReq, ReadingSessionUpdateReq } from '@bookdock/shared'

import { localDateString, useAddReadingCompletion, useAddReadingRecord, useUpdateSession } from '@/api/hooks/reading-records'
import { Button } from '@/components/ui/Button'
import Checkbox from '@/components/ui/Checkbox'
import Modal from '@/components/ui/Modal'
import SmartMenu from '@/components/ui/SmartMenu'
import Toggle from '@/components/ui/Toggle'
import { ledgerProgressBounds } from '@/features/archive/components/reading-ledger-stats'
import { useTranslation } from '@/hooks/useTranslation'
import { getUserErrorMessage } from '@/lib/error-message'
import { notify } from '@/lib/notifications'
import type { MenuAnchor } from '@/lib/menu-anchor'
import { cn } from '@/lib/utils'
import { isDeviceBook } from '@/features/reading-data/book-source'

import { useBookChapters } from '../hooks/useBookChapters'
import { markEscConsumed } from '../lib/esc-consumed'
import { sessionDurationMs, type ManualSession } from '../lib/manual-timer-store'
import { buildChapterProgressRanges, chapterAtPercent } from '../lib/progress-model'
import ChapterPickerList from './ChapterPickerList'

interface AddRecordDialogProps {
  bookId: string
  onClose: () => void
  variant?: 'default' | 'reader'
  initialStartFraction?: number
  initialFinished?: boolean
  editingSession?: ReadingLedgerSession | null
  manualSession?: ManualSession | null
  onManualSaved?: () => void
}

const DURATION_PRESETS = [15, 30, 60, 120]
const MANUAL_PROGRESS_MODE_KEY = 'bd-manual-progress-mode'
const MANUAL_RECORD_START_TIME_KEY = 'bd-manual-record-start-time'

function readPreferredProgressMode(): 'percent' | 'chapter' {
  try {
    return window.localStorage.getItem(MANUAL_PROGRESS_MODE_KEY) === 'chapter' ? 'chapter' : 'percent'
  } catch {
    return 'percent'
  }
}

function writePreferredProgressMode(mode: 'percent' | 'chapter') {
  try {
    window.localStorage.setItem(MANUAL_PROGRESS_MODE_KEY, mode)
  } catch {
    // Private browsing can disable localStorage.
  }
}

function readPreferredRecordStartTime(): boolean {
  try {
    return window.localStorage.getItem(MANUAL_RECORD_START_TIME_KEY) !== '0'
  } catch {
    return true
  }
}

function writePreferredRecordStartTime(enabled: boolean) {
  try {
    window.localStorage.setItem(MANUAL_RECORD_START_TIME_KEY, enabled ? '1' : '0')
  } catch {
    // Private browsing can disable localStorage.
  }
}

function formatPreviewRange(start: number, end: number): { start: string; end: string; delta: string } {
  const delta = Math.max(0, end - start)
  const decimals = delta > 0 && delta < 1 ? 2 : 1
  const s = Number(start.toFixed(decimals))
  const e = Number(end.toFixed(decimals))
  const d = Math.max(0, Number((e - s).toFixed(decimals)))
  return {
    start: s.toFixed(decimals),
    end: e.toFixed(decimals),
    delta: d.toFixed(decimals),
  }
}

function currentHourMinute(): string {
  const now = new Date()
  return `${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}`
}

export default function AddRecordDialog({
  bookId,
  onClose,
  variant = 'reader',
  initialStartFraction,
  initialFinished,
  editingSession,
  manualSession,
  onManualSaved,
}: AddRecordDialogProps) {
  const _ = useTranslation()
  const addRecord = useAddReadingRecord(bookId)
  const addCompletion = useAddReadingCompletion(bookId)
  const updateSession = useUpdateSession()
  const isEditing = Boolean(editingSession)
  const progressBounds = editingSession ? ledgerProgressBounds(editingSession) : null
  const initialStartPct = progressBounds
    ? progressBounds.start === null ? '' : String(Number((progressBounds.start * 100).toFixed(4)))
    : manualSession?.startFraction != null
      ? String(Number((manualSession.startFraction * 100).toFixed(4)))
      : initialStartFraction === undefined
        ? ''
        : String(initialStartFraction * 100)
  const initialEndPct = progressBounds?.end == null
    ? manualSession?.lastFraction != null
      ? String(Number((manualSession.lastFraction * 100).toFixed(4)))
      : ''
    : String(Number((progressBounds.end * 100).toFixed(4)))
  const progressEditable = !progressBounds || (progressBounds.scale !== null && progressBounds.scale > 0)
  const hasCustomScale = progressBounds?.scale != null && Math.abs(progressBounds.scale - 1) > 1e-6
  const maxProgress = progressBounds?.scale == null ? 100 : progressBounds.scale * 100

  const chaptersQuery = useBookChapters(bookId, progressEditable && !hasCustomScale)
  const chapters = useMemo(() => (Array.isArray(chaptersQuery.data?.data) ? chaptersQuery.data.data : []), [chaptersQuery.data])
  const chapterRanges = useMemo(() => buildChapterProgressRanges(chapters), [chapters])
  const canUseChapterMode = progressEditable && !hasCustomScale && chapterRanges !== null && chapterRanges.length > 0

  const editingDisplayMinutes = editingSession ? Math.max(1, Math.round(editingSession.durationSeconds / 60)) : 0
  const [date, setDate] = useState(() => manualSession?.date ?? editingSession?.date ?? localDateString())
  const [hours, setHours] = useState(() => {
    if (manualSession) {
      const totalMins = Math.round(sessionDurationMs(manualSession, Date.now()) / 60_000)
      return Math.floor(totalMins / 60)
    }
    if (editingSession) {
      const totalMins = editingDisplayMinutes
      return Math.floor(totalMins / 60)
    }
    return 0
  })
  const [minutes, setMinutes] = useState(() => {
    if (manualSession) {
      const totalMins = Math.round(sessionDurationMs(manualSession, Date.now()) / 60_000)
      const mins = totalMins % 60
      return totalMins === 0 && manualSession.elapsedMs > 0 ? 1 : mins
    }
    if (editingSession) {
      const totalMins = editingDisplayMinutes
      return totalMins % 60
    }
    return 30
  })
  // Default start time to session's startedAt, or current time for new record
  const [startTime, setStartTime] = useState(() => {
    if (manualSession?.startedAt) {
      const d = new Date(manualSession.startedAt)
      return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
    }
    if (editingSession) {
      if (editingSession.startedAt) {
        const d = new Date(editingSession.startedAt)
        return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
      }
      return ''
    }
    return readPreferredRecordStartTime() ? currentHourMinute() : ''
  })
  const [startPct, setStartPct] = useState(initialStartPct)
  const [finished, setFinished] = useState(() => initialFinished ?? false)
  const [endPct, setEndPct] = useState(initialEndPct)
  const [progressMode, setProgressMode] = useState<'percent' | 'chapter'>(() =>
    isEditing || manualSession ? 'percent' : readPreferredProgressMode(),
  )
  const [startChapterIdx, setStartChapterIdx] = useState<number | null>(null)
  const [endChapterIdx, setEndChapterIdx] = useState<number | null>(null)
  const [chapterPickerField, setChapterPickerField] = useState<'start' | 'end' | null>(null)
  const [chapterPickerAnchor, setChapterPickerAnchor] = useState<MenuAnchor | null>(null)
  const startChapterTriggerRef = useRef<HTMLButtonElement | null>(null)
  const endChapterTriggerRef = useRef<HTMLButtonElement | null>(null)
  const chapterMenuRef = useRef<HTMLDivElement | null>(null)
  const submission = useRef<{ fingerprint: string; requestId: string } | null>(null)
  const [conflicts, setConflicts] = useState<string[]>([])
  const [replaceConflicts, setReplaceConflicts] = useState(false)
  const [error, setError] = useState<string | null>(null)

  // Custom Calendar Popover state (inspired by PeriodSelector)
  const [datePickerOpen, setDatePickerOpen] = useState(false)
  const [datePickerAnchor, setDatePickerAnchor] = useState<MenuAnchor | null>(null)
  const dateTriggerRef = useRef<HTMLButtonElement | null>(null)
  const dateMenuRef = useRef<HTMLDivElement | null>(null)

  const [calYear, setCalYear] = useState(() => {
    const d = new Date(date)
    return Number.isNaN(d.getFullYear()) ? new Date().getFullYear() : d.getFullYear()
  })
  const [calMonth, setCalMonth] = useState(() => {
    const d = new Date(date)
    return Number.isNaN(d.getMonth()) ? new Date().getMonth() : d.getMonth()
  })

  function toggleDatePicker() {
    if (datePickerOpen) {
      setDatePickerOpen(false)
      return
    }
    const el = dateTriggerRef.current
    if (!el) return
    setChapterPickerField(null)
    setDatePickerAnchor({ kind: 'element', el, placement: 'below', align: 'start' })
    const current = new Date(date)
    if (!Number.isNaN(current.getFullYear())) {
      setCalYear(current.getFullYear())
      setCalMonth(current.getMonth())
    }
    setDatePickerOpen(true)
  }

  function formatChapterPct(pct: number): string {
    return String(Number(pct.toFixed(4)))
  }

  function toggleChapterPicker(field: 'start' | 'end') {
    if (chapterPickerField === field) {
      setChapterPickerField(null)
      return
    }
    const el = field === 'start' ? startChapterTriggerRef.current : endChapterTriggerRef.current
    if (!el) return
    setDatePickerOpen(false)
    setChapterPickerAnchor({ kind: 'element', el, placement: 'below', align: field === 'start' ? 'start' : 'end' })
    setChapterPickerField(field)
  }

  function handleSelectChapter(field: 'start' | 'end', index: number) {
    if (!chapterRanges) return
    const nextStart = field === 'start'
      ? index
      : startChapterIdx === null || startChapterIdx > index
        ? index
        : startChapterIdx
    const nextEnd = field === 'end'
      ? index
      : endChapterIdx === null || endChapterIdx < index
        ? index
        : endChapterIdx
    const startRange = chapterRanges[nextStart]
    const endRange = chapterRanges[nextEnd]
    if (!startRange || !endRange) return
    setStartChapterIdx(nextStart)
    setEndChapterIdx(nextEnd)
    setStartPct(formatChapterPct(startRange.startPct))
    setEndPct(formatChapterPct(endRange.endPct))
    setChapterPickerField(null)
  }

  function handleClearChapterProgress() {
    setStartChapterIdx(null)
    setEndChapterIdx(null)
    setStartPct('')
    setEndPct('')
    setChapterPickerField(null)
  }

  const handleClose = () => {
    markEscConsumed()
    onClose()
  }

  const maxHours = isDeviceBook(manualSession?.book) ? Math.max(24, Math.ceil(manualSession.elapsedMs / 3600_000)) : editingSession?.clientMembers ? Math.max(24, Math.ceil(editingSession.durationSeconds / 3600)) : 24
  const durationSeconds = Math.max(0, hours) * 3600 + Math.max(0, minutes) * 60
  const isReader = variant === 'reader'

  const [startH, startM] = useMemo(() => {
    if (!startTime) return ['', '']
    const parts = startTime.split(':')
    return [parts[0] ?? '', parts[1] ?? '']
  }, [startTime])

  function handleHourChange(val: string) {
    if (val === '') {
      setStartTime('')
      return
    }
    const num = parseInt(val, 10)
    if (!Number.isNaN(num)) {
      const clamped = Math.max(0, Math.min(23, num))
      const h = String(clamped).padStart(2, '0')
      const m = startM || '00'
      setStartTime(`${h}:${m}`)
    }
  }

  function handleMinuteChange(val: string) {
    const num = parseInt(val, 10)
    if (val === '') {
      const h = startH || '00'
      setStartTime(`${h}:00`)
      return
    }
    if (!Number.isNaN(num)) {
      const clamped = Math.max(0, Math.min(59, num))
      const h = startH || '00'
      const m = String(clamped).padStart(2, '0')
      setStartTime(`${h}:${m}`)
    }
  }

  function handleSubmit(e: React.FormEvent) {
    e.preventDefault()
    setError(null)
    const hasStartPct = startPct !== ''
    const hasEndPct = endPct !== ''
    const completionOnly = !isEditing && !manualSession && finished && durationSeconds <= 0 && !hasStartPct && !hasEndPct
    if (completionOnly) {
      const completedAt = startTime !== '' ? new Date(`${date}T${startTime}`).getTime() : new Date(`${date}T12:00:00`).getTime()
      addCompletion.mutate(Number.isFinite(completedAt) ? completedAt : Date.now(), {
        onSuccess: () => {
          notify.success({ key: 'reader.markedAsFinished' })
          handleClose()
        },
        onError: (err) => {
          setError(getUserErrorMessage(err, _, 'readingData.completionActionFailed'))
        },
      })
      return
    }
    const progressChanged = startPct !== initialStartPct || endPct !== initialEndPct
    if ((!isEditing || progressChanged) && hasStartPct !== hasEndPct) {
      setError(_('readingData.requiredProgress'))
      return
    }
    const start = Number(startPct)
    const end = Number(endPct)
    if ((!isEditing || progressChanged) && hasStartPct && end < start) {
      setError(_('readingData.progressOrder'))
      return
    }
    const manualStart = manualSession ? new Date(manualSession.startedAt) : null
    const manualStartTime = manualStart ? `${String(manualStart.getHours()).padStart(2, '0')}:${String(manualStart.getMinutes()).padStart(2, '0')}` : ''
    const manualDisplayMinutes = manualSession ? Math.round(manualSession.elapsedMs / 60_000) || (manualSession.elapsedMs > 0 ? 1 : 0) : 0
    const preserveManualTime = Boolean(manualSession && durationSeconds === manualDisplayMinutes * 60 && date === manualSession.date && startTime === manualStartTime)
    const startedAt = preserveManualTime ? manualSession!.startedAt : startTime !== '' ? new Date(`${date}T${startTime}`).getTime() : null
    const savedDuration = preserveManualTime ? Math.max(1, Math.round(manualSession!.elapsedMs / 1000)) : durationSeconds
    const endedAt = preserveManualTime ? manualSession!.fragments.at(-1)?.endedAt ?? manualSession!.startedAt : startedAt === null ? undefined : startedAt + durationSeconds * 1000

    if (isEditing && editingSession) {
      const body: ReadingSessionUpdateReq = {}
      const originalTime = editingSession.startedAt ? new Date(editingSession.startedAt) : null
      const originalStartTime = originalTime ? `${String(originalTime.getHours()).padStart(2, '0')}:${String(originalTime.getMinutes()).padStart(2, '0')}` : ''
      const durationChanged = durationSeconds !== editingDisplayMinutes * 60
      const positionInTimeChanged = date !== editingSession.date || startTime !== originalStartTime
      if (durationChanged || positionInTimeChanged) {
        const duration = durationChanged ? durationSeconds : editingSession.durationSeconds
        const startAt = positionInTimeChanged ? startedAt : editingSession.startedAt
        if (editingSession.clientMembers && startAt === null && duration > 86400) { setError(_('localLibrary.untimedDurationLimit')); return }
        Object.assign(body, {
          date, durationSeconds: duration, startedAt: startAt,
          ...(startAt !== null ? { endedAt: startAt + duration * 1000 } : {}),
          continuous: startAt !== null && (positionInTimeChanged || editingSession.fragments.length > 0),
          ...(positionInTimeChanged && startAt !== null ? { timezone: Intl.DateTimeFormat().resolvedOptions().timeZone } : editingSession.timezone ? { timezone: editingSession.timezone } : {}),
        })
      }
      if (progressEditable && progressChanged) {
        const scale = progressBounds?.scale ?? 1
        if (startPct !== initialStartPct) body.startFraction = hasStartPct ? start / 100 / scale : null
        if (endPct !== initialEndPct) body.endFraction = hasEndPct ? end / 100 / scale : null
      }
      updateSession.mutate(
        {
          id: editingSession.id,
          body,
          ...(editingSession.clientMembers ? { clientMembers: editingSession.clientMembers } : {}),
        },
        {
          onSuccess: () => {
            notify.success({ key: 'reader.sessionUpdated' })
            handleClose()
          },
          onError: (err) => {
            setError(getUserErrorMessage(err, _, 'reader.sessionActionFailed'))
          },
        },
      )
      return
    }

    const effectiveStartChapterIndex = startChapterIdx !== null && hasStartPct
      ? startChapterIdx
      : !progressChanged && manualSession?.startChapterIndex != null && manualSession.startChapterIndex >= 0
        ? manualSession.startChapterIndex
        : undefined
    const effectiveEndChapterIndex = endChapterIdx !== null && hasEndPct
      ? endChapterIdx
      : !progressChanged && manualSession?.lastChapterIndex != null && manualSession.lastChapterIndex >= 0
        ? manualSession.lastChapterIndex
        : undefined

    const body: ReadingRecordCreateReq = {
      bookId, date, durationSeconds: savedDuration, startedAt, ...(endedAt === undefined ? {} : { endedAt }),
      source: manualSession && startedAt !== null ? 'manual' : 'retroactive', continuous: !preserveManualTime && startedAt !== null, finished,
      timezone: manualSession?.timezone || Intl.DateTimeFormat().resolvedOptions().timeZone,
      ...(manualSession?.requestId ? { requestId: manualSession.requestId, deviceId: manualSession.deviceId } : {}),
      ...(preserveManualTime && manualSession?.fragments.length
        ? { fragments: manualSession.fragments }
        : startedAt !== null && endedAt !== undefined ? { fragments: [{ startedAt, endedAt }] } : {}),
      ...(manualSession?.coverage ? { coverage: manualSession.coverage } : {}),
      ...(manualSession?.revisionId ? { revisionId: manualSession.revisionId } : {}),
      ...(manualSession?.wordCount ? { wordCount: manualSession.wordCount } : {}),
      ...(manualSession?.startCfi ? { startCfi: manualSession.startCfi } : {}),
      ...(manualSession?.lastCfi ? { endCfi: manualSession.lastCfi } : {}),
      ...(effectiveStartChapterIndex !== undefined ? { startChapterIndex: effectiveStartChapterIndex } : {}),
      ...(effectiveEndChapterIndex !== undefined ? { endChapterIndex: effectiveEndChapterIndex } : {}),
      ...(hasStartPct ? { startFraction: start / 100, endFraction: end / 100 } : {}),
      ...(replaceConflicts ? { replaceSessionIds: conflicts } : {}),
    }
    const fingerprint = JSON.stringify(body)
    if (submission.current?.fingerprint !== fingerprint) submission.current = { fingerprint, requestId: manualSession?.requestId ?? crypto.randomUUID() }
    addRecord.mutate(
      { ...body, requestId: submission.current.requestId },
      {
        onSuccess: () => {
          notify.success({ key: manualSession ? 'reader.manualTimerSaved' : 'reader.addRecordSuccess' })
          onManualSaved?.()
          handleClose()
        },
        onError: (err) => {
          setError(getUserErrorMessage(err, _, 'reader.sessionAddFailed'))
          if (err && typeof err === 'object' && 'details' in err && err.details && typeof err.details === 'object' && 'conflictingSessionIds' in err.details) {
            if ((err.details as Partial<ReadingRecordConflictDetails>).hasUnreplaceableConflicts === true) {
              setError(_('readingData.conflictAdjustTime'))
              setConflicts([])
              return
            }
            const ids = err.details.conflictingSessionIds
            if (Array.isArray(ids) && ids.every((id): id is string => typeof id === 'string')) {
              setConflicts(ids)
              setReplaceConflicts(false)
            }
          }
        },
      },
    )
  }

  // Consistent night/dark theme styles (avoiding washed-out milky backgrounds)
  const cardCls = cn(
    'rounded-2xl border p-3.5 transition-colors',
    isReader
      ? 'border-[var(--bd-read-accent)]/80 bg-transparent'
      : 'border-stone-200/80 bg-stone-50/70 dark:border-stone-800 dark:bg-stone-900/60',
  )

  const inputCls = cn(
    'h-8.5 rounded-xl border px-3 text-sm outline-none transition-all [appearance:textfield] [&::-webkit-inner-spin-button]:appearance-none [&::-webkit-outer-spin-button]:appearance-none',
    isReader
      ? 'border-[var(--bd-read-accent)] bg-transparent text-[var(--bd-read-text)] placeholder:text-[var(--bd-read-sub)]/40 focus:border-[var(--bd-read-primary)]'
      : 'border-stone-200 bg-white text-stone-800 placeholder:text-stone-400 focus:border-stone-900 focus:ring-1 focus:ring-stone-900 dark:border-stone-700 dark:bg-stone-800 dark:text-stone-100 dark:focus:border-stone-300 dark:focus:ring-stone-300',
  )

  const labelTextCls = isReader ? 'text-[var(--bd-read-text)]' : 'text-stone-700 dark:text-stone-200'
  const subTextCls = isReader ? 'text-[var(--bd-read-sub)]' : 'text-stone-400 dark:text-stone-500'
  const dividerCls = isReader ? 'border-[var(--bd-read-accent)]/60' : 'border-stone-200/60 dark:border-stone-800/60'

  // Calendar calculations
  const firstDayOfMonth = new Date(calYear, calMonth, 1)
  const startOffset = (firstDayOfMonth.getDay() + 6) % 7 // Monday = 0
  const totalDays = new Date(calYear, calMonth + 1, 0).getDate()

  const isPending = addRecord.isPending || addCompletion.isPending || updateSession.isPending
  const canSaveCompletionOnly = !isEditing && !manualSession && finished && durationSeconds <= 0 && startPct === '' && endPct === ''
  const effectiveProgressMode = canUseChapterMode ? progressMode : 'percent'
  const selectedStartChapter = startChapterIdx !== null ? chapters[startChapterIdx] ?? null : null
  const selectedEndChapter = endChapterIdx !== null ? chapters[endChapterIdx] ?? null : null
  const chapterPickerScrollIndex = useMemo(() => {
    if (!chapterPickerField || !chapterRanges) return null
    if (chapterPickerField === 'start') {
      if (startChapterIdx !== null) return startChapterIdx
      if (startPct !== '' && Number.isFinite(Number(startPct))) {
        return chapterAtPercent(chapterRanges, Number(startPct))?.index ?? null
      }
      if (initialStartFraction != null) {
        return chapterAtPercent(chapterRanges, initialStartFraction * 100)?.index ?? null
      }
      return null
    }
    if (endChapterIdx !== null) return endChapterIdx
    if (startChapterIdx !== null) return startChapterIdx
    if (endPct !== '' && Number.isFinite(Number(endPct))) {
      return chapterAtPercent(chapterRanges, Number(endPct))?.index ?? null
    }
    return null
  }, [chapterPickerField, chapterRanges, endChapterIdx, endPct, initialStartFraction, startChapterIdx, startPct])

  return (
    <Modal
      title={manualSession ? _('reader.manualTimerSaveTitle') : (isEditing ? _('readingData.editRecord') : _('reader.addRecordTitle'))}
      onClose={handleClose}
      size="sm"
      variant={variant}
    >
      <form
        onSubmit={handleSubmit}
        onChange={(event) => {
          if (event.target instanceof HTMLInputElement && event.target.name === 'replaceConflicts') return
          setConflicts([])
          setReplaceConflicts(false)
        }}
        className="flex flex-col gap-3.5"
      >
        {manualSession && (
          <p className="text-xs leading-5 text-[var(--bd-read-sub)]">
            {_('reader.manualTimerSaveDescription')}
          </p>
        )}
        <fieldset disabled={isPending} className="flex flex-col gap-3.5">
          {/* Card 1: 日期与时间 (Date, Start Time & Duration) */}
          <div className={cardCls}>
            {/* 1.1 日期行 (Custom Calendar Picker, compact without awkward middle gap) */}
            <div className="flex items-center justify-between gap-3">
              <span className={cn('text-sm font-medium', labelTextCls)}>
                {_('reader.addRecordDate')}
                <span aria-hidden="true" className="text-red-500"> *</span>
              </span>

              <button
                ref={dateTriggerRef}
                type="button"
                onClick={toggleDatePicker}
                aria-label={_('reader.addRecordDate')}
                className={cn(
                  'inline-flex h-8.5 items-center gap-2 rounded-xl border px-2.5 text-xs font-medium cursor-pointer transition-colors',
                  inputCls,
                )}
              >
                <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className={subTextCls} aria-hidden="true">
                  <rect x="3" y="4" width="18" height="18" rx="2" ry="2" />
                  <line x1="16" y1="2" x2="16" y2="6" />
                  <line x1="8" y1="2" x2="8" y2="6" />
                  <line x1="3" y1="10" x2="21" y2="10" />
                </svg>
                <span className="font-mono tabular-nums">{date}</span>
                <svg
                  width="10"
                  height="10"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2.5"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                  className={cn('transition-transform duration-150', subTextCls, datePickerOpen && 'rotate-180')}
                  aria-hidden="true"
                >
                  <path d="m6 9 6 6 6-6" />
                </svg>
              </button>
            </div>

            {/* Custom Date Popover */}
            {datePickerOpen && (
              <SmartMenu
                innerRef={dateMenuRef}
                triggerRef={dateTriggerRef}
                anchor={datePickerAnchor}
                onClose={() => setDatePickerOpen(false)}
                size={{ width: 260, height: 280 }}
                variant={variant}
                className={cn(
                  'rounded-xl border p-2.5 shadow-xl',
                  isReader
                    ? 'border-[var(--bd-read-accent)] bg-[var(--bd-read-bg)] text-[var(--bd-read-text)]'
                    : 'border-stone-200 bg-white dark:border-stone-800 dark:bg-stone-900 text-stone-900 dark:text-stone-100',
                )}
              >
                {/* Month header with prev/next */}
                <div className="flex items-center justify-between border-b pb-1.5 pt-0.5 px-1 border-stone-200/60 dark:border-stone-800/60">
                  <button
                    type="button"
                    onClick={() => {
                      if (calMonth === 0) {
                        setCalYear((y) => y - 1)
                        setCalMonth(11)
                      } else {
                        setCalMonth((m) => m - 1)
                      }
                    }}
                    className="flex h-6 w-6 items-center justify-center rounded text-stone-500 hover:bg-stone-500/10 cursor-pointer"
                    aria-label="Previous Month"
                  >
                    <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
                      <path d="m15 18-6-6 6-6" />
                    </svg>
                  </button>
                  <span className="font-mono text-xs font-semibold tabular-nums">
                    {_('readingData.yearMonth', { year: calYear, month: calMonth + 1 })}
                  </span>
                  <button
                    type="button"
                    onClick={() => {
                      if (calMonth === 11) {
                        setCalYear((y) => y + 1)
                        setCalMonth(0)
                      } else {
                        setCalMonth((m) => m + 1)
                      }
                    }}
                    className="flex h-6 w-6 items-center justify-center rounded text-stone-500 hover:bg-stone-500/10 cursor-pointer"
                    aria-label="Next Month"
                  >
                    <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
                      <path d="m9 18 6-6-6-6" />
                    </svg>
                  </button>
                </div>

                {/* Weekday headers */}
                <div className="grid grid-cols-7 pt-2 text-center text-[11px] font-medium text-stone-400 dark:text-stone-500">
                  {([
                    _('readingData.weekday.0'),
                    _('readingData.weekday.1'),
                    _('readingData.weekday.2'),
                    _('readingData.weekday.3'),
                    _('readingData.weekday.4'),
                    _('readingData.weekday.5'),
                    _('readingData.weekday.6'),
                  ] as string[]).map((label, i) => (
                    <span key={i}>{label}</span>
                  ))}
                </div>

                {/* Day cells grid */}
                <div className="grid grid-cols-7 gap-1 pt-1">
                  {Array.from({ length: startOffset }, (_, i) => (
                    <span key={`blank-${i}`} />
                  ))}
                  {Array.from({ length: totalDays }, (_, i) => {
                    const d = i + 1
                    const dayStr = `${calYear}-${String(calMonth + 1).padStart(2, '0')}-${String(d).padStart(2, '0')}`
                    const isSelected = dayStr === date
                    const isToday = dayStr === localDateString()
                    return (
                      <button
                        key={d}
                        type="button"
                        onClick={() => {
                          setDate(dayStr)
                          setDatePickerOpen(false)
                        }}
                        className={cn(
                          'relative flex h-7 w-7 items-center justify-center rounded-lg text-xs font-medium transition-colors cursor-pointer',
                          isSelected
                            ? isReader
                              ? 'bg-[var(--bd-read-text)] text-[var(--bd-read-bg)] font-bold shadow-xs'
                              : 'bg-stone-900 text-white font-bold shadow-xs dark:bg-stone-100 dark:text-stone-900'
                            : isToday
                              ? 'font-bold text-blue-600 dark:text-blue-400 hover:bg-stone-500/10'
                              : 'text-stone-700 hover:bg-stone-500/10 dark:text-stone-200',
                        )}
                      >
                        {d}
                        {isToday && !isSelected && (
                          <span className="absolute bottom-0.5 h-1 w-1 rounded-full bg-blue-600 dark:bg-blue-400" />
                        )}
                      </button>
                    )
                  })}
                </div>

                {/* Quick actions: 今天 / 昨天 */}
                <div className="mt-2 flex items-center justify-between border-t pt-1.5 px-1 border-stone-200/60 dark:border-stone-800/60 text-xs">
                  <button
                    type="button"
                    onClick={() => {
                      const d = new Date()
                      d.setDate(d.getDate() - 1)
                      setDate(localDateString(d))
                      setDatePickerOpen(false)
                    }}
                    className="text-stone-500 hover:text-stone-900 dark:text-stone-400 dark:hover:text-stone-100 cursor-pointer"
                  >
                    {_('readingData.yesterday')}
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setDate(localDateString())
                      setDatePickerOpen(false)
                    }}
                    className="font-medium text-blue-600 hover:text-blue-700 dark:text-blue-400 cursor-pointer"
                  >
                    {_('readingData.today')}
                  </button>
                </div>
              </SmartMenu>
            )}

            {/* 1.2 开始时间 (Defaults to current time directly; no extra click needed) */}
            <div className={cn('mt-3 flex items-center justify-between gap-3 border-t pt-3', dividerCls)}>
              <span className={cn('text-sm font-medium', labelTextCls)}>
                {_('reader.addRecordStartTime')}
              </span>

              {startTime ? (
                <div className="flex items-center gap-1.5">
                  <div className={cn(
                    'flex items-center gap-1 rounded-xl border px-2 py-0.5',
                    isReader
                      ? 'border-[var(--bd-read-accent)]/80 bg-transparent'
                      : 'border-stone-200/80 bg-white dark:border-stone-700 dark:bg-stone-800',
                  )}>
                    <input
                      type="text"
                      inputMode="numeric"
                      maxLength={2}
                      value={startH}
                      placeholder="00"
                      onChange={(e) => handleHourChange(e.target.value)}
                      className={cn(
                        'h-7 w-6 text-center font-mono text-xs font-semibold tabular-nums outline-none bg-transparent',
                        labelTextCls,
                      )}
                    />
                    <span className="font-mono text-xs font-bold text-stone-400 select-none">:</span>
                    <input
                      type="text"
                      inputMode="numeric"
                      maxLength={2}
                      value={startM}
                      placeholder="00"
                      onChange={(e) => handleMinuteChange(e.target.value)}
                      className={cn(
                        'h-7 w-6 text-center font-mono text-xs font-semibold tabular-nums outline-none bg-transparent',
                        labelTextCls,
                      )}
                    />
                  </div>
                  <button
                    type="button"
                    title={_('readingData.currentTime')}
                    onClick={() => setStartTime(currentHourMinute())}
                    className="flex h-7 w-7 items-center justify-center rounded-lg text-stone-400 transition-colors hover:bg-stone-500/10 hover:text-stone-700 dark:hover:text-stone-200 cursor-pointer"
                  >
                    <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                      <circle cx="12" cy="12" r="10" />
                      <polyline points="12 6 12 12 16 14" />
                    </svg>
                  </button>
                  <button
                    type="button"
                    title={_('readingData.clearTime')}
                    onClick={() => {
                      setStartTime('')
                      if (!isEditing && !manualSession) writePreferredRecordStartTime(false)
                    }}
                    className="flex h-7 w-7 items-center justify-center rounded-lg text-stone-400 transition-colors hover:bg-red-50 hover:text-red-600 dark:hover:bg-red-950/40 dark:hover:text-red-400 cursor-pointer"
                  >
                    <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                      <line x1="18" y1="6" x2="6" y2="18" />
                      <line x1="6" y1="6" x2="18" y2="18" />
                    </svg>
                  </button>
                </div>
              ) : (
                <button
                  type="button"
                  onClick={() => {
                    setStartTime(currentHourMinute())
                    if (!isEditing && !manualSession) writePreferredRecordStartTime(true)
                  }}
                  className={cn(
                    'flex h-8 items-center gap-1.5 rounded-xl border border-dashed px-3 text-xs transition-colors cursor-pointer',
                    isReader
                      ? 'border-[var(--bd-read-accent)] text-[var(--bd-read-sub)] hover:text-[var(--bd-read-text)] hover:border-current'
                      : 'border-stone-300 text-stone-500 hover:border-stone-400 hover:text-stone-800 dark:border-stone-700 dark:text-stone-400 dark:hover:border-stone-600 dark:hover:text-stone-200',
                  )}
                >
                  <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                    <circle cx="12" cy="12" r="10" />
                    <polyline points="12 6 12 12 16 14" />
                  </svg>
                  <span>{_('readingData.recordTime')}</span>
                </button>
              )}
            </div>

            {/* 1.3 阅读时长 (Header cleaned up, no duplicate time text) */}
            <div className={cn('mt-3 border-t pt-3', dividerCls)}>
              <div className="mb-2">
                <span className={cn('text-sm font-medium', labelTextCls)}>
                  {_('reader.addRecordDuration')}
                  <span aria-hidden="true" className="text-red-500"> *</span>
                </span>
              </div>

              <div className="grid grid-cols-2 gap-2">
                <div className="relative flex items-center">
                  <input
                    aria-label={_('reader.addRecordHours')}
                    type="number"
                    min={0}
                    max={maxHours}
                    value={hours}
                    onChange={(e) => setHours(Math.max(0, Math.min(maxHours, Number(e.target.value))))}
                    className={cn(inputCls, 'w-full pr-11 text-center font-mono font-medium')}
                  />
                  <span className={cn('pointer-events-none absolute right-3 text-xs select-none', subTextCls)}>
                    {_('reader.addRecordHours')}
                  </span>
                </div>
                <div className="relative flex items-center">
                  <input
                    aria-label={_('reader.addRecordMinutes')}
                    type="number"
                    min={0}
                    max={59}
                    value={minutes}
                    onChange={(e) => setMinutes(Math.max(0, Math.min(59, Number(e.target.value))))}
                    className={cn(inputCls, 'w-full pr-11 text-center font-mono font-medium')}
                  />
                  <span className={cn('pointer-events-none absolute right-3 text-xs select-none', subTextCls)}>
                    {_('reader.addRecordMinutes')}
                  </span>
                </div>
              </div>

              {/* 常用时长预设快捷药丸 */}
              <div className="mt-2.5 flex items-center gap-1.5" role="group" aria-label={_('reader.addRecordDuration')}>
                {DURATION_PRESETS.map((m) => {
                  const active = durationSeconds === m * 60
                  return (
                    <button
                      key={m}
                      type="button"
                      onClick={() => {
                        setHours(Math.floor(m / 60))
                        setMinutes(m % 60)
                      }}
                      className={cn(
                        'flex-1 rounded-lg py-1 text-center text-xs font-medium transition-all cursor-pointer',
                        active
                          ? isReader
                            ? 'bg-[var(--bd-read-text)] text-[var(--bd-read-bg)] font-semibold shadow-xs'
                            : 'bg-stone-900 text-white shadow-xs dark:bg-stone-100 dark:text-stone-900'
                          : isReader
                            ? 'border border-[var(--bd-read-accent)] bg-transparent text-[var(--bd-read-sub)] hover:text-current hover:border-current'
                            : 'border border-stone-200 bg-white text-stone-600 hover:bg-stone-100 dark:border-stone-700 dark:bg-stone-800 dark:text-stone-300 dark:hover:bg-stone-700',
                      )}
                    >
                      {m < 60 ? `${m}m` : `${m / 60}h`}
                    </button>
                  )
                })}
              </div>
            </div>
          </div>

          {/* Card 2: 阅读进度流式卡片 (Progress Flow Card) */}
          <div className={cardCls}>
            <div className="mb-2.5 flex items-center justify-between gap-2">
              <div className="flex items-center gap-2">
                <span className={cn('text-xs font-medium', subTextCls)}>
                  {_('readingData.progressOptional')}
                </span>
                {startPct !== '' && endPct !== '' && Number(endPct) >= Number(startPct) && (
                  <span
                    className={cn(
                      'rounded-full px-2 py-0.5 font-mono text-[11px] font-semibold',
                      isReader
                        ? 'bg-[var(--bd-read-accent)]/20 text-[var(--bd-read-text)]'
                        : 'bg-stone-200/80 text-stone-700 dark:bg-stone-800 dark:text-stone-300',
                    )}
                  >
                    +{formatPreviewRange(Number(startPct), Number(endPct)).delta}%
                  </span>
                )}
              </div>

              {canUseChapterMode && (
                <div
                  role="group"
                  aria-label={_('readingData.progressOptional')}
                  className={cn(
                    'inline-flex rounded-lg border p-0.5 text-[11px] font-medium',
                    isReader
                      ? 'border-[var(--bd-read-accent)]/80 bg-transparent'
                      : 'border-stone-200/80 bg-stone-100/80 dark:border-stone-700/80 dark:bg-stone-800/80',
                  )}
                >
                  {(['percent', 'chapter'] as const).map((mode) => {
                    const active = effectiveProgressMode === mode
                    return (
                      <button
                        key={mode}
                        type="button"
                        aria-pressed={active}
                        onClick={() => {
                          setChapterPickerField(null)
                          setProgressMode(mode)
                          if (!isEditing && !manualSession) writePreferredProgressMode(mode)
                        }}
                        className={cn(
                          'rounded-md px-2 py-0.5 transition-colors cursor-pointer',
                          active
                            ? isReader
                              ? 'bg-[var(--bd-read-text)] text-[var(--bd-read-bg)] font-semibold'
                              : 'bg-white text-stone-900 font-semibold shadow-2xs dark:bg-stone-700 dark:text-stone-100'
                            : isReader
                              ? 'text-[var(--bd-read-sub)] hover:text-[var(--bd-read-text)]'
                              : 'text-stone-500 hover:text-stone-800 dark:text-stone-400 dark:hover:text-stone-200',
                        )}
                      >
                        {mode === 'percent' ? _('readingData.progressModePercent') : _('readingData.progressModeChapter')}
                      </button>
                    )
                  })}
                </div>
              )}
            </div>

            {effectiveProgressMode === 'percent' ? (
              <div className="flex items-center gap-2">
                {/* 起始进度: 单独显示 % 单位，placeholder 不含重复百分号 */}
                <div className="relative min-w-0 flex-1">
                  <input
                    id="addRecordStartPct"
                    aria-label={_('reader.sessionStartPercent')}
                    type="number"
                    min={0}
                    max={maxProgress}
                    disabled={!progressEditable}
                    step="any"
                    placeholder={_('readingData.startPosition')}
                    value={startPct}
                    onChange={(e) => {
                      setStartPct(e.target.value)
                      setStartChapterIdx(null)
                      setEndChapterIdx(null)
                    }}
                    className={cn(inputCls, 'w-full pr-7 text-center font-mono font-medium')}
                  />
                  <span className={cn('pointer-events-none absolute right-2.5 top-1/2 -translate-y-1/2 text-xs font-medium select-none', subTextCls)}>
                    %
                  </span>
                </div>

                {/* 流向指示箭头 */}
                <div className="flex shrink-0 items-center justify-center text-stone-400 dark:text-stone-500" aria-hidden="true">
                  <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round">
                    <path d="M5 12h14M12 5l7 7-7 7" />
                  </svg>
                </div>

                {/* 结束进度: 单独显示 % 单位，placeholder 不含重复百分号 */}
                <div className="relative min-w-0 flex-1">
                  <input
                    id="addRecordEndPct"
                    aria-label={_('reader.sessionEndPercent')}
                    type="number"
                    min={0}
                    max={maxProgress}
                    disabled={!progressEditable}
                    step="any"
                    placeholder={_('readingData.endPosition')}
                    value={endPct}
                    onChange={(e) => {
                      setEndPct(e.target.value)
                      setStartChapterIdx(null)
                      setEndChapterIdx(null)
                    }}
                    className={cn(inputCls, 'w-full pr-7 text-center font-mono font-medium')}
                  />
                  <span className={cn('pointer-events-none absolute right-2.5 top-1/2 -translate-y-1/2 text-xs font-medium select-none', subTextCls)}>
                    %
                  </span>
                </div>
              </div>
            ) : (
              <>
                <div className="flex items-center gap-2">
                  <button
                    ref={startChapterTriggerRef}
                    type="button"
                    aria-label={_('readingData.startChapter')}
                    onClick={() => toggleChapterPicker('start')}
                    className={cn(
                      inputCls,
                      'flex min-w-0 flex-1 items-center justify-between gap-1.5 px-2.5 text-left text-xs font-medium cursor-pointer',
                      !selectedStartChapter && subTextCls,
                    )}
                  >
                    <span className="min-w-0 flex-1 truncate" title={selectedStartChapter?.title}>
                      {selectedStartChapter?.title ?? _('readingData.startChapter')}
                    </span>
                    <svg
                      width="10"
                      height="10"
                      viewBox="0 0 24 24"
                      fill="none"
                      stroke="currentColor"
                      strokeWidth="2.5"
                      strokeLinecap="round"
                      strokeLinejoin="round"
                      className={cn('shrink-0 transition-transform duration-150', subTextCls, chapterPickerField === 'start' && 'rotate-180')}
                      aria-hidden="true"
                    >
                      <path d="m6 9 6 6 6-6" />
                    </svg>
                  </button>

                  <div className="flex shrink-0 items-center justify-center text-stone-400 dark:text-stone-500" aria-hidden="true">
                    <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round">
                      <path d="M5 12h14M12 5l7 7-7 7" />
                    </svg>
                  </div>

                  <button
                    ref={endChapterTriggerRef}
                    type="button"
                    aria-label={_('readingData.endChapter')}
                    onClick={() => toggleChapterPicker('end')}
                    className={cn(
                      inputCls,
                      'flex min-w-0 flex-1 items-center justify-between gap-1.5 px-2.5 text-left text-xs font-medium cursor-pointer',
                      !selectedEndChapter && subTextCls,
                    )}
                  >
                    <span className="min-w-0 flex-1 truncate" title={selectedEndChapter?.title}>
                      {selectedEndChapter?.title ?? _('readingData.endChapter')}
                    </span>
                    <svg
                      width="10"
                      height="10"
                      viewBox="0 0 24 24"
                      fill="none"
                      stroke="currentColor"
                      strokeWidth="2.5"
                      strokeLinecap="round"
                      strokeLinejoin="round"
                      className={cn('shrink-0 transition-transform duration-150', subTextCls, chapterPickerField === 'end' && 'rotate-180')}
                      aria-hidden="true"
                    >
                      <path d="m6 9 6 6 6-6" />
                    </svg>
                  </button>
                </div>

                {startPct !== '' && endPct !== '' && Number(endPct) >= Number(startPct) && (() => {
                  const formatted = formatPreviewRange(Number(startPct), Number(endPct))
                  return (
                    <div className="mt-2 flex items-center justify-between gap-2 text-[11px]">
                      <span className={cn('font-mono tabular-nums', subTextCls)}>
                        {formatted.start}% → {formatted.end}%
                      </span>
                      <button
                        type="button"
                        onClick={handleClearChapterProgress}
                        className={cn(
                          'transition-colors cursor-pointer',
                          isReader ? 'text-[var(--bd-read-sub)] hover:text-[var(--bd-read-text)]' : 'text-stone-400 hover:text-stone-700 dark:text-stone-500 dark:hover:text-stone-200',
                        )}
                      >
                        {_('readingData.clearProgress')}
                      </button>
                    </div>
                  )
                })()}

                {chapterPickerField && chapterRanges && (
                  <SmartMenu
                    innerRef={chapterMenuRef}
                    triggerRef={chapterPickerField === 'start' ? startChapterTriggerRef : endChapterTriggerRef}
                    anchor={chapterPickerAnchor}
                    onClose={() => setChapterPickerField(null)}
                    size={{ width: 296, height: 320 }}
                    variant={variant}
                    className={cn(
                      'flex max-h-80 w-[min(296px,calc(100vw-2rem))] flex-col overflow-hidden rounded-xl border shadow-xl',
                      isReader
                        ? 'border-[var(--bd-read-accent)] bg-[var(--bd-read-bg)] text-[var(--bd-read-text)]'
                        : 'border-stone-200 bg-white text-stone-900 dark:border-stone-800 dark:bg-stone-900 dark:text-stone-100',
                    )}
                  >
                    <ChapterPickerList
                      chapters={chapters}
                      mode="single"
                      variant={variant}
                      selectedIndices={
                        chapterPickerField === 'start'
                          ? startChapterIdx !== null ? [startChapterIdx] : []
                          : endChapterIdx !== null ? [endChapterIdx] : []
                      }
                      isDisabled={chapterPickerField === 'end' && startChapterIdx !== null ? (idx) => idx < startChapterIdx : undefined}
                      scrollToIndex={chapterPickerScrollIndex}
                      getTrailingLabel={(idx) => {
                        const range = chapterRanges[idx]
                        if (!range) return null
                        const pct = chapterPickerField === 'start' ? range.startPct : range.endPct
                        return `${Math.round(pct)}%`
                      }}
                      onSelect={(idx) => handleSelectChapter(chapterPickerField, idx)}
                    />
                  </SmartMenu>
                )}
              </>
            )}

            {/* 微型进度条预览 */}
            {startPct !== '' && endPct !== '' && Number(endPct) >= Number(startPct) && (
              <div className="mt-2.5 h-1.5 w-full overflow-hidden rounded-full bg-stone-200/60 dark:bg-stone-800">
                <div
                  className={cn(
                    'h-full rounded-full transition-all',
                    isReader
                      ? 'bg-[var(--bd-read-text)]'
                      : 'bg-stone-900 dark:bg-stone-100',
                  )}
                  style={{
                    marginLeft: `${Math.max(0, Math.min(100, Number(startPct)))}%`,
                    width: `${Math.max(0, Math.min(100, Number(endPct) - Number(startPct)))}%`,
                  }}
                />
              </div>
            )}
          </div>

          {/* Row 3: 本轮已读完 (Styled as authentic Bookdock Toggle Card) */}
          {!isEditing && <div className={cn(
            'flex items-center justify-between rounded-xl border px-3.5 py-2.5 transition-colors',
            isReader
              ? 'border-[var(--bd-read-accent)]/80 bg-transparent'
              : 'border-stone-200/80 bg-stone-50/70 dark:border-stone-800 dark:bg-stone-900/60',
          )}>
            <div className="flex flex-col">
              <span className={cn('text-sm font-medium', labelTextCls)}>
                {_('readingData.markFinished')}
              </span>
            </div>
            <Toggle
              checked={finished}
              onChange={(val) => {
                setFinished(val)
              }}
              ariaLabel={_('readingData.markFinished')}
            />
          </div>}

          {/* 冲突覆盖选项 */}
          {conflicts.length > 0 && (
            <label className="flex cursor-pointer items-start gap-2.5 rounded-xl border border-amber-200/80 bg-amber-50/70 p-3 text-xs text-amber-800 dark:border-amber-900/50 dark:bg-amber-950/30 dark:text-amber-300">
              <Checkbox
                withinLabel
                tone="amber"
                name="replaceConflicts"
                checked={replaceConflicts}
                onChange={setReplaceConflicts}
                aria-label={_('readingData.replaceConflicts', { n: conflicts.length })}
                className="mt-0.5 shrink-0"
              />
              <span className="flex-1 font-medium leading-relaxed">
                {_('readingData.replaceConflicts', { n: conflicts.length })}
              </span>
            </label>
          )}

          {/* 错误提示 */}
          {error && (
            <div role="alert" className="rounded-xl border border-red-200/80 bg-red-50/80 px-3.5 py-2 text-xs font-medium text-red-600 dark:border-red-900/50 dark:bg-red-950/30 dark:text-red-400">
              {error}
            </div>
          )}

          {/* 底部操作按钮 */}
          <div className="flex items-center gap-2.5 pt-1">
            <Button
              type="button"
              variant="ghost"
              onClick={handleClose}
              className="flex-1 rounded-xl text-stone-500 hover:text-stone-800 dark:text-stone-400 dark:hover:text-stone-200"
            >
              {_('library.cancel')}
            </Button>
            <Button
              type="submit"
              disabled={isPending || (!canSaveCompletionOnly && durationSeconds <= 0) || (conflicts.length > 0 && !replaceConflicts)}
              className="flex-2 rounded-xl shadow-xs"
            >
              {isPending ? `${_('library.save')}...` : (manualSession ? _('reader.manualTimerSave') : _('library.save'))}
            </Button>
          </div>
        </fieldset>
      </form>
    </Modal>
  )
}

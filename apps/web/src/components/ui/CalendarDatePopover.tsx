import { useMemo, useRef, useState } from 'react'

import { localDateString } from '@/api/hooks/reading-records'
import SmartMenu from '@/components/ui/SmartMenu'
import { useTranslation } from '@/hooks/useTranslation'
import type { MenuAnchor } from '@/lib/menu-anchor'
import { cn } from '@/lib/utils'

interface CalendarDatePopoverProps {
  value: string
  maxDate?: string
  anchor: MenuAnchor | null
  triggerRef?: React.RefObject<HTMLElement | null>
  disabled?: boolean
  onSelect: (date: string) => void
  onClose: () => void
}

export default function CalendarDatePopover({
  value,
  maxDate,
  anchor,
  triggerRef,
  disabled = false,
  onSelect,
  onClose,
}: CalendarDatePopoverProps) {
  const _ = useTranslation()
  const menuRef = useRef<HTMLDivElement | null>(null)
  const today = localDateString()
  const max = maxDate ?? today

  const [calYear, setCalYear] = useState(() => {
    const parsed = new Date(`${value}T12:00:00`)
    return Number.isNaN(parsed.getFullYear()) ? new Date().getFullYear() : parsed.getFullYear()
  })
  const [calMonth, setCalMonth] = useState(() => {
    const parsed = new Date(`${value}T12:00:00`)
    return Number.isNaN(parsed.getMonth()) ? new Date().getMonth() : parsed.getMonth()
  })

  const { startOffset, totalDays, nextMonthDisabled } = useMemo(() => {
    const first = new Date(calYear, calMonth, 1)
    const offset = first.getDay()
    const days = new Date(calYear, calMonth + 1, 0).getDate()
    const nextFirst = `${calMonth === 11 ? calYear + 1 : calYear}-${String(calMonth === 11 ? 1 : calMonth + 2).padStart(2, '0')}-01`
    return {
      startOffset: offset,
      totalDays: days,
      nextMonthDisabled: nextFirst > max,
    }
  }, [calYear, calMonth, max])

  return (
    <SmartMenu
      innerRef={menuRef}
      triggerRef={triggerRef}
      anchor={anchor}
      onClose={onClose}
      size={{ width: 260, height: 280 }}
      className="rounded-xl border border-stone-200 bg-white p-2.5 text-stone-900 shadow-xl dark:border-stone-800 dark:bg-stone-900 dark:text-stone-100"
    >
      <div className="flex items-center justify-between border-b border-stone-200/60 px-1 pb-1.5 pt-0.5 dark:border-stone-800/60">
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
          className="flex h-6 w-6 items-center justify-center rounded text-stone-500 transition-colors hover:bg-stone-500/10 cursor-pointer"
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
          disabled={nextMonthDisabled}
          onClick={() => {
            if (calMonth === 11) {
              setCalYear((y) => y + 1)
              setCalMonth(0)
            } else {
              setCalMonth((m) => m + 1)
            }
          }}
          className="flex h-6 w-6 items-center justify-center rounded text-stone-500 transition-colors hover:bg-stone-500/10 disabled:opacity-30 disabled:cursor-not-allowed cursor-pointer"
          aria-label="Next Month"
        >
          <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
            <path d="m9 18 6-6-6-6" />
          </svg>
        </button>
      </div>

      <div className="grid grid-cols-7 pt-2 text-center text-[11px] font-medium text-stone-400 dark:text-stone-500">
        {[
          _('readingData.weekday.0'),
          _('readingData.weekday.1'),
          _('readingData.weekday.2'),
          _('readingData.weekday.3'),
          _('readingData.weekday.4'),
          _('readingData.weekday.5'),
          _('readingData.weekday.6'),
        ].map((label, i) => (
          <span key={i}>{label}</span>
        ))}
      </div>

      <div className="grid grid-cols-7 gap-1 pt-1">
        {Array.from({ length: startOffset }, (_, i) => (
          <span key={`blank-${i}`} />
        ))}
        {Array.from({ length: totalDays }, (_, i) => {
          const d = i + 1
          const dayStr = `${calYear}-${String(calMonth + 1).padStart(2, '0')}-${String(d).padStart(2, '0')}`
          const isSelected = dayStr === value
          const isToday = dayStr === today
          const isFuture = dayStr > max
          return (
            <button
              key={dayStr}
              type="button"
              disabled={disabled || isFuture}
              aria-label={dayStr}
              aria-pressed={isSelected}
              onClick={() => {
                onSelect(dayStr)
                onClose()
              }}
              className={cn(
                'flex h-7 w-7 items-center justify-center rounded-lg text-xs tabular-nums transition-colors',
                isFuture
                  ? 'text-stone-300 dark:text-stone-700 cursor-not-allowed'
                  : isSelected
                    ? 'bg-blue-600 font-semibold text-white shadow-xs cursor-pointer'
                    : isToday
                      ? 'border border-blue-500/60 font-semibold text-blue-600 hover:bg-blue-50 dark:text-blue-400 dark:hover:bg-blue-950/40 cursor-pointer'
                      : 'text-stone-700 hover:bg-stone-100 dark:text-stone-300 dark:hover:bg-stone-800 cursor-pointer',
              )}
            >
              {d}
            </button>
          )
        })}
      </div>
    </SmartMenu>
  )
}

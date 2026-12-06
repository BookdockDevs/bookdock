import { useState } from 'react'

import type { ReadingCompletion } from '@bookdock/shared'

import { localDateString } from '@/api/hooks/reading-records'
import CalendarDatePopover from '@/components/ui/CalendarDatePopover'
import SmartMenu, { menuDangerItemClass, menuItemClass } from '@/components/ui/SmartMenu'
import { PencilIcon, TrashIcon } from '@/features/reader/components/annotation-icons'
import { useMenuAnchor } from '@/hooks/useMenuAnchor'
import { useTranslation } from '@/hooks/useTranslation'
import type { MenuAnchor } from '@/lib/menu-anchor'

interface CompletionMilestoneCardProps {
  completion: ReadingCompletion
  ordinal?: number
  totalCompletions?: number
  busy?: boolean
  onUpdate: (id: string, completedAt: number) => Promise<void>
  onDelete: (completion: ReadingCompletion) => void
}

function formatCompletionDate(timestamp: number): string {
  return localDateString(new Date(timestamp)).replace(/-/g, '.')
}

export default function CompletionMilestoneCard({
  completion,
  ordinal,
  totalCompletions = 1,
  busy = false,
  onUpdate,
  onDelete,
}: CompletionMilestoneCardProps) {
  const _ = useTranslation()
  const contextMenu = useMenuAnchor()
  const [pickerAnchor, setPickerAnchor] = useState<MenuAnchor | null>(null)
  const [error, setError] = useState<string | null>(null)

  const currentDate = localDateString(new Date(completion.completedAt))

  async function handlePickDate(dayStr: string) {
    if (dayStr === currentDate) return
    setError(null)
    try {
      await onUpdate(completion.id, new Date(`${dayStr}T12:00:00`).getTime())
    } catch {
      setError(_('readingData.completionActionFailed'))
    }
  }

  function openDatePicker() {
    const el = contextMenu.btnRef.current
    contextMenu.close()
    setError(null)
    if (el) {
      setPickerAnchor({ kind: 'element', el, placement: 'below', align: 'end' })
    }
  }

  return (
    <article
      onContextMenu={(e) => {
        e.preventDefault()
        e.stopPropagation()
        contextMenu.openFromEvent(e)
      }}
      className="group relative overflow-hidden rounded-2xl border border-stone-200/80 bg-white px-4 py-3.5 shadow-2xs transition-all dark:border-stone-800 dark:bg-stone-900/60"
    >
      {/* Subtle bookdock-blue radial aura echoing EndOfBookView */}
      <div
        aria-hidden="true"
        className="pointer-events-none absolute inset-0 bg-gradient-to-r from-blue-500/[0.045] via-transparent to-transparent dark:from-blue-400/[0.08]"
      />
      {/* Delicate bookmark line watermark to balance wide cards */}
      <svg
        aria-hidden="true"
        viewBox="0 0 64 64"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.5"
        className="pointer-events-none absolute -right-1 top-1/2 h-16 w-16 -translate-y-1/2 text-blue-600/[0.06] dark:text-blue-400/[0.08]"
      >
        <path d="M18 10h28a3 3 0 0 1 3 3v42l-17-10-17 10V13a3 3 0 0 1 3-3Z" />
        <path d="M26 25l5 5 9-9" strokeLinecap="round" strokeLinejoin="round" />
      </svg>

      <div className="relative flex items-center justify-between gap-3">
        <div className="flex items-center gap-3.5 min-w-0">
          <div
            aria-hidden="true"
            className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-blue-600 text-white shadow-[0_4px_14px_rgba(37,99,235,0.28)] dark:bg-blue-500 dark:shadow-[0_4px_14px_rgba(59,130,246,0.3)]"
          >
            <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.4" strokeLinecap="round" strokeLinejoin="round">
              <polyline points="20 6 9 17 4 12" />
            </svg>
          </div>
          <div className="min-w-0">
            <div className="flex items-center gap-2">
              <span className="text-xs font-medium tabular-nums tracking-tight text-stone-400 dark:text-stone-500">
                {formatCompletionDate(completion.completedAt)}
              </span>
              {totalCompletions > 1 && ordinal !== undefined && (
                <span className="inline-flex items-center rounded-full bg-blue-50 px-2 py-0.5 text-[10px] font-medium leading-none text-blue-600 dark:bg-blue-950/60 dark:text-blue-300">
                  {_('readingData.completionOrdinal', { n: ordinal })}
                </span>
              )}
            </div>
            <div className="mt-0.5 font-serif text-[15px] font-semibold tracking-wide text-stone-900 dark:text-stone-100">
              {_('readingData.status.finished')}
            </div>
          </div>
        </div>

        <div className="relative shrink-0">
          <button
            ref={contextMenu.btnRef}
            type="button"
            aria-label={_('readingData.moreActions')}
            disabled={busy}
            onClick={contextMenu.toggleFromButton}
            className="flex h-7 w-7 items-center justify-center rounded-lg text-stone-400 transition-colors hover:bg-stone-100 hover:text-stone-600 disabled:opacity-50 dark:hover:bg-stone-800 dark:hover:text-stone-300 cursor-pointer"
          >
            <svg width="15" height="15" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
              <circle cx="5" cy="12" r="2" />
              <circle cx="12" cy="12" r="2" />
              <circle cx="19" cy="12" r="2" />
            </svg>
          </button>
        </div>
      </div>

      {error && (
        <p role="alert" className="relative mt-2 text-xs font-medium text-red-600 dark:text-red-400">
          {error}
        </p>
      )}

      {contextMenu.open && (
        <SmartMenu
          innerRef={contextMenu.menuRef}
          triggerRef={contextMenu.btnRef}
          anchor={contextMenu.anchor}
          size={{ width: 136, height: 88 }}
          onClose={contextMenu.close}
        >
          <button type="button" onClick={openDatePicker} className={`${menuItemClass} cursor-pointer`}>
            <span className="shrink-0 text-stone-500 dark:text-stone-400 [&>svg]:h-3.5 [&>svg]:w-3.5">
              <PencilIcon />
            </span>
            <span>{_('reader.sessionEdit')}</span>
          </button>
          <button
            type="button"
            onClick={() => {
              contextMenu.close()
              onDelete(completion)
            }}
            className={`${menuDangerItemClass} cursor-pointer`}
          >
            <span className="shrink-0 [&>svg]:h-3.5 [&>svg]:w-3.5">
              <TrashIcon />
            </span>
            <span>{_('reader.sessionDelete')}</span>
          </button>
        </SmartMenu>
      )}

      {pickerAnchor && (
        <CalendarDatePopover
          value={currentDate}
          anchor={pickerAnchor}
          triggerRef={contextMenu.btnRef}
          disabled={busy}
          onSelect={(dayStr) => void handlePickDate(dayStr)}
          onClose={() => setPickerAnchor(null)}
        />
      )}
    </article>
  )
}

import { useMemo, useState } from 'react'

import { useTranslation } from '@/hooks/useTranslation'
import { cn } from '@/lib/utils'
import { getInlineDiffPieces } from '../lib/text-diff'

export type DiffCompareMode = 'baseline' | 'step'

interface DiffCompareSwitchProps {
  totalSteps: number
  previewIndex: number
  compareMode: DiffCompareMode
  changeCount: number
  onCompareModeChange: (mode: DiffCompareMode) => void
}

export function DiffCompareSwitch({
  totalSteps,
  previewIndex,
  compareMode,
  changeCount,
  onCompareModeChange,
}: DiffCompareSwitchProps) {
  const _ = useTranslation()

  if (totalSteps <= 1) {
    return (
      <span
        aria-label={`${changeCount} 项变更`}
        className="rounded-full bg-stone-100 px-2 py-0.5 text-xs font-normal tabular-nums text-stone-600 dark:bg-stone-800 dark:text-stone-300"
      >
        {changeCount}
      </span>
    )
  }

  return (
    <div
      role="group"
      aria-label={_('editor.diffCompareMode')}
      className="inline-flex items-center rounded-lg border border-stone-200/90 bg-stone-100/80 p-0.5 text-xs font-normal dark:border-stone-700/80 dark:bg-stone-800/80"
    >
      <button
        type="button"
        aria-pressed={compareMode === 'baseline'}
        onClick={() => onCompareModeChange('baseline')}
        className={cn(
          'inline-flex items-center gap-1.5 rounded-md px-2 py-0.5 transition-colors',
          compareMode === 'baseline'
            ? 'bg-white font-medium text-stone-900 shadow-xs dark:bg-stone-700 dark:text-stone-100'
            : 'text-stone-500 hover:text-stone-800 dark:text-stone-400 dark:hover:text-stone-200',
        )}
      >
        <span>{_('editor.diffCompareBaseline')}</span>
        {compareMode === 'baseline' && (
          <span
            aria-label={`${changeCount} 项变更`}
            className="rounded-full bg-stone-100 px-1.5 py-px text-[11px] font-normal tabular-nums text-stone-600 dark:bg-stone-800 dark:text-stone-300"
          >
            {changeCount}
          </span>
        )}
      </button>
      <button
        type="button"
        aria-pressed={compareMode === 'step'}
        disabled={previewIndex === 0}
        onClick={() => onCompareModeChange('step')}
        className={cn(
          'inline-flex items-center gap-1.5 rounded-md px-2 py-0.5 transition-colors disabled:cursor-not-allowed disabled:opacity-40',
          compareMode === 'step'
            ? 'bg-white font-medium text-stone-900 shadow-xs dark:bg-stone-700 dark:text-stone-100'
            : 'text-stone-500 hover:text-stone-800 dark:text-stone-400 dark:hover:text-stone-200',
        )}
      >
        <span>{_('editor.diffCompareStep')}</span>
        {compareMode === 'step' && (
          <span
            aria-label={`${changeCount} 项变更`}
            className="rounded-full bg-stone-100 px-1.5 py-px text-[11px] font-normal tabular-nums text-stone-600 dark:bg-stone-800 dark:text-stone-300"
          >
            {changeCount}
          </span>
        )}
      </button>
    </div>
  )
}

interface DiffHistoryActionsProps {
  totalSteps: number
  previewIndex: number
  onPreviewIndexChange: (index: number) => void
}

export function DiffHistoryActions({
  totalSteps,
  previewIndex,
  onPreviewIndexChange,
}: DiffHistoryActionsProps) {
  const _ = useTranslation()
  const [editingStep, setEditingStep] = useState(false)
  const [stepDraft, setStepDraft] = useState('')

  if (totalSteps <= 1) return null

  const latestIndex = totalSteps - 1
  const canStepBack = previewIndex > 0
  const canStepForward = previewIndex < latestIndex
  const iconBtnClass = 'flex h-7 w-7 items-center justify-center rounded-md text-stone-600 transition-colors hover:bg-white hover:text-stone-900 hover:shadow-xs disabled:cursor-not-allowed disabled:opacity-35 dark:text-stone-300 dark:hover:bg-stone-700 dark:hover:text-stone-100'

  function startEditStep() {
    setStepDraft(String(previewIndex))
    setEditingStep(true)
  }

  function commitEditStep() {
    setEditingStep(false)
    const parsed = Number.parseInt(stepDraft.trim(), 10)
    if (Number.isNaN(parsed)) return
    const clamped = Math.max(0, Math.min(parsed, latestIndex))
    if (clamped !== previewIndex) onPreviewIndexChange(clamped)
  }

  return (
    <div className="flex items-center gap-1.5">
      <div className="flex items-center rounded-lg bg-stone-100 p-0.5 dark:bg-stone-800">
        <button
          type="button"
          aria-label={_('editor.diffHistoryPrev')}
          title={_('editor.diffHistoryPrev')}
          disabled={!canStepBack}
          onClick={() => onPreviewIndexChange(previewIndex - 1)}
          className={iconBtnClass}
        >
          <svg className="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
            <path d="M3 7v6h6" />
            <path d="M21 17a9 9 0 0 0-9-9 9 9 0 0 0-6 2.3L3 13" />
          </svg>
        </button>
        {editingStep ? (
          <div className="flex items-center px-1 text-xs tabular-nums text-stone-500 dark:text-stone-400">
            <input
              type="text"
              inputMode="numeric"
              aria-label={_('editor.diffHistoryJumpStep')}
              value={stepDraft}
              autoFocus
              onFocus={(e) => e.currentTarget.select()}
              onChange={(e) => setStepDraft(e.target.value.replace(/[^\d]/g, ''))}
              onBlur={commitEditStep}
              onKeyDown={(e) => {
                if (e.key === 'Enter') {
                  e.preventDefault()
                  commitEditStep()
                } else if (e.key === 'Escape') {
                  e.preventDefault()
                  e.nativeEvent.stopPropagation()
                  setEditingStep(false)
                }
              }}
              className="h-5 w-8 rounded bg-white px-1 text-center text-xs font-medium text-stone-900 outline-none ring-1 ring-stone-300 focus:ring-stone-500 dark:bg-stone-900 dark:text-stone-100 dark:ring-stone-600"
            />
            <span className="pl-0.5 select-none">/{latestIndex}</span>
          </div>
        ) : (
          <button
            type="button"
            title={_('editor.diffHistoryJumpStep')}
            onClick={startEditStep}
            className="rounded px-1.5 py-0.5 text-xs tabular-nums text-stone-500 transition-colors hover:bg-white hover:text-stone-900 dark:text-stone-400 dark:hover:bg-stone-700 dark:hover:text-stone-100"
          >
            {previewIndex}/{latestIndex}
          </button>
        )}
        <button
          type="button"
          aria-label={_('editor.diffHistoryNext')}
          title={_('editor.diffHistoryNext')}
          disabled={!canStepForward}
          onClick={() => onPreviewIndexChange(previewIndex + 1)}
          className={iconBtnClass}
        >
          <svg className="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
            <path d="M21 7v6h-6" />
            <path d="M3 17a9 9 0 0 1 9-9 9 9 0 0 1 6 2.3l3 2.7" />
          </svg>
        </button>
      </div>
      <span aria-hidden="true" className="mx-0.5 h-4 w-px bg-stone-200 dark:bg-stone-800" />
    </div>
  )
}

interface InlineTextDiffProps {
  before: string
  after: string
  emptyLabel?: string
}

export function InlineTextDiff({ before, after, emptyLabel = '（空）' }: InlineTextDiffProps) {
  const pieces = useMemo(() => getInlineDiffPieces(before, after), [before, after])
  if (!before && !after) return <span className="text-stone-400">{emptyLabel}</span>

  return (
    <span className="break-words">
      {pieces.map((piece, index) => {
        if (piece.kind === 'context') return <span key={index}>{piece.text}</span>
        if (piece.kind === 'removed') {
          return (
            <del
              key={index}
              className="rounded-xs bg-red-100 px-0.5 text-red-800 line-through decoration-red-500/70 dark:bg-red-950/70 dark:text-red-300"
            >
              {piece.text}
            </del>
          )
        }
        return (
          <ins
            key={index}
            className="rounded-xs bg-emerald-100 px-0.5 font-semibold text-emerald-800 no-underline dark:bg-emerald-950/70 dark:text-emerald-300"
          >
            {piece.text}
          </ins>
        )
      })}
    </span>
  )
}

interface LevelDiffBadgeProps {
  before: number
  after: number
  base?: 0 | 1
}

export function LevelDiffBadge({ before, after, base = 0 }: LevelDiffBadgeProps) {
  const _ = useTranslation()
  const promoted = after < before
  const beforeDisplay = before + (base === 0 ? 1 : 0)
  const afterDisplay = after + (base === 0 ? 1 : 0)
  const beforeIndent = Math.min(Math.max(0, before - base), 5)
  const afterIndent = Math.min(Math.max(0, after - base), 5)

  return (
    <div className="flex flex-wrap items-center gap-2 text-xs">
      <span className="inline-flex items-center gap-1 rounded bg-stone-100 px-1.5 py-0.5 text-stone-600 dark:bg-stone-800 dark:text-stone-300">
        <span className="inline-flex gap-0.5" aria-hidden="true">
          {Array.from({ length: beforeIndent }).map((_, i) => (
            <span key={i} className="h-2.5 w-0.5 rounded-full bg-stone-300 dark:bg-stone-600" />
          ))}
        </span>
        <span>H{beforeDisplay}</span>
      </span>
      <span className="text-stone-400">→</span>
      <span className="inline-flex items-center gap-1 rounded bg-emerald-50 px-1.5 py-0.5 font-medium text-emerald-700 ring-1 ring-emerald-500/20 dark:bg-emerald-950/50 dark:text-emerald-300">
        <span className="inline-flex gap-0.5" aria-hidden="true">
          {Array.from({ length: afterIndent }).map((_, i) => (
            <span key={i} className="h-2.5 w-0.5 rounded-full bg-emerald-400/70 dark:bg-emerald-500/60" />
          ))}
        </span>
        <span>H{afterDisplay}</span>
      </span>
      <span
        className={cn(
          'rounded-full px-1.5 py-0.5 text-[11px]',
          promoted
            ? 'bg-sky-100 text-sky-700 dark:bg-sky-950/60 dark:text-sky-300'
            : 'bg-amber-100 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300',
        )}
      >
        {promoted ? _('editor.diffLevelPromoted') : _('editor.diffLevelDemoted')}
      </span>
    </div>
  )
}

interface OrderChangeItem {
  id: string
  title: string
  beforeIndex: number
  afterIndex: number
}

interface OrderChangeListProps {
  title: string
  items: OrderChangeItem[]
  unitWord?: string
}

export function OrderChangeList({ title, items, unitWord = '项' }: OrderChangeListProps) {
  const _ = useTranslation()
  const [expanded, setExpanded] = useState(false)
  const visible = expanded ? items : items.slice(0, 8)
  const hiddenCount = items.length - visible.length

  return (
    <div className="rounded-lg border border-stone-200 bg-white dark:border-stone-800 dark:bg-stone-950/40">
      <div className="flex items-center justify-between border-b border-stone-200/80 bg-stone-50/80 px-3 py-2 text-xs font-medium text-stone-700 dark:border-stone-800 dark:bg-stone-900/60 dark:text-stone-300">
        <span>{title}</span>
        <span className="tabular-nums text-stone-500 dark:text-stone-400">
          {_('editor.diffOrderMovedCount', { count: items.length })}
        </span>
      </div>
      <ul className="divide-y divide-stone-100 dark:divide-stone-800/70">
        {visible.map((item) => {
          const delta = item.afterIndex - item.beforeIndex
          const movedUp = delta < 0
          return (
            <li key={item.id} className="flex items-center justify-between gap-3 px-3 py-2 text-xs">
              <span className="min-w-0 truncate font-medium text-stone-800 dark:text-stone-200">{item.title}</span>
              <div className="flex shrink-0 items-center gap-2 tabular-nums">
                <span className="text-stone-500 dark:text-stone-400">
                  第 {item.beforeIndex + 1} {unitWord} → 第 {item.afterIndex + 1} {unitWord}
                </span>
                <span
                  className={cn(
                    'rounded-full px-1.5 py-0.5 text-[11px] font-medium',
                    movedUp
                      ? 'bg-emerald-100 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300'
                      : 'bg-amber-100 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300',
                  )}
                >
                  {movedUp ? `↑${Math.abs(delta)}` : `↓${delta}`}
                </span>
              </div>
            </li>
          )
        })}
      </ul>
      {items.length > 8 && (
        <div className="border-t border-stone-100 px-3 py-1.5 dark:border-stone-800/70">
          <button
            type="button"
            onClick={() => setExpanded((prev) => !prev)}
            className="text-xs text-stone-500 hover:text-stone-800 dark:text-stone-400 dark:hover:text-stone-200"
          >
            {expanded ? _('editor.diffCollapseList') : _('editor.diffExpandRemaining', { count: hiddenCount })}
          </button>
        </div>
      )}
    </div>
  )
}

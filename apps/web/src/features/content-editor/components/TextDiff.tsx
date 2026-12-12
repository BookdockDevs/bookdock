import { useMemo, useState, type ReactNode } from 'react'

import { useTranslation } from '@/hooks/useTranslation'
import { cn } from '@/lib/utils'
import { getProseDiffRows, getSourceDiff, getTextDiff, type TextDiffRow } from '../lib/text-diff'

interface TextDiffProps {
  before: string
  after: string
  source?: boolean
  headerTitle?: ReactNode
  headerExtra?: ReactNode
}

interface RenderBlock {
  rows: TextDiffRow[]
  omitted: number
  omittedRows: TextDiffRow[]
}

interface ExpandState {
  fromTop: number
  fromBottom: number
}

function renderRow(row: TextDiffRow, rowIndex: number, source: boolean | undefined, t: ReturnType<typeof useTranslation>) {
  const { pieces, beforeLine, afterLine, wholeLine } = row
  const added = wholeLine === 'added'
  const removed = wholeLine === 'removed'

  return (
    <div
      key={rowIndex}
      className={cn(
        'flex min-w-0 text-sm leading-6',
        source && 'font-mono text-[13px]',
        added && 'bg-emerald-50/75 text-stone-900 dark:bg-emerald-950/35 dark:text-stone-100',
        removed && 'bg-red-50/75 text-stone-900 dark:bg-red-950/35 dark:text-stone-100',
        !wholeLine && 'bg-transparent text-stone-500 dark:text-stone-400',
      )}
    >
      {source && (
        <span className="grid shrink-0 content-start grid-cols-[4ch_4ch] gap-1 border-r border-stone-200/80 px-1.5 text-right text-xs leading-6 text-stone-400 select-none dark:border-stone-800 dark:text-stone-500">
          <span>{beforeLine}</span>
          <span>{afterLine}</span>
        </span>
      )}
      <span
        aria-hidden="true"
        className={cn(
          'w-7 shrink-0 border-r text-center font-mono text-xs font-semibold leading-6 select-none',
          added && 'border-emerald-200/80 bg-emerald-100/70 text-emerald-700 dark:border-emerald-900/60 dark:bg-emerald-900/40 dark:text-emerald-300',
          removed && 'border-red-200/80 bg-red-100/70 text-red-700 dark:border-red-900/60 dark:bg-red-900/40 dark:text-red-300',
          !wholeLine && 'border-stone-200/70 bg-stone-50/60 text-stone-400 dark:border-stone-800/80 dark:bg-stone-900/40',
        )}
      >
        {added ? '+' : removed ? '−' : ''}
      </span>
      <span
        className={cn(
          'min-w-0 flex-1 px-3 py-0.5',
          !source && !wholeLine
            ? 'line-clamp-2 whitespace-pre-wrap [overflow-wrap:anywhere]'
            : 'whitespace-pre-wrap [overflow-wrap:anywhere]',
        )}
      >
        {wholeLine && <span className="sr-only">{t(added ? 'editor.diffAddedLine' : 'editor.diffRemovedLine')}</span>}
        {pieces.map(({ kind, text }, pieceIndex) => {
          if (kind === 'context') return <span key={pieceIndex}>{text}</span>
          const Tag = kind === 'added' ? 'ins' : 'del'
          const display = text.replace(/\r?\n/g, '↵').replace(/\t/g, '⇥')
          const visible = display.trim() ? display : display.replace(/ /g, '␣')
          return (
            <Tag
              key={pieceIndex}
              className={cn(
                'rounded-xs px-0.5 font-semibold no-underline ring-1 ring-inset',
                kind === 'added'
                  ? 'bg-emerald-200/90 text-emerald-950 ring-emerald-500/30 dark:bg-emerald-500/35 dark:text-emerald-100 dark:ring-emerald-400/40'
                  : 'bg-red-200/90 text-red-950 ring-red-500/30 dark:bg-red-500/35 dark:text-red-100 dark:ring-red-400/40',
              )}
            >
              <span className="sr-only">{t(kind === 'added' ? 'editor.diffInsertedText' : 'editor.diffRemovedText')}</span>
              <span>{visible}</span>
            </Tag>
          )
        })}
        {wholeLine && !pieces.length && <span className="italic text-stone-400">{t('editor.diffBlankLine')}</span>}
      </span>
    </div>
  )
}

function ExpandDirectionIcon({ direction }: { direction: 'up' | 'down' | 'all' }) {
  if (direction === 'down') {
    return (
      <svg className="h-3.5 w-3.5" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
        <path d="M2.5 3.5h11" strokeDasharray="1.8 1.8" />
        <path d="M8 6.5v6.5" />
        <path d="M5.25 10.25 8 13l2.75-2.75" />
      </svg>
    )
  }
  if (direction === 'up') {
    return (
      <svg className="h-3.5 w-3.5" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
        <path d="M5.25 5.75 8 3l2.75 2.75" />
        <path d="M8 3v6.5" />
        <path d="M2.5 12.5h11" strokeDasharray="1.8 1.8" />
      </svg>
    )
  }
  return (
    <svg className="h-3.5 w-3.5" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M5.25 6 8 3.25 10.75 6" />
      <path d="M5.25 10 8 12.75 10.75 10" />
    </svg>
  )
}

function OmittedSection({
  rows,
  expandState,
  position,
  source,
  labelFor,
  onExpand,
  onCollapse,
}: {
  rows: TextDiffRow[]
  expandState: ExpandState | undefined
  position: 'leading' | 'middle' | 'trailing'
  source?: boolean
  labelFor?: (count: number) => string
  onExpand: (direction: 'up' | 'down' | 'all') => void
  onCollapse: () => void
}) {
  const t = useTranslation()
  const total = rows.length
  if (total <= 0) return null

  const step = source ? 15 : 5
  const topCount = Math.min(expandState?.fromTop ?? 0, total)
  const bottomCount = Math.min(expandState?.fromBottom ?? 0, total - topCount)
  const remaining = total - topCount - bottomCount
  const topRows = topCount > 0 ? rows.slice(0, topCount) : []
  const bottomRows = bottomCount > 0 ? rows.slice(total - bottomCount) : []
  const canSplitMiddle = position === 'middle' && remaining > step
  const gutterWidthClass = source ? 'w-[calc(8ch+2.75rem)]' : 'w-7'
  const btnClass = 'flex w-full flex-1 items-center justify-center bg-sky-100/75 text-sky-700 transition-colors hover:bg-sky-500 hover:text-white dark:bg-sky-950/60 dark:text-sky-300 dark:hover:bg-sky-500 dark:hover:text-white'

  return (
    <>
      {topRows.map((row, rowIndex) => renderRow(row, rowIndex, source, t))}

      {remaining > 0 && (
        <div
          className={cn(
            'flex items-stretch border-sky-200/70 bg-sky-50/60 text-xs text-sky-900/70 dark:border-sky-900/50 dark:bg-sky-950/25 dark:text-sky-200/75',
            position === 'leading' && topCount === 0 && 'border-b',
            (position === 'middle' || (position === 'leading' && topCount > 0) || (position === 'trailing' && bottomCount > 0)) && 'border-y',
            position === 'trailing' && bottomCount === 0 && 'border-t',
          )}
        >
          <div className={cn('flex shrink-0 flex-col border-r border-sky-200/70 dark:border-sky-900/50', gutterWidthClass)}>
            {canSplitMiddle ? (
              <>
                <button
                  type="button"
                  title={t('editor.diffExpandDown')}
                  aria-label={t('editor.diffExpandDown')}
                  onClick={() => onExpand('down')}
                  className={cn(btnClass, 'h-6 border-b border-sky-200/70 dark:border-sky-900/50')}
                >
                  <ExpandDirectionIcon direction="down" />
                </button>
                <button
                  type="button"
                  title={t('editor.diffExpandUp')}
                  aria-label={t('editor.diffExpandUp')}
                  onClick={() => onExpand('up')}
                  className={cn(btnClass, 'h-6')}
                >
                  <ExpandDirectionIcon direction="up" />
                </button>
              </>
            ) : (
              <button
                type="button"
                title={position === 'leading' ? t('editor.diffExpandUp') : position === 'trailing' ? t('editor.diffExpandDown') : t('editor.diffExpandContext')}
                aria-label={position === 'leading' ? t('editor.diffExpandUp') : position === 'trailing' ? t('editor.diffExpandDown') : t('editor.diffExpandContext')}
                onClick={() => onExpand(position === 'leading' ? 'up' : position === 'trailing' ? 'down' : 'all')}
                className={cn(btnClass, 'min-h-7')}
              >
                <ExpandDirectionIcon direction={position === 'leading' ? 'up' : position === 'trailing' ? 'down' : 'all'} />
              </button>
            )}
          </div>

          <div className="flex min-w-0 flex-1 items-center justify-between gap-2 px-3 py-1">
            <span className="truncate tabular-nums">
              {labelFor ? labelFor(remaining) : t(source ? 'editor.diffOmittedLines' : 'editor.diffOmittedText', { count: remaining })}
            </span>
            {(topCount > 0 || bottomCount > 0) && (
              <button
                type="button"
                onClick={onCollapse}
                className="shrink-0 rounded px-1.5 py-0.5 text-[11px] text-sky-700/80 transition-colors hover:bg-sky-100 hover:text-sky-900 dark:text-sky-300/80 dark:hover:bg-sky-900/50 dark:hover:text-sky-100"
              >
                {t('editor.diffCollapseContext')}
              </button>
            )}
          </div>
        </div>
      )}

      {bottomRows.map((row, rowIndex) => renderRow(row, total - bottomCount + rowIndex, source, t))}
    </>
  )
}

interface WholeTextDiffProps {
  kind: 'added' | 'deleted'
  title: ReactNode
  positionLabel: string
  content: string
  unloaded?: boolean
  onRetryButton?: ReactNode
}

const INITIAL_WHOLE_ROWS = 50

export function WholeTextDiff({
  kind,
  title,
  positionLabel,
  content,
  unloaded,
  onRetryButton,
}: WholeTextDiffProps) {
  const t = useTranslation()
  const [expandState, setExpandState] = useState<ExpandState>({ fromTop: 0, fromBottom: 0 })
  const isAdded = kind === 'added'
  const trimmed = content.trim()

  const { initialRows, remainingRows } = useMemo(() => {
    if (!trimmed) return { initialRows: [] as TextDiffRow[], remainingRows: [] as TextDiffRow[] }
    const wholeLine = isAdded ? 'added' : 'removed'
    const allRows: TextDiffRow[] = trimmed
      .split(/\r?\n/)
      .filter((line) => line.trim())
      .map((line) => ({
        wholeLine,
        pieces: [{ kind: 'context', text: line }],
      }))
    return {
      initialRows: allRows.slice(0, INITIAL_WHOLE_ROWS),
      remainingRows: allRows.slice(INITIAL_WHOLE_ROWS),
    }
  }, [isAdded, trimmed])

  const step = 50

  function handleExpand(direction: 'up' | 'down' | 'all') {
    const total = remainingRows.length
    setExpandState((prev) => {
      if (direction === 'all') return { fromTop: total, fromBottom: 0 }
      if (direction === 'down') return { ...prev, fromTop: Math.min(total - prev.fromBottom, prev.fromTop + step) }
      return { ...prev, fromBottom: Math.min(total - prev.fromTop, prev.fromBottom + step) }
    })
  }

  return (
    <div className="flex min-h-0 max-h-full min-w-0 flex-col overflow-hidden rounded-lg border border-stone-200 bg-white text-stone-800 dark:border-stone-800 dark:bg-stone-950/40 dark:text-stone-200">
      <div className="flex shrink-0 flex-wrap items-center justify-between gap-2 border-b border-stone-200/80 bg-stone-50/90 px-3 py-2 dark:border-stone-800 dark:bg-stone-900/70">
        <div className="flex min-w-0 flex-1 items-center gap-2">
          <div className="min-w-0 truncate text-sm font-semibold text-stone-800 dark:text-stone-100">
            {title}
          </div>
          <span
            className={cn(
              'shrink-0 rounded px-1.5 py-0.5 text-[11px] font-medium leading-tight',
              isAdded
                ? 'bg-emerald-100 text-emerald-800 dark:bg-emerald-950/80 dark:text-emerald-300'
                : 'bg-red-100 text-red-800 dark:bg-red-950/80 dark:text-red-300',
            )}
          >
            {t(isAdded ? 'editor.tagAdded' : 'editor.tagDeleted')}
          </span>
          <span className="shrink-0 text-xs text-stone-400 dark:text-stone-500">
            {positionLabel}
          </span>
        </div>
        {!unloaded && (
          <div className="flex shrink-0 items-center text-xs tabular-nums">
            <span className={cn('font-medium', isAdded ? 'text-emerald-700 dark:text-emerald-400' : 'text-red-700 dark:text-red-400')}>
              {isAdded ? '+' : '−'}{trimmed.length} {t('editor.diffStatChars')}
            </span>
          </div>
        )}
      </div>

      {unloaded ? (
        <div className="p-4">
          {onRetryButton ?? <p role="status" className="text-xs text-stone-500">{t('editor.loadingContent')}</p>}
        </div>
      ) : !trimmed ? (
        <div className="flex items-center justify-center p-6 text-xs italic text-stone-400">
          {t('editor.diffEmptyContent')}
        </div>
      ) : (
        <div className="min-h-0 overflow-y-auto overscroll-contain custom-scrollbar">
          {initialRows.map((row, rowIndex) => renderRow(row, rowIndex, false, t))}
          <OmittedSection
            rows={remainingRows}
            expandState={expandState}
            position="trailing"
            labelFor={(count) => t(isAdded ? 'editor.diffRemainingAdded' : 'editor.diffRemainingDeleted', { count })}
            onExpand={handleExpand}
            onCollapse={() => setExpandState({ fromTop: 0, fromBottom: 0 })}
          />
        </div>
      )}
    </div>
  )
}

export default function TextDiff({ before, after, source, headerTitle, headerExtra }: TextDiffProps) {
  const t = useTranslation()
  const [expandedMap, setExpandedMap] = useState<Record<string, ExpandState>>({})

  const { blocks, trailingOmitted } = useMemo<{
    blocks: RenderBlock[]
    trailingOmitted: { count: number; rows: TextDiffRow[] }
  }>(() => {
    if (source) {
      const sourceBlocks = getSourceDiff(before, after)
      const last = sourceBlocks[sourceBlocks.length - 1]
      return {
        blocks: sourceBlocks,
        trailingOmitted: {
          count: last?.omittedAfter ?? 0,
          rows: last?.omittedAfterRows ?? [],
        },
      }
    }
    const prose = getTextDiff(before, after)
    const toProseRows = (text: string): TextDiffRow[] => {
      const trimmed = text.trim()
      return trimmed
        ? text.split(/\r?\n/).filter((line) => line.trim()).map((line) => ({ pieces: [{ kind: 'context', text: line }] }))
        : []
    }
    const trailingRows = toProseRows(prose.omittedAfter)
    return {
      blocks: prose.blocks.map(({ pieces, omittedBefore }) => {
        const omittedRows = toProseRows(omittedBefore)
        return {
          rows: getProseDiffRows(pieces),
          omitted: omittedRows.length,
          omittedRows,
        }
      }),
      trailingOmitted: {
        count: trailingRows.length,
        rows: trailingRows,
      },
    }
  }, [after, before, source])

  const stats = useMemo(() => {
    let added = 0
    let removed = 0
    for (const block of blocks) {
      for (const row of block.rows) {
        if (source) {
          if (row.wholeLine === 'added') added += 1
          else if (row.wholeLine === 'removed') removed += 1
        } else {
          for (const piece of row.pieces) {
            if (piece.kind === 'added') added += piece.text.length
            else if (piece.kind === 'removed') removed += piece.text.length
          }
        }
      }
    }
    return { added, removed }
  }, [blocks, source])

  const step = source ? 15 : 5

  function handleExpand(key: string, total: number, direction: 'up' | 'down' | 'all') {
    setExpandedMap((prev) => {
      const current = prev[key] ?? { fromTop: 0, fromBottom: 0 }
      if (direction === 'all') {
        return { ...prev, [key]: { fromTop: total, fromBottom: 0 } }
      }
      if (direction === 'down') {
        return { ...prev, [key]: { ...current, fromTop: Math.min(total - current.fromBottom, current.fromTop + step) } }
      }
      return { ...prev, [key]: { ...current, fromBottom: Math.min(total - current.fromTop, current.fromBottom + step) } }
    })
  }

  function handleCollapse(key: string) {
    setExpandedMap((prev) => {
      const next = { ...prev }
      delete next[key]
      return next
    })
  }

  const unitLabel = source ? t('editor.diffStatLines') : t('editor.diffStatChars')

  return (
    <div className="flex min-h-0 max-h-full min-w-0 flex-col overflow-hidden rounded-lg border border-stone-200 bg-white text-stone-800 dark:border-stone-800 dark:bg-stone-950/40 dark:text-stone-200">
      <div className="flex shrink-0 flex-wrap items-center justify-between gap-2 border-b border-stone-200/80 bg-stone-50/90 px-3 py-2 dark:border-stone-800 dark:bg-stone-900/70">
        <div className="flex min-w-0 flex-1 items-center gap-2">
          {headerTitle && (
            <div className="flex min-w-0 items-center gap-2 text-sm font-semibold text-stone-800 dark:text-stone-100">
              {headerTitle}
            </div>
          )}
        </div>
        <div className="flex shrink-0 items-center gap-2.5 text-xs">
          {headerExtra}
          {blocks.length > 0 && (
            <div className="flex items-center gap-1.5 tabular-nums">
              <span className="font-medium text-emerald-700 dark:text-emerald-400">
                +{stats.added} {unitLabel}
              </span>
              <span className="text-stone-300 dark:text-stone-700">/</span>
              <span className="font-medium text-red-700 dark:text-red-400">
                −{stats.removed} {unitLabel}
              </span>
            </div>
          )}
        </div>
      </div>

      {!blocks.length ? (
        <div className="flex items-center justify-center p-6 text-sm text-stone-500 dark:text-stone-400">
          {t('editor.diffNoTextChanges')}
        </div>
      ) : (
        <div className="min-h-0 overflow-y-auto overscroll-contain custom-scrollbar">
          {blocks.map(({ rows, omittedRows }, index) => (
            <div key={index}>
              <OmittedSection
                rows={omittedRows}
                expandState={expandedMap[`before-${index}`]}
                position={index === 0 ? 'leading' : 'middle'}
                source={source}
                onExpand={(direction) => handleExpand(`before-${index}`, omittedRows.length, direction)}
                onCollapse={() => handleCollapse(`before-${index}`)}
              />
              {rows.map((row, rowIndex) => renderRow(row, rowIndex, source, t))}
            </div>
          ))}
          <OmittedSection
            rows={trailingOmitted.rows}
            expandState={expandedMap.after}
            position="trailing"
            source={source}
            onExpand={(direction) => handleExpand('after', trailingOmitted.rows.length, direction)}
            onCollapse={() => handleCollapse('after')}
          />
        </div>
      )}
    </div>
  )
}

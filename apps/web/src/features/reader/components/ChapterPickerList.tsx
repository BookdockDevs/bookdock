import { useEffect, useMemo, useRef, useState } from 'react'

import { useTranslation } from '@/hooks/useTranslation'
import { cn } from '@/lib/utils'

import { CheckIcon } from './annotation-icons'

const READ_SCROLLBAR_CLASSES = 'reader-scrollbar [scrollbar-gutter:stable]'

export interface ChapterPickerItem {
  id: string
  title: string
  level?: number
}

interface ChapterTreeNode {
  index: number
  parent: number | null
  depth: number
  hasChildren: boolean
}

export interface ChapterPickerListProps {
  chapters: readonly ChapterPickerItem[]
  loading?: boolean
  loadingLabel?: string
  emptyLabel?: string
  mode: 'single' | 'multiple'
  selectedIndices: readonly number[]
  onSelect: (chapterIndex: number) => void
  isDisabled?: (chapterIndex: number) => boolean
  scrollToIndex?: number | null
  getTrailingLabel?: (chapterIndex: number) => string | null
  variant?: 'default' | 'reader'
  className?: string
}

export default function ChapterPickerList({
  chapters,
  loading = false,
  loadingLabel,
  emptyLabel,
  mode,
  selectedIndices,
  onSelect,
  isDisabled,
  scrollToIndex = null,
  getTrailingLabel,
  variant = 'reader',
  className,
}: ChapterPickerListProps) {
  const _ = useTranslation()
  const [collapsedGroups, setCollapsedGroups] = useState<Set<number>>(() => new Set())
  const scrollTargetRef = useRef<HTMLButtonElement | null>(null)
  const isReader = variant === 'reader'

  const nodes = useMemo(() => {
    const result: ChapterTreeNode[] = chapters.map((_chapter, index) => ({
      index,
      parent: null,
      depth: 0,
      hasChildren: false,
    }))
    const stack: number[] = []
    for (let index = 0; index < chapters.length; index++) {
      const level = chapters[index]!.level ?? 1
      while (stack.length > 0 && (chapters[stack[stack.length - 1]!]!.level ?? 1) >= level) stack.pop()
      const parent = stack[stack.length - 1] ?? null
      result[index]!.parent = parent
      result[index]!.depth = parent === null ? 0 : result[parent]!.depth + 1
      if (parent !== null) result[parent]!.hasChildren = true
      stack.push(index)
    }
    return result
  }, [chapters])

  const hasAnyHierarchy = useMemo(() => nodes.some((node) => node.hasChildren), [nodes])

  const visibleNodes = useMemo(
    () =>
      nodes.filter((node) => {
        let parent = node.parent
        while (parent !== null) {
          if (collapsedGroups.has(parent)) return false
          parent = nodes[parent]!.parent
        }
        return true
      }),
    [nodes, collapsedGroups],
  )

  const selectedSet = useMemo(() => new Set(selectedIndices), [selectedIndices])

  useEffect(() => {
    if (scrollToIndex == null || scrollToIndex < 0) return
    const target = scrollTargetRef.current
    if (target && typeof target.scrollIntoView === 'function') {
      target.scrollIntoView({ block: 'center' })
    }
  }, [scrollToIndex])

  function toggleGroup(chapterIndex: number) {
    setCollapsedGroups((current) => {
      const next = new Set(current)
      if (next.has(chapterIndex)) next.delete(chapterIndex)
      else next.add(chapterIndex)
      return next
    })
  }

  if (loading && chapters.length === 0) {
    return (
      <p className={cn('px-3 py-5 text-center text-xs', isReader ? 'text-[var(--bd-read-sub)]' : 'text-stone-400 dark:text-stone-500')}>
        {loadingLabel ?? _('reader.aiToolReadingToc')}
      </p>
    )
  }

  if (chapters.length === 0) {
    return (
      <p className={cn('px-3 py-5 text-center text-xs', isReader ? 'text-[var(--bd-read-sub)]' : 'text-stone-400 dark:text-stone-500')}>
        {emptyLabel ?? _('reader.aiNoChapters')}
      </p>
    )
  }

  return (
    <ul
      className={cn(
        isReader && READ_SCROLLBAR_CLASSES,
        'min-h-0 space-y-1 overflow-y-auto overscroll-contain p-1.5',
        className,
      )}
    >
      {visibleNodes.map((node) => {
        const chapter = chapters[node.index]!
        const chapterIndex = node.index
        const selected = selectedSet.has(chapterIndex)
        const disabled = isDisabled?.(chapterIndex) ?? false
        const collapsed = collapsedGroups.has(chapterIndex)
        const trailingLabel = getTrailingLabel?.(chapterIndex) ?? null
        const isScrollTarget = scrollToIndex === chapterIndex

        return (
          <li key={chapter.id} style={hasAnyHierarchy ? { paddingLeft: `${node.depth * 0.75}rem` } : undefined}>
            <div
              className={cn(
                'flex min-h-9 items-center rounded-lg transition-colors',
                disabled
                  ? 'opacity-40'
                  : selected
                    ? isReader
                      ? 'bg-[var(--bd-read-primary)]/15 font-medium text-[var(--bd-read-primary)] hover:bg-[var(--bd-read-primary)]/20'
                      : 'bg-stone-900/10 font-medium text-stone-900 hover:bg-stone-900/15 dark:bg-stone-100/15 dark:text-stone-100 dark:hover:bg-stone-100/20'
                    : isReader
                      ? 'text-current hover:bg-stone-500/15'
                      : 'text-stone-700 hover:bg-stone-100 dark:text-stone-200 dark:hover:bg-stone-800',
              )}
            >
              {hasAnyHierarchy && (
                node.hasChildren ? (
                  <button
                    type="button"
                    onClick={() => toggleGroup(chapterIndex)}
                    aria-label={`${collapsed ? _('reader.aiExpand') : _('reader.aiCollapse')} ${chapter.title}`}
                    title={collapsed ? _('reader.aiExpand') : _('reader.aiCollapse')}
                    className={cn(
                      'flex h-9 w-7 shrink-0 items-center justify-center cursor-pointer',
                      isReader ? 'text-[var(--bd-read-sub)] hover:text-current' : 'text-stone-400 hover:text-stone-700 dark:text-stone-500 dark:hover:text-stone-200',
                    )}
                  >
                    <svg className={cn('h-3.5 w-3.5 transition-transform', !collapsed && 'rotate-90')} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                      <path d="m9 18 6-6-6-6" />
                    </svg>
                  </button>
                ) : (
                  <span className="w-7 shrink-0" />
                )
              )}
              <button
                ref={isScrollTarget ? scrollTargetRef : undefined}
                type="button"
                disabled={disabled}
                aria-pressed={mode === 'multiple' ? selected : undefined}
                aria-current={mode === 'single' && selected ? 'true' : undefined}
                title={chapter.title}
                onClick={() => onSelect(chapterIndex)}
                className={cn(
                  'flex min-h-9 min-w-0 flex-1 items-center gap-2 pr-2.5 text-left text-sm',
                  !hasAnyHierarchy && 'pl-2.5',
                  disabled ? 'cursor-not-allowed' : 'cursor-pointer',
                )}
              >
                <span className="min-w-0 flex-1 truncate">{chapter.title}</span>
                {trailingLabel && (
                  <span className={cn('shrink-0 font-mono text-[11px] tabular-nums', isReader ? 'text-[var(--bd-read-sub)]' : 'text-stone-400 dark:text-stone-500')}>
                    {trailingLabel}
                  </span>
                )}
                {selected && <CheckIcon />}
              </button>
            </div>
          </li>
        )
      })}
    </ul>
  )
}

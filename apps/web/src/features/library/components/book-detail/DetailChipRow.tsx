import { useLayoutEffect, useRef, useState, type ReactNode } from 'react'

import OverflowTagList from './OverflowTagList'

/** `gap-1.5` between chips in the row. */
const CHIP_GAP = 6

type TagItem = string | { id?: string; name: string }

function getTagLabel(tag: TagItem): string {
  return typeof tag === 'string' ? tag : tag.name
}

function getTagKey(tag: TagItem, index: number): string {
  return typeof tag === 'string' ? `${tag}-${index}` : (tag.id ?? `${tag.name}-${index}`)
}

interface DetailChipRowProps {
  /** Fixed leading chips (read status, category) that stay on the row. */
  leading?: ReactNode
  tags: TagItem[]
  onTagClick?: (tag: string) => void
  prefix?: string
  /** Fallback cap when width is unmeasured (jsdom) or narrow mobile wraps. */
  fallbackMaxVisible?: number
}

/**
 * Keeps the header chip row (status, category, tags) on a single line beside
 * the cover on desktop (`sm+`), folding overflowing tags into `+n` so the
 * right column does not push past the cover bottom. On narrow screens where
 * the cover stacks above the text, chips wrap naturally.
 */
export default function DetailChipRow({
  leading,
  tags,
  onTagClick,
  prefix = '#',
  fallbackMaxVisible = 4,
}: DetailChipRowProps) {
  const rowRef = useRef<HTMLDivElement>(null)
  const leadingRef = useRef<HTMLDivElement>(null)
  const measureRef = useRef<HTMLDivElement>(null)
  const [exactVisibleCount, setExactVisibleCount] = useState<number | undefined>(undefined)

  useLayoutEffect(() => {
    const row = rowRef.current
    const measurer = measureRef.current
    if (!row || !measurer || tags.length === 0) {
      setExactVisibleCount(undefined)
      return
    }

    const measure = () => {
      const available = row.clientWidth
      if (available <= 0) {
        setExactVisibleCount(undefined)
        return
      }
      // Match Tailwind's `sm` breakpoint: side-by-side layout stays single-line,
      // while stacked mobile layout wraps naturally.
      const singleLine = typeof window !== 'undefined' && typeof window.matchMedia === 'function'
        ? window.matchMedia('(min-width: 640px)').matches
        : false
      if (!singleLine) {
        setExactVisibleCount(undefined)
        return
      }

      const leadingWidth = leadingRef.current?.offsetWidth ?? 0
      const remaining = available - leadingWidth - (leadingWidth > 0 ? CHIP_GAP : 0)

      const tagNodes = measurer.querySelectorAll<HTMLElement>('[data-chip-measure="tag"]')
      const overflowNode = measurer.querySelector<HTMLElement>('[data-chip-measure="overflow"]')
      const tagWidths = Array.from(tagNodes, (node) => Math.ceil(node.getBoundingClientRect().width))
      const overflowWidth = overflowNode ? Math.ceil(overflowNode.getBoundingClientRect().width) : 34

      // Check whether all tags fit without an overflow trigger.
      let totalAll = 0
      for (let i = 0; i < tagWidths.length; i += 1) {
        totalAll += (i > 0 ? CHIP_GAP : 0) + tagWidths[i]
      }
      if (totalAll <= remaining) {
        setExactVisibleCount(tags.length)
        return
      }

      // Otherwise fit as many leading tags as still leave room for `+n`.
      let used = 0
      let visible = 0
      for (let i = 0; i < tagWidths.length; i += 1) {
        const nextUsed = used + (i > 0 ? CHIP_GAP : 0) + tagWidths[i]
        if (nextUsed + CHIP_GAP + overflowWidth <= remaining) {
          used = nextUsed
          visible = i + 1
        } else {
          break
        }
      }
      setExactVisibleCount(visible)
    }

    measure()
    if (typeof ResizeObserver === 'undefined') return
    const observer = new ResizeObserver(measure)
    observer.observe(row)
    if (leadingRef.current) observer.observe(leadingRef.current)
    return () => observer.disconnect()
  }, [tags])

  return (
    <div className="relative mt-2.5">
      <div ref={rowRef} className="flex flex-wrap items-center gap-1.5 sm:flex-nowrap">
        {leading && (
          <div ref={leadingRef} className="flex shrink-0 flex-wrap items-center gap-1.5 sm:flex-nowrap">
            {leading}
          </div>
        )}
        <OverflowTagList
          tags={tags}
          maxVisible={fallbackMaxVisible}
          exactVisibleCount={exactVisibleCount}
          onTagClick={onTagClick}
          prefix={prefix}
        />
      </div>

      {tags.length > 0 && (
        <div
          aria-hidden="true"
          className="pointer-events-none invisible absolute inset-x-0 top-0 overflow-hidden"
        >
          <div
            ref={measureRef}
            className="flex w-max items-center gap-1.5 whitespace-nowrap"
          >
            {tags.map((tag, index) => (
              <span
                key={getTagKey(tag, index)}
                data-chip-measure="tag"
                className="inline-flex min-h-7 shrink-0 items-center gap-1.5 rounded-md px-2 py-0.5 text-xs"
              >
                {prefix && <span className="font-mono text-[11px]">{prefix}</span>}
                <span>{getTagLabel(tag)}</span>
              </span>
            ))}
            <span
              data-chip-measure="overflow"
              className="inline-flex min-h-7 shrink-0 items-center justify-center rounded-md px-2 py-0.5 text-xs font-medium"
            >
              +{tags.length}
            </span>
          </div>
        </div>
      )}
    </div>
  )
}

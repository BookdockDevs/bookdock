import { useEffect, useState, type ReactNode } from 'react'

import { useTranslation } from '@/hooks/useTranslation'
import { cn } from '@/lib/utils'

import { ReaderOpeningIndicatorContext, useReaderOpeningIndicator } from './reader-opening-indicator-context'

// Keep the opening delay across source resolution and the first rendered page.
export function ReaderOpeningIndicatorProvider({ children }: { children: ReactNode }) {
  const [visible, setVisible] = useState(false)
  useEffect(() => {
    const timer = setTimeout(() => setVisible(true), 350)
    return () => clearTimeout(timer)
  }, [])
  return <ReaderOpeningIndicatorContext.Provider value={visible}>{children}</ReaderOpeningIndicatorContext.Provider>
}

export function ReaderLoadingBadge({ className }: { className?: string }) {
  return (
    <div
      className={cn('rounded-full bg-black/10 p-3 shadow-sm backdrop-blur-sm dark:bg-white/10', className)}
      aria-hidden="true"
    >
      <svg
        width="28"
        height="28"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.5"
        className="animate-spin text-[var(--bd-read-sub)]"
      >
        <path d="M21 12a9 9 0 11-6.219-8.56" />
      </svg>
    </div>
  )
}

export function ReaderOpeningStatus({ visible, label, children }: { visible: boolean; label: string; children?: ReactNode }) {
  return (
    <div
      role="status"
      aria-label={label}
      className={cn('flex flex-col items-center gap-3 transition-opacity duration-150 ease-in motion-reduce:transition-none', visible ? 'opacity-100' : 'opacity-0')}
    >
      {visible && <ReaderLoadingBadge />}
      {children}
    </div>
  )
}

/** Suspense fallback while the Reader chunk loads: without it the empty
 *  outlet shows the AppShell's light background — a white flash on first
 *  reader open per session */
export default function ReaderPending() {
  const _ = useTranslation()
  const showOpeningIndicator = useReaderOpeningIndicator()
  return (
    <div
      aria-busy="true"
      className="fixed inset-0 z-30 flex items-center justify-center"
      style={{ backgroundColor: 'var(--bd-read-bg)', color: 'var(--bd-read-text)' }}
    >
      <ReaderOpeningStatus visible={showOpeningIndicator} label={_('reader.openingBook')} />
    </div>
  )
}

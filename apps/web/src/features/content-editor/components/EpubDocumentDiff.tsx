import { useMemo, useState, type ReactNode } from 'react'

import { useTranslation } from '@/hooks/useTranslation'
import { cn } from '@/lib/utils'
import { extractEpubVisibleText } from '../lib/epub-document-adapter'
import { normalizeEpubLineEndings } from '../lib/epub-editor-draft'
import TextDiff from './TextDiff'

interface EpubDocumentDiffProps {
  before: string
  after: string
  headerTitle?: ReactNode
}

export default function EpubDocumentDiff({ before, after, headerTitle }: EpubDocumentDiffProps) {
  const _ = useTranslation()
  const beforeText = useMemo(() => (before ? extractEpubVisibleText(before) : ''), [before])
  const afterText = useMemo(() => (after ? extractEpubVisibleText(after) : ''), [after])
  const validText = beforeText !== null && afterText !== null
  const sourceOnly = !validText || beforeText === afterText
  const [viewMode, setViewMode] = useState<'prose' | 'source'>(() => (sourceOnly ? 'source' : 'prose'))

  const normalizedBefore = useMemo(() => normalizeEpubLineEndings(before), [before])
  const normalizedAfter = useMemo(() => normalizeEpubLineEndings(after), [after])
  const effectiveMode = sourceOnly ? 'source' : viewMode

  const modeSwitch = (
    <div
      role="group"
      aria-label={_('editor.diffViewMode')}
      className="inline-flex rounded-md border border-stone-200 bg-stone-100/80 p-0.5 text-xs dark:border-stone-700 dark:bg-stone-800/80"
    >
      <button
        type="button"
        aria-pressed={effectiveMode === 'prose'}
        disabled={sourceOnly}
        onClick={() => setViewMode('prose')}
        className={cn(
          'rounded px-2 py-0.5 transition-colors disabled:cursor-not-allowed disabled:opacity-40',
          effectiveMode === 'prose'
            ? 'bg-white font-medium text-stone-900 shadow-xs dark:bg-stone-700 dark:text-stone-100'
            : 'text-stone-500 hover:text-stone-800 dark:text-stone-400 dark:hover:text-stone-200',
        )}
      >
        {_('editor.diffViewProse')}
      </button>
      <button
        type="button"
        aria-pressed={effectiveMode === 'source'}
        onClick={() => setViewMode('source')}
        className={cn(
          'rounded px-2 py-0.5 transition-colors',
          effectiveMode === 'source'
            ? 'bg-white font-medium text-stone-900 shadow-xs dark:bg-stone-700 dark:text-stone-100'
            : 'text-stone-500 hover:text-stone-800 dark:text-stone-400 dark:hover:text-stone-200',
        )}
      >
        {_('editor.diffViewSource')}
      </button>
    </div>
  )

  return effectiveMode === 'source' ? (
    <TextDiff before={normalizedBefore} after={normalizedAfter} source headerTitle={headerTitle} headerExtra={modeSwitch} />
  ) : (
    <TextDiff before={beforeText ?? ''} after={afterText ?? ''} headerTitle={headerTitle} headerExtra={modeSwitch} />
  )
}

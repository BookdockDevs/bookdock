import { useMemo, useState } from 'react'

import { Button } from '@/components/ui/Button'
import Modal from '@/components/ui/Modal'
import { useTranslation } from '@/hooks/useTranslation'
import { cn } from '@/lib/utils'
import { getEpubEditorDiff, type EpubEditorDocumentDiff, type EpubEditorTocDiff } from '../lib/epub-editor-diff'
import {
  getEpubEditorDraftForHistoryDiff,
  getEpubEditorHistoryInfo,
  type EpubEditorDraftState,
  type EpubEditorTocEntry,
} from '../lib/epub-editor-draft'
import { splitTocHref } from '../lib/epub-editor-navigation'
import {
  DiffCompareSwitch,
  DiffHistoryActions,
  InlineTextDiff,
  LevelDiffBadge,
  OrderChangeList,
  type DiffCompareMode,
} from './DiffWidgets'
import EpubDocumentDiff from './EpubDocumentDiff'
import { WholeTextDiff } from './TextDiff'

const SPINE_ORDER_KEY = '__spine_order__'
const TOC_ORDER_KEY = '__toc_order__'

interface EpubEditorDiffModalProps {
  draft: EpubEditorDraftState
  saving: boolean
  initialView?: 'toc' | 'files'
  onClose: () => void
  onSave: () => void
  onDiscard?: () => void
  onApplyHistoryIndex?: (index: number) => void
  onExpandDocument?: (href: string | undefined) => void
  retryOriginal?: () => void
}

interface TocViewEntry {
  key: string
  title: string
  href: string
  order: number
  tocDiff: EpubEditorTocDiff | null
  docDiff: EpubEditorDocumentDiff | null
}

function fileNameFromHref(href: string): string {
  const clean = splitTocHref(href).documentHref
  return clean.split('/').at(-1) || clean || '未命名文件'
}

function tocLabel(id: string, draft: EpubEditorDraftState): string {
  const href = id.slice(0, id.lastIndexOf('\u0000'))
  const occurrence = Number(id.slice(id.lastIndexOf('\u0000') + 1))
  const matches = draft.tocEntries.filter((entry) => entry.href === href)
  return matches[occurrence]?.title ?? draft.baseline.tocEntries.filter((entry) => entry.href === href)[occurrence]?.title ?? href
}

function spineLabel(href: string): string {
  return fileNameFromHref(href)
}

function buildTocViewEntries(
  viewedDraft: EpubEditorDraftState,
  tocDiffs: readonly EpubEditorTocDiff[],
  docDiffs: readonly EpubEditorDocumentDiff[],
): TocViewEntry[] {
  const docByHref = new Map(docDiffs.map((doc) => [doc.href, doc]))
  const entries: TocViewEntry[] = []
  const coveredDocHrefs = new Set<string>()

  const tocOrderFor = (target: EpubEditorTocEntry | null, fallback: EpubEditorTocEntry | null): number => {
    if (target) {
      const idx = viewedDraft.tocEntries.findIndex(
        (entry) => entry.href === target.href && entry.title === target.title && entry.level === target.level,
      )
      if (idx >= 0) return idx
    }
    if (fallback) {
      const idx = viewedDraft.baseline.tocEntries.findIndex(
        (entry) => entry.href === fallback.href && entry.title === fallback.title && entry.level === fallback.level,
      )
      if (idx >= 0) return idx
    }
    return Number.MAX_SAFE_INTEGER
  }

  for (const tocDiff of tocDiffs) {
    const refEntry = tocDiff.after ?? tocDiff.before
    const rawHref = refEntry?.href ?? ''
    const docHref = splitTocHref(rawHref).documentHref
    const docDiff = docByHref.get(docHref) ?? null
    if (docDiff) coveredDocHrefs.add(docHref)
    entries.push({
      key: `toc:${tocDiff.id}`,
      title: tocDiff.after?.title || tocDiff.before?.title || fileNameFromHref(rawHref),
      href: rawHref,
      order: tocOrderFor(tocDiff.after, tocDiff.before),
      tocDiff,
      docDiff,
    })
  }

  // Also include TOC entries whose own title/level did not change, but whose linked document did change.
  const findTocWithIndex = (href: string): { entry: EpubEditorTocEntry; order: number } | undefined => {
    const currentIdx = viewedDraft.tocEntries.findIndex((entry) => splitTocHref(entry.href).documentHref === href)
    if (currentIdx >= 0) return { entry: viewedDraft.tocEntries[currentIdx]!, order: currentIdx }
    const baseIdx = viewedDraft.baseline.tocEntries.findIndex((entry) => splitTocHref(entry.href).documentHref === href)
    if (baseIdx >= 0) return { entry: viewedDraft.baseline.tocEntries[baseIdx]!, order: baseIdx }
    return undefined
  }

  for (const docDiff of docDiffs) {
    if (coveredDocHrefs.has(docDiff.href)) continue
    const found = findTocWithIndex(docDiff.href)
    if (!found) continue
    entries.push({
      key: `doc:${docDiff.id}`,
      title: found.entry.title || fileNameFromHref(docDiff.href),
      href: found.entry.href,
      order: found.order,
      tocDiff: null,
      docDiff,
    })
  }

  entries.sort((a, b) => a.order - b.order)
  return entries
}

export default function EpubEditorDiffModal({
  draft,
  saving,
  initialView,
  onClose,
  onSave,
  onDiscard,
  onApplyHistoryIndex,
  onExpandDocument,
  retryOriginal,
}: EpubEditorDiffModalProps) {
  const _ = useTranslation()
  const { totalSteps, currentIndex } = getEpubEditorHistoryInfo(draft)
  const [previewIndex, setPreviewIndex] = useState(currentIndex)
  const [compareMode, setCompareMode] = useState<DiffCompareMode>('baseline')
  const [preferredTab, setPreferredTab] = useState<'toc' | 'files'>(initialView ?? 'toc')
  const [selectedKeyByTab, setSelectedKeyByTab] = useState<{ toc: string | null; files: string | null }>({
    toc: null,
    files: null,
  })

  const clampedPreviewIndex = Math.max(0, Math.min(previewIndex, totalSteps - 1))
  const effectiveCompareMode: DiffCompareMode = clampedPreviewIndex === 0 ? 'baseline' : compareMode
  const isPreviewingHistory = clampedPreviewIndex !== currentIndex

  const viewedDraft = useMemo(
    () => getEpubEditorDraftForHistoryDiff(draft, clampedPreviewIndex, effectiveCompareMode),
    [draft, clampedPreviewIndex, effectiveCompareMode],
  )
  const diff = useMemo(() => getEpubEditorDiff(viewedDraft), [viewedDraft])

  const tocViewEntries = useMemo(
    () => buildTocViewEntries(viewedDraft, diff.tocEntries, diff.documents),
    [viewedDraft, diff.tocEntries, diff.documents],
  )

  const tocCount = tocViewEntries.length + Number(diff.tocReordered)
  const filesCount = diff.documents.length + Number(diff.spineReordered)
  const activeTab: 'toc' | 'files' =
    preferredTab === 'toc'
      ? (tocCount > 0 ? 'toc' : filesCount > 0 ? 'files' : 'toc')
      : (filesCount > 0 ? 'files' : tocCount > 0 ? 'toc' : 'files')

  const validTocKeys = new Set<string>([
    ...tocViewEntries.map((item) => item.key),
    ...(diff.tocReordered ? [TOC_ORDER_KEY] : []),
  ])
  const validFileKeys = new Set<string>([
    ...diff.documents.map((item) => item.id),
    ...(diff.spineReordered ? [SPINE_ORDER_KEY] : []),
  ])

  const defaultTocKey = tocViewEntries[0]?.key ?? (diff.tocReordered ? TOC_ORDER_KEY : null)
  const defaultFileKey = diff.documents[0]?.id ?? (diff.spineReordered ? SPINE_ORDER_KEY : null)

  const selectedTocKey = selectedKeyByTab.toc && validTocKeys.has(selectedKeyByTab.toc) ? selectedKeyByTab.toc : defaultTocKey
  const selectedFileKey = selectedKeyByTab.files && validFileKeys.has(selectedKeyByTab.files) ? selectedKeyByTab.files : defaultFileKey

  const selectedTocItem = activeTab === 'toc' ? tocViewEntries.find((item) => item.key === selectedTocKey) ?? null : null
  const selectedDoc = activeTab === 'files' ? diff.documents.find((item) => item.id === selectedFileKey) ?? null : null

  function selectTocItem(item: TocViewEntry) {
    setPreferredTab('toc')
    setSelectedKeyByTab((prev) => ({ ...prev, toc: item.key }))
    if (item.docDiff) onExpandDocument?.(item.docDiff.href)
  }

  function selectFileItem(key: string, href?: string) {
    setPreferredTab('files')
    setSelectedKeyByTab((prev) => ({ ...prev, files: key }))
    onExpandDocument?.(href)
  }

  const spineOrderItems = useMemo(
    () => diff.spineOrderChanges.map((item) => ({
      id: item.id,
      title: spineLabel(item.href),
      beforeIndex: item.beforeIndex,
      afterIndex: item.afterIndex,
    })),
    [diff.spineOrderChanges],
  )

  const tocOrderItems = useMemo(
    () => diff.tocOrderChanges.map((item) => ({
      id: item.id,
      title: tocLabel(item.id, viewedDraft),
      beforeIndex: item.beforeIndex,
      afterIndex: item.afterIndex,
    })),
    [diff.tocOrderChanges, viewedDraft],
  )

  function renderDocumentDiff(doc: EpubEditorDocumentDiff, headingLabel: string, showHrefBadge: boolean) {
    const isModifiedLoaded = Boolean(
      doc.before
      && doc.after
      && !doc.before.unloaded
      && !doc.after.unloaded,
    )
    const docHeader = (
      <>
        <span className="min-w-0 truncate">{headingLabel}</span>
        {showHrefBadge && headingLabel !== doc.href && (
          <span className="shrink-0 rounded bg-stone-200/70 px-1.5 py-0.5 font-mono text-[11px] font-normal text-stone-500 dark:bg-stone-800 dark:text-stone-400">
            {doc.href}
          </span>
        )}
      </>
    )

    if (isModifiedLoaded) {
      return (
        <EpubDocumentDiff
          before={doc.before!.content}
          after={doc.after!.content}
          headerTitle={docHeader}
        />
      )
    }

    if (doc.before?.unloaded || doc.after?.unloaded) {
      return (
        <>
          <div className="flex shrink-0 flex-wrap items-center justify-between gap-2 text-sm font-semibold text-stone-800 dark:text-stone-100">
            {docHeader}
          </div>
          {retryOriginal ? <Button variant="secondary" onClick={retryOriginal}>{_('common.retry')}</Button>
            : <p role="status" className="text-xs text-stone-500 animate-deferred-loading">{_('editor.loadingContent')}</p>}
        </>
      )
    }

    return (
      <WholeTextDiff
        kind={doc.after ? 'added' : 'deleted'}
        title={headingLabel}
        positionLabel={doc.href}
        content={(doc.after ?? doc.before)?.content ?? ''}
      />
    )
  }

  return (
    <Modal
      title={_('editor.diffTitle') || '草稿修改差异'}
      titleExtra={
        <DiffCompareSwitch
          totalSteps={totalSteps}
          previewIndex={clampedPreviewIndex}
          compareMode={effectiveCompareMode}
          changeCount={diff.changeCount}
          onCompareModeChange={setCompareMode}
        />
      }
      actions={
        <DiffHistoryActions
          totalSteps={totalSteps}
          previewIndex={clampedPreviewIndex}
          onPreviewIndexChange={setPreviewIndex}
        />
      }
      onClose={onClose}
      size="4xl"
      panelClassName="h-[min(42rem,82dvh)]"
      contentClassName="flex flex-col overflow-hidden! pt-3! pb-2!"
      footer={<>
        {!isPreviewingHistory && onDiscard && diff.changeCount > 0 ? (
          <Button
            type="button"
            variant="secondary"
            disabled={saving}
            onClick={onDiscard}
            className="!border-red-200/90 !text-red-600 hover:!border-red-300 hover:!bg-red-50/80 hover:!text-red-700 dark:!border-red-900/60 dark:!text-red-400 dark:hover:!border-red-800 dark:hover:!bg-red-950/40 dark:hover:!text-red-300"
          >
            {_('editor.discard') || '放弃草稿'}
          </Button>
        ) : (
          <span />
        )}
        <div className="ml-auto flex justify-end gap-2">
          <Button variant="secondary" onClick={onClose}>{_('library.cancel') || '关闭'}</Button>
          {isPreviewingHistory && onApplyHistoryIndex ? (
            <Button variant="primary" disabled={saving} onClick={() => onApplyHistoryIndex(clampedPreviewIndex)}>
              {_('editor.diffApplyHistory')}
            </Button>
          ) : (
            diff.changeCount > 0 && (
              <Button variant="primary" disabled={saving} onClick={onSave}>
                {saving ? (_('editor.saving') || '保存中…') : (_('editor.save') || '保存')}
              </Button>
            )
          )}
        </div>
      </>}
    >
      <div className="flex min-h-0 flex-1 flex-col gap-3">
        {diff.changeCount === 0 ? (
          <div className="my-auto py-12 text-center text-sm text-stone-400">
            {effectiveCompareMode === 'step'
              ? _('editor.diffNoStepChanges')
              : (_('editor.diffNoChanges') || '当前草稿与已保存版本一致，没有修改。')}
          </div>
        ) : (
          <div className="grid min-h-0 min-w-0 flex-1 grid-cols-1 grid-rows-[auto_minmax(0,1fr)] gap-3 md:grid-cols-[minmax(0,220px)_minmax(0,1fr)] md:grid-rows-1">
            <div className="flex max-h-40 min-h-0 min-w-0 flex-col gap-2 overflow-hidden md:max-h-none md:border-r md:border-stone-200/80 md:pr-3 dark:md:border-stone-800">
              <div
                role="tablist"
                aria-label={_('editor.diffEpubSections')}
                className="flex shrink-0 items-stretch gap-4 border-b border-stone-200/80 px-1 dark:border-stone-800"
              >
                <button
                  type="button"
                  role="tab"
                  aria-selected={activeTab === 'toc'}
                  disabled={tocCount === 0}
                  onClick={() => setPreferredTab('toc')}
                  className={cn(
                    '-mb-px inline-flex items-center gap-1.5 border-b-2 px-0.5 py-1.5 text-xs transition-colors disabled:cursor-not-allowed disabled:opacity-40',
                    activeTab === 'toc'
                      ? 'border-stone-900 font-semibold text-stone-900 dark:border-stone-100 dark:text-stone-100'
                      : 'border-transparent text-stone-500 hover:text-stone-800 dark:text-stone-400 dark:hover:text-stone-200',
                  )}
                >
                  <span>{_('editor.diffTabToc')}</span>
                  {tocCount > 0 && (
                    <span className="rounded-full bg-stone-100 px-1.5 py-0.5 text-[10px] leading-none tabular-nums text-stone-500 dark:bg-stone-800 dark:text-stone-400">
                      {tocCount}
                    </span>
                  )}
                </button>
                <button
                  type="button"
                  role="tab"
                  aria-selected={activeTab === 'files'}
                  disabled={filesCount === 0}
                  onClick={() => setPreferredTab('files')}
                  className={cn(
                    '-mb-px inline-flex items-center gap-1.5 border-b-2 px-0.5 py-1.5 text-xs transition-colors disabled:cursor-not-allowed disabled:opacity-40',
                    activeTab === 'files'
                      ? 'border-stone-900 font-semibold text-stone-900 dark:border-stone-100 dark:text-stone-100'
                      : 'border-transparent text-stone-500 hover:text-stone-800 dark:text-stone-400 dark:hover:text-stone-200',
                  )}
                >
                  <span>{_('editor.diffTabFiles')}</span>
                  {filesCount > 0 && (
                    <span className="rounded-full bg-stone-100 px-1.5 py-0.5 text-[10px] leading-none tabular-nums text-stone-500 dark:bg-stone-800 dark:text-stone-400">
                      {filesCount}
                    </span>
                  )}
                </button>
              </div>

              <div className="flex min-h-0 flex-1 flex-col gap-1 overflow-y-auto pr-1 custom-scrollbar">
                {activeTab === 'toc' && (
                  <>
                    {diff.tocReordered && (
                      <button
                        type="button"
                        aria-pressed={selectedTocKey === TOC_ORDER_KEY}
                        onClick={() => {
                          setPreferredTab('toc')
                          setSelectedKeyByTab((prev) => ({ ...prev, toc: TOC_ORDER_KEY }))
                        }}
                        className={cn(
                          'relative flex w-full items-center justify-between gap-2 rounded-lg py-1.5 pl-3 pr-2 text-left text-sm transition-colors',
                          selectedTocKey === TOC_ORDER_KEY
                            ? 'bg-stone-200/75 font-medium text-stone-900 dark:bg-stone-800 dark:text-stone-100'
                            : 'text-stone-600 hover:bg-stone-100/80 dark:text-stone-400 dark:hover:bg-stone-800/50',
                        )}
                      >
                        {selectedTocKey === TOC_ORDER_KEY && (
                          <span aria-hidden="true" className="absolute inset-y-1.5 left-1 w-0.5 rounded-full bg-stone-900 dark:bg-stone-100" />
                        )}
                        <span className="truncate">{_('editor.diffTocOrderTitle')}</span>
                        <span className="shrink-0 rounded bg-amber-100/90 px-1.5 py-0.5 text-[11px] font-normal tabular-nums text-amber-800 dark:bg-amber-950/70 dark:text-amber-300">
                          {diff.tocOrderChanges.length}
                        </span>
                      </button>
                    )}

                    {tocViewEntries.map((item) => {
                      const isSelected = selectedTocKey === item.key
                      const isDeleted = Boolean(item.tocDiff && !item.tocDiff.after)
                      const titleChanged = Boolean(item.tocDiff?.before && item.tocDiff?.after && item.tocDiff.before.title !== item.tocDiff.after.title)
                      const levelChanged = Boolean(item.tocDiff?.before && item.tocDiff?.after && item.tocDiff.before.level !== item.tocDiff.after.level)
                      const tags = [
                        item.tocDiff && !item.tocDiff.before && { label: _('editor.tagAdded') || '新增', tone: 'added' as const },
                        isDeleted && { label: _('editor.tagDeleted') || '删除', tone: 'deleted' as const },
                        item.docDiff && { label: _('editor.tagBody') || '正文', tone: 'body' as const },
                        titleChanged && { label: _('editor.tagTitle') || '标题', tone: 'meta' as const },
                        levelChanged && { label: _('editor.tagLevel') || '层级', tone: 'meta' as const },
                      ].filter((t): t is { label: string; tone: 'added' | 'deleted' | 'meta' | 'body' } => Boolean(t))
                      const primaryTag = tags[0]
                      const extraTagCount = tags.length - 1
                      const tagsTooltip = tags.map((tag) => tag.label).join(' · ')

                      return (
                        <button
                          key={item.key}
                          type="button"
                          aria-pressed={isSelected}
                          onClick={() => selectTocItem(item)}
                          className={cn(
                            'relative flex w-full items-center justify-between gap-2 rounded-lg py-1.5 pl-3 pr-2 text-left text-sm transition-colors',
                            isSelected
                              ? 'bg-stone-200/75 font-medium text-stone-900 dark:bg-stone-800 dark:text-stone-100'
                              : 'text-stone-600 hover:bg-stone-100/80 dark:text-stone-400 dark:hover:bg-stone-800/50',
                          )}
                        >
                          {isSelected && (
                            <span aria-hidden="true" className="absolute inset-y-1.5 left-1 w-0.5 rounded-full bg-stone-900 dark:bg-stone-100" />
                          )}
                          <span className={cn('min-w-0 flex-1 truncate', isDeleted && 'text-stone-400 line-through dark:text-stone-500')}>
                            {item.title}
                          </span>
                          {primaryTag && (
                            <div title={extraTagCount > 0 ? tagsTooltip : undefined} className="flex shrink-0 items-center gap-1">
                              <span
                                className={cn(
                                  'rounded text-[11px] font-normal leading-tight',
                                  primaryTag.tone === 'added' && 'bg-emerald-100/90 px-1.5 py-0.5 text-emerald-700 dark:bg-emerald-950/70 dark:text-emerald-300',
                                  primaryTag.tone === 'deleted' && 'bg-red-100/90 px-1.5 py-0.5 text-red-700 dark:bg-red-950/70 dark:text-red-300',
                                  (primaryTag.tone === 'meta' || primaryTag.tone === 'body') && 'px-1 py-0.5 text-stone-400 dark:text-stone-500',
                                )}
                              >
                                {primaryTag.label}
                              </span>
                              {extraTagCount > 0 && (
                                <span className="text-[11px] font-normal tabular-nums text-stone-400 dark:text-stone-500">
                                  +{extraTagCount}
                                </span>
                              )}
                            </div>
                          )}
                        </button>
                      )
                    })}
                  </>
                )}

                {activeTab === 'files' && (
                  <>
                    {diff.spineReordered && (
                      <button
                        type="button"
                        aria-pressed={selectedFileKey === SPINE_ORDER_KEY}
                        onClick={() => selectFileItem(SPINE_ORDER_KEY)}
                        className={cn(
                          'relative flex w-full items-center justify-between gap-2 rounded-lg py-1.5 pl-3 pr-2 text-left text-sm transition-colors',
                          selectedFileKey === SPINE_ORDER_KEY
                            ? 'bg-stone-200/75 font-medium text-stone-900 dark:bg-stone-800 dark:text-stone-100'
                            : 'text-stone-600 hover:bg-stone-100/80 dark:text-stone-400 dark:hover:bg-stone-800/50',
                        )}
                      >
                        {selectedFileKey === SPINE_ORDER_KEY && (
                          <span aria-hidden="true" className="absolute inset-y-1.5 left-1 w-0.5 rounded-full bg-stone-900 dark:bg-stone-100" />
                        )}
                        <span className="truncate">{_('editor.diffSpineOrderTitle')}</span>
                        <span className="shrink-0 rounded bg-amber-100/90 px-1.5 py-0.5 text-[11px] font-normal tabular-nums text-amber-800 dark:bg-amber-950/70 dark:text-amber-300">
                          {diff.spineOrderChanges.length}
                        </span>
                      </button>
                    )}

                    {diff.documents.map((item) => {
                      const fileName = fileNameFromHref(item.href)
                      const isSelected = selectedFileKey === item.id
                      const isDeleted = !item.after
                      const tag = item.before && item.after
                        ? { label: _('editor.tagBody') || '正文', tone: 'body' as const }
                        : item.after
                          ? { label: _('editor.tagAdded') || '新增', tone: 'added' as const }
                          : { label: _('editor.tagDeleted') || '删除', tone: 'deleted' as const }

                      return (
                        <button
                          key={item.id}
                          type="button"
                          title={item.href}
                          aria-pressed={isSelected}
                          onClick={() => selectFileItem(item.id, item.href)}
                          className={cn(
                            'relative flex w-full items-center justify-between gap-2 rounded-lg py-1.5 pl-3 pr-2 text-left text-sm transition-colors',
                            isSelected
                              ? 'bg-stone-200/75 font-medium text-stone-900 dark:bg-stone-800 dark:text-stone-100'
                              : 'text-stone-600 hover:bg-stone-100/80 dark:text-stone-400 dark:hover:bg-stone-800/50',
                          )}
                        >
                          {isSelected && (
                            <span aria-hidden="true" className="absolute inset-y-1.5 left-1 w-0.5 rounded-full bg-stone-900 dark:bg-stone-100" />
                          )}
                          <span className={cn('min-w-0 flex-1 truncate font-mono text-xs', isDeleted && 'text-stone-400 line-through dark:text-stone-500')}>
                            {fileName}
                          </span>
                          <span
                            className={cn(
                              'shrink-0 rounded text-[11px] font-normal leading-tight',
                              tag.tone === 'added' && 'bg-emerald-100/90 px-1.5 py-0.5 text-emerald-700 dark:bg-emerald-950/70 dark:text-emerald-300',
                              tag.tone === 'deleted' && 'bg-red-100/90 px-1.5 py-0.5 text-red-700 dark:bg-red-950/70 dark:text-red-300',
                              tag.tone === 'body' && 'px-1 py-0.5 text-stone-400 dark:text-stone-500',
                            )}
                          >
                            {tag.label}
                          </span>
                        </button>
                      )
                    })}
                  </>
                )}
              </div>
            </div>

            <div
              key={`${activeTab}:${activeTab === 'toc' ? selectedTocKey : selectedFileKey}`}
              className="flex min-h-0 min-w-0 flex-col gap-2.5 overflow-hidden"
            >
              {activeTab === 'toc' && selectedTocKey === TOC_ORDER_KEY && diff.tocReordered && (
                <div className="min-h-0 flex-1 overflow-y-auto pr-1 custom-scrollbar">
                  <OrderChangeList title={_('editor.diffTocOrderTitle')} items={tocOrderItems} unitWord="项" />
                </div>
              )}

              {activeTab === 'toc' && selectedTocItem && (() => {
                const { tocDiff, docDiff, title, href } = selectedTocItem
                const hasTocMeta = Boolean(tocDiff)

                if (!hasTocMeta && docDiff) {
                  return renderDocumentDiff(docDiff, title, true)
                }

                return (
                  <>
                    <div className="flex shrink-0 flex-wrap items-center justify-between gap-2">
                      <span className="min-w-0 truncate text-sm font-semibold text-stone-800 dark:text-stone-100">
                        {title}
                      </span>
                      {href && (
                        <span className="shrink-0 rounded bg-stone-100 px-1.5 py-0.5 font-mono text-[11px] text-stone-500 dark:bg-stone-800 dark:text-stone-400">
                          {href}
                        </span>
                      )}
                    </div>

                    {tocDiff && (!tocDiff.before || !tocDiff.after ? (
                      <div
                        className={cn(
                          'shrink-0 rounded-lg border p-3.5 text-sm',
                          tocDiff.after
                            ? 'border-emerald-200/80 bg-emerald-50/50 text-emerald-900 dark:border-emerald-900/60 dark:bg-emerald-950/30 dark:text-emerald-200'
                            : 'border-red-200/80 bg-red-50/50 text-red-900 dark:border-red-900/60 dark:bg-red-950/30 dark:text-red-200',
                        )}
                      >
                        <div className="flex items-center gap-2 text-xs font-semibold">
                          <span>{_(tocDiff.after ? 'editor.tagAdded' : 'editor.tagDeleted')}</span>
                          <span className="font-normal opacity-80">H{(tocDiff.after ?? tocDiff.before)!.level}</span>
                        </div>
                        <div className="mt-1.5 font-medium">{(tocDiff.after ?? tocDiff.before)!.title}</div>
                      </div>
                    ) : (
                      <div className="flex shrink-0 flex-col gap-2.5 rounded-lg border border-stone-200 bg-stone-50/70 p-3 dark:border-stone-800 dark:bg-stone-900/50">
                        {tocDiff.before.title !== tocDiff.after.title && (
                          <div className="flex flex-wrap items-baseline gap-2 text-xs">
                            <span className="w-10 shrink-0 font-medium text-stone-400 dark:text-stone-500">
                              {_('editor.tagTitle') || '标题'}
                            </span>
                            <div className="min-w-0 flex-1 text-sm text-stone-800 dark:text-stone-200">
                              <InlineTextDiff before={tocDiff.before.title} after={tocDiff.after.title} />
                            </div>
                          </div>
                        )}
                        {tocDiff.before.level !== tocDiff.after.level && (
                          <div className="flex flex-wrap items-center gap-2 text-xs">
                            <span className="w-10 shrink-0 font-medium text-stone-400 dark:text-stone-500">
                              {_('editor.tagLevel') || '层级'}
                            </span>
                            <LevelDiffBadge before={tocDiff.before.level} after={tocDiff.after.level} base={1} />
                          </div>
                        )}
                      </div>
                    ))}

                    {docDiff && renderDocumentDiff(docDiff, _('editor.tagBody') || '正文', false)}
                  </>
                )
              })()}

              {activeTab === 'files' && selectedFileKey === SPINE_ORDER_KEY && diff.spineReordered && (
                <div className="min-h-0 flex-1 overflow-y-auto pr-1 custom-scrollbar">
                  <OrderChangeList title={_('editor.diffSpineOrderTitle')} items={spineOrderItems} unitWord="项" />
                </div>
              )}

              {activeTab === 'files' && selectedDoc && renderDocumentDiff(selectedDoc, fileNameFromHref(selectedDoc.href), true)}
            </div>
          </div>
        )}
      </div>
    </Modal>
  )
}

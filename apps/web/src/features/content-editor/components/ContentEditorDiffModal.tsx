import { memo, useMemo, useState } from 'react'

import { Button } from '@/components/ui/Button'
import Modal from '@/components/ui/Modal'
import { useTranslation } from '@/hooks/useTranslation'
import { cn } from '@/lib/utils'
import {
  getEditorDraftDiff,
  getEditorDraftForHistoryDiff,
  getEditorDraftHistoryInfo,
  type EditorDraft,
  type EditorTocRuleSelection,
} from '../lib/editor-draft'
import {
  DiffCompareSwitch,
  DiffHistoryActions,
  InlineTextDiff,
  LevelDiffBadge,
  OrderChangeList,
  type DiffCompareMode,
} from './DiffWidgets'
import TextDiff, { WholeTextDiff } from './TextDiff'

const RULE_ITEM_KEY = '__rule__'
const ORDER_ITEM_KEY = '__order__'

interface ContentEditorDiffModalProps {
  open: boolean
  draft: EditorDraft
  resolveRuleLabel: (selection: EditorTocRuleSelection, fallback: string | null) => string | null
  onClose: () => void
  onSave?: () => void
  onDiscard?: () => void
  onApplyHistoryIndex?: (index: number) => void
  saving?: boolean
  onSelectDifference?: (id: string) => void
  retryOriginal?: () => void
}

function sameTocRuleSelection(left: EditorTocRuleSelection, right: EditorTocRuleSelection): boolean {
  return left.ruleId === right.ruleId && left.label === right.label && left.auto === right.auto
    && (left.patterns === right.patterns || Boolean(left.patterns && right.patterns
      && left.patterns.length === right.patterns.length
      && left.patterns.every((pattern, index) => {
        const other = right.patterns![index]!
        return pattern.level === other.level && pattern.regex === other.regex
          && pattern.replacement === other.replacement && pattern.enabled === other.enabled
      })))
}

export const ContentEditorDiffModal = memo(function ContentEditorDiffModal({
  open,
  draft,
  resolveRuleLabel,
  onClose,
  onSave,
  onDiscard,
  onApplyHistoryIndex,
  saving,
  onSelectDifference,
  retryOriginal,
}: ContentEditorDiffModalProps) {
  const _ = useTranslation()
  const { totalSteps, currentIndex } = getEditorDraftHistoryInfo(draft)
  const [previewIndex, setPreviewIndex] = useState(currentIndex)
  const [compareMode, setCompareMode] = useState<DiffCompareMode>('baseline')
  const [activeKey, setActiveKey] = useState<string | null>(null)

  const clampedPreviewIndex = Math.max(0, Math.min(previewIndex, totalSteps - 1))
  const effectiveCompareMode: DiffCompareMode = clampedPreviewIndex === 0 ? 'baseline' : compareMode
  const isPreviewingHistory = clampedPreviewIndex !== currentIndex

  const viewedDraft = useMemo(
    () => getEditorDraftForHistoryDiff(draft, clampedPreviewIndex, effectiveCompareMode),
    [draft, clampedPreviewIndex, effectiveCompareMode],
  )
  const differences = useMemo(() => getEditorDraftDiff(viewedDraft), [viewedDraft])
  const ruleChanged = !sameTocRuleSelection(viewedDraft.baselineTocRuleSelection, viewedDraft.tocRuleSelection)
  const baselineRuleLabel = resolveRuleLabel(
    viewedDraft.baselineTocRuleSelection,
    viewedDraft.baselineTocRuleSelection.ruleId ? '旧目录规则' : null,
  )
  const currentRuleLabel = resolveRuleLabel(viewedDraft.tocRuleSelection, viewedDraft.tocRuleSelection.ruleId)

  const orderChanges = useMemo(
    () => differences
      .filter((item) => item.orderChanged && item.beforeIndex !== null && item.afterIndex !== null)
      .map((item) => ({
        id: item.id,
        title: item.after?.title || item.before?.title || '未命名章节',
        beforeIndex: item.beforeIndex!,
        afterIndex: item.afterIndex!,
      })),
    [differences],
  )

  const chapterDiffs = useMemo(
    () => differences.filter((item) => !item.before || !item.after || item.titleChanged || item.levelChanged || item.contentChanged),
    [differences],
  )

  if (!open) return null

  const hasOrderSummary = orderChanges.length > 0
  const validKeys = new Set<string>([
    ...chapterDiffs.map((d) => d.id),
    ...(ruleChanged ? [RULE_ITEM_KEY] : []),
    ...(hasOrderSummary ? [ORDER_ITEM_KEY] : []),
  ])
  const defaultKey = chapterDiffs[0]?.id ?? (ruleChanged ? RULE_ITEM_KEY : hasOrderSummary ? ORDER_ITEM_KEY : null)
  const selectedKey = activeKey && validKeys.has(activeKey) ? activeKey : defaultKey
  const selectedDiff = chapterDiffs.find((d) => d.id === selectedKey) ?? null
  const wholeChapter = selectedDiff && (!selectedDiff.before || !selectedDiff.after) ? selectedDiff.after ?? selectedDiff.before : null
  const totalChanges = chapterDiffs.length + (ruleChanged ? 1 : 0) + (hasOrderSummary ? 1 : 0)

  const addedCount = chapterDiffs.filter((d) => !d.before && d.after).length
  const deletedCount = chapterDiffs.filter((d) => d.before && !d.after).length
  const modifiedCount = chapterDiffs.length - addedCount - deletedCount

  function handleSelectKey(key: string) {
    setActiveKey(key)
    if (key !== RULE_ITEM_KEY && key !== ORDER_ITEM_KEY) {
      onSelectDifference?.(key)
    }
  }

  return (
    <Modal
      title={_('editor.diffTitle') || '草稿修改差异'}
      titleExtra={
        <DiffCompareSwitch
          totalSteps={totalSteps}
          previewIndex={clampedPreviewIndex}
          compareMode={effectiveCompareMode}
          changeCount={totalChanges}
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
        {!isPreviewingHistory && onDiscard && totalChanges > 0 ? (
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
          <Button variant="secondary" onClick={onClose}>
            {_('library.cancel') || '关闭'}
          </Button>
          {isPreviewingHistory && onApplyHistoryIndex ? (
            <Button
              variant="primary"
              disabled={saving}
              onClick={() => onApplyHistoryIndex(clampedPreviewIndex)}
            >
              {_('editor.diffApplyHistory')}
            </Button>
          ) : (
            onSave && totalChanges > 0 && (
              <Button variant="primary" disabled={saving} onClick={onSave}>
                {saving ? (_('editor.saving') || '保存中…') : (_('editor.save') || '保存')}
              </Button>
            )
          )}
        </div>
      </>}
    >
      <div className="flex min-h-0 flex-1 flex-col gap-3">
        {totalChanges === 0 ? (
          <div className="my-auto py-12 text-center text-sm text-stone-400">
            {effectiveCompareMode === 'step'
              ? _('editor.diffNoStepChanges')
              : (_('editor.diffNoChanges') || '当前草稿与已保存版本一致，没有修改。')}
          </div>
        ) : (
          <div className="grid min-h-0 min-w-0 flex-1 grid-cols-1 grid-rows-[auto_minmax(0,1fr)] gap-3 md:grid-cols-[minmax(0,210px)_minmax(0,1fr)] md:grid-rows-1">
            <div className="flex max-h-36 min-h-0 min-w-0 flex-col gap-2 overflow-y-auto pr-1 custom-scrollbar md:max-h-none md:border-r md:border-stone-200/80 md:pr-3 dark:md:border-stone-800">
              {(ruleChanged || hasOrderSummary) && (
                <div className="flex flex-col gap-1">
                  {chapterDiffs.length > 0 && (
                    <div className="px-2 text-[11px] font-medium text-stone-400 dark:text-stone-500">
                      {_('editor.diffGroupStructure')}
                    </div>
                  )}
                  {ruleChanged && (
                    <button
                      type="button"
                      aria-pressed={selectedKey === RULE_ITEM_KEY}
                      onClick={() => handleSelectKey(RULE_ITEM_KEY)}
                      className={cn(
                        'relative flex w-full items-center justify-between gap-2 rounded-lg py-1.5 pl-3 pr-2 text-left text-sm transition-colors',
                        selectedKey === RULE_ITEM_KEY
                          ? 'bg-stone-200/75 font-medium text-stone-900 dark:bg-stone-800 dark:text-stone-100'
                          : 'text-stone-600 hover:bg-stone-100/80 dark:text-stone-400 dark:hover:bg-stone-800/50',
                      )}
                    >
                      {selectedKey === RULE_ITEM_KEY && (
                        <span aria-hidden="true" className="absolute inset-y-1.5 left-1 w-0.5 rounded-full bg-stone-900 dark:bg-stone-100" />
                      )}
                      <span className="truncate">{_('editor.tagRule') || '目录规则'}</span>
                      <span className="shrink-0 rounded bg-sky-100/90 px-1.5 py-0.5 text-[11px] font-normal text-sky-700 dark:bg-sky-950/70 dark:text-sky-300">
                        {_('editor.diffRuleChangedBadge')}
                      </span>
                    </button>
                  )}
                  {hasOrderSummary && (
                    <button
                      type="button"
                      aria-pressed={selectedKey === ORDER_ITEM_KEY}
                      onClick={() => handleSelectKey(ORDER_ITEM_KEY)}
                      className={cn(
                        'relative flex w-full items-center justify-between gap-2 rounded-lg py-1.5 pl-3 pr-2 text-left text-sm transition-colors',
                        selectedKey === ORDER_ITEM_KEY
                          ? 'bg-stone-200/75 font-medium text-stone-900 dark:bg-stone-800 dark:text-stone-100'
                          : 'text-stone-600 hover:bg-stone-100/80 dark:text-stone-400 dark:hover:bg-stone-800/50',
                      )}
                    >
                      {selectedKey === ORDER_ITEM_KEY && (
                        <span aria-hidden="true" className="absolute inset-y-1.5 left-1 w-0.5 rounded-full bg-stone-900 dark:bg-stone-100" />
                      )}
                      <span className="truncate">{_('editor.diffChapterOrderTitle')}</span>
                      <span className="shrink-0 rounded bg-amber-100/90 px-1.5 py-0.5 text-[11px] font-normal tabular-nums text-amber-800 dark:bg-amber-950/70 dark:text-amber-300">
                        {orderChanges.length}
                      </span>
                    </button>
                  )}
                </div>
              )}

              {chapterDiffs.length > 0 && (
                <div className={cn('flex flex-col gap-1', (ruleChanged || hasOrderSummary) && 'border-t border-stone-200/70 pt-2 dark:border-stone-800')}>
                  {(ruleChanged || hasOrderSummary) && (
                    <div className="px-2 text-[11px] font-medium text-stone-400 dark:text-stone-500">
                      {_('editor.diffGroupChapters')}
                    </div>
                  )}
                  {chapterDiffs.map((diff) => {
                    const title = diff.after?.title || diff.before?.title || '未命名章节'
                    const isSelected = selectedKey === diff.id
                    const tags = [
                      !diff.before && { label: _('editor.tagAdded') || '新增', tone: 'added' as const },
                      !diff.after && { label: _('editor.tagDeleted') || '删除', tone: 'deleted' as const },
                      diff.contentChanged && { label: _('editor.tagBody') || '正文', tone: 'body' as const },
                      diff.titleChanged && { label: _('editor.tagTitle') || '标题', tone: 'meta' as const },
                      diff.levelChanged && { label: _('editor.tagLevel') || '层级', tone: 'meta' as const },
                    ].filter((item): item is { label: string; tone: 'added' | 'deleted' | 'meta' | 'body' } => Boolean(item))
                    const primaryTag = tags[0]
                    const extraTagCount = tags.length - 1
                    const tagsTooltip = tags.map((tag) => tag.label).join(' · ')

                    const isDeleted = !diff.after
                    return (
                      <button
                        key={diff.id}
                        type="button"
                        aria-pressed={isSelected}
                        onClick={() => handleSelectKey(diff.id)}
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
                          {title}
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
                </div>
              )}
            </div>

            <div key={selectedKey ?? 'empty'} className="flex min-h-0 min-w-0 flex-col gap-2.5 overflow-hidden">
              {selectedKey === RULE_ITEM_KEY && ruleChanged && (
                <div className="min-h-0 flex-1 space-y-3 overflow-y-auto pr-1 custom-scrollbar">
                  <div className="text-sm font-semibold text-stone-800 dark:text-stone-100">
                    {_('editor.tagRule') || '目录规则'}
                  </div>
                  <div className="rounded-lg border border-stone-200 bg-stone-50/70 p-3.5 text-sm dark:border-stone-800 dark:bg-stone-900/50">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="rounded-md bg-stone-200/80 px-2 py-1 text-xs text-stone-600 line-through dark:bg-stone-800 dark:text-stone-400">
                        {baselineRuleLabel ?? '无规则'}
                      </span>
                      <span className="text-stone-400">→</span>
                      <span className="rounded-md bg-emerald-100 px-2 py-1 text-xs font-semibold text-emerald-800 dark:bg-emerald-950/70 dark:text-emerald-300">
                        {currentRuleLabel ?? '无规则'}
                      </span>
                    </div>
                    {chapterDiffs.length > 0 && (
                      <div className="mt-3 flex flex-wrap gap-2 border-t border-stone-200/80 pt-2.5 text-xs text-stone-500 dark:border-stone-800 dark:text-stone-400">
                        {addedCount > 0 && <span className="text-emerald-700 dark:text-emerald-400">+{addedCount} 新增章节</span>}
                        {deletedCount > 0 && <span className="text-red-700 dark:text-red-400">−{deletedCount} 删除章节</span>}
                        {modifiedCount > 0 && <span>{modifiedCount} 章节有修改</span>}
                      </div>
                    )}
                  </div>
                </div>
              )}

              {selectedKey === ORDER_ITEM_KEY && hasOrderSummary && (
                <div className="min-h-0 flex-1 overflow-y-auto pr-1 custom-scrollbar">
                  <OrderChangeList
                    title={_('editor.diffChapterOrderTitle')}
                    items={orderChanges}
                    unitWord="章"
                  />
                </div>
              )}

              {selectedDiff && (() => {
                const chapterTitle = selectedDiff.after?.title || selectedDiff.before?.title || '未命名章节'
                const hasMetaChanges = Boolean(
                  selectedDiff.before
                  && selectedDiff.after
                  && (selectedDiff.titleChanged || selectedDiff.levelChanged || selectedDiff.orderChanged),
                )
                const bodyOnlyDiff = Boolean(
                  selectedDiff.before
                  && selectedDiff.after
                  && selectedDiff.contentChanged
                  && !hasMetaChanges
                  && !selectedDiff.before.unloaded
                  && !selectedDiff.after.unloaded,
                )

                return (
                  <>
                    {!bodyOnlyDiff && !wholeChapter && (
                      <div className="flex shrink-0 flex-wrap items-center justify-between gap-2">
                        <div className="min-w-0 truncate text-sm font-semibold text-stone-800 dark:text-stone-100">
                          {chapterTitle}
                        </div>
                      </div>
                    )}

                    {wholeChapter && (
                      <WholeTextDiff
                        kind={selectedDiff.after ? 'added' : 'deleted'}
                        title={chapterTitle}
                        positionLabel={_(selectedDiff.after ? 'editor.diffChapterPosition' : 'editor.diffOriginalChapterPosition', {
                          number: (selectedDiff.afterIndex ?? selectedDiff.beforeIndex ?? 0) + 1,
                        })}
                        content={wholeChapter.content}
                        unloaded={wholeChapter.unloaded}
                        onRetryButton={retryOriginal ? <Button variant="secondary" onClick={retryOriginal}>{_('common.retry')}</Button> : undefined}
                      />
                    )}

                    {selectedDiff.before && selectedDiff.after && (
                      <>
                        {hasMetaChanges && (
                          <div className="flex shrink-0 flex-col gap-2 rounded-lg border border-stone-200 bg-stone-50/70 p-3 dark:border-stone-800 dark:bg-stone-900/50">
                            {selectedDiff.titleChanged && (
                              <div className="flex flex-wrap items-baseline gap-2 text-xs">
                                <span className="w-10 shrink-0 font-medium text-stone-400 dark:text-stone-500">
                                  {_('editor.tagTitle') || '标题'}
                                </span>
                                <div className="min-w-0 flex-1 text-sm text-stone-800 dark:text-stone-200">
                                  <InlineTextDiff before={selectedDiff.before.title} after={selectedDiff.after.title} />
                                </div>
                              </div>
                            )}

                            {selectedDiff.levelChanged && (
                              <div className="flex flex-wrap items-center gap-2 text-xs">
                                <span className="w-10 shrink-0 font-medium text-stone-400 dark:text-stone-500">
                                  {_('editor.tagLevel') || '层级'}
                                </span>
                                <LevelDiffBadge before={selectedDiff.before.level ?? 0} after={selectedDiff.after.level ?? 0} base={0} />
                              </div>
                            )}

                            {selectedDiff.orderChanged && selectedDiff.beforeIndex !== null && selectedDiff.afterIndex !== null && (
                              <div className="flex flex-wrap items-center gap-2 text-xs">
                                <span className="w-10 shrink-0 font-medium text-stone-400 dark:text-stone-500">
                                  {_('editor.tagOrder') || '顺序'}
                                </span>
                                <span className="tabular-nums text-stone-600 dark:text-stone-300">
                                  第 {selectedDiff.beforeIndex + 1} 章 → 第 {selectedDiff.afterIndex + 1} 章
                                </span>
                                <span
                                  className={cn(
                                    'rounded-full px-1.5 py-0.5 text-[11px] font-medium tabular-nums',
                                    selectedDiff.afterIndex < selectedDiff.beforeIndex
                                      ? 'bg-emerald-100 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300'
                                      : 'bg-amber-100 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300',
                                  )}
                                >
                                  {selectedDiff.afterIndex < selectedDiff.beforeIndex
                                    ? `↑${selectedDiff.beforeIndex - selectedDiff.afterIndex}`
                                    : `↓${selectedDiff.afterIndex - selectedDiff.beforeIndex}`}
                                </span>
                              </div>
                            )}
                          </div>
                        )}

                        {selectedDiff.contentChanged && (
                          selectedDiff.before.unloaded || selectedDiff.after.unloaded ? (
                            retryOriginal ? <Button variant="secondary" onClick={retryOriginal}>{_('common.retry')}</Button>
                              : <p role="status" className="text-xs text-stone-500 animate-deferred-loading">{_('editor.loadingContent')}</p>
                          ) : (
                            <TextDiff
                              before={selectedDiff.before.content}
                              after={selectedDiff.after.content}
                              headerTitle={<span className="truncate">{bodyOnlyDiff ? chapterTitle : (_('editor.tagBody') || '正文')}</span>}
                            />
                          )
                        )}
                      </>
                    )}
                  </>
                )
              })()}
            </div>
          </div>
        )}
      </div>
    </Modal>
  )
})

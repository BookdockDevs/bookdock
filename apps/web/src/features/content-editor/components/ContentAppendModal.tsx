import { Fragment, useEffect, useMemo, useRef, useState } from 'react'
import {
  closestCenter,
  DndContext,
  PointerSensor,
  useSensor,
  useSensors,
  type DragEndEvent,
} from '@dnd-kit/core'
import { SortableContext, useSortable, verticalListSortingStrategy } from '@dnd-kit/sortable'
import { CSS } from '@dnd-kit/utilities'
import {
  normalizeTxtText,
  pickTxtTocRule,
  type TocRulePattern,
  type TocRuleRes,
} from '@bookdock/shared'

import { Button } from '@/components/ui/Button'
import Modal from '@/components/ui/Modal'
import Spinner from '@/components/ui/Spinner'
import Toggle from '@/components/ui/Toggle'
import { useTranslation } from '@/hooks/useTranslation'
import { cn, formatBytes } from '@/lib/utils'
import { useLocalCatalog } from '@/features/reading-data/catalog-source-context'
import { decodeTxtInWorker } from '@/features/local-library/prepare-txt-worker'
import { decodeEditorTxtFile } from '../hooks/useEditorContent'
import {
  alignImportedEditorUnits,
  getEditorUnitSubtreeEnd,
  type EditorTocRuleSelection,
  type EditorUnit,
} from '../lib/editor-draft'
import { predictContinuationStartIndex, previewTextChapters } from '../lib/text-tools'

const PLACEHOLDER_ID = '__import-placeholder__'

interface PlaceholderRowProps {
  label: string
  itemRef?: React.RefObject<HTMLLIElement | null>
}

function ImportPlaceholderRow({
  label,
  itemRef,
}: PlaceholderRowProps) {
  const { attributes, listeners, setNodeRef, transform, transition, isDragging } = useSortable({
    id: PLACEHOLDER_ID,
  })

  return (
    <li
      ref={(node) => {
        setNodeRef(node)
        if (itemRef) itemRef.current = node
      }}
      style={{
        transform: CSS.Translate.toString(transform),
        transition,
      }}
      className={cn('relative list-none', isDragging && 'z-20')}
    >
      <div
        {...attributes}
        {...listeners}
        className="group flex cursor-grab items-center gap-2 px-1 py-1.5 select-none active:cursor-grabbing"
        aria-label={label}
      >
        <span
          aria-hidden="true"
          className="h-px flex-1 bg-stone-300 transition-colors group-hover:bg-stone-500 dark:bg-stone-600 dark:group-hover:bg-stone-400"
        />
        <span
          className={cn(
            'inline-flex shrink-0 items-center gap-1 rounded-full border border-stone-300 bg-white px-2.5 py-0.5 text-[11px] font-medium text-stone-700 shadow-xs transition-all group-hover:border-stone-900 group-hover:bg-stone-900 group-hover:text-white dark:border-stone-600 dark:bg-stone-900 dark:text-stone-200 dark:group-hover:border-stone-100 dark:group-hover:bg-stone-100 dark:group-hover:text-stone-900',
            isDragging && 'border-stone-900 bg-stone-900 text-white shadow-sm ring-2 ring-stone-900/15 dark:border-stone-100 dark:bg-stone-100 dark:text-stone-900 dark:ring-stone-100/20',
          )}
        >
          <svg className="h-3 w-3 shrink-0 opacity-75" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
            <circle cx="9" cy="6" r="1" />
            <circle cx="15" cy="6" r="1" />
            <circle cx="9" cy="12" r="1" />
            <circle cx="15" cy="12" r="1" />
            <circle cx="9" cy="18" r="1" />
            <circle cx="15" cy="18" r="1" />
          </svg>
          <span>{label}</span>
        </span>
        <span
          aria-hidden="true"
          className="h-px flex-1 bg-stone-300 transition-colors group-hover:bg-stone-500 dark:bg-stone-600 dark:group-hover:bg-stone-400"
        />
      </div>
    </li>
  )
}

interface ExistingTocTargetRowProps {
  unit: EditorUnit
  indentLevel: number
  onClickPlace: () => void
}

function ExistingTocTargetRow({
  unit,
  indentLevel,
  onClickPlace,
}: ExistingTocTargetRowProps) {
  const { setNodeRef, transform, transition } = useSortable({
    id: unit.id,
    disabled: { draggable: true, droppable: false },
  })

  return (
    <li
      ref={setNodeRef}
      style={{
        transform: CSS.Translate.toString(transform),
        transition,
      }}
      className="relative list-none"
    >
      <button
        type="button"
        onClick={onClickPlace}
        style={{ paddingLeft: `${10 + Math.max(0, indentLevel) * 14}px` }}
        className="flex w-full items-center justify-between gap-2 rounded-lg py-1.5 pr-2.5 text-left text-[13px] text-stone-600 transition-colors hover:bg-stone-200/50 dark:text-stone-300 dark:hover:bg-stone-700/40"
      >
        <span className="truncate">{unit.title}</span>
      </button>
    </li>
  )
}

function compactWordCount(count: number): string {
  if (count < 10_000) return String(count)
  return `${(count / 10_000).toFixed(1).replace(/\.0$/, '')}万`
}

interface ContentAppendModalProps {
  bookId: string
  initialText?: string
  existingUnits: readonly EditorUnit[]
  rules: TocRuleRes[]
  customPatterns?: TocRulePattern[]
  initialRuleId?: string | null
  unitCount: number
  defaultInsertIndex: number
  onApply: (units: EditorUnit[], insertIndex: number, selection: EditorTocRuleSelection) => void
  onClose: () => void
}

type InputSource = 'file' | 'text'

export default function ContentAppendModal({
  bookId,
  initialText = '',
  existingUnits,
  rules,
  customPatterns,
  initialRuleId,
  unitCount: _unitCount,
  defaultInsertIndex,
  onApply,
  onClose,
}: ContentAppendModalProps) {
  const _ = useTranslation()
  const fileInputRef = useRef<HTMLInputElement>(null)
  const placeholderItemRef = useRef<HTMLLIElement | null>(null)
  const sensors = useSensors(useSensor(PointerSensor, { activationConstraint: { distance: 5 } }))

  const [source, setSource] = useState<InputSource>(initialText.trim() ? 'text' : 'file')
  const [file, setFile] = useState<File | null>(null)
  const [decodingFile, setDecodingFile] = useState(false)
  const local = useLocalCatalog()
  const decoder = useRef<AbortController | null>(null)
  useEffect(() => () => { decoder.current?.abort() }, [bookId, local])
  const [text, setText] = useState(initialText)
  const [fileError, setFileError] = useState<string | null>(null)
  const [skipDuplicates, setSkipDuplicates] = useState(true)
  const [selectedStartIndex, setSelectedStartIndex] = useState(0)
  const [historyExpanded, setHistoryExpanded] = useState(false)
  const [insertIndex, setInsertIndex] = useState(existingUnits.length)
  const [scrollRequest, setScrollRequest] = useState(0)

  // Safe valid rules
  const validRules = useMemo(() => (rules ?? []).filter((r) => Array.isArray(r?.patterns)), [rules])

  // Determine effective TOC patterns to use for splitting added text
  const { effectivePatterns, effectiveSelection } = useMemo(() => {
    if (customPatterns && customPatterns.length > 0) {
      return {
        effectivePatterns: customPatterns,
        effectiveSelection: {
          ruleId: 'custom',
          patterns: customPatterns,
          label: _('library.tocRuleCustom') || '本书专属规则',
          auto: false,
        } satisfies EditorTocRuleSelection,
      }
    }

    if (initialRuleId && initialRuleId !== 'auto' && initialRuleId !== 'none') {
      const found = validRules.find((r) => r.id === initialRuleId)
      if (found) {
        return {
          effectivePatterns: found.patterns,
          effectiveSelection: {
            ruleId: found.id,
            patterns: found.patterns,
            label: found.name,
            auto: false,
          } satisfies EditorTocRuleSelection,
        }
      }
    }

    // Auto detection based on content
    const normalized = normalizeTxtText(text || '')
    const enabledRules = validRules.filter((rule) => rule.enabled !== false)
    const auto = enabledRules.length > 0 ? pickTxtTocRule(enabledRules, normalized) : undefined
    let matchedRule = auto ? enabledRules.find((r) => r.id === auto.id) : undefined
    if (!matchedRule && enabledRules.length > 0) {
      matchedRule = enabledRules.find((r) =>
        r.patterns.some((p) => {
          try { return new RegExp(p.regex, 'm').test(normalized) } catch { return false }
        }),
      ) ?? (enabledRules.length === 1 ? enabledRules[0] : undefined)
    }

    if (matchedRule && matchedRule.patterns.length > 0) {
      return {
        effectivePatterns: [...matchedRule.patterns] as TocRulePattern[],
        effectiveSelection: {
          ruleId: matchedRule.id,
          patterns: [...matchedRule.patterns] as TocRulePattern[],
          label: matchedRule.name,
          auto: true,
        } satisfies EditorTocRuleSelection,
      }
    }

    return {
      effectivePatterns: [{ level: 1, regex: '^第.+章', replacement: null, enabled: true }] as TocRulePattern[],
      effectiveSelection: {
        ruleId: null,
        patterns: null,
        label: null,
        auto: true,
      } satisfies EditorTocRuleSelection,
    }
  }, [customPatterns, initialRuleId, text, validRules, _])

  const ruleMinLevel = useMemo(() => {
    const enabled = effectivePatterns.filter((pattern) => pattern.enabled)
    const levels = (enabled.length > 0 ? enabled : effectivePatterns).map((pattern) => pattern.level)
    return levels.length > 0 ? Math.min(...levels) : 1
  }, [effectivePatterns])

  // Generate preview units automatically whenever text changes
  const candidateUnits = useMemo(() => {
    const raw = text.trim()
    if (!raw) return []
    return previewTextChapters(raw, effectivePatterns, false, true)
  }, [text, effectivePatterns])

  const alignedCandidateUnits = useMemo(
    () => alignImportedEditorUnits(existingUnits, candidateUnits, ruleMinLevel),
    [existingUnits, candidateUnits, ruleMinLevel],
  )

  const predictedStartIndex = useMemo(() => {
    if (alignedCandidateUnits.length === 0) return 0
    const precedingUnits = existingUnits.slice(0, Math.max(0, Math.min(insertIndex, existingUnits.length)))
    const predicted = predictContinuationStartIndex(precedingUnits, alignedCandidateUnits)
    return Math.min(Math.max(0, predicted), alignedCandidateUnits.length)
  }, [alignedCandidateUnits, existingUnits, insertIndex])

  // Keep selectedStartIndex synced with skipDuplicates when input, existing units, or insertIndex change
  useEffect(() => {
    setSelectedStartIndex(skipDuplicates ? predictedStartIndex : 0)
  }, [predictedStartIndex, skipDuplicates])

  useEffect(() => {
    setInsertIndex((current) => Math.max(0, Math.min(current, existingUnits.length)))
  }, [existingUnits.length])

  const bookMinLevel = useMemo(() => {
    if (existingUnits.length === 0) return 0
    return Math.min(...existingUnits.map((u) => u.level ?? 0))
  }, [existingUnits])

  const sortableIds = useMemo(() => {
    const clamped = Math.max(0, Math.min(insertIndex, existingUnits.length))
    const ids = existingUnits.map((unit) => unit.id)
    ids.splice(clamped, 0, PLACEHOLDER_ID)
    return ids
  }, [existingUnits, insertIndex])

  function handlePlaceholderDndEnd(event: DragEndEvent) {
    const { active, over } = event
    if (!over || String(active.id) !== PLACEHOLDER_ID || String(over.id) === PLACEHOLDER_ID) return
    const overIndex = sortableIds.indexOf(String(over.id))
    if (overIndex < 0) return
    setInsertIndex(overIndex)
  }

  async function handleFile(uploaded?: File) {
    if (!uploaded) return
    decoder.current?.abort()
    const controller = new AbortController()
    decoder.current = controller
    setFileError(null)
    setFile(uploaded)
    setText('')
    setHistoryExpanded(false)
    setDecodingFile(true)
    try {
      try {
        const decoded = await decodeTxtInWorker(uploaded, controller.signal)
        if (controller.signal.aborted) return
        setText(decoded.text ?? '')
        return
      } catch {
        if (controller.signal.aborted) return
        if (local) {
          setFileError(_('library.appendDecodeError') || '无法读取文件或识别编码，请检查文件后重试。')
          return
        }
      }
      try {
        const res = await decodeEditorTxtFile(bookId, uploaded)
        if (controller.signal.aborted) return
        setText(res.data?.text ?? '')
      } catch {
        if (controller.signal.aborted) return
        setFileError(_('library.appendDecodeError') || '无法读取文件或识别编码，请检查文件后重试。')
      }
    } finally {
      if (!controller.signal.aborted) setDecodingFile(false)
    }
  }

  function clearFile() {
    decoder.current?.abort()
    setDecodingFile(false)
    setFile(null)
    setText('')
    setFileError(null)
    if (fileInputRef.current) fileInputRef.current.value = ''
  }

  const appendStats = useMemo(() => {
    if (candidateUnits.length === 0) return null
    const originalChapterCount = existingUnits.length
    const originalWordCount = existingUnits.reduce((acc, u) => acc + (u.contentLength ?? u.content.length), 0)
    const candidates = candidateUnits
    const boundedIndex = Math.min(Math.max(0, selectedStartIndex), candidates.length)
    const chaptersToAppend = candidates.slice(boundedIndex)
    const addedWordCount = chaptersToAppend.reduce((acc, u) => acc + u.content.length, 0)

    return {
      originalChapterCount,
      originalWordCount,
      addedChapterCount: chaptersToAppend.length,
      addedWordCount,
      newChapterCount: originalChapterCount + chaptersToAppend.length,
      newWordCount: originalWordCount + addedWordCount,
      history: candidates.slice(0, boundedIndex),
      chapters: chaptersToAppend,
      selectedIndex: boundedIndex,
      appendedToLastChapter: chaptersToAppend.length === 0 && addedWordCount > 0,
    }
  }, [candidateUnits, existingUnits, selectedStartIndex])

  const unitsToInsert = useMemo(() => {
    if (!appendStats || appendStats.chapters.length === 0) return []
    return alignImportedEditorUnits(existingUnits, appendStats.chapters, ruleMinLevel)
  }, [appendStats, existingUnits, ruleMinLevel])

  const previewRows = useMemo(() => {
    if (!appendStats) return []
    if (!historyExpanded) return unitsToInsert
    return [...alignedCandidateUnits.slice(0, appendStats.selectedIndex), ...unitsToInsert]
  }, [appendStats, historyExpanded, alignedCandidateUnits, unitsToInsert])

  const previewMinLevel = useMemo(() => {
    if (previewRows.length === 0) return 0
    return Math.min(...previewRows.map((u) => u.level ?? 0))
  }, [previewRows])

  function handleApply() {
    if (decodingFile || fileError || unitsToInsert.length === 0) return
    onApply(unitsToInsert, insertIndex, effectiveSelection)
    onClose()
  }

  const hasInput = Boolean(text.trim() || file)
  const previewVisible = Boolean(hasInput && appendStats)
  const canJumpToActive = defaultInsertIndex > 0 && defaultInsertIndex < existingUnits.length
  const isAtEnd = insertIndex >= existingUnits.length
  const isAtActive = canJumpToActive && insertIndex === defaultInsertIndex

  useEffect(() => {
    if (!previewVisible || existingUnits.length === 0) return
    const frame = requestAnimationFrame(() => {
      placeholderItemRef.current?.scrollIntoView?.({ block: 'center' })
    })
    return () => cancelAnimationFrame(frame)
  }, [previewVisible, existingUnits.length, scrollRequest])

  function jumpToPosition(index: number) {
    setInsertIndex(index)
    setScrollRequest((n) => n + 1)
  }

  return (
    <Modal
      title={_('editor.appendContent') || '导入章节'}
      onClose={onClose}
      size={existingUnits.length > 0 ? '3xl' : 'wide'}
      footer={(
        <div className="flex w-full items-center justify-between gap-3">
          <div className="min-w-0 text-xs [text-autospace:normal]">
            {hasInput && appendStats && (
              appendStats.addedChapterCount > 0 ? (
                <span className="font-semibold text-emerald-600 dark:text-emerald-400">
                  {_('editor.importAddedSummary', {
                    addedChapters: appendStats.addedChapterCount,
                    addedWords: compactWordCount(appendStats.addedWordCount),
                  }) || `新增 ${appendStats.addedChapterCount} 章 (${compactWordCount(appendStats.addedWordCount)}字)`}
                </span>
              ) : appendStats.addedWordCount > 0 ? (
                <span className="font-medium text-amber-600 dark:text-amber-400">
                  {compactWordCount(appendStats.addedWordCount)}{_('library.characters') === '字符' ? '字' : ' words'}
                </span>
              ) : (
                <span className="font-medium text-stone-400">{_('library.appendNoNewContent') || '无新增章节'}</span>
              )
            )}
          </div>
          <div className="flex shrink-0 items-center gap-2">
            <Button variant="secondary" onClick={onClose}>
              {_('library.cancel') || '取消'}
            </Button>
            <Button
              onClick={handleApply}
              disabled={decodingFile || Boolean(fileError) || !hasInput || unitsToInsert.length === 0}
            >
              {_('editor.confirmImportAndSave') || '导入到草稿'}
            </Button>
          </div>
        </div>
      )}
    >
      <div className="flex flex-col gap-4">
        {/* Source Tab Switch */}
        <div className="flex rounded-xl bg-stone-100 p-1 dark:bg-stone-800" role="tablist">
          {(['file', 'text'] as const).map((tab) => (
            <button
              key={tab}
              type="button"
              role="tab"
              aria-selected={source === tab}
              onClick={() => {
                if (tab === 'text' && (decodingFile || fileError)) clearFile()
                setSource(tab)
                setHistoryExpanded(false)
              }}
              className={`flex-1 rounded-lg px-3 py-1.5 text-sm transition-colors ${
                source === tab
                  ? 'bg-white font-medium text-stone-900 shadow-sm dark:bg-stone-700 dark:text-stone-100'
                  : 'text-stone-500 hover:text-stone-800 dark:text-stone-400 dark:hover:text-stone-200'
              }`}
            >
              {tab === 'file' ? (_('library.uploadFile') || '上传文件') : (_('library.pasteText') || '粘贴文本')}
            </button>
          ))}
        </div>

        {/* File Dropzone Tab */}
        <div className={source === 'file' ? 'flex flex-col' : 'hidden'}>
          <div
            className={cn(
              'group flex flex-col items-center justify-center rounded-2xl text-center transition-colors',
              file
                ? 'border border-stone-200 bg-stone-50 p-2.5 hover:border-stone-300 dark:border-stone-700 dark:bg-stone-800/50 dark:hover:border-stone-600'
                : 'h-[15rem] cursor-pointer border border-dashed border-stone-300 bg-stone-50 p-4 hover:border-stone-500 dark:border-stone-700 dark:bg-stone-800/50 dark:hover:border-stone-500',
            )}
            role={file ? undefined : 'button'}
            tabIndex={file ? undefined : 0}
            onClick={() => {
              if (!file) fileInputRef.current?.click()
            }}
            onKeyDown={(event) => {
              if (file) return
              if (event.key === 'Enter' || event.key === ' ') {
                event.preventDefault()
                fileInputRef.current?.click()
              }
            }}
            onDragOver={(event) => event.preventDefault()}
            onDrop={(event) => {
              event.preventDefault()
              void handleFile(event.dataTransfer.files[0])
            }}
          >
            {file ? (
              <div className="flex w-full items-center gap-3 rounded-xl bg-white px-3.5 py-2.5 text-left shadow-xs dark:bg-stone-900">
                <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-stone-100 text-[11px] font-semibold text-stone-600 dark:bg-stone-800 dark:text-stone-300">
                  TXT
                </div>
                <div className="min-w-0 flex-1">
                  <p className="truncate text-sm font-medium text-stone-800 dark:text-stone-100">{file.name}</p>
                  <p className="text-xs text-stone-400">{formatBytes(file.size)}</p>
                </div>
                <button
                  type="button"
                  onClick={clearFile}
                  title={_('library.clear') || '清除'}
                  aria-label={_('library.clear') || '清除'}
                  className="shrink-0 rounded-lg p-1.5 text-stone-400 transition-colors hover:bg-stone-200/60 hover:text-stone-700 dark:hover:bg-stone-700 dark:hover:text-stone-200"
                >
                  <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                    <path d="M18 6 6 18M6 6l12 12" />
                  </svg>
                </button>
              </div>
            ) : (
              <div className="pointer-events-none flex flex-col items-center justify-center gap-2 text-sm text-stone-500 transition-colors group-hover:text-stone-700 dark:text-stone-400 dark:group-hover:text-stone-200">
                <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-stone-200/70 text-stone-500 dark:bg-stone-700 dark:text-stone-300">
                  <svg className="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                    <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
                    <polyline points="17 8 12 3 7 8" />
                    <line x1="12" y1="3" x2="12" y2="15" />
                  </svg>
                </div>
                <div>
                  <span className="font-medium text-stone-700 dark:text-stone-200">
                    {_('library.selectTxtFile') || '选择 TXT 文件'}
                  </span>
                  <span className="mt-0.5 block text-xs text-stone-400">
                    {_('library.appendDropHint') || '支持 UTF-8 及 GB18030 编码文本，或将文件拖曳至此处'}
                  </span>
                </div>
              </div>
            )}
            <input
              ref={fileInputRef}
              type="file"
              accept=".txt,text/plain"
              className="sr-only"
              aria-label={_('library.selectTxtFile') || '选择 TXT 文件'}
              onChange={(event) => {
                void handleFile(event.target.files?.[0])
                event.currentTarget.value = ''
              }}
            />
          </div>
        </div>

        {/* Text Paste Tab */}
        <div className={source === 'text' ? 'flex flex-col gap-1.5' : 'hidden'}>
          <textarea
            value={text}
            onChange={(event) => setText(event.target.value)}
            rows={9}
            aria-label={_('library.pasteText') || '粘贴文本'}
            placeholder={_('editor.pasteTextPlaceholder') || '在此粘贴需要导入的内容…'}
            className="h-[13.375rem] min-h-[13.375rem] max-h-[30rem] w-full resize-y rounded-2xl border border-stone-200 bg-white p-3 text-sm leading-relaxed text-stone-800 outline-none transition-colors placeholder:text-stone-400 focus:border-stone-500 dark:border-stone-700 dark:bg-stone-800 dark:text-stone-100"
          />
          <div className="flex h-5 items-center justify-end gap-2.5 px-1 text-xs text-stone-400">
            <span className="tabular-nums">{text.length} {_('library.characters') || '字符'}</span>
            {text && (
              <button
                type="button"
                title={_('library.clear') || '清除'}
                aria-label={_('library.clear') || '清除'}
                className="rounded p-0.5 text-stone-400 transition-colors hover:text-stone-700 dark:hover:text-stone-200"
                onClick={() => setText('')}
              >
                <svg className="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                  <path d="M18 6 6 18M6 6l12 12" />
                </svg>
              </button>
            )}
          </div>
        </div>

        {fileError && <p role="alert" className="text-xs text-red-600 dark:text-red-400">{fileError}</p>}

        {/* Loading state matching final two-column dimensions */}
        {decodingFile && !appendStats && (
          <div className={cn('grid gap-3', existingUnits.length > 0 ? 'grid-cols-1 md:grid-cols-2' : 'grid-cols-1')}>
            {existingUnits.length > 0 && (
              <section className="flex min-w-0 flex-col rounded-2xl border border-stone-200 bg-stone-50 p-3.5 dark:border-stone-700 dark:bg-stone-800/50">
                <div className="flex h-7 items-center justify-between gap-2">
                  <h3 className="text-xs font-semibold text-stone-500 dark:text-stone-400">
                    {_('editor.importPosition') || '插入位置'}
                  </h3>
                </div>
                <div className="mt-2.5 flex h-80 items-center justify-center">
                  <Spinner className="h-4 w-4 text-stone-400" />
                </div>
              </section>
            )}
            <section className="flex min-w-0 flex-col rounded-2xl border border-stone-200 bg-stone-50 p-3.5 dark:border-stone-700 dark:bg-stone-800/50">
              <div className="flex h-7 items-center justify-between gap-2">
                <h3 className="text-xs font-semibold text-stone-500 dark:text-stone-400">
                  {_('editor.importPreview') || '即时预览'}
                </h3>
              </div>
              <div className="mt-2.5 flex h-80 flex-col items-center justify-center gap-2 text-xs text-stone-400">
                <Spinner className="h-4 w-4 text-stone-400" />
                <span>{_('editor.parsingImportContent') || '正在解析章节…'}</span>
              </div>
            </section>
          </div>
        )}

        {/* Insert Position (left) & Preview (right) */}
        {hasInput && appendStats && (
          <div className={cn('grid gap-3', existingUnits.length > 0 ? 'grid-cols-1 md:grid-cols-2' : 'grid-cols-1')}>
            {existingUnits.length > 0 && (
              <section className="flex min-w-0 flex-col rounded-2xl border border-stone-200 bg-stone-50 p-3.5 dark:border-stone-700 dark:bg-stone-800/50">
                <div className="flex h-7 items-center justify-between gap-2">
                  <h3 className="text-xs font-semibold text-stone-500 dark:text-stone-400">
                    {_('editor.importPosition') || '插入位置'}
                  </h3>
                  <div className="flex items-center gap-1">
                    {canJumpToActive && (
                      <button
                        type="button"
                        onClick={() => jumpToPosition(defaultInsertIndex)}
                        className={cn(
                          'rounded-md px-2 py-0.5 text-[11px] font-medium transition-colors',
                          isAtActive
                            ? 'bg-stone-900 text-white dark:bg-stone-100 dark:text-stone-900'
                            : 'bg-white text-stone-600 ring-1 ring-stone-200 hover:bg-stone-100 dark:bg-stone-900 dark:text-stone-300 dark:ring-stone-700 dark:hover:bg-stone-800',
                        )}
                      >
                        {_('editor.insertAfterCurrent') || '当前章后'}
                      </button>
                    )}
                    <button
                      type="button"
                      onClick={() => jumpToPosition(existingUnits.length)}
                      className={cn(
                        'rounded-md px-2 py-0.5 text-[11px] font-medium transition-colors',
                        isAtEnd
                          ? 'bg-stone-900 text-white dark:bg-stone-100 dark:text-stone-900'
                          : 'bg-white text-stone-600 ring-1 ring-stone-200 hover:bg-stone-100 dark:bg-stone-900 dark:text-stone-300 dark:ring-stone-700 dark:hover:bg-stone-800',
                      )}
                    >
                      {_('editor.insertAtEnd') || '移到末尾'}
                    </button>
                  </div>
                </div>

                <DndContext
                  sensors={sensors}
                  collisionDetection={closestCenter}
                  onDragEnd={handlePlaceholderDndEnd}
                >
                  <SortableContext
                    items={sortableIds}
                    strategy={verticalListSortingStrategy}
                  >
                    <ol
                      aria-label={_('editor.importPositionList') || '插入位置目录'}
                      className="mt-2.5 h-80 space-y-0.5 overflow-x-hidden overflow-y-auto pr-2.5 pb-1 custom-scrollbar"
                    >
                      {existingUnits.map((unit, index) => (
                        <Fragment key={unit.id}>
                          {index === insertIndex && (
                            <ImportPlaceholderRow
                              itemRef={placeholderItemRef}
                              label={_('editor.importPositionMarker') || '插入位置'}
                            />
                          )}
                          <ExistingTocTargetRow
                            unit={unit}
                            indentLevel={Math.max(0, (unit.level ?? 0) - bookMinLevel)}
                            onClickPlace={() => setInsertIndex(getEditorUnitSubtreeEnd(existingUnits, index))}
                          />
                        </Fragment>
                      ))}
                      {insertIndex >= existingUnits.length && (
                        <ImportPlaceholderRow
                          itemRef={placeholderItemRef}
                          label={_('editor.importPositionMarker') || '插入位置'}
                        />
                      )}
                    </ol>
                  </SortableContext>
                </DndContext>
              </section>
            )}

            <section className="flex min-w-0 flex-col rounded-2xl border border-stone-200 bg-stone-50 p-3.5 dark:border-stone-700 dark:bg-stone-800/50">
              <div className="flex h-7 items-center justify-between gap-2">
                <div className="flex items-center gap-1.5">
                  <h3 className="text-xs font-semibold text-stone-500 dark:text-stone-400">
                    {_('editor.importPreview') || '即时预览'}
                  </h3>
                  {appendStats.history.length > 0 && (
                    <button
                      type="button"
                      aria-expanded={historyExpanded}
                      aria-label={
                        historyExpanded
                          ? (_('editor.hideIgnoredChapters', { count: appendStats.history.length }) || `收起已忽略的 ${appendStats.history.length} 章`)
                          : (_('editor.showIgnoredChapters', { count: appendStats.history.length }) || `展开已忽略的 ${appendStats.history.length} 章`)
                      }
                      title={
                        historyExpanded
                          ? (_('editor.hideIgnoredChapters', { count: appendStats.history.length }) || `收起已忽略的 ${appendStats.history.length} 章`)
                          : (_('editor.showIgnoredChapters', { count: appendStats.history.length }) || `展开已忽略的 ${appendStats.history.length} 章`)
                      }
                      onClick={() => setHistoryExpanded((expanded) => !expanded)}
                      className={cn(
                        'inline-flex h-5 items-center gap-1 rounded-md px-1.5 text-[11px] tabular-nums transition-colors',
                        historyExpanded
                          ? 'bg-stone-200/80 text-stone-700 dark:bg-stone-700 dark:text-stone-200'
                          : 'text-stone-400 hover:bg-stone-200/60 hover:text-stone-600 dark:text-stone-500 dark:hover:bg-stone-700/60 dark:hover:text-stone-300',
                      )}
                    >
                      <svg className="h-3.5 w-3.5 shrink-0" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                        {historyExpanded ? (
                          <>
                            <path d="M2 12s3.5-7 10-7 10 7 10 7-3.5 7-10 7S2 12 2 12Z" />
                            <circle cx="12" cy="12" r="3" />
                          </>
                        ) : (
                          <>
                            <path d="M9.88 9.88a3 3 0 1 0 4.24 4.24" />
                            <path d="M10.73 5.08A10.43 10.43 0 0 1 12 5c6.5 0 10 7 10 7a13.16 13.16 0 0 1-1.67 2.68" />
                            <path d="M6.61 6.61A13.526 13.526 0 0 0 2 12s3.5 7 10 7a9.74 9.74 0 0 0 5.39-1.61" />
                            <line x1="2" y1="2" x2="22" y2="22" />
                          </>
                        )}
                      </svg>
                      <span>{appendStats.history.length}</span>
                    </button>
                  )}
                </div>
                {existingUnits.length > 0 && (
                  <Toggle
                    checked={skipDuplicates}
                    onChange={(checked) => {
                      setSkipDuplicates(checked)
                      setSelectedStartIndex(checked ? predictedStartIndex : 0)
                      if (!checked) setHistoryExpanded(false)
                    }}
                    label={_('editor.skipDuplicateChapters') || '忽略重复章节'}
                    size="sm"
                  />
                )}
              </div>

              {/* Interactive candidate chapters list */}
              <div
                role="list"
                aria-label={_('editor.importPreviewList') || '分章预览'}
                className="mt-2.5 h-80 space-y-0.5 overflow-x-hidden overflow-y-auto pr-2.5 pb-1 custom-scrollbar"
              >

                {previewRows.map((chapter, index) => {
                  const actualIndex = historyExpanded ? index : appendStats.selectedIndex + index
                  const isHistory = actualIndex < appendStats.selectedIndex
                  const isSelected = actualIndex === appendStats.selectedIndex && actualIndex < alignedCandidateUnits.length
                  return (
                    <button
                      key={`${chapter.title}-${actualIndex}`}
                      type="button"
                      onClick={() => setSelectedStartIndex(actualIndex)}
                      title={_(isSelected ? 'editor.currentStartChapter' : 'editor.setAsStartChapter') || (isSelected ? '当前导入起点' : '设为导入起点')}
                      className={cn(
                        'group relative flex w-full items-center justify-between gap-2 rounded-lg py-1.5 pr-2.5 text-left text-[13px] transition-colors',
                        isSelected
                          ? 'bg-stone-500/10 font-medium text-stone-900 dark:bg-stone-500/20 dark:text-stone-100'
                          : isHistory
                            ? 'text-stone-400 opacity-55 hover:bg-stone-200/40 dark:text-stone-500 dark:hover:bg-stone-800/40'
                            : 'text-stone-700 hover:bg-stone-200/50 dark:text-stone-200 dark:hover:bg-stone-700/40',
                      )}
                      style={{ paddingLeft: `${10 + Math.max(0, (chapter.level ?? 0) - previewMinLevel) * 14}px` }}
                    >
                      {isSelected && (
                        <span
                          aria-hidden="true"
                          className="absolute left-1 top-1.5 bottom-1.5 w-0.5 rounded-full bg-stone-900 dark:bg-stone-100"
                        />
                      )}
                      <span className="truncate [text-autospace:normal]">{chapter.title}</span>
                      <span className="shrink-0 text-xs font-normal tabular-nums text-stone-400 [text-autospace:normal]">
                        {_('library.tocRuleWords', { count: chapter.content.length }) || `${chapter.content.length} 字`}
                      </span>
                    </button>
                  )
                })}
              </div>
            </section>
          </div>
        )}
      </div>
    </Modal>
  )
}

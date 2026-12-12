import { LOCAL_EDITOR_HISTORY_STEP_LIMIT } from '@bookdock/shared'

import { evaluateTextEditCoalesce, type LastTextEdit } from './edit-coalesce'

export interface EpubEditorDocument {
  href: string
  content: string
  changed?: boolean
  unloaded?: boolean
}

export interface EpubEditorTocEntry {
  href: string
  title: string
  level: number
}

interface EpubEditorHistorySnapshot {
  documents: EpubEditorDocument[]
  tocEntries: EpubEditorTocEntry[]
  spineOrder: string[]
  weight: number
}

export interface EpubEditorDraftState {
  baseline: { documents: EpubEditorDocument[]; tocEntries: EpubEditorTocEntry[]; spineOrder: string[] }
  documents: EpubEditorDocument[]
  tocEntries: EpubEditorTocEntry[]
  spineOrder: string[]
  undoStack: EpubEditorHistorySnapshot[]
  redoStack: EpubEditorHistorySnapshot[]
  lastEdit?: LastTextEdit
}

type EpubEditorSnapshot = Pick<EpubEditorDraftState, 'documents' | 'tocEntries' | 'spineOrder'>

const HISTORY_BYTE_BUDGET = 48 * 1024 * 1024

function snapshot(state: EpubEditorSnapshot): EpubEditorSnapshot {
  return {
    documents: state.documents.map((document) => ({ ...document })),
    tocEntries: state.tocEntries.map((entry) => ({ ...entry })),
    spineOrder: [...state.spineOrder],
  }
}

export function historySnapshot(state: EpubEditorSnapshot, baseline: EpubEditorSnapshot): EpubEditorHistorySnapshot {
  const copy = snapshot(state)
  const baselineDocuments = new Map(baseline.documents.map((document) => [document.href, document]))
  const baselineEntries = new Map(baseline.tocEntries.map((entry) => [entry.href, entry]))
  const documentWeight = copy.documents.reduce((sum, document) => {
    const original = baselineDocuments.get(document.href)
    return sum + 64 + (original ? document.content === original.content ? 0 : document.content.length * 2 : (document.href.length + document.content.length) * 2)
  }, 0)
  const tocWeight = copy.tocEntries.reduce((sum, entry) => {
    const original = baselineEntries.get(entry.href)
    return sum + 48 + (original ? entry.title === original.title ? 0 : entry.title.length * 2 : (entry.href.length + entry.title.length) * 2)
  }, 0)
  return { ...copy, weight: documentWeight + tocWeight + copy.spineOrder.length * 8 + 64 }
}

function boundHistory(undoStack: EpubEditorHistorySnapshot[], redoStack: EpubEditorHistorySnapshot[]) {
  let total = [...undoStack, ...redoStack].reduce((sum, entry) => sum + entry.weight, 0)
  while (undoStack.length + redoStack.length > LOCAL_EDITOR_HISTORY_STEP_LIMIT || total > HISTORY_BYTE_BUDGET) {
    const undo = undoStack[0]
    const redo = redoStack[0]
    if (!undo && !redo) break
    const removeUndo = !redo || (!!undo && undo.weight <= redo.weight)
    total -= removeUndo ? undoStack.shift()!.weight : redoStack.shift()!.weight
  }
  return { undoStack, redoStack }
}

function pushUndo(
  state: EpubEditorDraftState,
  next: EpubEditorSnapshot,
  textEdit?: { key: string; before: string; after: string },
  knownChanged = false,
): EpubEditorDraftState {
  if (!knownChanged && state.documents.length === next.documents.length && state.tocEntries.length === next.tocEntries.length
    && state.spineOrder.length === next.spineOrder.length
    && state.documents.every((item, index) => item.href === next.documents[index]?.href && item.content === next.documents[index]?.content)
    && state.tocEntries.every((item, index) => item.href === next.tocEntries[index]?.href && item.title === next.tocEntries[index]?.title && item.level === next.tocEntries[index]?.level)
    && state.spineOrder.every((href, index) => href === next.spineOrder[index])) return state
  const evaluated = textEdit
    ? evaluateTextEditCoalesce(state.lastEdit, textEdit.key, textEdit.before, textEdit.after)
    : { coalesce: false, nextLastEdit: undefined }
  return {
    ...state,
    ...snapshot(next),
    ...boundHistory(evaluated.coalesce ? [...state.undoStack] : [...state.undoStack, historySnapshot(state, state.baseline)], []),
    lastEdit: evaluated.nextLastEdit,
  }
}

export function endEpubEditorEditGroup(state: EpubEditorDraftState): EpubEditorDraftState {
  return state.lastEdit ? { ...state, lastEdit: undefined } : state
}

export function createEpubEditorDraft(input: EpubEditorSnapshot): EpubEditorDraftState {
  const initial = snapshot(input)
  return { baseline: snapshot(initial), ...snapshot(initial), undoStack: [], redoStack: [] }
}

export function normalizeEpubLineEndings(value: string): string {
  return value.replace(/\r\n?/g, '\n')
}

export function resolveEpubEditorDocument(state: EpubEditorDraftState, href: string): EpubEditorDocument | undefined {
  const document = state.documents.find((item) => item.href === href)
  const resolved = document?.unloaded ? state.baseline.documents.find((item) => item.href === href) : document
  return resolved?.unloaded ? undefined : resolved
}

export function loadEpubEditorOriginal(state: EpubEditorDraftState, href: string, content: string): EpubEditorDraftState {
  if (!state.baseline.documents.some((item) => item.href === href && item.unloaded)) return state
  return {
    ...state,
    baseline: { ...state.baseline, documents: state.baseline.documents.map((item) => item.href === href ? { href, content } : item) },
    documents: state.documents.map((item) => item.href === href && item.changed
      ? { ...item, changed: normalizeEpubLineEndings(item.content) !== normalizeEpubLineEndings(content) }
      : item),
  }
}

export function editEpubDocument(state: EpubEditorDraftState, href: string, content: string): EpubEditorDraftState {
  const current = resolveEpubEditorDocument(state, href)
  const baseline = state.baseline.documents.find((document) => document.href === href)
  if (!current || !baseline || baseline.unloaded || current.content === content) return state
  const changed = normalizeEpubLineEndings(content) !== normalizeEpubLineEndings(baseline.content)
  return pushUndo(state, {
    ...state,
    documents: state.documents.map((document) => document.href === href ? { href, content, changed } : document),
  }, { key: `document:${href}`, before: current.content, after: content }, true)
}

export function editEpubTocEntry(
  state: EpubEditorDraftState,
  index: number,
  change: Partial<Pick<EpubEditorTocEntry, 'title' | 'level'>>,
): EpubEditorDraftState {
  return pushUndo(state, {
    ...state,
    tocEntries: normalizeTocLevels(state.tocEntries.map((entry, entryIndex) => entryIndex === index
      ? { ...entry, ...change, level: change.level ?? entry.level }
      : entry)),
  })
}

function move<T>(items: T[], index: number, delta: number): T[] {
  const target = index + delta
  if (target < 0 || target >= items.length) return items
  const result = [...items]
  const current = result[index]!
  result[index] = result[target]!
  result[target] = current
  return result
}

function normalizeTocLevels(entries: EpubEditorTocEntry[]): EpubEditorTocEntry[] {
  let previousLevel = 0
  return entries.map((entry) => {
    const level = Math.max(1, Math.min(entry.level, previousLevel + 1, 20))
    previousLevel = level
    return { ...entry, level }
  })
}

export function moveEpubTocEntry(state: EpubEditorDraftState, index: number, delta: -1 | 1): EpubEditorDraftState {
  return pushUndo(state, { ...state, tocEntries: normalizeTocLevels(move(state.tocEntries, index, delta)) })
}

export function getEpubTocSubtreeEnd(entries: EpubEditorTocEntry[], index: number): number {
  const level = entries[index]?.level
  if (level === undefined) return index + 1
  let end = index + 1
  while (end < entries.length && entries[end]!.level > level) end += 1
  return end
}

export function moveEpubTocSelection(
  state: EpubEditorDraftState,
  selectedIndices: readonly number[],
  destinationIndex: number | null,
  placement: 'before' | 'after' | 'end',
): EpubEditorDraftState {
  const entries = state.tocEntries
  const selected = [...new Set(selectedIndices)].filter((index) => index >= 0 && index < entries.length).sort((a, b) => a - b)
  if (selected.length === 0) return state
  const roots = selected.filter((index) => !selected.some((candidate) => candidate < index && getEpubTocSubtreeEnd(entries, candidate) > index))
  const groups = roots.map((index) => entries.slice(index, getEpubTocSubtreeEnd(entries, index)))
  const movingIndices = new Set(roots.flatMap((index) => Array.from({ length: getEpubTocSubtreeEnd(entries, index) - index }, (_, offset) => index + offset)))
  if (destinationIndex !== null && movingIndices.has(destinationIndex)) return state
  const remaining = entries.filter((_, index) => !movingIndices.has(index))
  const insertionBoundary = placement === 'end'
    ? entries.length
    : placement === 'after'
      ? getEpubTocSubtreeEnd(entries, destinationIndex!)
      : destinationIndex!
  const insertionIndex = entries.slice(0, insertionBoundary).filter((_, index) => !movingIndices.has(index)).length
  const targetLevel = placement === 'end' ? 1 : entries[destinationIndex!]!.level
  const moved = groups.flatMap((group) => {
    const levelShift = targetLevel - group[0]!.level
    return group.map((entry) => ({ ...entry, level: Math.max(1, Math.min(20, entry.level + levelShift)) }))
  })
  return pushUndo(state, {
    ...state,
    tocEntries: normalizeTocLevels([...remaining.slice(0, insertionIndex), ...moved, ...remaining.slice(insertionIndex)]),
  })
}

export function adjustEpubTocSelectionLevel(
  state: EpubEditorDraftState,
  selectedIndices: readonly number[],
  delta: -1 | 1,
): EpubEditorDraftState {
  const entries = state.tocEntries
  const selected = [...new Set(selectedIndices)].filter((index) => index >= 0 && index < entries.length).sort((a, b) => a - b)
  const roots = selected.filter((index) => !selected.some((candidate) => candidate < index && getEpubTocSubtreeEnd(entries, candidate) > index))
  const next = entries.map((entry) => ({ ...entry }))
  for (const root of roots) {
    const end = getEpubTocSubtreeEnd(entries, root)
    const levelShift = Math.max(1 - entries[root]!.level, Math.min(delta, 20 - entries[end - 1]!.level))
    for (let index = root; index < end; index += 1) next[index]!.level += levelShift
  }
  return pushUndo(state, { ...state, tocEntries: normalizeTocLevels(next) })
}

export function moveEpubSpineDocument(state: EpubEditorDraftState, href: string, delta: -1 | 1): EpubEditorDraftState {
  const index = state.spineOrder.indexOf(href)
  if (index < 0) return state
  return pushUndo(state, { ...state, spineOrder: move(state.spineOrder, index, delta) })
}

export function reorderEpubSpineDocument(state: EpubEditorDraftState, href: string, targetHref: string): EpubEditorDraftState {
  const from = state.spineOrder.indexOf(href)
  const to = state.spineOrder.indexOf(targetHref)
  if (from < 0 || to < 0 || from === to) return state
  const spineOrder = [...state.spineOrder]
  spineOrder.splice(from, 1)
  spineOrder.splice(to, 0, href)
  return pushUndo(state, { ...state, spineOrder })
}

export function undoEpubEditorDraft(state: EpubEditorDraftState): EpubEditorDraftState {
  const previous = state.undoStack.at(-1)
  if (!previous) return state
  const history = boundHistory(state.undoStack.slice(0, -1), [...state.redoStack, historySnapshot(state, state.baseline)])
  return { ...state, ...snapshot(previous), ...history, lastEdit: undefined }
}

export function redoEpubEditorDraft(state: EpubEditorDraftState): EpubEditorDraftState {
  const next = state.redoStack.at(-1)
  if (!next) return state
  const history = boundHistory([...state.undoStack, historySnapshot(state, state.baseline)], state.redoStack.slice(0, -1))
  return { ...state, ...snapshot(next), ...history, lastEdit: undefined }
}

function restoreLoadedEpubDocuments(
  documents: readonly EpubEditorDocument[],
  baselineDocuments: readonly EpubEditorDocument[],
): EpubEditorDocument[] {
  const originals = new Map(baselineDocuments.map((doc) => [doc.href, doc]))
  return documents.map((doc) => {
    const original = originals.get(doc.href)
    if (doc.unloaded && original && !original.unloaded) {
      return { href: doc.href, content: original.content }
    }
    return { ...doc }
  })
}

export function getEpubEditorHistoryInfo(state: EpubEditorDraftState): { totalSteps: number; currentIndex: number } {
  const currentIndex = state.undoStack.length
  return {
    totalSteps: currentIndex + 1 + state.redoStack.length,
    currentIndex,
  }
}

function getEpubSnapshotAt(state: EpubEditorDraftState, index: number): EpubEditorSnapshot {
  const currentIndex = state.undoStack.length
  if (index < currentIndex) {
    const snap = state.undoStack[Math.max(0, index)]!
    return {
      documents: restoreLoadedEpubDocuments(snap.documents, state.baseline.documents),
      tocEntries: snap.tocEntries.map((entry) => ({ ...entry })),
      spineOrder: [...snap.spineOrder],
    }
  }
  if (index === currentIndex) {
    return {
      documents: restoreLoadedEpubDocuments(state.documents, state.baseline.documents),
      tocEntries: state.tocEntries,
      spineOrder: state.spineOrder,
    }
  }
  const redoOffset = index - currentIndex
  const snap = state.redoStack[Math.max(0, state.redoStack.length - redoOffset)]!
  return {
    documents: restoreLoadedEpubDocuments(snap.documents, state.baseline.documents),
    tocEntries: snap.tocEntries.map((entry) => ({ ...entry })),
    spineOrder: [...snap.spineOrder],
  }
}

export function getEpubEditorDraftForHistoryDiff(
  state: EpubEditorDraftState,
  targetIndex: number,
  compareMode: 'baseline' | 'step',
): EpubEditorDraftState {
  const { totalSteps } = getEpubEditorHistoryInfo(state)
  const clamped = Math.max(0, Math.min(targetIndex, totalSteps - 1))
  const target = getEpubSnapshotAt(state, clamped)
  if (compareMode === 'step' && clamped > 0) {
    const previous = getEpubSnapshotAt(state, clamped - 1)
    return {
      ...state,
      baseline: previous,
      ...target,
    }
  }
  return {
    ...state,
    ...target,
  }
}

export function jumpEpubEditorDraftHistory(state: EpubEditorDraftState, targetIndex: number): EpubEditorDraftState {
  const { totalSteps, currentIndex } = getEpubEditorHistoryInfo(state)
  const clamped = Math.max(0, Math.min(targetIndex, totalSteps - 1))
  if (clamped === currentIndex) return state
  const timeline: EpubEditorHistorySnapshot[] = [
    ...state.undoStack,
    historySnapshot(state, state.baseline),
    ...[...state.redoStack].reverse(),
  ]
  const target = timeline[clamped]!
  return {
    ...state,
    documents: restoreLoadedEpubDocuments(target.documents, state.baseline.documents),
    tocEntries: target.tocEntries.map((entry) => ({ ...entry })),
    spineOrder: [...target.spineOrder],
    undoStack: timeline.slice(0, clamped),
    redoStack: timeline.slice(clamped + 1).reverse(),
    lastEdit: undefined,
  }
}

export function hasEpubEditorChanges(state: EpubEditorDraftState): boolean {
  return state.documents.length !== state.baseline.documents.length
    || state.documents.some((item, index) => item.href !== state.baseline.documents[index]?.href || item.changed === true)
    || state.tocEntries.length !== state.baseline.tocEntries.length
    || state.tocEntries.some((item, index) => item.href !== state.baseline.tocEntries[index]?.href
      || item.title !== state.baseline.tocEntries[index]?.title || item.level !== state.baseline.tocEntries[index]?.level)
    || state.spineOrder.length !== state.baseline.spineOrder.length
    || state.spineOrder.some((href, index) => href !== state.baseline.spineOrder[index])
}


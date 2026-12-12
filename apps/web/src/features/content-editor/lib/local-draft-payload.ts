import {
  CONTENT_EDITOR_MAX_REQUEST_BYTES,
  LOCAL_EDITOR_HISTORY_STEP_LIMIT,
  epubLocalDraftSchema,
  txtLocalDraftSchema,
  type EpubLocalDraft,
  type TxtLocalDraft,
} from '@bookdock/shared'

import { snapshotDraft, type EditorDraft, type EditorUnit } from './editor-draft'
import { historySnapshot, normalizeEpubLineEndings, type EpubEditorDraftState } from './epub-editor-draft'

export const txtPayloadSchema = txtLocalDraftSchema
export type TxtPayload = TxtLocalDraft
export const epubPayloadSchema = epubLocalDraftSchema
export type EpubPayload = EpubLocalDraft

type TxtSnapshot = Omit<TxtPayload, 'activeUnitId' | 'history'>
type EpubSnapshot = Pick<EpubPayload, 'documents' | 'tocEntries' | 'spineOrder'>

function serializeHistory<T, S>(payload: object, undoStack: readonly T[], redoStack: readonly T[], serialize: (item: T) => S) {
  if (!undoStack.length && !redoStack.length) return undefined

  // Keep the most recent steps on each side of the cursor and leave room for the draft itself.
  let remaining = Math.min(48 * 1024 * 1024, CONTENT_EDITOR_MAX_REQUEST_BYTES - new Blob([JSON.stringify(payload)]).size - 1024)
  const undo: S[] = []
  const redo: S[] = []
  const stacks = [{ source: undoStack, retained: undo, remaining: undoStack.length }, { source: redoStack, retained: redo, remaining: redoStack.length }]
  while (remaining > 0 && stacks.some((stack) => stack.remaining) && undo.length + redo.length < LOCAL_EDITOR_HISTORY_STEP_LIMIT) {
    for (const stack of stacks) {
      if (!stack.remaining || undo.length + redo.length === LOCAL_EDITOR_HISTORY_STEP_LIMIT) continue
      const step = serialize(stack.source[--stack.remaining]!)
      const size = new Blob([JSON.stringify(step)]).size + 1
      if (size > remaining) {
        stack.remaining = 0
        continue
      }
      remaining -= size
      stack.retained.push(step)
    }
  }
  return undo.length || redo.length ? { undo: undo.reverse(), redo: redo.reverse() } : undefined
}

function restoreStack<T, S>(items: readonly T[] | undefined, restore: (item: T) => S | null): S[] {
  const restored: S[] = []
  if (items) {
    for (let index = items.length - 1; index >= 0; index -= 1) {
      const result = restore(items[index]!)
      if (!result) break
      restored.push(result)
    }
  }
  return restored.reverse()
}

export function serializeTxtDraft(draft: EditorDraft): TxtPayload {
  const baseline = new Map(draft.baseline.map((item) => [item.id, item]))
  function serialize(state: Pick<EditorDraft, 'units' | 'tocRuleSelection' | 'rechapterSteps'>): TxtSnapshot {
    return {
      units: state.units.map((item) => {
        const original = baseline.get(item.id)
        const bodyChanged = item.derived ? item.contentChanged : original?.unloaded || item.content !== original?.content
        return {
          id: item.id,
          ...(item.title !== original?.title ? { title: item.title } : {}),
          ...(!item.unloaded && bodyChanged ? { content: item.content } : {}),
          ...(item.derived ? { derived: true as const, contentLength: item.contentLength, wordCount: item.wordCount } : {}),
          level: item.level, structureOnlyTitle: item.structureOnlyTitle, titleChanged: item.titleChanged, contentChanged: item.contentChanged,
        }
      }),
      tocRuleSelection: state.tocRuleSelection,
      ...(state.rechapterSteps?.length ? { rechapterSteps: state.rechapterSteps } : {}),
    }
  }

  const payload = { ...serialize(draft), activeUnitId: draft.activeUnitId }
  const history = serializeHistory(payload, draft.undoStack, draft.redoStack, serialize)
  return history ? { ...payload, history } : payload
}

export function restoreTxtDraft(base: EditorDraft, payload: TxtPayload): EditorDraft | null {
  const original = new Map(base.baseline.map((item) => [item.id, item]))
  function restore(state: TxtSnapshot) {
    const units: EditorUnit[] = []
    for (const item of state.units) {
      const previous = original.get(item.id)
      if (!previous && (item.title === undefined || (item.content === undefined && !(item.derived && state.rechapterSteps?.length)))) return null
      units.push({ ...previous, ...item, title: item.title ?? previous!.title, content: item.content ?? previous?.content ?? '',
        ...(!previous && item.derived && item.content === undefined ? { unloaded: true } : {}),
        ...(item.content !== undefined ? { unloaded: undefined, contentLength: undefined, wordCount: undefined } : {}),
      })
    }
    return { units, tocRuleSelection: state.tocRuleSelection, rechapterSteps: state.rechapterSteps }
  }

  const current = restore(payload)
  if (!current) return null
  const toHistory = (item: TxtSnapshot) => {
    const restored = restore(item)
    return restored && snapshotDraft({ ...restored, baseline: base.baseline })
  }
  return {
    ...base,
    ...current,
    activeUnitId: current.units.some((item) => item.id === payload.activeUnitId) ? payload.activeUnitId : current.units[0]?.id ?? null,
    undoStack: restoreStack(payload.history?.undo, toHistory),
    redoStack: restoreStack(payload.history?.redo, toHistory),
    lastEdit: undefined,
  }
}

export function serializeEpubDraft(draft: EpubEditorDraftState, position: Pick<EpubPayload, 'view' | 'activeHref' | 'activeTocIndex'>): EpubPayload {
  const baseline = new Map(draft.baseline.documents.map((item) => [item.href, item]))
  function serialize(state: Pick<EpubEditorDraftState, 'documents' | 'tocEntries' | 'spineOrder'>): EpubSnapshot {
    return {
      documents: state.documents.flatMap(({ href, content, changed, unloaded }) => {
        if (unloaded) return []
        const original = baseline.get(href)
        const edited = original && !original.unloaded
          ? content !== original.content && normalizeEpubLineEndings(content) !== normalizeEpubLineEndings(original.content)
          : changed
        return edited ? [{ href, content }] : []
      }),
      tocEntries: state.tocEntries,
      spineOrder: state.spineOrder,
    }
  }

  const payload = { ...serialize(draft), ...position }
  const history = serializeHistory(payload, draft.undoStack, draft.redoStack, serialize)
  return history ? { ...payload, history } : payload
}

export function restoreEpubDraft(base: EpubEditorDraftState, payload: EpubPayload): EpubEditorDraftState | null {
  const { baseline } = base
  const documentHrefs = new Set(baseline.documents.map((item) => item.href))
  const spineHrefs = new Set(baseline.spineOrder)
  const tocHrefs = baseline.tocEntries.map((entry) => entry.href).sort()

  function restore(state: EpubSnapshot) {
    if (state.documents.some((item) => !documentHrefs.has(item.href))) return null
    if (state.spineOrder.length !== baseline.spineOrder.length || new Set(state.spineOrder).size !== spineHrefs.size || state.spineOrder.some((href) => !spineHrefs.has(href))) return null
    const hrefs = state.tocEntries.map((entry) => entry.href).sort()
    if (hrefs.length !== tocHrefs.length || hrefs.some((href, index) => href !== tocHrefs[index])) return null

    const changed = new Map(state.documents.map((item) => [item.href, item.content]))
    return {
      documents: baseline.documents.map((item) => {
        const content = changed.get(item.href)
        return content === undefined ? item : { href: item.href, content, changed: item.unloaded || normalizeEpubLineEndings(content) !== normalizeEpubLineEndings(item.content) }
      }),
      tocEntries: state.tocEntries,
      spineOrder: state.spineOrder,
    }
  }

  const current = restore(payload)
  if (!current) return null
  const toHistory = (item: EpubSnapshot) => {
    const restored = restore(item)
    return restored && historySnapshot(restored, base.baseline)
  }
  return {
    ...base,
    ...current,
    undoStack: restoreStack(payload.history?.undo, toHistory),
    redoStack: restoreStack(payload.history?.redo, toHistory),
    lastEdit: undefined,
  }
}

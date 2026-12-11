import { createHash } from 'node:crypto'

import { editorTxtSaveSchema, fallbackTxtChapters, normalizeTxtText, scanTxtChapterBoundaries } from '@bookdock/shared'
import type { EditorTxtRechapterStep, EditorTxtSaveReq, EditorTxtSparseSaveReq } from '@bookdock/shared'

import { AppError } from '../../middleware/error'

const rechapterCache = new Map<string, EditorTxtSaveReq['chapters']>()
const RECHAPTER_CACHE_ENTRIES = 4

export function resolveTxtEditorChapters(chapters: EditorTxtSparseSaveReq['chapters'], originals: ReadonlyMap<string, string>, revisionId: string) {
  if (chapters.some(({ content }) => content === undefined) && new Set(chapters.map(({ id }) => id)).size !== chapters.length) {
    throw new AppError('VALIDATION_ERROR', 'Editor draft contains duplicate chapter IDs')
  }
  const parsed = editorTxtSaveSchema.safeParse({
    baseRevisionId: revisionId,
    chapters: chapters.map((chapter) => ({ ...chapter, content: chapter.content ?? originals.get(chapter.id) })),
  })
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid reconstructed editor draft', parsed.error.flatten())
  return parsed.data.chapters
}

export function serializeTxtEditorChapters(chapters: EditorTxtSaveReq['chapters']) {
  return chapters.map(({ title, content }) => `${title ? `${title}\n\n` : ''}${content}`).join('\n\n')
}

export function rechapterTxtEditorDraft(text: string, { id, patterns, singleTitle, excludedIds }: Omit<EditorTxtRechapterStep, 'chapters'>): EditorTxtSaveReq['chapters'] {
  if (!patterns) return [{ id: `${id}-0`, title: singleTitle, content: text, level: 0 }]
  const normalized = normalizeTxtText(text)
  const scanned = scanTxtChapterBoundaries(normalized, patterns)
  const raw = scanned.length > 0 ? scanned : fallbackTxtChapters(normalized)
  const excluded = new Set(excludedIds)
  const chapters: EditorTxtSaveReq['chapters'] = []
  for (const [index, chapter] of raw.entries()) {
    const unit = { id: `${id}-${index}`, title: chapter.title, level: chapter.level, content: normalized.slice(chapter.contentStartOffset, chapter.endOffset) }
    if (index > 0 && excluded.has(unit.id)) {
      const previous = chapters.at(-1)!
      previous.content += `\n\n${unit.title}\n\n${unit.content}`
    } else chapters.push(unit)
  }
  return chapters
}

export function txtEditorOriginals(revisionId: string, baseline: EditorTxtSaveReq['chapters'], steps: readonly EditorTxtRechapterStep[] = []) {
  const originals = new Map(baseline.map(({ id, content }) => [id, content]))
  let key = revisionId
  for (const step of steps) {
    key = createHash('sha256').update(key).update(JSON.stringify(step)).digest('hex')
    let derived = rechapterCache.get(key)
    if (!derived) {
      const input = resolveTxtEditorChapters(step.chapters, originals, revisionId)
      derived = rechapterTxtEditorDraft(serializeTxtEditorChapters(input), step)
    }
    rechapterCache.delete(key)
    rechapterCache.set(key, derived)
    while (rechapterCache.size > RECHAPTER_CACHE_ENTRIES) rechapterCache.delete(rechapterCache.keys().next().value!)
    for (const { id, content } of derived) originals.set(id, content)
  }
  return originals
}

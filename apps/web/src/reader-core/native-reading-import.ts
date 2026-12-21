import { locateNotes } from '../../../../packages/shared/src/reading-import-locator'
import type { LocatorNote } from '../../../../packages/shared/src/reading-import-locator'

interface NativeLocatorInput {
  targetBookVersionId: string
  targetRevisionId: string
  entries: Array<{ spineIndex: number; href: string; markup: string }>
  notes: LocatorNote[]
  occupied: string[]
}

export function locate(inputJson: string): string {
  const input = JSON.parse(inputJson) as NativeLocatorInput
  if (!input || typeof input !== 'object'
    || typeof input.targetBookVersionId !== 'string' || typeof input.targetRevisionId !== 'string'
    || !Array.isArray(input.entries) || !Array.isArray(input.notes)) {
    throw new Error('Invalid locator input')
  }
  const occupied = Array.isArray(input.occupied) ? input.occupied.filter((value): value is string => typeof value === 'string') : []
  const result = locateNotes({
    targetRevisionId: input.targetRevisionId,
    entries: input.entries,
    notes: input.notes,
    occupied,
  })
  const items = result.items.map((item, index) => {
    const chapterIndex = result.chapterIndexes[index] ?? null
    const entry = chapterIndex !== null ? input.entries[chapterIndex] : undefined
    return { ...item, chapterIndex, chapterHref: entry?.href ?? null }
  })
  return JSON.stringify({
    targetBookVersionId: input.targetBookVersionId,
    targetRevisionId: result.targetRevisionId,
    chapters: result.chapters,
    items,
  })
}

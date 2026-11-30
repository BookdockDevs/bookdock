import type { ClientLibraryBookView, BookMetadata, CoverPaletteId } from '@bookdock/shared'

import { notify } from '@/lib/notifications'

/**
 * The ten editable text fields of a book's metadata. Both editors (private
 * library detail and shared catalog version) bind to this shape; their drafts
 * add the bookkeeping fields each dialog owns on top of it.
 */
export interface MetaFormValues {
  title: string
  /**
   * Raw editable author text; multiple authors are separated with 、 , ， ；
   * or ; and split on save. The server derives the first-author mirror.
   */
  authors: string
  publisher: string
  published: string
  isbn: string
  language: string
  subjects: string
  series: string
  seriesIndex: string
  description: string
}

export interface MetaDraft extends MetaFormValues {
  /** Pinned placeholder-cover palette; null = none picked (id-hash palette applies) */
  coverPaletteId: CoverPaletteId | null
}

export function draftFrom(book: Pick<ClientLibraryBookView, 'title' | 'author' | 'authors' | 'coverPaletteId'>, bookmeta?: BookMetadata): MetaDraft {
  const authors = (book.authors ?? []).map((name) => name.trim()).filter(Boolean)
  return {
    title: book.title,
    authors: authors.length > 0 ? authors.join('、') : book.author,
    publisher: bookmeta?.publisher ?? '',
    published: bookmeta?.published ?? '',
    isbn: bookmeta?.isbn ?? '',
    language: bookmeta?.language ?? '',
    subjects: (bookmeta?.subjects ?? []).join(', '),
    series: bookmeta?.series ?? '',
    seriesIndex: bookmeta?.seriesIndex != null ? String(bookmeta.seriesIndex) : '',
    description: bookmeta?.description ?? '',
    coverPaletteId: book.coverPaletteId ?? null,
  }
}

// identifier is intentionally not part of the draft: it stays read-only and
// is never written back on save.
/**
 * Split editable author text into a list. Accepts CJK and ASCII separators;
 * empty segments are dropped, order is preserved, capped at 10.
 */
export function parseAuthorList(text: string): string[] {
  return [...new Set(text.split(/[,，、；;]/).map((name) => name.trim()).filter(Boolean))].slice(0, 10)
}
export function draftToBookmeta(draft: MetaDraft): BookMetadata {
  const bookmeta: BookMetadata = {}
  if (draft.publisher.trim()) bookmeta.publisher = draft.publisher.trim()
  if (draft.published.trim()) bookmeta.published = draft.published.trim()
  if (draft.isbn.trim()) bookmeta.isbn = draft.isbn.trim()
  if (draft.language.trim()) bookmeta.language = draft.language.trim()
  const subjects = draft.subjects.split(/[,，、]/).map((s) => s.trim()).filter(Boolean)
  if (subjects.length > 0) bookmeta.subjects = subjects
  if (draft.description.trim()) bookmeta.description = draft.description
  if (draft.series.trim()) bookmeta.series = draft.series.trim()
  const seriesIndex = parseFloat(draft.seriesIndex)
  if (!Number.isNaN(seriesIndex)) bookmeta.seriesIndex = seriesIndex
  return bookmeta
}

const EDITABLE_BOOKMETA_KEYS = ['publisher', 'published', 'isbn', 'language', 'subjects', 'description', 'series', 'seriesIndex'] as const

export function draftToBookmetaPreserving(existing: BookMetadata | undefined, draft: MetaDraft): BookMetadata {
  const next: BookMetadata = { ...(existing ?? {}) }
  for (const key of EDITABLE_BOOKMETA_KEYS) delete (next as Record<string, unknown>)[key]
  Object.assign(next, draftToBookmeta(draft))
  return next
}

// CJK/fullwidth glyphs render at roughly twice the width of ASCII, so truncating
// by code-point count under-truncates Chinese file names (a 22-char title still
// wraps to 3 lines). Count display width instead.
const WIDE_CHAR = /[\u1100-\u115f\u2e80-\ua4cf\uac00-\ud7a3\uf900-\ufaff\ufe30-\ufe6f\uff00-\uff60\uffe0-\uffe6]/

function charWidth(ch: string): number {
  return WIDE_CHAR.test(ch) ? 2 : 1
}

export function middleTruncate(value: string, max = 28): string {
  const chars = Array.from(value)
  const total = chars.reduce((sum, ch) => sum + charWidth(ch), 0)
  if (total <= max) return value
  const headTarget = Math.ceil((max - 1) / 2)
  const tailTarget = Math.floor((max - 1) / 2)
  const head: string[] = []
  const tail: string[] = []
  let headW = 0
  for (const ch of chars) {
    if (headW + charWidth(ch) > headTarget) break
    head.push(ch)
    headW += charWidth(ch)
  }
  let tailW = 0
  for (let i = chars.length - 1; i >= 0; i--) {
    const ch = chars[i]
    if (tailW + charWidth(ch) > tailTarget) break
    tail.unshift(ch)
    tailW += charWidth(ch)
  }
  return `${head.join('')}…${tail.join('')}`
}

export function autoGrow(el: HTMLTextAreaElement | null) {
  if (!el) return
  el.style.height = 'auto'
  el.style.height = `${Math.max(el.scrollHeight, 88)}px`
}

export async function copyText(value: string) {
  try {
    await navigator.clipboard.writeText(value)
    notify.success({ key: 'library.copied' })
  } catch {
    notify.error({ key: 'library.copyFailed' })
  }
}

/**
 * Click-to-copy for metadata values: copies the full value, but never hijacks
 * an in-progress text selection (clicking after drag-selecting must keep the
 * user's selection instead of replacing it with the full value).
 */
export function copyValueOnClick(value: string) {
  const selection = typeof window !== 'undefined' ? window.getSelection() : null
  if (selection && !selection.isCollapsed) return
  void copyText(value)
}

export function toggleSetItem(prev: Set<string>, id: string): Set<string> {
  const next = new Set(prev)
  if (next.has(id)) next.delete(id)
  else next.add(id)
  return next
}

export function isMachineIdentifier(id: string): boolean {
  const trimmed = id.trim()
  return (
    /^urn:uuid:/i.test(trimmed) ||
    /^uuid:/i.test(trimmed) ||
    /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(trimmed)
  )
}

export function formatLanguage(lang: string, locale: string): string {
  try {
    const normalized = lang.replace(/_/g, '-').trim()
    if (/^zh-cn$|^zh-hans/i.test(normalized)) return '简体中文'
    if (/^zh-tw$|^zh-hk$|^zh-hant/i.test(normalized)) return '繁體中文'
    if (/^en/i.test(normalized)) return 'English'
    if (/^ja/i.test(normalized)) return '日本語'
    const displayNames = new Intl.DisplayNames([locale, 'zh-CN', 'en'], { type: 'language' })
    return displayNames.of(normalized) ?? lang
  } catch {
    return lang
  }
}

/**
 * Publication dates are free text: a bare year, `2019-10`, a locale string, or
 * a full ISO timestamp such as `2019-10-16T16:00:00+00:00` (what Sigil and
 * Calibre write into `dc:date`). The grid shows a date, so an ISO timestamp
 * keeps only its literal date part. The offset is deliberately not applied: a
 * publication date is not an instant, and converting `…T16:00:00+00:00` to
 * +08:00 would invent the next day. Anything that is not an ISO timestamp is
 * returned unchanged.
 */
export function formatPublishedDate(value: string): string {
  const match = /^(\d{4}-\d{2}-\d{2})[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:?\d{2})?$/i.exec(value.trim())
  return match?.[1] ?? value
}

/**
 * Detail-view word count: exact below the compact threshold, 万 above it in
 * Chinese (起点/微信读书 style) and k words in English. Both detail views
 * share it so the same book reads identically everywhere.
 */
export function formatWordCount(
  count: number,
  locale: string,
  t: (key: string, vars?: Record<string, string | number>) => string,
): string {
  const compact = (value: number): string => value.toFixed(1).replace(/\.0$/, '')
  if (locale.startsWith('zh') && count >= 10000) return t('library.bookWordsWan', { count: compact(count / 10000) })
  if (count >= 1000) return t('library.tocRuleWordsK', { count: compact(count / 1000) })
  return t('library.tocRuleWords', { count })
}

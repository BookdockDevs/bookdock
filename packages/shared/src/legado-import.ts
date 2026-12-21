export const LEGADO_ENTRY_MAX_BYTES = 64 * 1024 * 1024
export const LEGADO_MAX_RECORDS = 200_000
const MAX_BOOK_SECONDS = 2000 * 3600

function row(value: unknown): Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value) ? value as Record<string, unknown> : {}
}

function text(value: unknown, limit: number): string {
  return typeof value === 'string' ? value.slice(0, limit).replace(/[\uD800-\uDBFF]$/, '') : ''
}

function integer(value: unknown): number | null {
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= 0 ? value : null
}

interface LegadoBook {
  key: string
  title: string
  author: string
  sourceTitle: string
  sourceAuthor: string
  unattributed?: string
  coverUrl?: string
  lastReadAt?: number
  lastNoteAt?: number
  meta: Record<string, unknown>
}

interface LegadoBookmark {
  book: string
  time: number
  text: string
  note: string | null
  chapter: string | null
  chapterIndex: number | null
}

interface LegadoDuration {
  book: string
  device: string
  sourceTitle: string
  lastReadAt: number | null
  seconds: number
}

export function normalizeLegado(shelf: unknown[], bookmarks: unknown[], records: unknown[]) {
  const issues = new Map<string, number>()
  const skip = (reason: string, count = 1) => issues.set(reason, (issues.get(reason) ?? 0) + count)
  const books = new Map<string, LegadoBook>()
  const byTitle = new Map<string, Set<string>>()
  const notes = new Map<string, LegadoBookmark>()
  const durations = new Map<string, LegadoDuration>()
  function addBook(sourceTitle: string, sourceAuthor: string, meta: Record<string, unknown>, unattributed?: string) {
    const title = text(sourceTitle, 2000)
    const author = text(sourceAuthor, 2000)
    const key = JSON.stringify(unattributed === undefined ? [title, author] : [unattributed])
    const existing = books.get(key)
    if (existing) return existing
    const book: LegadoBook = { key, title, author, sourceTitle, sourceAuthor, meta, unattributed }
    books.set(key, book)
    if (unattributed === undefined) {
      const matches = byTitle.get(title) ?? new Set<string>()
      matches.add(key)
      byTitle.set(title, matches)
    }
    return book
  }
  for (const [source, reason] of [[shelf, 'book-limit'], [bookmarks, 'record-limit'], [records, 'duration-limit']] as const) {
    if (source.length > LEGADO_MAX_RECORDS) skip(reason, source.length - LEGADO_MAX_RECORDS)
  }

  for (const value of shelf.slice(0, LEGADO_MAX_RECORDS)) {
    const entry = row(value)
    const title = typeof entry.name === 'string' ? entry.name : ''
    if (!title) { skip('book-invalid'); continue }
    const author = typeof entry.author === 'string' ? entry.author : ''
    const origin = text(entry.origin, 2000)
    const book = addBook(title, author, {
      ...(origin ? { local: origin.startsWith('loc_book') } : {}),
      originName: typeof entry.originName === 'string' ? entry.originName.slice(0, 200) : undefined,
      intro: typeof entry.intro === 'string' ? entry.intro.slice(0, 500) : undefined,
    })
    book.coverUrl ??= text(entry.customCoverUrl, 8192) || text(entry.coverUrl, 8192) || undefined
    book.lastReadAt ??= integer(entry.durChapterTime) || undefined
  }

  for (const value of bookmarks.slice(0, LEGADO_MAX_RECORDS)) {
    const entry = row(value)
    const time = integer(entry.time)
    const title = typeof entry.bookName === 'string' ? entry.bookName : ''
    const passage = text(entry.bookText, 20_000)
    const note = text(entry.content, 20_000) || null
    if (time === null || !title || (!passage && !note)) { skip('bookmark-invalid'); continue }
    const book = addBook(title, typeof entry.bookAuthor === 'string' ? entry.bookAuthor : '', { implicit: true })
    const key = JSON.stringify([book.key, time])
    if (notes.has(key)) continue
    if (time > 0) book.lastNoteAt = Math.max(book.lastNoteAt ?? 0, time)
    notes.set(key, {
      book: book.key, time, text: passage, note,
      chapter: text(entry.chapterName, 500) || null, chapterIndex: integer(entry.chapterIndex),
    })
  }

  for (const value of records.slice(0, LEGADO_MAX_RECORDS)) {
    const entry = row(value)
    const sourceTitle = typeof entry.bookName === 'string' ? entry.bookName : ''
    const title = sourceTitle.slice(0, 2000)
    const device = typeof entry.deviceId === 'string' ? entry.deviceId : ''
    const milliseconds = integer(entry.readTime)
    if (!title || !device || milliseconds === null) { skip('readrecord-invalid'); continue }
    const seconds = Math.round(milliseconds / 1000)
    if (seconds > MAX_BOOK_SECONDS) { skip('duration-implausible'); continue }
    if (!seconds) continue
    const matches = byTitle.get(title)
    const book = matches?.size === 1 ? books.get([...matches][0]!)! : addBook(sourceTitle, '', {}, sourceTitle)
    if (matches && matches.size > 1) skip('duration-book-author-ambiguous')
    const lastReadAt = integer(entry.lastRead) || null
    if (lastReadAt !== null) book.lastReadAt = Math.max(book.lastReadAt ?? 0, lastReadAt)
    const key = JSON.stringify([device, sourceTitle])
    const previous = durations.get(key)
    durations.set(key, {
      book: book.key, device, sourceTitle, seconds: Math.max(previous?.seconds ?? 0, seconds),
      lastReadAt: Math.max(previous?.lastReadAt ?? 0, lastReadAt ?? 0) || null,
    })
  }

  return { books: [...books.values()], notes: [...notes.values()], durations: [...durations.values()],
    issues: [...issues].map(([reason, count]) => ({ reason, count })) }
}

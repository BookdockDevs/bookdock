import type {
  ArchiveDataExport,
  ArchiveDataExportSession,
  ClientBook,
  ClientNote,
  ClientVaultReadingSnapshot,
  NotesExportBook,
  NotesExportBookmark,
  NotesExportHighlight,
  NotesExportIdea,
  NotesExportReview,
  ReadingImportScope,
} from '@bookdock/shared'
import { reviewHalvesToRating, splitReadingTime } from '@bookdock/shared'

import { projectLocalReadingBook } from './reading-projection'

type DurationFact = NonNullable<ArchiveDataExport['durationFacts']>[number]

function bookAttribution(book: ClientBook) {
  return { title: book.title, author: book.authors.join(', ') || null }
}

function compareBooks(left: ClientBook, right: ClientBook) {
  return left.title.localeCompare(right.title) || left.ref.bookId.localeCompare(right.ref.bookId)
}

function compareNoteOrder(left: ClientNote, right: ClientNote) {
  return left.createdAt - right.createdAt || left.id.localeCompare(right.id)
}

/** Mirrors the server's structured notes export over one vault snapshot:
 * live vault records only, grouped per device book, with no images or social
 * payloads. */
function buildLocalNotesExport(snapshot: ClientVaultReadingSnapshot, bookId?: string) {
  const notesByBook = new Map<string, { book: ClientBook; notes: ClientNote[] }>()
  for (const note of snapshot.notes) {
    if (bookId && note.book.bookId !== bookId) continue
    const book = snapshot.books.find(({ book }) => book.ref.bookId === note.book.bookId)?.book
    if (!book) continue
    const group = notesByBook.get(book.ref.bookId) ?? { book, notes: [] }
    group.notes.push(note)
    notesByBook.set(book.ref.bookId, group)
  }

  const books: NotesExportBook[] = [...notesByBook.values()]
    .sort((left, right) => compareBooks(left.book, right.book))
    .map(({ book, notes }): NotesExportBook => {
      const attribution = bookAttribution(book)
      const highlights: NotesExportHighlight[] = []
      const bookmarks: NotesExportBookmark[] = []
      const ideas: NotesExportIdea[] = []
      for (const note of [...notes].sort(compareNoteOrder)) {
        if (note.kind === 'highlight') {
          highlights.push({
            id: note.id,
            cfiRange: note.locator?.value ?? null,
            cfiAnchor: null,
            color: note.color,
            style: note.style,
            text: note.text,
            chapter: note.chapter,
            chapterHref: note.locator?.href ?? null,
            createdAt: note.createdAt,
            updatedAt: note.updatedAt,
          })
        } else if (note.kind === 'bookmark') {
          bookmarks.push({
            id: note.id,
            cfi: note.locator?.value ?? null,
            title: note.title,
            contextText: note.context,
            chapter: note.chapter,
            chapterHref: note.locator?.href ?? null,
            createdAt: note.createdAt,
            updatedAt: note.updatedAt,
          })
        } else {
          ideas.push({
            id: note.id,
            cfiRange: note.locator?.value ?? null,
            cfiAnchor: null,
            color: 'yellow',
            style: 'highlight',
            text: note.text,
            note: note.body,
            visibility: 'private',
            chapter: note.chapter,
            chapterHref: note.locator?.href ?? null,
            createdAt: note.createdAt,
            updatedAt: note.updatedAt,
            editedAt: note.updatedAt > note.createdAt ? note.updatedAt : null,
          })
        }
      }
      return { bookId: book.ref.bookId, ...attribution, highlights, bookmarks, ideas }
    })

  const booksById = new Map(snapshot.books.map(({ book }) => [book.ref.bookId, book]))
  const reviews: NotesExportReview[] = (snapshot.reviews ?? [])
    .filter((review) => !bookId || review.book.bookId === bookId)
    .map((review): NotesExportReview => {
      const book = booksById.get(review.book.bookId)
      const attribution = book ? bookAttribution(book) : { title: null, author: null }
      return {
        id: review.id,
        rating: review.ratingHalves === null || review.ratingHalves === 0 ? null : reviewHalvesToRating(review.ratingHalves),
        title: review.title,
        body: review.body,
        bodyFormat: review.bodyFormat,
        visibility: 'private',
        privateLibraryBookId: review.book.bookId,
        sourceLibraryId: null,
        sourceLibraryBookId: null,
        bookVersionId: review.book.bookId,
        workTitle: attribution.title,
        workAuthor: attribution.author,
        createdAt: review.createdAt,
        updatedAt: review.updatedAt,
        editedAt: review.updatedAt > review.createdAt ? review.updatedAt : null,
      }
    })
    .sort((left, right) => right.createdAt - left.createdAt || right.id.localeCompare(left.id))

  return { books, reviews }
}

/** Logical sessions plus derived daily additive facts, matching the device
 * export contract: storage chunks stay internal, and each logical session
 * contributes a book attribution with its own facts. */
function buildLocalTimeExport(snapshot: ClientVaultReadingSnapshot, bookId?: string) {
  const sessions: ArchiveDataExportSession[] = []
  const durationFacts: DurationFact[] = []
  const books = snapshot.books
    .filter(({ book }) => !bookId || book.ref.bookId === bookId)
    .sort((left, right) => compareBooks(left.book, right.book))

  for (const bookSnapshot of books) {
    const { book } = bookSnapshot
    const attribution = bookAttribution(book)
    const projected = projectLocalReadingBook(bookSnapshot)
    const daily = new Map<string, number>()
    for (const session of projected.sessions) {
      sessions.push({
        bookId: book.ref.bookId,
        ...attribution,
        id: session.id,
        source: session.source,
        date: session.date,
        startedAt: session.startedAt,
        endedAt: session.endedAt,
        durationSeconds: session.durationSeconds,
        startFraction: session.startFraction,
        endFraction: session.endFraction,
        startCfi: session.startCfi ?? null,
        endCfi: session.endCfi ?? null,
        startChapterIndex: session.startChapterIndex ?? null,
        endChapterIndex: session.endChapterIndex ?? null,
        coverage: session.coverage,
        fragments: session.fragments,
        timezone: session.timezone,
        revisionId: session.revisionId ?? null,
        wordCount: session.wordCount,
      })

      if (session.fragments.length && session.timezone) {
        for (const slice of splitReadingTime(session.fragments, session.timezone)) {
          daily.set(slice.date, (daily.get(slice.date) ?? 0) + slice.durationSeconds)
        }
      } else if (session.durationSeconds > 0) {
        daily.set(session.date, (daily.get(session.date) ?? 0) + session.durationSeconds)
      }
    }
    for (const [date, durationSeconds] of [...daily].sort(([left], [right]) => left.localeCompare(right))) {
      if (durationSeconds <= 0) continue
      durationFacts.push({
        archiveId: book.ref.bookId,
        title: attribution.title,
        author: attribution.author,
        granularity: 'book_day',
        date,
        durationSeconds,
        aggregationRole: 'additive',
        overlapGroup: null,
        source: 'native',
      })
    }
  }

  return { sessions, durationFacts }
}

/** Structured archive export from one readonly vault snapshot, using the same
 * scope and payload contract as the server data export. */
export function buildLocalArchiveExport(
  snapshot: ClientVaultReadingSnapshot,
  input: { scope: ReadingImportScope; bookId?: string; now?: number },
): ArchiveDataExport {
  const result: ArchiveDataExport = {
    version: 1,
    kind: 'bookdock-data-export',
    scope: input.scope,
    exportedAt: input.now ?? Date.now(),
  }
  if (input.scope !== 'time') {
    const notes = buildLocalNotesExport(snapshot, input.bookId)
    result.books = notes.books
    result.reviews = notes.reviews
  }
  if (input.scope !== 'notes') {
    const time = buildLocalTimeExport(snapshot, input.bookId)
    result.sessions = time.sessions
    result.durationFacts = time.durationFacts
  }
  return result
}

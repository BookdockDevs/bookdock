import { deviceCatalogVisibility, readingRangeSchema } from '@bookdock/shared'
import type { ClientVaultReadingSnapshot, ClientReadingBookView, ReadingRange, ReadingRecordSummaryRes } from '@bookdock/shared'
import { projectDeviceReading } from '@bookdock/shared/device-reading-projection'

import { localReadingContributions } from './reading-projection'

export function projectLocalVaultReading(snapshot: ClientVaultReadingSnapshot, input: ReadingRange = {}, today?: string, showHidden = false) {
  const range = readingRangeSchema.parse(input)
  const timezone = range.timezone ?? Intl.DateTimeFormat().resolvedOptions().timeZone
  const formatter = new Intl.DateTimeFormat('en-CA', { timeZone: timezone, year: 'numeric', month: '2-digit', day: '2-digit' })
  const visibleSources = snapshot.books.filter(({ book }) => showHidden || !deviceCatalogVisibility(book.catalog, snapshot.organization).hiddenReason)
  const books = visibleSources.map(({ book, state, completions, ...reading }) => ({
    bookId: book.ref.bookId, title: book.title, author: book.authors.join(', '),
    progress: state?.fraction == null ? null : state.fraction * 100,
    readStatus: state?.readStatus ?? null,
    tags: book.catalog?.tags, categoryPath: book.catalog?.categoryPath,
    coverPaletteId: book.catalog?.coverPaletteId ?? null,
    coverPaletteKey: JSON.stringify([book.ref.scope, book.ref.bookId]),
    completionDates: completions.completions.map(({ completedAt }) => formatter.format(completedAt)),
    sessions: localReadingContributions({ ...reading, book, state, completions }).map(({ session, slices, words }) => ({
      durationSeconds: session.durationSeconds, words,
      buckets: slices.map(({ date, hour, durationSeconds }) => ({ date, hour, seconds: durationSeconds })),
    })),
  }))
  const result = projectDeviceReading(books, { ...range, today: today ?? formatter.format(Date.now()) })
  const summary: ReadingRecordSummaryRes = {
    ...result.summary, totalWordsRead: result.summary.totalWordsRead ?? 0,
    scope: { ...result.summary.scope, totalWordsRead: result.summary.scope.totalWordsRead ?? 0 },
  }
  const sources = new Map(snapshot.books.map((item) => [item.book.ref.bookId, item]))
  const byBook: ClientReadingBookView[] = result.byBook.map((item) => {
    const source = sources.get(item.bookId)!
    return {
      ...item, ref: source.book.ref, coverKey: null, author: item.author ?? '', referenceDurationSeconds: 0,
      coverPaletteId: source.book.catalog?.coverPaletteId ?? null,
      readStatus: source.state?.readStatus ?? null, progress: item.progress ?? null,
    }
  })
  const daily = result.daily.filter((item) => item.durationSeconds > 0)
    .map(({ date, durationSeconds }) => ({ date, durationSeconds }))
  return { summary, daily, hourly: result.hourly, byBook, byCategory: result.byCategory, byTag: result.byTag }
}

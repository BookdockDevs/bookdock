import type { ReadingWordState } from './reading-ledger'

interface ReadingBucket {
  date: string
  hour?: number | null
  seconds: number
}

interface DeviceReadingBook {
  bookId: string
  title: string
  author?: string | null
  categoryPath?: string[] | null
  tags?: string[]
  progress?: number | null
  readStatus?: string | null
  coverPaletteId?: string | null
  coverPaletteKey?: string
  undatedSeconds?: number
  legacyFinished?: boolean
  completionDates: string[]
  sessions: { durationSeconds: number; words?: number | null; buckets: ReadingBucket[] }[]
}

export interface DeviceReadingRange {
  today: string
  from?: string | null
  to?: string | null
  yearFrom?: string | null
}

const shift = (date: string, days: number) => new Date(Date.parse(`${date}T00:00:00Z`) + days * 86_400_000).toISOString().slice(0, 10)

function streak(dates: string[]) {
  let current = 0
  let longest = 0
  let previous: string | undefined
  for (const date of dates) {
    current = previous && shift(previous, 1) === date ? current + 1 : 1
    longest = Math.max(longest, current)
    previous = date
  }
  return { current, longest }
}

function add<K>(totals: Map<K, number>, key: K, amount: number) {
  totals.set(key, (totals.get(key) ?? 0) + amount)
}

function daysRead(daily: Map<string, number>) {
  return [...daily].filter(([, seconds]) => seconds >= 60).map(([date]) => date).sort()
}

function wordState(known: number | null, unknown: boolean): ReadingWordState {
  return unknown ? known === null ? 'unknown' : 'partial' : 'known'
}

export function projectDeviceReading(books: DeviceReadingBook[], { today, from, to, yearFrom }: DeviceReadingRange) {
  const within = (date: string) => (!from || date >= from) && (!to || date <= to)
  const unbounded = !from && !to
  const daily = new Map<string, number>()
  const totalDaily = new Map<string, number>()
  const wordsByDay = new Map<string, number>()
  const finishedByDay = new Map<string, Set<string>>()
  const hours = Array.from({ length: 24 }, () => ({ seconds: 0, dates: new Set<string>() }))
  const categories = new Map<string, { path: string[]; seconds: number; count: number }>()
  const tags = new Map<string, { seconds: number; count: number }>()
  const finished = new Set<string>()
  const byBook = []
  let allSeconds = 0
  let allBooks = 0
  let allUndated = 0
  let scopedSeconds = 0
  let scopedUndated = 0
  let allWords: number | null = null
  let scopedWords: number | null = null
  let allUnknown = false
  let scopedUnknown = false

  for (const book of books) {
    const undated = book.undatedSeconds ?? 0
    const includedUndated = unbounded ? undated : 0
    allUndated += undated
    scopedUndated += includedUndated
    allUnknown ||= undated > 0
    scopedUnknown ||= includedUndated > 0
    const total = book.sessions.reduce((sum, item) => sum + item.durationSeconds, undated)
    allSeconds += total
    if (total > 0) allBooks++
    let seconds = includedUndated
    const bookDaily = new Map<string, number>()
    for (const session of book.sessions) {
      const bucketSeconds = session.buckets.reduce((sum, bucket) => sum + bucket.seconds, 0)
      if (session.words != null) allWords = (allWords ?? 0) + session.words
      else if (session.durationSeconds > 0) allUnknown = true
      for (const bucket of session.buckets) {
        add(totalDaily, bucket.date, bucket.seconds)
        if (!within(bucket.date)) continue
        add(daily, bucket.date, bucket.seconds)
        add(bookDaily, bucket.date, bucket.seconds)
        seconds += bucket.seconds
        if (bucket.hour != null && hours[bucket.hour]) {
          hours[bucket.hour]!.seconds += bucket.seconds
          hours[bucket.hour]!.dates.add(bucket.date)
        }
        if (session.words == null) scopedUnknown ||= bucket.seconds > 0
        else if (bucketSeconds > 0) {
          const words = session.words * bucket.seconds / bucketSeconds
          scopedWords = (scopedWords ?? 0) + words
          add(wordsByDay, bucket.date, words)
        }
      }
    }

    if (unbounded && book.legacyFinished && !book.completionDates.length) finished.add(book.bookId)
    for (const date of book.completionDates) {
      if (!within(date)) continue
      finished.add(book.bookId)
      const day = finishedByDay.get(date) ?? new Set<string>()
      day.add(book.bookId)
      finishedByDay.set(date, day)
    }

    if (seconds <= 0) continue
    scopedSeconds += seconds
    byBook.push({
      bookId: book.bookId, title: book.title, author: book.author, coverPaletteId: book.coverPaletteId,
      coverPaletteKey: book.coverPaletteKey, progress: book.progress, readStatus: book.readStatus,
      durationSeconds: seconds, days: daysRead(bookDaily).length, lastReadDate: [...bookDaily.keys()].sort().at(-1),
    })
    const path = book.categoryPath ?? []
    const key = JSON.stringify(path)
    const category = categories.get(key) ?? { path, seconds: 0, count: 0 }
    category.seconds += seconds
    category.count++
    categories.set(key, category)
    for (const name of new Set(book.tags)) {
      const tag = tags.get(name) ?? { seconds: 0, count: 0 }
      tag.seconds += seconds
      tag.count++
      tags.set(name, tag)
    }
  }

  const totalDays = daysRead(totalDaily)
  const scopedDays = daysRead(daily)
  const elapsedDays = totalDays.filter((date) => date <= today)
  const allStreak = streak(elapsedDays)
  const latest = elapsedDays.at(-1)
  const weekday = new Date(`${today}T00:00:00Z`).getUTCDay()
  const monday = shift(today, -((weekday + 6) % 7))
  const monthStart = `${today.slice(0, 7)}-01`
  const previousMonthEnd = shift(monthStart, -1)
  const sum = (first: string, last: string) => [...totalDaily].reduce((seconds, [date, count]) => (
    date >= first && date <= last ? seconds + count : seconds
  ), 0)
  return {
    summary: {
      totalSeconds: allSeconds, totalBooks: allBooks, totalDays: totalDays.length,
      todaySeconds: totalDaily.get(today) ?? 0, firstRecordedDate: [...totalDaily.keys()].sort()[0],
      undatedDurationSeconds: allUndated, referenceDurationSeconds: 0,
      currentStreak: latest === today || latest === shift(today, -1) ? allStreak.current : 0,
      longestStreak: streak(totalDays).longest,
      weekSeconds: sum(monday, today), prevWeekSeconds: sum(shift(monday, -7), shift(monday, -1)),
      monthSeconds: sum(monthStart, today), prevMonthSeconds: sum(`${previousMonthEnd.slice(0, 7)}-01`, previousMonthEnd),
      totalWordsRead: allWords, wordState: wordState(allWords, allUnknown),
      scope: {
        totalSeconds: scopedSeconds, totalBooks: byBook.length, totalDays: scopedDays.length,
        undatedDurationSeconds: scopedUndated, referenceDurationSeconds: 0,
        longestStreak: streak(scopedDays).longest, finishedBooks: finished.size,
        totalWordsRead: scopedWords, wordState: wordState(scopedWords, scopedUnknown), wordsPartial: scopedUnknown,
      },
    },
    daily: [...new Set([...daily.keys(), ...finishedByDay.keys()])].sort().map((date) => ({
      date, durationSeconds: daily.get(date) ?? 0, totalWordsRead: wordsByDay.get(date),
      finishedBookIds: [...(finishedByDay.get(date) ?? [])].sort().map((id) => `device:${id}`),
    })),
    yearlyDaily: yearFrom ? [...totalDaily.keys()].filter((date) => date >= yearFrom && date <= today).sort()
      .map((date) => ({ date, durationSeconds: totalDaily.get(date)! })) : [],
    hourly: hours.map(({ seconds, dates }, hour) => ({ hour, durationSeconds: seconds, days: dates.size })),
    byBook,
    byCategory: [...categories.values()].map(({ path, seconds, count }) => ({
      categoryPath: path.length ? path : null, name: path.at(-1) ?? null,
      parentName: path.length === 2 ? path[0]! : null, durationSeconds: seconds, bookCount: count,
    })),
    byTag: [...tags].map(([name, { seconds, count }]) => ({ name, durationSeconds: seconds, bookCount: count })),
  }
}

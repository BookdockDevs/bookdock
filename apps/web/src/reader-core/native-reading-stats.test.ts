import { describe, expect, it } from 'vitest'

import { mergeNativeArchiveStats, mergeNativeReadingSummary } from './native-reading-stats'

describe('combining native reading statistics', () => {
  it('keeps both book sources and adds time while preserving distinct counters', () => {
    const date = '2026-11-27'
    const categoryPath = ['Fiction', 'Mystery']
    const duration = (durationSeconds: number, bookId: string, totalWordsRead?: number) => {
      const day = { date, durationSeconds }
      return {
        summary: {
          totalSeconds: durationSeconds, todaySeconds: durationSeconds, totalBooks: 1, totalDays: 1,
          currentStreak: 1, longestStreak: 1, weekSeconds: durationSeconds, totalWordsRead,
          scope: { totalSeconds: durationSeconds, totalBooks: 1, totalDays: 1, longestStreak: 1, totalWordsRead },
        },
        daily: [day],
        yearlyDaily: [day],
        hourly: [{ hour: 14, durationSeconds, days: 1 }],
        byBook: [{ bookId, durationSeconds, title: 'Same title', referenceDurationSeconds: 0,
          days: 1, progress: null, readStatus: null }],
        byCategory: [{ categoryPath, name: 'Mystery', parentName: 'Fiction', durationSeconds, bookCount: 1 }],
        byTag: [{ name: 'Read', durationSeconds, bookCount: 1 }],
      }
    }
    const projection = mergeNativeArchiveStats(duration(90, 'server-id'), duration(120, 'device-id', 25))

    expect(projection.summary).toMatchObject({
      totalSeconds: 210, totalBooks: 2, totalDays: 1, longestStreak: 1, weekSeconds: 210,
      totalWordsRead: 25, wordState: 'partial',
      scope: { totalSeconds: 210, totalBooks: 2, totalDays: 1, totalWordsRead: 25, wordState: 'partial' },
    })
    expect(projection.daily).toEqual([{ date, durationSeconds: 210 }])
    expect(projection.yearlyDaily).toEqual(projection.daily)
    expect(projection.hourly).toEqual([{ hour: 14, durationSeconds: 210, days: 1 }])
    expect(projection.byBook.map((book) => book.bookId)).toEqual(['device-id', 'server-id'])
    expect(projection.byCategory).toMatchObject([{ categoryPath, durationSeconds: 210, bookCount: 1 }])
    expect(projection.byTag).toEqual([{ name: 'Read', durationSeconds: 210, bookCount: 1 }])
  })

  it('merges daily word counts and completion identities across native sources', () => {
    const date = '2026-11-27'
    const snapshot = (daily: { date: string; durationSeconds: number; totalWordsRead: number; finishedBookIds: string[] }[]) => ({
      daily, yearlyDaily: [], hourly: [], byBook: [], byCategory: [], byTag: [],
    })
    const result = mergeNativeArchiveStats(
      snapshot([{ date, durationSeconds: 120, totalWordsRead: 340.5, finishedBookIds: ['server'] }]),
      snapshot([{ date, durationSeconds: 90, totalWordsRead: 139.5, finishedBookIds: ['server', 'device'] }]),
    )
    expect(result.daily).toEqual([
      { date, durationSeconds: 210, totalWordsRead: 480, finishedBookIds: ['server', 'device'] },
    ])
  })

  it('qualifies days after adding both sources and preserves all-time totals for bounded requests', () => {
    const snapshot = (daily: { date: string; durationSeconds: number }[]) => ({
      summary: {
        totalSeconds: 100, todaySeconds: 0, totalBooks: 1, totalDays: 10, currentStreak: 1, longestStreak: 5,
        scope: { totalSeconds: 90, totalBooks: 1, totalDays: 1, longestStreak: 1 },
      },
      daily, yearlyDaily: [], hourly: [], byBook: [], byCategory: [], byTag: [],
    })
    const remote = snapshot([{ date: '2026-02-01', durationSeconds: 60 }, { date: '2026-02-02', durationSeconds: 30 }])
    const device = snapshot([{ date: '2026-02-02', durationSeconds: 30 }, { date: '2026-02-03', durationSeconds: 60 }])
    expect(mergeNativeArchiveStats(remote, device).summary).toMatchObject({
      totalDays: 10, longestStreak: 5, scope: { totalDays: 3, longestStreak: 3 },
    })
    expect(mergeNativeArchiveStats(remote, device, '2026-02-04').summary).toMatchObject({
      totalDays: 3, longestStreak: 3, currentStreak: 3,
    })
  })

  it('retains unknown word counts and adds imported undated time without extra dates', () => {
    const remote = { totalSeconds: 80, todaySeconds: 80, totalBooks: 1 }
    const device = { totalSeconds: 160, todaySeconds: 0, totalBooks: 1, undatedDurationSeconds: 160 }
    const result = mergeNativeReadingSummary(remote, device)
    expect(result).toMatchObject({ totalSeconds: 240, todaySeconds: 80, undatedDurationSeconds: 160, wordState: 'unknown' })
    expect(result?.totalWordsRead).toBeUndefined()
  })
})

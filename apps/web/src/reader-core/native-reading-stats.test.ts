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

  it('retains unknown word counts and adds imported undated time without extra dates', () => {
    const remote = { totalSeconds: 80, todaySeconds: 80, totalBooks: 1 }
    const device = { totalSeconds: 160, todaySeconds: 0, totalBooks: 1, undatedDurationSeconds: 160 }
    const result = mergeNativeReadingSummary(remote, device)
    expect(result).toMatchObject({ totalSeconds: 240, todaySeconds: 80, undatedDurationSeconds: 160, wordState: 'unknown' })
    expect(result?.totalWordsRead).toBeUndefined()
  })
})

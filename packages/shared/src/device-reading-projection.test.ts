import { describe, expect, it } from 'vitest'

import { projectDeviceReading } from './device-reading-projection'

describe('device reading projection', () => {
  it('counts undated reading only in unbounded totals and apportions words by recorded bucket', () => {
    const today = '2026-11-02'
    const books = [{
      bookId: 'book', title: 'Book', undatedSeconds: 240, completionDates: [today, today],
      sessions: [{ durationSeconds: 90, words: 300, buckets: [
        { date: '2026-11-01', hour: 23, seconds: 60 },
        { date: today, hour: 0, seconds: 30 },
      ] }],
    }]
    const all = projectDeviceReading(books, { today })
    const todayOnly = projectDeviceReading(books, { today, from: today, to: today })
    expect(all.summary).toMatchObject({
      totalSeconds: 330, undatedDurationSeconds: 240, totalDays: 1, totalWordsRead: 300, wordState: 'partial',
      scope: { totalSeconds: 330, finishedBooks: 1 },
    })
    expect(todayOnly.summary.scope).toMatchObject({
      totalSeconds: 30, undatedDurationSeconds: 0, totalDays: 0, finishedBooks: 1, totalWordsRead: 100, wordState: 'known',
    })
    expect(todayOnly.daily).toEqual([{ date: today, durationSeconds: 30, totalWordsRead: 100, finishedBookIds: ['device:book'] }])
    expect(todayOnly.hourly[0]).toEqual({ hour: 0, durationSeconds: 30, days: 1 })
  })
})

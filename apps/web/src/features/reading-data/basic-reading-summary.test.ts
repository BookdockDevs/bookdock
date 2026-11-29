import { describe, expect, it } from 'vitest'

import { mergeBasicReadingSummary, projectBasicDeviceReadingSummary } from '@bookdock/shared'

describe('portable basic reading summary', () => {
  it('uses the capture timezone for midnight splits and keeps dates from legacy captures', () => {
    const local = projectBasicDeviceReadingSummary([
      { sessions: [{ date: '2026-11-25', durationSeconds: 120, timezone: 'Asia/Shanghai',
        startedAt: Date.parse('2026-11-25T15:59:00Z'), endedAt: Date.parse('2026-11-25T16:01:00Z') }] },
      { sessions: [{ date: '2026-11-26', durationSeconds: 10 }] },
      { sessions: [] },
    ], '2026-11-26')
    expect(local).toEqual({ totalSeconds: 130, todaySeconds: 70, totalBooks: 2 })
    expect(mergeBasicReadingSummary({ totalSeconds: 20, todaySeconds: 10, totalBooks: 1 }, local))
      .toEqual({ totalSeconds: 150, todaySeconds: 80, totalBooks: 3 })
  })
})

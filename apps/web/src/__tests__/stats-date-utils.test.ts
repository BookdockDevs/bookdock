import { describe, it, expect } from 'vitest'

import { fillDailyDays, heatmapWeeks, periodRange, shiftPeriod } from '../features/stats/date-utils'

function fmt(d: Date): string {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

describe('periodRange', () => {
  it('returns the Monday-start week containing the anchor', () => {
    const range = periodRange('week', new Date(2026, 6, 30)) // Thursday
    expect(fmt(range.from)).toBe('2026-07-27')
    expect(fmt(range.to)).toBe('2026-08-02')
  })

  it('treats Sunday as the last day of the same week', () => {
    const range = periodRange('week', new Date(2026, 7, 2))
    expect(fmt(range.from)).toBe('2026-07-27')
    expect(fmt(range.to)).toBe('2026-08-02')
  })

  it('handles February in leap and non-leap years', () => {
    expect(fmt(periodRange('month', new Date(2026, 1, 10)).to)).toBe('2026-02-28')
    expect(fmt(periodRange('month', new Date(2024, 1, 10)).to)).toBe('2024-02-29')
  })
})

describe('shiftPeriod', () => {

  it('shifts months across year boundaries', () => {
    expect(fmt(shiftPeriod('month', new Date(2026, 0, 15), -1))).toBe('2025-12-01')
    expect(fmt(shiftPeriod('month', new Date(2026, 11, 15), 1))).toBe('2027-01-01')
  })
})

describe('fillDailyDays', () => {
  it('fills days without records with zero', () => {
    const filled = fillDailyDays(
      [{ date: '2026-07-29', durationSeconds: 3661 }],
      new Date(2026, 6, 27),
      new Date(2026, 7, 2),
    )
    expect(filled).toHaveLength(7)
    expect(filled.find((d) => d.date === '2026-07-29')?.durationSeconds).toBe(3661)
    expect(filled.find((d) => d.date === '2026-07-28')?.durationSeconds).toBe(0)
    expect(filled.find((d) => d.date === '2026-08-02')?.durationSeconds).toBe(0)
  })
})

describe('heatmapWeeks', () => {
  it('builds Monday-start week columns covering the whole year', () => {
    const weeks = heatmapWeeks(2026)
    expect(weeks.every((w) => w.length === 7)).toBe(true)
    // Jan 1 2026 is a Thursday: the first week pads Mon-Wed of Dec 2025 with null
    expect(weeks[0][0]).toBeNull()
    expect(weeks[0][1]).toBeNull()
    expect(weeks[0][2]).toBeNull()
    expect(weeks[0][3]).toBe('2026-01-01')
    const dates = weeks.flat().filter((d): d is string => d !== null)
    expect(dates).toHaveLength(365)
    expect(dates[0]).toBe('2026-01-01')
    expect(dates[dates.length - 1]).toBe('2026-12-31')
  })
})

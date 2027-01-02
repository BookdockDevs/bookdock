import { describe, expect, it } from 'vitest'

import { formatReadingProgress, hasStartedReading } from './reading-progress-display'

describe('formatReadingProgress', () => {
  it('returns null for missing, non-finite, or zero progress', () => {
    expect(formatReadingProgress(null)).toBeNull()
    expect(formatReadingProgress(undefined)).toBeNull()
    expect(formatReadingProgress(Number.NaN)).toBeNull()
    expect(formatReadingProgress(0)).toBeNull()
    expect(formatReadingProgress(-5)).toBeNull()
  })

  it('returns "<1%" for positive progress below 1%', () => {
    expect(formatReadingProgress(0.01)).toBe('<1%')
    expect(formatReadingProgress(0.4)).toBe('<1%')
    expect(formatReadingProgress(0.5)).toBe('<1%')
    expect(formatReadingProgress(0.99)).toBe('<1%')
  })

  it('rounds 1..99.9 without rounding incomplete progress up to 100%', () => {
    expect(formatReadingProgress(1)).toBe('1%')
    expect(formatReadingProgress(1.4)).toBe('1%')
    expect(formatReadingProgress(1.5)).toBe('2%')
    expect(formatReadingProgress(42.3)).toBe('42%')
    expect(formatReadingProgress(99.4)).toBe('99%')
    expect(formatReadingProgress(99.8)).toBe('99%')
  })

  it('returns "100%" at or above 100%', () => {
    expect(formatReadingProgress(100)).toBe('100%')
    expect(formatReadingProgress(105)).toBe('100%')
  })
})

describe('hasStartedReading', () => {
  it('is false when neither progress nor lastReadAt is positive', () => {
    expect(hasStartedReading(null, null)).toBe(false)
    expect(hasStartedReading(0, null)).toBe(false)
    expect(hasStartedReading(0, 0)).toBe(false)
  })

  it('is true when progress or lastReadAt indicates prior reading', () => {
    expect(hasStartedReading(0.2, null)).toBe(true)
    expect(hasStartedReading(0, 1_700_000_000_000)).toBe(true)
    expect(hasStartedReading(null, 1_700_000_000_000)).toBe(true)
    expect(hasStartedReading(45, 1_700_000_000_000)).toBe(true)
  })
})

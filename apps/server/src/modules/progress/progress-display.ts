import { sql } from 'drizzle-orm'

import { bookStates } from '../../db/schema'

/**
 * SQL expression returning effective reading progress in `0..100`.
 *
 * `book_states.percent` stores a rounded integer, which collapses two boundaries:
 * - early progress (`0 < fraction < 0.01`) rounds to `0` (hiding `<1%`) or `1`,
 * - near-end progress (`0.99 <= fraction < 1`) rounds up to `100`.
 *
 * Preserve `fraction * 100` at those two boundaries when consistent with `percent`,
 * and keep the integer `book_states.percent` everywhere else so callers never see
 * noisy floating-point values like `27.999999999999996`.
 */
export function effectiveBookProgressSql() {
  return sql<number>`coalesce(
    CASE
      WHEN json_extract(${bookStates.progressData}, '$.fraction') IS NOT NULL
        AND json_extract(${bookStates.progressData}, '$.fraction') > 0
        AND json_extract(${bookStates.progressData}, '$.fraction') < 0.01
        AND ${bookStates.percent} <= 1
        THEN round(json_extract(${bookStates.progressData}, '$.fraction') * 100.0, 4)
      WHEN json_extract(${bookStates.progressData}, '$.fraction') IS NOT NULL
        AND json_extract(${bookStates.progressData}, '$.fraction') >= 0.99
        AND json_extract(${bookStates.progressData}, '$.fraction') < 1
        AND ${bookStates.percent} >= 99
        THEN round(json_extract(${bookStates.progressData}, '$.fraction') * 100.0, 4)
      ELSE NULL
    END,
    ${bookStates.percent},
    0
  )`
}

/**
 * JS counterpart to `effectiveBookProgressSql` for single-row lookups.
 */
export function resolveBookProgress(
  state?: {
    percent?: number | null
    progressData?: { fraction?: number | null } | null
  } | null,
): number {
  const percent = state?.percent ?? 0
  const fraction = state?.progressData?.fraction
  if (typeof fraction === 'number' && Number.isFinite(fraction)) {
    if (fraction > 0 && fraction < 0.01 && percent <= 1) {
      return Math.round(fraction * 100 * 10_000) / 10_000
    }
    if (fraction >= 0.99 && fraction < 1 && percent >= 99) {
      return Math.round(fraction * 100 * 10_000) / 10_000
    }
  }
  return percent
}

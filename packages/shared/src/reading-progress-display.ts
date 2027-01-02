/**
 * Formats reading progress (0–100) for library cards, list rows, recent reads,
 * and detail buttons.
 *
 * - `<= 0` or missing: returns `null` (hide on library cards; never show "0%").
 * - `0 < progress < 1`: returns `"<1%"` so early progress on long books is visible
 *   without fabricating "1%".
 * - `1 <= progress < 100`: rounds to whole percent, capped at `"99%"` so incomplete
 *   progress never rounds up to `"100%"`.
 * - `>= 100`: returns `"100%"`.
 */
export function formatReadingProgress(progress: number | null | undefined): string | null {
  if (progress == null || !Number.isFinite(progress) || progress <= 0) return null
  if (progress < 1) return '<1%'
  if (progress >= 100) return '100%'
  return `${Math.min(99, Math.round(progress))}%`
}

/**
 * Returns whether the user has started reading a book — either by advancing
 * progress or by having a recorded reading timestamp (`lastReadAt`).
 */
export function hasStartedReading(
  progress: number | null | undefined,
  lastReadAt: number | null | undefined,
): boolean {
  if (progress != null && Number.isFinite(progress) && progress > 0) return true
  return typeof lastReadAt === 'number' && Number.isFinite(lastReadAt) && lastReadAt > 0
}

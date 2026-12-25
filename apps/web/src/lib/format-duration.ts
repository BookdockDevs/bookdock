type Translate = (key: string, options?: Record<string, string | number>) => string

/** Human-readable reading duration aligned across Web and iOS: "< 1m", "Xm", "Xh", or "Xh Ym". */
export function formatDuration(seconds: number, _: Translate): string {
  const safe = Math.max(0, seconds)
  if (safe === 0) return _('readingGoals.minutesOnly', { m: 0 })
  const totalMinutes = Math.floor(safe / 60)
  if (totalMinutes < 1) return _('readingGoals.lessThanMinute')
  const hours = Math.floor(totalMinutes / 60)
  const remMinutes = totalMinutes % 60
  if (hours === 0) return _('readingGoals.minutesOnly', { m: remMinutes })
  if (remMinutes === 0 || hours >= 100) return _('readingGoals.hoursOnly', { h: hours })
  return _('readingGoals.hoursMinutes', { h: hours, m: remMinutes })
}

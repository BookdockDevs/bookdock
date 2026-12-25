type Translate = (key: string, options?: Record<string, string | number>) => string

/** Clean duration formatting for reading goals: omits trailing "0 min" on whole hours. */
export function formatGoalDuration(seconds: number, _: Translate): string {
  const safe = Math.max(0, Math.floor(seconds))
  if (safe === 0) return _('readingGoals.minutesOnly', { m: 0 })
  const totalMinutes = Math.floor(safe / 60)
  if (totalMinutes < 1) return _('readingGoals.lessThanMinute')
  const hours = Math.floor(totalMinutes / 60)
  const remMinutes = totalMinutes % 60
  if (hours === 0) return _('readingGoals.minutesOnly', { m: remMinutes })
  if (remMinutes === 0 || hours >= 100) return _('readingGoals.hoursOnly', { h: hours })
  return _('readingGoals.hoursMinutes', { h: hours, m: remMinutes })
}

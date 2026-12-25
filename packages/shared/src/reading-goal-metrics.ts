export interface ReadingGoalProgress {
  /** Quantized progress ratio derived from displayed units (whole minutes or book count). */
  ratio: number
  /** Progress ratio clamped to [0, 1] for normal gauge rendering. */
  clampedRatio: number
  /** Integer completion percentage (0..999), aligned with displayed values and never 100% before completion. */
  percent: number
  /** True when any progress has been recorded (> 0), even below one displayed minute. */
  hasProgress: boolean
  /** True when actual progress meets or exceeds the target. */
  isCompleted: boolean
  /** True when displayed completion percentage exceeds 100%. */
  isOverflow: boolean
  /** Remaining duration rounded up to whole minutes (in seconds) so current + remaining matches target. */
  remainingDisplaySeconds: number
  /** Remaining count for book goals (0 for duration goals). */
  remainingCount: number
}

function goalPercent(ratio: number, isCompleted: boolean): number {
  const rounded = Math.round(ratio * 100)
  if (!isCompleted) return Math.min(99, Math.max(0, rounded))
  return Math.min(999, Math.max(100, rounded))
}

export function computeDurationGoalProgress(currentSeconds: number, targetMinutes: number): ReadingGoalProgress {
  const safeSeconds = Math.max(0, Math.floor(currentSeconds))
  const safeTargetMinutes = Math.max(0, Math.floor(targetMinutes))
  const targetSeconds = safeTargetMinutes * 60
  const displayMinutes = Math.floor(safeSeconds / 60)
  const remainingSeconds = Math.max(0, targetSeconds - safeSeconds)
  const remainingDisplaySeconds = remainingSeconds > 0 ? Math.ceil(remainingSeconds / 60) * 60 : 0
  const hasProgress = safeSeconds > 0
  const isCompleted = targetSeconds > 0 && safeSeconds >= targetSeconds
  const ratio = safeTargetMinutes > 0 ? displayMinutes / safeTargetMinutes : 0
  const percent = goalPercent(ratio, isCompleted)

  return {
    ratio,
    clampedRatio: Math.min(1, Math.max(0, ratio)),
    percent,
    hasProgress,
    isCompleted,
    isOverflow: percent > 100,
    remainingDisplaySeconds,
    remainingCount: 0,
  }
}

export function computeBookGoalProgress(currentBooks: number, targetBooks: number): ReadingGoalProgress {
  const safeBooks = Math.max(0, Math.floor(currentBooks))
  const safeTargetBooks = Math.max(0, Math.floor(targetBooks))
  const remainingCount = Math.max(0, safeTargetBooks - safeBooks)
  const hasProgress = safeBooks > 0
  const isCompleted = safeTargetBooks > 0 && safeBooks >= safeTargetBooks
  const ratio = safeTargetBooks > 0 ? safeBooks / safeTargetBooks : 0
  const percent = goalPercent(ratio, isCompleted)

  return {
    ratio,
    clampedRatio: Math.min(1, Math.max(0, ratio)),
    percent,
    hasProgress,
    isCompleted,
    isOverflow: percent > 100,
    remainingDisplaySeconds: 0,
    remainingCount,
  }
}

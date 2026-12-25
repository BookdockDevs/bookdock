import { describe, expect, it } from 'vitest'

import { computeBookGoalProgress, computeDurationGoalProgress } from './reading-goal-metrics'

describe('computeDurationGoalProgress', () => {
  it('aligns ratio and percent with displayed whole minutes', () => {
    // 5m54s against a 5m target displays as 5m / 5m -> 100%, not 118%
    const at5m54s = computeDurationGoalProgress(354, 5)
    expect(at5m54s).toMatchObject({
      ratio: 1,
      clampedRatio: 1,
      percent: 100,
      hasProgress: true,
      isCompleted: true,
      isOverflow: false,
      remainingDisplaySeconds: 0,
    })

    // 6m00s against a 5m target displays as 6m / 5m -> 120% overflow
    const at6m = computeDurationGoalProgress(360, 5)
    expect(at6m).toMatchObject({
      ratio: 1.2,
      clampedRatio: 1,
      percent: 120,
      hasProgress: true,
      isCompleted: true,
      isOverflow: true,
      remainingDisplaySeconds: 0,
    })
  })

  it('never rounds incomplete progress up to 100%', () => {
    // 4m59s against a 5m target -> 4m displayed, 1m remaining, 80%
    const at4m59s = computeDurationGoalProgress(299, 5)
    expect(at4m59s).toMatchObject({
      ratio: 0.8,
      percent: 80,
      isCompleted: false,
      isOverflow: false,
      remainingDisplaySeconds: 60,
    })

    // 299m against a 300m target -> 99.67% must clamp to 99% while incomplete
    const nearLargeTarget = computeDurationGoalProgress(299 * 60 + 30, 300)
    expect(nearLargeTarget).toMatchObject({
      percent: 99,
      isCompleted: false,
      isOverflow: false,
      remainingDisplaySeconds: 60,
    })
  })

  it('tracks sub-minute activity via hasProgress while keeping 0% until first full minute', () => {
    const subMinute = computeDurationGoalProgress(45, 5)
    expect(subMinute).toMatchObject({
      ratio: 0,
      clampedRatio: 0,
      percent: 0,
      hasProgress: true,
      isCompleted: false,
      isOverflow: false,
      remainingDisplaySeconds: 300,
    })
  })
})

describe('computeBookGoalProgress', () => {
  it('computes incomplete, complete, and overflow book progress', () => {
    expect(computeBookGoalProgress(0, 12)).toMatchObject({
      percent: 0,
      hasProgress: false,
      isCompleted: false,
      isOverflow: false,
      remainingCount: 12,
    })

    expect(computeBookGoalProgress(3, 2)).toMatchObject({
      ratio: 1.5,
      clampedRatio: 1,
      percent: 150,
      hasProgress: true,
      isCompleted: true,
      isOverflow: true,
      remainingCount: 0,
    })

    // 199 / 200 = 99.5% must clamp to 99% while incomplete
    expect(computeBookGoalProgress(199, 200)).toMatchObject({
      percent: 99,
      isCompleted: false,
      isOverflow: false,
      remainingCount: 1,
    })
  })
})

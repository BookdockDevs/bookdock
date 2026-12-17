import { isLightCssColor, mix } from '../lib/color'

export interface ViewportRect {
  left: number
  top: number
  right: number
  bottom: number
}

export interface TtsHighlightStyle {
  sentenceColor: string
  wordColor: string
  sentenceOpacity: number
  wordOpacity: number
  blendMode: 'multiply' | 'screen'
}

const HEX_COLOR_RE = /^#[0-9a-f]{6}$/i
const VIEWPORT_EDGE_TOLERANCE = 2

export const TTS_PREFETCH_MIN_SEGMENTS = 2
export const TTS_PREFETCH_MAX_SEGMENTS = 8
export const TTS_PREFETCH_TARGET_CHARS = 220

/**
 * Select a dynamic lookahead window of upcoming TTS segments based on a
 * character budget (~220 chars ≈ 30–45s of speech), bounded between 2 and 8
 * segments so short dialogue bursts stay buffered without over-fetching long
 * literary paragraphs.
 */
export function selectTtsPrefetchWindow<T extends { text: string }>(
  segments: readonly T[],
  options?: { minSegments?: number; maxSegments?: number; targetChars?: number },
): T[] {
  const minSegments = Math.max(1, options?.minSegments ?? TTS_PREFETCH_MIN_SEGMENTS)
  const maxSegments = Math.max(minSegments, options?.maxSegments ?? TTS_PREFETCH_MAX_SEGMENTS)
  const targetChars = Math.max(1, options?.targetChars ?? TTS_PREFETCH_TARGET_CHARS)
  const selected: T[] = []
  let totalChars = 0
  for (const segment of segments) {
    if (selected.length >= maxSegments) break
    selected.push(segment)
    totalChars += segment.text.trim().length
    if (selected.length >= minSegments && totalChars >= targetChars) break
  }
  return selected
}

function nonEmptyRects(rects: readonly ViewportRect[]): ViewportRect[] {
  return rects.filter((rect) => rect.right > rect.left && rect.bottom > rect.top)
}

function rectInsideViewport(rect: ViewportRect, viewport: ViewportRect): boolean {
  return rect.left >= viewport.left - VIEWPORT_EDGE_TOLERANCE
    && rect.right <= viewport.right + VIEWPORT_EDGE_TOLERANCE
    && rect.top >= viewport.top - VIEWPORT_EDGE_TOLERANCE
    && rect.bottom <= viewport.bottom + VIEWPORT_EDGE_TOLERANCE
}

function rectIntersectsViewport(rect: ViewportRect, viewport: ViewportRect): boolean {
  return rect.right > viewport.left + 1
    && rect.left < viewport.right - 1
    && rect.bottom > viewport.top + 1
    && rect.top < viewport.bottom - 1
}

/**
 * Pick the first TTS candidate sentence whose opening line starts inside the
 * current viewport so playback begins from the visible page instead of turning
 * backward to a cross-page sentence's origin. Falls back to the first sentence
 * intersecting the viewport (e.g. a single long sentence spanning the entire
 * page) and finally to index 0.
 */
export function pickVisibleTtsStartIndex(
  candidateRects: readonly (readonly ViewportRect[])[],
  viewport: ViewportRect,
): number {
  if (viewport.right <= viewport.left || viewport.bottom <= viewport.top) return 0
  let intersectingIndex = -1
  for (let index = 0; index < candidateRects.length; index++) {
    const rects = nonEmptyRects(candidateRects[index] ?? [])
    if (rects.length === 0) continue
    if (rectInsideViewport(rects[0]!, viewport)) return index
    if (intersectingIndex < 0 && rects.some((rect) => rectIntersectsViewport(rect, viewport))) {
      intersectingIndex = index
    }
  }
  return intersectingIndex >= 0 ? intersectingIndex : 0
}

/**
 * Decide whether the reader must navigate to reveal a TTS sentence.
 * Stays put when the opening line is already inside the viewport, or when the
 * sentence started before the viewport and continues visibly onto the current
 * page (avoiding an unexpected backward page flip).
 */
export function shouldRevealTtsSegment(
  rects: readonly ViewportRect[],
  viewport: ViewportRect,
): boolean {
  if (viewport.right <= viewport.left || viewport.bottom <= viewport.top) return false
  const visibleRects = nonEmptyRects(rects)
  if (visibleRects.length === 0) return true
  const first = visibleRects[0]!
  if (rectInsideViewport(first, viewport)) return false
  const startsBeforeViewport = first.right <= viewport.left + VIEWPORT_EDGE_TOLERANCE
    || first.bottom <= viewport.top + VIEWPORT_EDGE_TOLERANCE
  if (startsBeforeViewport && visibleRects.some((rect) => rectIntersectsViewport(rect, viewport))) {
    return false
  }
  return true
}

/**
 * Compute theme-adaptive TTS sentence and word highlight styling.
 * Uses `multiply` on light/eye-care themes and `screen` on dark themes so the
 * overlay keeps underlying text crisp across all reading palettes.
 */
export function resolveTtsHighlightStyle(theme: {
  bg: string
  fg: string
  primary?: string
}): TtsHighlightStyle {
  const dark = !isLightCssColor(theme.bg)
  const bgHex = HEX_COLOR_RE.test(theme.bg) ? theme.bg : (dark ? '#111111' : '#f4f4f4')
  const fgHex = HEX_COLOR_RE.test(theme.fg) ? theme.fg : (dark ? '#d6d6d6' : '#1c1917')
  const accentHex = theme.primary && HEX_COLOR_RE.test(theme.primary) ? theme.primary : fgHex

  if (dark) {
    return {
      sentenceColor: mix(accentHex, fgHex, 0.18),
      wordColor: mix(accentHex, fgHex, 0.42),
      sentenceOpacity: 0.22,
      wordOpacity: 0.36,
      blendMode: 'screen',
    }
  }

  return {
    sentenceColor: mix(accentHex, bgHex, 0.28),
    wordColor: mix(accentHex, bgHex, 0.06),
    sentenceOpacity: 0.18,
    wordOpacity: 0.34,
    blendMode: 'multiply',
  }
}

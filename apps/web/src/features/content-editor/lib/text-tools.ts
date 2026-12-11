import { fallbackTxtChapters, normalizeTxtText, predictTxtContinuationStart, scanTxtChapterBoundaries, type TocRulePattern } from '@bookdock/shared'

import type { EditorUnit } from './editor-draft'

function newUnitId() {
  return `tool-${globalThis.crypto.randomUUID()}`
}

export function previewTextChapters(
  text: string,
  patterns: readonly TocRulePattern[],
  alreadyNormalized = false,
  preservePatternLevels = false,
): EditorUnit[] {
  const normalized = alreadyNormalized ? text : normalizeTxtText(text)
  const scanned = scanTxtChapterBoundaries(normalized, patterns)
  const boundaries = scanned.length > 0 ? scanned : fallbackTxtChapters(normalized)
  const activePatterns = preservePatternLevels
    ? patterns.filter((pattern) => pattern.enabled !== false).flatMap((pattern) => {
        try { return [{ level: pattern.level, matcher: new RegExp(pattern.regex, 'm') }] } catch { return [] }
      })
    : []

  return boundaries.map((chapter) => {
    let level = chapter.level
    if (preservePatternLevels && !chapter.synthetic && activePatterns.length > 0) {
      const lineEnd = normalized.indexOf('\n', chapter.startOffset)
      const line = normalized.slice(chapter.startOffset, lineEnd < 0 ? normalized.length : lineEnd)
      const matched = activePatterns.find((pattern) => pattern.matcher.test(line))
      if (matched) level = matched.level
    }
    return {
      id: newUnitId(),
      title: chapter.title,
      content: normalized.slice(chapter.contentStartOffset, chapter.endOffset),
      level,
    }
  })
}

export function predictContinuationStartIndex(existing: readonly EditorUnit[], candidates: readonly EditorUnit[]): number {
  return predictTxtContinuationStart(existing, candidates)
}


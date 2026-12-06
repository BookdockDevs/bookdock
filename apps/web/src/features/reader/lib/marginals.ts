import i18n from 'i18next'

import { formatTime } from '@/lib/format-date'

import type { MarginalField } from '../types'

export interface MarginalContext {
  bookTitle: string
  chapterTitle: string
  /** 0-1 within the current chapter */
  chapterFraction: number | undefined
  /** 0-1 within the book */
  bookFraction: number | undefined
  /** Word count of the current chapter */
  chapterWordCount: number | undefined
  chapterRemainingTime?: string
  /** epoch ms (injectable for tests) */
  now?: number
}

export const MARGINAL_FIELDS: readonly MarginalField[] = [
  'none',
  'bookTitle',
  'chapter',
  'chapterProgress',
  'bookProgress',
  'chapterWordCount',
  'chapterRemainingTime',
  'time',
]

export const DEFAULT_MARGINAL_CONFIG = {
  header: ['bookTitle', 'none', 'none'] as [MarginalField, MarginalField, MarginalField],
  footer: ['chapter', 'none', 'bookProgress'] as [MarginalField, MarginalField, MarginalField],
  fontSize: 0,
}

export const DEFAULT_READING_WORDS_PER_MIN = 800
export const MIN_READING_WORDS_PER_MIN = 50
export const MAX_READING_WORDS_PER_MIN = 5000

export function resolveReadingWordsPerMinute(wordsPerMinute?: number | null): number {
  if (
    typeof wordsPerMinute === 'number'
    && Number.isFinite(wordsPerMinute)
    && wordsPerMinute >= MIN_READING_WORDS_PER_MIN
    && wordsPerMinute <= MAX_READING_WORDS_PER_MIN
  ) {
    return wordsPerMinute
  }
  return DEFAULT_READING_WORDS_PER_MIN
}

export function estimateRemainingMinutes(remainingWords: number, wordsPerMinute?: number | null): number {
  return Math.max(1, Math.ceil(remainingWords / resolveReadingWordsPerMinute(wordsPerMinute)))
}

function formatFraction(fraction: number | undefined): string {
  if (fraction === undefined || !Number.isFinite(fraction)) return ''
  return `${Math.round(Math.min(1, Math.max(0, fraction)) * 100)}%`
}


// Same shape as the removed bottom word-count badge: >=10000 renders as X.X万.
export function formatWordCount(count: number | undefined): string {
  if (count === undefined || !Number.isFinite(count) || count <= 0) return ''
  if (count >= 10000) {
    const formatted = (count / 10000).toFixed(1).replace(/\.0$/, '')
    return i18n.isInitialized ? i18n.t('stats.wordsWan', { n: formatted, defaultValue: `${formatted}万字` }) : `${formatted}万字`
  }
  const rounded = Math.round(count)
  return i18n.isInitialized ? i18n.t('stats.words', { n: rounded, defaultValue: `${rounded}字` }) : `${rounded}字`
}

// Pure field -> text composition (F4). Returns '' for 'none' and for fields
// whose data isn't available yet.
export function composeMarginalText(field: MarginalField, ctx: MarginalContext): string {
  switch (field) {
    case 'none':
      return ''
    case 'bookTitle':
      return ctx.bookTitle
    case 'chapter':
      return ctx.chapterTitle
    case 'chapterProgress':
      return formatFraction(ctx.chapterFraction)
    case 'bookProgress':
      return formatFraction(ctx.bookFraction)
    case 'chapterWordCount':
      return formatWordCount(ctx.chapterWordCount)
    case 'chapterRemainingTime':
      return ctx.chapterRemainingTime ?? ''
    case 'time':
      return formatTime(ctx.now ?? Date.now())
  }
}

export function composeMarginalLine(
  fields: [MarginalField, MarginalField, MarginalField],
  ctx: MarginalContext,
): [string, string, string] {
  return [composeMarginalText(fields[0], ctx), composeMarginalText(fields[1], ctx), composeMarginalText(fields[2], ctx)]
}

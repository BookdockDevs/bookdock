export {
  attributionLine, calendarDateParts, excerptParagraphs, EXCERPT_MAX_CHARS, formatChineseDate, formatShareDate,
  NOTE_MAX_CHARS, QUOTE_MAX_CHARS, shareFileName, toChineseNumeral, truncateExcerpt,
} from '@bookdock/shared/share-card'

export interface ExcerptTypography {
  fontSize: number
  lineHeight: number
  letterSpacing?: string
}

const TYPO_TIERS = [
  { max: 60, size: 26, lineHeight: 1.68, letterSpacing: '0.02em' },
  { max: 160, size: 21, lineHeight: 1.78, letterSpacing: '0.005em' },
  { max: 320, size: 18, lineHeight: 1.82, letterSpacing: 'normal' },
] as const

export const EXCERPT_MIN_FONT_SIZE = 15.5

/** Adaptive excerpt typography: adjusts font size, line height and letter spacing by length */
export function excerptTypography(length: number): ExcerptTypography {
  for (const tier of TYPO_TIERS) {
    if (length <= tier.max) {
      return { fontSize: tier.size, lineHeight: tier.lineHeight, letterSpacing: tier.letterSpacing }
    }
  }
  return { fontSize: EXCERPT_MIN_FONT_SIZE, lineHeight: 1.85, letterSpacing: 'normal' }
}

/** Adaptive excerpt font size: longer text renders smaller, down to a floor */
export function excerptFontSize(length: number): number {
  return excerptTypography(length).fontSize
}

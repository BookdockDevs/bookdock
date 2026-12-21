export { default as SHARE_CARD_LABELS } from './share-card-labels.json'

export type ShareCardTemplate = 'classic' | 'calendar' | 'ink' | 'letter' | 'brocade'
export type ShareCardBackground = 'cream' | 'white' | 'pink' | 'green' | 'blue' | 'black' | 'navy' | 'slate'

export const SHARE_CARD_TEMPLATES: ShareCardTemplate[] = ['classic', 'calendar', 'ink', 'letter', 'brocade']

export interface CardColors {
  bg: string
  /** Body text */
  text: string
  /** Attribution / quote / identity secondary text */
  sub: string
  /** Decorations: ink bars, letter frame, calendar divider, quote glyph */
  accent: string
  watermark: string
}

export interface BackgroundOption {
  id: ShareCardBackground
  dark?: true
  colors: CardColors
}

const LIGHT_TEXT = { text: '#1c1917', sub: '#57534e', accent: '#44403c', watermark: '#8c857e' }
const DARK_TEXT = { text: '#f5f5f4', sub: '#d6d3d1', accent: '#e7e5e4', watermark: '#8c857e' }

export const BACKGROUND_OPTIONS: BackgroundOption[] = [
  { id: 'white', colors: { bg: '#ffffff', ...LIGHT_TEXT } },
  { id: 'cream', colors: { bg: '#f9f6f0', ...LIGHT_TEXT } },
  { id: 'pink', colors: { bg: '#fbf3ef', ...LIGHT_TEXT } },
  { id: 'green', colors: { bg: '#f1f6ef', ...LIGHT_TEXT } },
  { id: 'blue', colors: { bg: '#eef4fa', ...LIGHT_TEXT } },
  { id: 'black', dark: true, colors: { bg: '#1c1917', ...DARK_TEXT } },
  { id: 'navy', dark: true, colors: { bg: '#1f2a52', ...DARK_TEXT } },
  { id: 'slate', dark: true, colors: { bg: '#586c8a', text: '#f8fafc', sub: '#e2e8f0', accent: '#e2e8f0', watermark: '#aebdd4' } },
]

export function cardColors(id: ShareCardBackground): CardColors {
  return (BACKGROUND_OPTIONS.find((b) => b.id === id) ?? BACKGROUND_OPTIONS[1]).colors
}

export interface ShareCardPrefs {
  template: ShareCardTemplate
  font: string
  cjkFont: string
  background: ShareCardBackground
  /** Footer brand zone: hidden / "Bookdock" / "书坞". QR codes are a documented
   *  future seam (book sharing), decided against for now */
  brand: ShareCardBrand
}

export type ShareCardBrand = 'off' | 'en' | 'zh'

export const BRAND_OPTIONS: ShareCardBrand[] = ['en', 'zh', 'off']
export const BRAND_CYCLE: ShareCardBrand[] = ['off', 'en', 'zh']

export function nextBrand(brand: ShareCardBrand): ShareCardBrand {
  return BRAND_CYCLE[(BRAND_CYCLE.indexOf(brand) + 1) % BRAND_CYCLE.length]
}

export const DEFAULT_SHARE_CARD_PREFS: ShareCardPrefs = {
  template: 'classic',
  font: 'serif',
  cjkFont: 'serif',
  background: 'cream',
  brand: 'en',
}


export const EXCERPT_MAX_CHARS = 600
export const NOTE_MAX_CHARS = 600
/** The quoted excerpt on an idea card is context, not the subject — capped tighter */
export const QUOTE_MAX_CHARS = 200

/** Hard cap for the card body; truncation is display-only, the annotation keeps full text */
export function truncateExcerpt(text: string, max = EXCERPT_MAX_CHARS): string {
  const chars = [...text]
  if (chars.length <= max) return text
  return `${chars.slice(0, max).join('')}……`
}

/** Split raw excerpt text into display paragraphs: blank-line runs become
 * paragraph breaks, so card spacing is CSS-controlled instead of depending on
 * the book's own blank lines (which whitespace-pre-wrap would double-render) */
export function excerptParagraphs(text: string): string[] {
  return text
    .replace(/\r\n?/g, '\n')
    .split(/\n+/)
    .map((p) => p.trim())
    .filter(Boolean)
}

/** `书名 · 章节名`, degrading to `书名` when the chapter is unknown */
export function attributionLine(title: string, chapter: string | null): string {
  return chapter ? `${title} · ${chapter}` : title
}

/** `书摘-书名-YYYYMMDD.png` with filesystem-hostile characters stripped */
export function shareFileName(title: string, date = new Date()): string {
  return shareFileNameForDay(title, shareDay(date))
}

export interface ShareDay {
  year: number
  month: number
  day: number
  weekday: number
}

function shareDay(date: Date): ShareDay {
  return { year: date.getFullYear(), month: date.getMonth() + 1, day: date.getDate(), weekday: date.getDay() }
}

export function shareFileNameForDay(title: string, date: ShareDay): string {
  const safe = title.replace(/[\\/:*?"<>|]/g, '').trim() || 'book'
  const y = date.year
  const m = String(date.month).padStart(2, '0')
  const d = String(date.day).padStart(2, '0')
  return `书摘-${safe}-${y}${m}${d}.png`
}

/** `2024/5/30` — unpadded, matching the idea-card "写于" convention */
export function formatShareDate(ts: number): string {
  return formatShareDay(shareDay(new Date(ts)))
}

export function formatShareDay(date: ShareDay): string {
  return `${date.year}/${date.month}/${date.day}`
}

const MONTH_NAMES_EN = [
  'JANUARY', 'FEBRUARY', 'MARCH', 'APRIL', 'MAY', 'JUNE',
  'JULY', 'AUGUST', 'SEPTEMBER', 'OCTOBER', 'NOVEMBER', 'DECEMBER',
]
const WEEKDAY_NAMES_ZH = ['星期日', '星期一', '星期二', '星期三', '星期四', '星期五', '星期六']

/** Calendar-template date block: big day, EN month-year, ZH weekday (screenshot convention) */
export function calendarDateParts(date = new Date()): { day: string; monthYear: string; weekday: string } {
  return calendarPartsForDay(shareDay(date))
}

export function calendarPartsForDay(date: ShareDay): { day: string; monthYear: string; weekday: string } {
  return {
    day: String(date.day),
    monthYear: `${MONTH_NAMES_EN[date.month - 1]} ${date.year}`,
    weekday: WEEKDAY_NAMES_ZH[date.weekday],
  }
}

const CN_DIGITS = ['〇', '一', '二', '三', '四', '五', '六', '七', '八', '九']

/** 1-31 → 一…三十一 (calendar numerals for month/day) */
export function toChineseNumeral(n: number): string {
  if (n < 10) return CN_DIGITS[n]
  const tens = Math.floor(n / 10)
  const ones = n % 10
  const tensPart = tens === 1 ? '十' : `${CN_DIGITS[tens]}十`
  return ones === 0 ? tensPart : `${tensPart}${CN_DIGITS[ones]}`
}

/** `二〇二四年五月三十日` — ink-template idea date (screenshot convention) */
export function formatChineseDate(ts: number): string {
  return formatChineseShareDay(shareDay(new Date(ts)))
}

export function formatChineseShareDay(date: ShareDay): string {
  const year = [...String(date.year)].map((c) => CN_DIGITS[Number(c)]).join('')
  return `${year}年${toChineseNumeral(date.month)}月${toChineseNumeral(date.day)}日`
}

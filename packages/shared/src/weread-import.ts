export const WEREAD_READINFO_ENDPOINT = 'https://weread.qq.com/web/book/readinfo'

/** A day cannot hold more than this; anything larger is a unit change or a
 * corrupt row, not reading. Same guard as the key channel (0.12 step 1). */
const MAX_DAY_SECONDS = 86_400

/** readDate is the epoch second of 00:00 on that day in UTC+8, so the date key
 * has to be derived in that zone rather than from the device locale. */
const CST_OFFSET_SECONDS = 8 * 3600

export interface WereadReadDay {
  /** `YYYY-MM-DD` in UTC+8. */
  date: string
  seconds: number
}

export interface WereadBookReadInfo {
  days: WereadReadDay[]
  /** The book's cumulative seconds, as reported. Never used to fill gaps. */
  totalSeconds: number
  progress: number | null
  /** `markedStatus === 4`. `finishedDate` only exists for these books. */
  finished: boolean
  finishedDate: string | null
  /** Days dropped by the plausibility guard, for the sync report. */
  droppedDays: number
}

/** `YYYY-MM-DD` for an epoch second that marks 00:00 UTC+8. */
export function readDayKey(timestamp: number): string | null {
  if (!Number.isFinite(timestamp) || timestamp <= 0) return null
  const shifted = new Date((timestamp + CST_OFFSET_SECONDS) * 1000)
  if (Number.isNaN(shifted.getTime())) return null
  return shifted.toISOString().slice(0, 10)
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

export function normalizeWereadReadInfo(payload: Record<string, unknown>): WereadBookReadInfo {
  const detail = isRecord(payload.readDetail) ? payload.readDetail : {}
  const rawDays = Array.isArray(detail.data) ? detail.data : []

  const days: WereadReadDay[] = []
  let droppedDays = 0
  for (const entry of rawDays) {
    if (!isRecord(entry)) continue
    const date = readDayKey(Number(entry.readDate))
    const seconds = Number(entry.readTime)
    if (!date || !Number.isFinite(seconds) || seconds <= 0 || seconds > MAX_DAY_SECONDS) {
      droppedDays += 1
      continue
    }
    days.push({ date, seconds: Math.round(seconds) })
  }

  const totalSeconds = Number(payload.readingTime)
  const progress = Number(payload.readingProgress)
  const markedStatus = Number(payload.markedStatus)

  return {
    days,
    totalSeconds: Number.isFinite(totalSeconds) && totalSeconds > 0 ? Math.round(totalSeconds) : 0,
    progress: Number.isFinite(progress) && progress >= 0 ? progress : null,
    // A finished book is flagged, not timed: `finishedDate` is absent on every
    // other book even when it was requested.
    finished: markedStatus === 4,
    finishedDate: typeof payload.finishedDate === 'number' ? readDayKey(payload.finishedDate) : null,
    droppedDays,
  }
}


// Device archive totals cannot fabricate dates. A positive upstream total
// takes precedence; otherwise retain the sum of plausible source rows.
export function wereadUndatedTotal(payload: Record<string, unknown>): number {
  const { totalSeconds } = normalizeWereadReadInfo(payload)
  if (totalSeconds > 0) return totalSeconds
  const rows = isRecord(payload.readDetail) ? payload.readDetail.data : null
  return Array.isArray(rows) ? rows.reduce((sum: number, entry: unknown) => {
    const seconds = isRecord(entry) ? Number(entry.readTime) : NaN
    return seconds > 0 && seconds <= MAX_DAY_SECONDS ? sum + Math.round(seconds) : sum
  }, 0) : 0
}

/** WeRead highlight colors are numbered; the mapping is by explicit table, not
 * by palette indexes, and unknown values (observed: 0) stay unmapped so the
 * default color applies instead of a guessed meaning. */
const WEREAD_COLORS: Record<number, string> = { 1: 'red', 2: 'purple', 3: 'blue', 4: 'green', 5: 'yellow' }


/** WeRead whole-book review rating → bookdock 0–5 rating. Verified live
 * 2026-11-04 on both channels (agent gateway and /web/review/list): type=4
 * rows carry `star` on a 0–100 legacy star scale where 10 = half a star
 * (100/60/20 observed = 5/3/1 stars) plus `newRatingLevel`, the current
 * three-level mechanism (1=推荐, 2=一般, 3=不行). Star wins when both parse —
 * it is the finer scale; level maps through a fixed table when star is
 * absent. Anything else (unrated markers, unknown levels) stays unrated. */
export function reviewRating(star: number | null, level: number | null): number | null {
  if (star !== null && star >= 10 && star <= 100 && star % 10 === 0) return star / 20
  if (level === 1) return 5
  if (level === 2) return 3
  if (level === 3) return 1
  return null
}

export function colorName(value: unknown): string | null {
  const code = int(value)
  return code === null ? null : WEREAD_COLORS[code] ?? null
}

/** A source locator is a chapter-relative character range like "3627-3641".
 * Only its decimal start offset is kept: ordering inside a chapter is the sole
 * use, and it is not a CFI (it can never drive a content jump). */
function locatorOffset(value: unknown): string | null {
  const raw = str(value, 100).trim()
  const match = /^(\d{1,10})/.exec(raw)
  return match ? String(Number(match[1])) : null
}


function str(value: unknown, limit: number): string {
  return typeof value === 'string' ? value.slice(0, limit).replace(/[\uD800-\uDBFF]$/, '') : ''
}

function int(value: unknown): number | null {
  return typeof value === 'number' && Number.isSafeInteger(value) ? value : null
}

function commonMark(entry: Record<string, unknown>) {
  return {
    chapterUid: int(entry.chapterUid),
    chapterIdx: int(entry.chapterIdx),
    chapterName: str(entry.chapterName, 500) || str(entry.chapterTitle, 500) || null,
    createTime: int(entry.createTime),
    locator: locatorOffset(entry.range),
  }
}

export function normalizeWereadHighlight(entry: Record<string, unknown>) {
  return {
    ...commonMark(entry), bookmarkId: str(entry.bookmarkId, 200),
    markText: str(entry.markText, 10_000), color: colorName(entry.colorStyle),
  }
}

export function normalizeWereadReview(entry: Record<string, unknown>) {
  const mark = commonMark(entry)
  const abstract = str(entry.abstract, 10_000) || null
  return {
    ...mark, reviewId: str(entry.reviewId, 200), content: str(entry.content, 20_000),
    abstract, isThought: Boolean(str(entry.range, 100) || abstract || mark.chapterUid !== null
      || mark.chapterIdx !== null || mark.chapterName),
    star: int(entry.star), newRatingLevel: int(entry.newRatingLevel),
    isFinish: entry.isFinish === 1 ? true : entry.isFinish === 0 ? false : null,
  }
}

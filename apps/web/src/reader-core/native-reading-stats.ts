import type {
  ClientReadingBookView, ReadingRecordCategoryItem, ReadingRecordDailyItem, ReadingRecordHourlyItem,
  ReadingRecordSummaryRes, ReadingRecordTagItem,
} from '@bookdock/shared'

import { mergeByBook, mergeByCategory, mergeByTag, mergeDaily, mergeHourly, mergeReadingSummaries } from '../features/reading-data/reading-merge'

type NativeScope = Pick<NonNullable<ReadingRecordSummaryRes['scope']>, 'totalSeconds' | 'totalBooks' | 'totalDays' | 'longestStreak'>
  & Partial<NonNullable<ReadingRecordSummaryRes['scope']>>

type NativeSummary = Pick<ReadingRecordSummaryRes, 'totalSeconds' | 'todaySeconds' | 'totalBooks'>
  & Partial<Omit<ReadingRecordSummaryRes, 'scope'>> & { scope?: NativeScope }

type NativeBook = Pick<ClientReadingBookView, 'bookId' | 'durationSeconds' | 'referenceDurationSeconds' | 'days' | 'progress' | 'readStatus'>

interface NativeStats<T extends NativeBook> {
  summary?: NativeSummary
  daily: ReadingRecordDailyItem[]
  yearlyDaily: ReadingRecordDailyItem[]
  hourly: ReadingRecordHourlyItem[]
  byBook: T[]
  byCategory: ReadingRecordCategoryItem[]
  byTag: ReadingRecordTagItem[]
}

function withDefaults(summary: NativeSummary): ReadingRecordSummaryRes {
  const { scope, ...fields } = summary
  return {
    undatedDurationSeconds: 0, referenceDurationSeconds: 0, totalDays: 0, currentStreak: 0, longestStreak: 0,
    weekSeconds: 0, prevWeekSeconds: 0, monthSeconds: 0, prevMonthSeconds: 0, totalWordsRead: 0, ...fields,
    ...(scope ? { scope: {
      ...scope,
      undatedDurationSeconds: scope.undatedDurationSeconds ?? 0,
      referenceDurationSeconds: scope.referenceDurationSeconds ?? 0,
      finishedBooks: scope.finishedBooks ?? 0,
      finishedRounds: scope.finishedRounds ?? 0,
      totalWordsRead: scope.totalWordsRead ?? 0,
    } } : {}),
  }
}

function mergedWordState(left: NativeSummary | NativeScope, right: NativeSummary | NativeScope) {
  const state = (side: NativeSummary | NativeScope) =>
    side.wordState ?? (side.totalWordsRead === undefined ? 'unknown' : 'known')
  const l = state(left)
  const r = state(right)
  if (left.totalSeconds === 0) return r
  if (right.totalSeconds === 0) return l
  return l === r ? l : 'partial'
}

export function mergeNativeReadingSummary(remote?: NativeSummary | null, device?: NativeSummary | null): NativeSummary | null {
  if (!remote || !device) return remote ?? device ?? null
  const summary: NativeSummary = mergeReadingSummaries(withDefaults(remote), withDefaults(device))!
  summary.wordState = mergedWordState(remote, device)
  if (remote.totalWordsRead === undefined && device.totalWordsRead === undefined) delete summary.totalWordsRead
  if (summary.scope && remote.scope && device.scope) {
    summary.scope.wordState = mergedWordState(remote.scope, device.scope)
    summary.scope.wordsPartial = summary.scope.wordState === 'partial'
    if (remote.scope.totalWordsRead === undefined && device.scope.totalWordsRead === undefined) delete summary.scope.totalWordsRead
  }
  return summary
}

export function mergeNativeArchiveStats<T extends NativeBook>(
  remote: NativeStats<T>,
  device: NativeStats<T>,
) {
  return {
    summary: mergeNativeReadingSummary(remote.summary, device.summary),
    daily: mergeDaily(remote.daily, device.daily),
    yearlyDaily: mergeDaily(remote.yearlyDaily, device.yearlyDaily),
    hourly: mergeHourly(remote.hourly, device.hourly),
    byBook: mergeByBook(remote.byBook, device.byBook),
    byCategory: mergeByCategory(remote.byCategory, device.byCategory),
    byTag: mergeByTag(remote.byTag, device.byTag),
  }
}

import { splitReadingTime } from './reading-time'

export interface BasicReadingSummary {
  totalSeconds: number
  todaySeconds: number
  totalBooks: number
}

export function mergeBasicReadingSummary(remote: BasicReadingSummary, device: BasicReadingSummary): BasicReadingSummary {
  return { totalSeconds: remote.totalSeconds + device.totalSeconds, todaySeconds: remote.todaySeconds + device.todaySeconds,
    totalBooks: remote.totalBooks + device.totalBooks }
}

export function projectBasicDeviceReadingSummary(books: { sessions: {
  date: string; durationSeconds: number; startedAt?: number; endedAt?: number; timezone?: string
}[] }[], today: string): BasicReadingSummary {
  const result: BasicReadingSummary = { totalSeconds: 0, todaySeconds: 0, totalBooks: 0 }
  for (const book of books) {
    let seconds = 0
    for (const session of book.sessions) {
      seconds += session.durationSeconds
      if (session.timezone && session.startedAt != null && session.endedAt != null) {
        for (const slice of splitReadingTime([{ startedAt: session.startedAt, endedAt: session.endedAt }], session.timezone)) {
          if (slice.date === today) result.todaySeconds += slice.durationSeconds
        }
      } else if (session.date === today) result.todaySeconds += session.durationSeconds
    }
    result.totalSeconds += seconds
    if (seconds > 0) result.totalBooks++
  }
  return result
}

import { Hono } from 'hono'

import type { ReadingSessionWriteReceipt } from '@bookdock/shared'
import {
  readingBookOverviewQuerySchema,
  readingCompletionCreateSchema,
  readingCompletionUpdateSchema,
  readingRecordCreateSchema,
  readingRecordHourlySchema,
  readingRecordRangeSchema,
  readingLedgerSessionsQuerySchema,
  readingLedgerStatsQuerySchema,
  readingSessionUpdateSchema,
  readingTimerClaimSchema,
  readingTimerReleaseSchema,
} from '@bookdock/shared'

import { AppError } from '../../middleware/error'
import { addLedgerReading, addReadingCompletion, claimReadingTimer, deleteReadingCompletion, getReadingBookOverview, getReadingLedgerOverview, getReadingLedgerSessions, getReadingLedgerStats, releaseReadingTimer, updateReadingCompletion } from './reading-ledger.service'

import {
  addReadingTime,
  deleteSession,
  getBookRecords,
  getByBook,
  getByCategory,
  getByTag,
  getDaily,
  getHourly,
  getSummary,
  updateSession,
} from './reading-records.service'

const readingRecordsRoutes = new Hono()

readingRecordsRoutes.use('*', async (c, next) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  return next()
})

function serverToday(): string {
  const now = new Date()
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`
}

readingRecordsRoutes.get('/book/:bookId/overview', async (c) => {
  const parsed = readingBookOverviewQuerySchema.safeParse(c.req.query())
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid overview query', parsed.error.flatten())
  const showHidden = c.req.query('showHidden') === '1'
  const data = await getReadingBookOverview(c.get('user')!.id, c.req.param('bookId'), {
    from: parsed.data.from,
    to: parsed.data.to,
    limit: parsed.data.limit,
  }, showHidden)
  return c.json({ data })
})

readingRecordsRoutes.get('/book/:bookId/ledger', async (c) => {
  return c.json({ data: await getReadingLedgerOverview(c.get('user')!.id, c.req.param('bookId'), c.req.query('showHidden') === '1') })
})

readingRecordsRoutes.get('/book/:bookId/stats', async (c) => {
  const parsed = readingLedgerStatsQuerySchema.safeParse(c.req.query())
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid reading statistics range', parsed.error.flatten())
  return c.json({ data: await getReadingLedgerStats(c.get('user')!.id, c.req.param('bookId'), parsed.data, c.req.query('showHidden') === '1') })
})

readingRecordsRoutes.get('/book/:bookId/sessions', async (c) => {
  const parsed = readingLedgerSessionsQuerySchema.safeParse(c.req.query())
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid reading session page', parsed.error.flatten())
  return c.json({ data: await getReadingLedgerSessions(c.get('user')!.id, c.req.param('bookId'), parsed.data, c.req.query('showHidden') === '1') })
})

readingRecordsRoutes.post('/book/:bookId/completions', async (c) => {
  const parsed = readingCompletionCreateSchema.safeParse(await c.req.json())
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid reading completion', parsed.error.flatten())
  return c.json({ data: await addReadingCompletion(c.get('user')!.id, c.req.param('bookId'), parsed.data.completedAt, c.req.query('showHidden') === '1') })
})

readingRecordsRoutes.put('/completions/:id', async (c) => {
  const parsed = readingCompletionUpdateSchema.safeParse(await c.req.json())
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid reading completion', parsed.error.flatten())
  return c.json({ data: updateReadingCompletion(c.get('user')!.id, c.req.param('id'), parsed.data.completedAt) })
})

readingRecordsRoutes.delete('/completions/:id', async (c) => {
  deleteReadingCompletion(c.get('user')!.id, c.req.param('id'))
  return c.json({ data: { ok: true } })
})

readingRecordsRoutes.post('/claim', async (c) => {
  const parsed = readingTimerClaimSchema.safeParse(await c.req.json())
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid reading timer claim', parsed.error.flatten())
  if (parsed.data.expectedUserId !== undefined && parsed.data.expectedUserId !== c.get('user')!.id) throw new AppError('FORBIDDEN', 'Reading timer belongs to a different account')
  return c.json({ data: claimReadingTimer(c.get('user')!.id, parsed.data) })
})

readingRecordsRoutes.post('/release', async (c) => {
  const parsed = readingTimerReleaseSchema.safeParse(await c.req.json())
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid reading timer release', parsed.error.flatten())
  if (parsed.data.expectedUserId !== undefined && parsed.data.expectedUserId !== c.get('user')!.id) throw new AppError('FORBIDDEN', 'Reading timer belongs to a different account')
  releaseReadingTimer(c.get('user')!.id, parsed.data.deviceId, parsed.data.activityAt)
  return c.json({ data: { ok: true } })
})

readingRecordsRoutes.post('/', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const body = await c.req.json()
  const parsed = readingRecordCreateSchema.safeParse(body)
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  if (parsed.data.expectedUserId !== undefined && parsed.data.expectedUserId !== user.id) {
    throw new AppError('FORBIDDEN', 'Reading record belongs to a different account')
  }
  if (c.req.query('receipt') === 'session') {
    const session = await addLedgerReading(user.id, parsed.data, c.req.query('showHidden') === '1')
    if ('skipped' in session) return c.json({ data: { skipped: true, ...(session.deleted ? { deleted: true } : {}) } satisfies ReadingSessionWriteReceipt })
    const { id, source, date, startedAt, endedAt, durationSeconds, startFraction, endFraction, startCfi, endCfi, fragments, coverage, timezone, revisionId } = session
    return c.json({ data: { id, source, date, startedAt, endedAt, durationSeconds, startFraction, endFraction, startCfi, endCfi, fragments, coverage, timezone: timezone ?? '', revisionId } satisfies ReadingSessionWriteReceipt })
  }
  const record = await addReadingTime(user.id, parsed.data, c.req.query('showHidden') === '1')
  return c.json({ data: record })
})

readingRecordsRoutes.get('/summary', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const todayParam = c.req.query('today')
  const today = todayParam && /^\d{4}-\d{2}-\d{2}$/.test(todayParam) ? todayParam : serverToday()
  const range = readingRecordRangeSchema.safeParse(c.req.query())
  if (!range.success) throw new AppError('VALIDATION_ERROR', 'Invalid summary range')
  const summary = await getSummary(user.id, today, c.req.query('showHidden') === '1', range.data)
  return c.json({ data: summary })
})

readingRecordsRoutes.get('/daily', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = readingRecordRangeSchema.safeParse(c.req.query())
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid range', details: parsed.error.flatten() } }, 400)
  }
  const items = await getDaily(user.id, parsed.data, c.req.query('showHidden') === '1', c.req.query('includeMetrics') === '1')
  return c.json({ data: items })
})

readingRecordsRoutes.get('/by-book', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = readingRecordRangeSchema.safeParse(c.req.query())
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid range', details: parsed.error.flatten() } }, 400)
  }
  const items = await getByBook(user.id, parsed.data, c.req.query('showHidden') === '1', c.req.query('includeMetrics') === '1')
  return c.json({ data: items })
})

readingRecordsRoutes.get('/by-category', async (c) => {
  const parsed = readingRecordRangeSchema.safeParse(c.req.query())
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid range', parsed.error.flatten())
  return c.json({ data: await getByCategory(c.get('user')!.id, parsed.data, c.req.query('showHidden') === '1') })
})

readingRecordsRoutes.get('/by-tag', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = readingRecordRangeSchema.safeParse(c.req.query())
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid range', details: parsed.error.flatten() } }, 400)
  }
  const items = await getByTag(user.id, parsed.data, c.req.query('showHidden') === '1')
  return c.json({ data: items })
})

readingRecordsRoutes.get('/hourly', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = readingRecordHourlySchema.safeParse({
    from: c.req.query('from'),
    to: c.req.query('to'),
    timezone: c.req.query('timezone'),
    tzOffset: c.req.query('tzOffset'),
    bookId: c.req.query('bookId'),
  })
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid range', details: parsed.error.flatten() } }, 400)
  }
  const items = await getHourly(user.id, parsed.data, parsed.data.tzOffset, c.req.query('showHidden') === '1')
  return c.json({ data: items })
})

readingRecordsRoutes.get('/book/:bookId', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = readingRecordRangeSchema.safeParse(c.req.query())
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid reading range')
  const detail = await getBookRecords(user.id, c.req.param('bookId'), c.req.query('showHidden') === '1', parsed.data)
  return c.json({ data: detail })
})

readingRecordsRoutes.put('/sessions/:id', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const body = await c.req.json()
  const parsed = readingSessionUpdateSchema.safeParse(body)
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  const session = await updateSession(user.id, c.req.param('id'), parsed.data)
  return c.json({ data: session })
})

readingRecordsRoutes.delete('/sessions/:id', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  await deleteSession(user.id, c.req.param('id'))
  return c.json({ data: { ok: true } })
})

export default readingRecordsRoutes

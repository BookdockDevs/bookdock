import { createHash } from 'node:crypto'

import { Hono } from 'hono'

import { archiveBooksQuerySchema, readingImportScopeSchema, readingRangeSchema } from '@bookdock/shared'

import { AppError } from '../../middleware/error'
import { resolveCoverSizeParam } from '../../lib/cover'
import { deleteBookArchive, exportArchiveData, getArchiveCover, getBookDetail, getOverview, listBooks } from './archive.service'

const archiveRoutes = new Hono()

archiveRoutes.use('*', async (c, next) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  return next()
})

archiveRoutes.get('/overview', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = readingRangeSchema.safeParse(c.req.query())
  if (!parsed.success) throw new AppError('VALIDATION_ERROR')
  const showHidden = c.req.query('showHidden') === '1'
  const previousFrom = c.req.query('previousFrom')
  const previousTo = c.req.query('previousTo')
  if (previousFrom || previousTo) {
    const prevParsed = readingRangeSchema.safeParse({
      from: previousFrom,
      to: previousTo,
      timezone: parsed.data.timezone,
    })
    if (!prevParsed.success) throw new AppError('VALIDATION_ERROR')
    const [current, previous] = await Promise.all([
      getOverview(user.id, parsed.data, showHidden),
      getOverview(user.id, prevParsed.data, showHidden),
    ])
    return c.json({ data: { ...current, previous } })
  }
  return c.json({ data: await getOverview(user.id, parsed.data, showHidden) })
})

archiveRoutes.get('/books', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = archiveBooksQuerySchema.safeParse(c.req.query())
  if (!parsed.success) throw new AppError('VALIDATION_ERROR')
  const showHidden = c.req.query('showHidden') === '1'
  return c.json({ data: await listBooks(user.id, parsed.data, showHidden) })
})

archiveRoutes.get('/books/:bookVersionId', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = readingRangeSchema.safeParse(c.req.query())
  if (!parsed.success) throw new AppError('VALIDATION_ERROR')
  const rawType = c.req.query('type')
  const type = rawType === 'all' || rawType === 'highlight' || rawType === 'bookmark' || rawType === 'idea' || rawType === 'review'
    ? rawType : undefined
  const rawSort = c.req.query('sort')
  const sort = rawSort === 'time-asc' || rawSort === 'time-desc' ? rawSort : undefined
  const rawPage = c.req.query('page')
  const rawPageSize = c.req.query('pageSize')
  const page = rawPage ? Number(rawPage) : undefined
  const pageSize = rawPageSize ? Number(rawPageSize) : undefined
  if ((page !== undefined && (!Number.isInteger(page) || page < 1))
    || (pageSize !== undefined && (!Number.isInteger(pageSize) || pageSize < 1))) {
    throw new AppError('VALIDATION_ERROR')
  }
  return c.json({ data: await getBookDetail(user.id, c.req.param('bookVersionId'), parsed.data, { type, sort, page, pageSize }) })
})

archiveRoutes.get('/books/:bookVersionId/cover', async (c) => {
  const user = c.get('user')!
  const cover = await getArchiveCover(user.id, c.req.param('bookVersionId'), resolveCoverSizeParam(c.req.query('size')))
  const etag = `"${createHash('sha256').update(cover.data).digest('base64url').slice(0, 22)}"`
  const cacheControl = c.req.query('v') ? 'private, immutable, max-age=31536000' : 'private, no-cache'
  if (c.req.header('if-none-match') === etag) {
    return c.body(null, 304, { ETag: etag, 'Cache-Control': cacheControl })
  }
  return c.body(new Uint8Array(cover.data), 200, {
    'Content-Type': cover.contentType,
    ETag: etag,
    'Cache-Control': cacheControl,
  })
})

archiveRoutes.delete('/books/:bookVersionId', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const scope = readingImportScopeSchema.safeParse(c.req.query('scope') ?? 'all')
  if (!scope.success) throw new AppError('VALIDATION_ERROR', 'Invalid scope')
  return c.json({ data: await deleteBookArchive(user.id, c.req.param('bookVersionId'), scope.data) })
})

archiveRoutes.get('/data-export', async (c) => {
  const user = c.get('user')!
  const scope = readingImportScopeSchema.safeParse(c.req.query('scope') ?? 'all')
  if (!scope.success) throw new AppError('VALIDATION_ERROR', 'Invalid scope')
  const bookId = c.req.query('bookId') || undefined
  return c.json({ data: await exportArchiveData(user.id, scope.data, bookId) })
})

export default archiveRoutes

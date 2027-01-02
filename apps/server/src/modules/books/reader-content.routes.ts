import { Hono, type Context } from 'hono'
import { bodyLimit } from 'hono/body-limit'
import { Readable } from 'node:stream'

import { readerMarkupEntryDataSchema, readerMarkupEntryQuerySchema, readerOpeningPath, readerOpenQuerySchema, readerReplacementCountRequestSchema, readerSearchRequestSchema, readerTextBatchSchema, type ReaderOpenRes } from '@bookdock/shared'

import { attachOwnsSource, attachPublishedTo, attachUnreadUpdate, getActiveBook, stripMetaChapters } from './books.service'
import {
  getReaderManifest,
  readReaderEntryForWeb,
  readReaderTextBatch,
  ReaderArchiveUnavailable,
  ReaderEntryLimitError,
  type ReaderContentBook,
} from './reader-content.service'
import { EpubIndexError } from '../../formats/epub-index'
import { requestUserId } from '../../middleware/auth.guard'
import { AppError } from '../../middleware/error'
import { acquireReaderMedia } from './reader-media.service'
import { parseMediaRange } from './reader-media.range'
import { einkImage } from './reader-eink-image'
import { createReaderReplacementCountStream, reserveReaderReplacementCount } from './reader-replacement-counts.service'
import { createReaderSearchStream, reserveReaderSearch } from './reader-search.service'
import { readAuthorizedProgress } from '../progress/progress.service'
import { listFonts } from '../fonts/fonts.service'
import { listReplacements } from '../replacements/replacements.service'

const readerContentRoutes = new Hono()
readerContentRoutes.use('/:id/reader/search', bodyLimit({ maxSize: 128 * 1024 }))
readerContentRoutes.use('/:id/reader/replacement-counts', bodyLimit({ maxSize: 512 * 1024 }))

function requestShowHidden(c: Context): boolean {
  return requestUserId(c) !== null && c.req.query('showHidden') === '1'
}

function assertReaderGuestAllowed(c: Context): void {
  if (!requestUserId(c) && c.req.query('reader') !== '1') {
    throw new AppError('FORBIDDEN', 'Guest sessions cannot download books')
  }
}

function assertRevision(book: ReaderContentBook, revisionId: string | null | undefined): void {
  if (revisionId && revisionId !== book.revisionId) {
    throw new AppError('READER_REVISION_CHANGED', 'Content revision changed; reload the book')
  }
}

async function readerBook(c: Context): Promise<ReaderContentBook> {
  assertReaderGuestAllowed(c)
  const book = await getActiveBook(requestUserId(c), c.req.param('id') ?? '', {
    showHidden: requestShowHidden(c),
  })
  assertRevision(book, c.req.query('revisionId'))
  return book
}

function entryError(error: unknown): never {
  if (error instanceof ReaderEntryLimitError) {
    throw new AppError('READER_ENTRY_TOO_LARGE', 'Reader entry exceeds the response limit')
  }
  if (error instanceof ReaderArchiveUnavailable) {
    throw new AppError(error.code, error.code === 'BOOK_FILE_MISSING' ? 'Book file not found' : 'Reader index unavailable')
  }
  if (error instanceof EpubIndexError) {
    if (error.code === 'UNSUPPORTED') throw new AppError('READER_ENTRY_UNSUPPORTED', 'Reader entry is not supported')
    if (error.code === 'LIMIT') throw new AppError('READER_ENTRY_TOO_LARGE', 'Reader entry exceeds the response limit')
    throw new AppError('READER_ENTRY_FAILED', 'Reader entry could not be read')
  }
  throw error
}

readerContentRoutes.get('/:id/reader/open', async (c) => {
  const userId = requestUserId(c)
  if (!userId) throw new AppError('UNAUTHORIZED', 'Login required')
  const query = readerOpenQuerySchema.safeParse(c.req.query())
  if (!query.success) throw new AppError('VALIDATION_ERROR', 'Invalid reader opening query', query.error.flatten())
  if (query.data.expectedUserId && query.data.expectedUserId !== userId) throw new AppError('FORBIDDEN', 'Reader opening belongs to another account')
  const book = await getActiveBook(userId, c.req.param('id'), { showHidden: requestShowHidden(c) })
  const { id, title, format, revisionId, size, author, coverKey, readStatus } = book
  const kind = 'kind' in book ? book.kind : undefined
  const saved = await readAuthorizedProgress(userId, book)
  const progress = saved && { ...saved, cfi: saved.cfi ?? null, chapter: saved.chapter ?? null }
  let publication: ReaderOpenRes['publication']
  if (query.data.metadataOnly === '1') {
    publication = { mode: 'metadata' }
  } else if (query.data.cachedRevisionId === revisionId) {
    publication = { mode: 'cached' }
  } else {
    try {
      const manifest = await getReaderManifest(book)
      publication = { mode: 'manifest', manifest }
      const path = readerOpeningPath(manifest, progress)
      const target = path && manifest.entries.find((entry) => entry.path === path)
      if (target && target.mediaType === 'application/xhtml+xml' && target.size <= 256 * 1024) {
        const entry = await readReaderEntryForWeb(book, target.path, query.data.view !== 'eink').catch(() => null)
        if (entry && entry.data.length <= 256 * 1024) {
          publication.initialEntry = { path: target.path, data: { text: entry.data.toString('utf8'), resources: entry.resources } }
        }
      }
    } catch (error) {
      if (!(error instanceof EpubIndexError) || error.code !== 'UNSUPPORTED') entryError(error)
      publication = { mode: 'file' }
    }
  }
  const result: ReaderOpenRes = { book: { id, title, format, revisionId, size, author, coverKey, readStatus, kind }, progress, publication }
  if (query.data.view === 'web') {
    // A metadata refresh (already-open reader revalidation) keeps ownership and
    // revision checks but skips the font and replacement lists it will discard.
    const includeLibraries = query.data.metadataOnly !== '1'
    const [details, fonts, replacements] = await Promise.all([
      attachOwnsSource(userId, book).then((value) => attachUnreadUpdate(userId, value)).then((value) => attachPublishedTo(userId, value)),
      includeLibraries ? listFonts(userId) : undefined,
      includeLibraries ? listReplacements(userId, id) : undefined,
    ])
    result.details = stripMetaChapters(details)
    if (fonts) result.fonts = fonts
    if (replacements) result.replacements = replacements
  } else if (query.data.view === 'eink') {
    result.replacements = await listReplacements(userId, id)
  } else if (query.data.metadataOnly !== '1') {
    result.replacements = await listReplacements(userId, id)
  }
  return c.json({ data: result }, 200, { 'Cache-Control': 'private, no-store' })
})

readerContentRoutes.get('/:id/reader/manifest', async (c) => {
  const book = await readerBook(c)
  try {
    const manifest = await getReaderManifest(book)
    return c.json({ data: manifest }, 200, {
      'Cache-Control': 'private, no-store',
    })
  } catch (error) {
    entryError(error)
  }
})

readerContentRoutes.post('/:id/reader/search', async (c) => {
  assertReaderGuestAllowed(c)
  const book = await getActiveBook(requestUserId(c), c.req.param('id') ?? '', {
    showHidden: requestShowHidden(c),
  })
  const parsed = readerSearchRequestSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid reader search request', parsed.error.flatten())
  assertRevision(book, parsed.data.revisionId)
  if (book.format !== 'epub' && book.format !== 'txt') throw new AppError('READER_ENTRY_UNSUPPORTED', 'Full-book search is supported for EPUB and TXT books')
  const searchKey = requestUserId(c) ?? 'guest'
  if (!reserveReaderSearch(searchKey)) throw new AppError('READER_SEARCH_BUSY', 'Reader search is busy; try again shortly')
  return c.newResponse(createReaderSearchStream(book, parsed.data, c.req.raw.signal, searchKey), 200, {
    'Content-Type': 'application/x-ndjson; charset=utf-8',
    'Cache-Control': 'private, no-store, no-transform',
    'X-Accel-Buffering': 'no',
  })
})

readerContentRoutes.post('/:id/reader/replacement-counts', async (c) => {
  assertReaderGuestAllowed(c)
  const book = await getActiveBook(requestUserId(c), c.req.param('id') ?? '', {
    showHidden: requestShowHidden(c),
  })
  const parsed = readerReplacementCountRequestSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid reader replacement count request', parsed.error.flatten())
  assertRevision(book, parsed.data.revisionId)
  if (book.format !== 'epub' && book.format !== 'txt') throw new AppError('READER_ENTRY_UNSUPPORTED', 'Replacement counts are supported for EPUB and TXT books')
  const countKey = requestUserId(c) ?? 'guest'
  if (!reserveReaderReplacementCount(countKey)) throw new AppError('READER_REPLACEMENT_COUNT_BUSY', 'Replacement count is busy; try again shortly')
  return c.newResponse(createReaderReplacementCountStream(book, parsed.data, c.req.raw.signal, countKey), 200, {
    'Content-Type': 'application/x-ndjson; charset=utf-8',
    'Cache-Control': 'private, no-store, no-transform',
    'X-Accel-Buffering': 'no',
  })
})

readerContentRoutes.on(['GET', 'HEAD'], '/:id/reader/media', async (c) => {
  const book = await readerBook(c)
  const path = c.req.query('path') ?? ''
  if (!path) throw new AppError('VALIDATION_ERROR', 'EPUB media path is required')
  let media: Awaited<ReturnType<typeof acquireReaderMedia>> | null = null
  try {
    const opened = await acquireReaderMedia(book, path, c.req.raw.signal)
    media = opened
    const range = parseMediaRange(c.req.header('Range'), opened.size)
    if (range === 'invalid') {
      await media.release()
      media = null
      return c.newResponse(null, 416, {
        'Accept-Ranges': 'bytes', 'Content-Range': `bytes */${opened.size}`,
        'Cache-Control': 'private, no-store',
      })
    }
    const selected = opened.size === 0 ? null : range ?? { start: 0, end: opened.size - 1 }
    if (c.req.method === 'HEAD' || !selected) {
      await media.release()
      media = null
    }
    const stream = media && selected ? opened.createStream(selected) : null
    if (stream) media = null
    return c.newResponse(stream ? Readable.toWeb(stream) as ReadableStream : null, range ? 206 : 200, {
      'Content-Type': opened.mediaType,
      'Content-Length': String(selected ? selected.end - selected.start + 1 : 0),
      'Accept-Ranges': 'bytes',
      ...(range ? { 'Content-Range': `bytes ${range.start}-${range.end}/${opened.size}` } : {}),
      'Cache-Control': 'private, no-store',
      'X-Content-Type-Options': 'nosniff',
    })
  } catch (error) {
    await media?.release()
    if (error instanceof ReaderEntryLimitError) throw new AppError('READER_ENTRY_TOO_LARGE', 'EPUB media exceeds the media resource limit')
    if (error instanceof EpubIndexError) {
      if (error.code === 'LIMIT') throw new AppError('READER_ENTRY_TOO_LARGE', 'EPUB media exceeds the media resource limit')
      throw new AppError(error.code === 'UNSUPPORTED' ? 'READER_ENTRY_UNSUPPORTED' : 'READER_ENTRY_FAILED', 'EPUB media could not be prepared')
    }
    entryError(error)
  }
})

readerContentRoutes.get('/:id/reader/entry', async (c) => {
  const book = await readerBook(c)
  const path = c.req.query('path') ?? ''
  const query = readerMarkupEntryQuerySchema.safeParse({ includeResourceDimensions: c.req.query('includeResourceDimensions'), imageVariant: c.req.query('imageVariant') })
  if (!query.success) throw new AppError('VALIDATION_ERROR', 'Invalid reader entry query', query.error.flatten())
  if (!path) throw new AppError('READER_ENTRY_NOT_FOUND', 'Reader entry path is required')
  try {
    const entry = await readReaderEntryForWeb(book, path, query.data.includeResourceDimensions)
    if (!entry) throw new AppError('READER_ENTRY_NOT_FOUND', 'Reader entry not found')
    let data = entry.data
    if (query.data.imageVariant === 'eink' && /^image\/(jpeg|png|webp|gif)$/i.test(entry.mediaType)) {
      data = await einkImage(JSON.stringify([book.filePath, book.revisionId, entry.path]), data)
    }
    const isText = entry.mediaType.startsWith('text/')
      || entry.mediaType === 'application/xhtml+xml'
      || entry.mediaType === 'application/xml'
      || entry.mediaType === 'application/x-dtbncx+xml'
      || entry.mediaType === 'application/oebps-package+xml'
      || entry.mediaType === 'application/smil+xml'
    if (entry.mediaType === 'application/xhtml+xml') {
      return c.json({ data: readerMarkupEntryDataSchema.parse({ text: entry.data.toString('utf8'), resources: entry.resources }) }, 200, {
        'Cache-Control': 'private, no-store',
      })
    }
    return c.body(new Uint8Array(data), 200, {
      'Content-Type': isText ? `${entry.mediaType.split(';', 1)[0]}; charset=utf-8` : entry.mediaType,
      'Content-Security-Policy': "sandbox; default-src 'none'",
      'X-Content-Type-Options': 'nosniff',
      'Cache-Control': 'private, no-store',
    })
  } catch (error) {
    entryError(error)
  }
})

readerContentRoutes.post('/:id/reader/texts', async (c) => {
  assertReaderGuestAllowed(c)
  const book = await getActiveBook(requestUserId(c), c.req.param('id') ?? '', {
    showHidden: requestShowHidden(c),
  })
  const parsed = readerTextBatchSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid reader text batch', parsed.error.flatten())
  assertRevision(book, parsed.data.revisionId)
  const result = await readReaderTextBatch(book, parsed.data.paths, parsed.data.includeResourceDimensions)
  return c.json({ data: result }, 200, {
    'Cache-Control': 'private, no-store',
  })
})

export default readerContentRoutes

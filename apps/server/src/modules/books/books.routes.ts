import { createHash } from 'node:crypto'

import { Hono, type Context } from 'hono'
import { bodyLimit } from 'hono/body-limit'
import { editorTxtRechapterPreviewSchema, permanentBookDeleteQuerySchema, readEditorEpubSchema, readEditorTxtBodiesSchema } from '@bookdock/shared'
import { appendContentSchema, batchOrganizeSchema, batchSelectionSchema, CONTENT_EDITOR_MAX_REQUEST_BYTES, editorEpubSaveSchema, editorTxtSparseSaveSchema, LOCAL_IMPORT_MAX_IMAGES, LOCAL_IMPORT_MAX_PAYLOAD_BYTES, localBookDuplicateCheckSchema, localBookImportPayloadSchema, privateBatchTrashSchema, privateBatchUpdateSchema, paginationSchema, bookMembershipSchema, bookUploadOptionsSchema, bookFormatSchema, bookUpdateSchema, bookSaveSchema, readerBookSettingsPatchSchema, readRevisionSchema, reTocSchema, searchScopeSchema, tocPreviewSchema, parseCategoryQuery } from '@bookdock/shared'
import {
  listBooks,
  getActiveBook,
  attachOwnsSource,
  attachUnreadUpdate,
  acknowledgeReadRevision,
  attachPublishedTo,
  deleteBook,
  resolveLibraryBook,
  trashBook,
  restoreBook,
  emptyTrash,
  purgeExpiredTrash,
  purgeTrashToCapacity,
  uploadBook,
  updateBook,
  updateBookCover,
  removeBookCover,
  resetBookMetadata,
  getBookChapters,
  getBookContent,
  getBookCoverContent,
  setBookOrganization,
  savePrivateBook,
  stripMetaChapters,
  bufferFromStream,
  reTocBook,
  previewBookToc,
  previewAppendTxtBookContent,
  appendTxtBookContent,
  assertReadableBook,
  getPrivateBatchSelection,
  organizePrivateBatch,
  trashPrivateBatch,
  updatePrivateBatch,
} from './books.service'
import { updateReaderBookSettings } from './reader-settings.service'
import { undoReceiptPayload as undoReceipt } from '../../lib/undo'
import { readJsonOrMultipartPayload } from '../../lib/multipart-payload'
import { parseFormJson } from '../../lib/form-json'
import { forkLocalBook } from '../libraries/fork.service'
import { getPrivateBookMetadataSource } from '../libraries/metadata-source.service'
import { getTrashSettings, isTitleNormalizeEnabled, isTrashEnabled } from '../settings/settings.service'
import { effectiveUploadMaxBytes } from '../auth/auth.service'
import { getStorage } from '../../storage'
import { listSearchAuthors } from '../libraries/search-expression'
import { AppError } from '../../middleware/error'
import { safeFileBase, streamBookFile } from './book-file-response'
import { requestUserId } from '../../middleware/auth.guard'
import { decodeTextBuffer } from '../../formats/txt'
import { exportEpubBook, exportTxtBook } from './txt-export'
import { getEditorAccess, getEditorTxtBodies, getEditorTxtOutline, previewEditorTxtRechapter, readEditorEpub, saveEditorEpubContent, saveEditorTxtContent } from './content-editor.service'
import { checkLocalBookDuplicate, importLocalBookFromClient } from './local-import.service'
import { resolveCoverSizeParam } from '../../lib/cover'

const booksRoutes = new Hono()
const appendOptionsSchema = appendContentSchema.pick({ startOffset: true })

booksRoutes.post('/batch/selection', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const parsed = batchSelectionSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid selection', parsed.error.flatten())
  return c.json({ data: getPrivateBatchSelection(user.id, parsed.data.ids) })
})

booksRoutes.patch('/batch/organize', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const parsed = batchOrganizeSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid batch organization', parsed.error.flatten())
  const undo: { token?: string } = {}
  const result = organizePrivateBatch(user.id, parsed.data, undo)
  return c.json({ data: result, ...(undo.token ? { undo: undoReceipt(undo.token, 'Books organized') } : {}) })
})

booksRoutes.patch('/batch/update', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const parsed = privateBatchUpdateSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid batch update', parsed.error.flatten())
  const undo: { token?: string } = {}
  const result = updatePrivateBatch(user.id, parsed.data, undo)
  return c.json({ data: result, ...(undo.token ? { undo: {
    ...undoReceipt(undo.token),
    ...(result.failed ? { messageKey: 'undo.partialAvailable', params: { succeeded: result.succeeded, failed: result.failed } } : {}),
  } } : {}) })
})

booksRoutes.post('/batch/trash', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  if (!isTrashEnabled(user.id)) throw new AppError('TRASH_DISABLED', 'Trash is disabled')
  const body = await c.req.json().catch(() => null)
  const parsed = privateBatchTrashSchema.safeParse(body)
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid batch trash request', parsed.error.flatten())
  const undo: { token?: string } = {}
  const result = await trashPrivateBatch(user.id, parsed.data.ids, parsed.data.deleteUserData === true, undo)
  return c.json({ data: result, ...(undo.token ? { undo: {
    ...undoReceipt(undo.token),
    ...(result.failed ? { messageKey: 'undo.partialAvailable', params: { succeeded: result.succeeded, failed: result.failed } } : {}),
  } } : {}) })
})

// Private-library display preference: showHidden changes list results only;
// guests cannot reveal hidden rows.
function requestShowHidden(c: Context): boolean {
  return requestUserId(c) !== null && c.req.query('showHidden') === '1'
}

async function parseAppendRequest(c: Context): Promise<{ text: string; startOffset?: number }> {
  const maxBytes = effectiveUploadMaxBytes()
  const contentType = c.req.header('content-type') ?? ''
  if (contentType.toLowerCase().includes('multipart/form-data')) {
    const body = await c.req.parseBody()
    const rawFile = body['file']
    if (rawFile !== undefined) {
      if (!(rawFile instanceof File)) throw new AppError('VALIDATION_ERROR', 'File is invalid')
      if (body['text'] !== undefined) throw new AppError('VALIDATION_ERROR', 'Provide either a file or text')
      if (!rawFile.name.toLowerCase().endsWith('.txt')) throw new AppError('UNSUPPORTED_FORMAT', 'Append file must be a TXT file')
      if (rawFile.size > maxBytes) throw new AppError('UPLOAD_TOO_LARGE', 'File too large')
      const buffer = Buffer.from(await rawFile.arrayBuffer())
      if (buffer.length > maxBytes) throw new AppError('UPLOAD_TOO_LARGE', 'File too large')
      const options = appendOptionsSchema.safeParse({ startOffset: body['startOffset'] })
      if (!options.success) throw new AppError('VALIDATION_ERROR', 'Invalid append start offset', options.error.flatten())
      return { text: decodeTextBuffer(buffer), startOffset: options.data.startOffset }
    }

    const parsed = appendContentSchema.safeParse({ text: body['text'], startOffset: body['startOffset'] })
    if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid append content', parsed.error.flatten())
    if (Buffer.byteLength(parsed.data.text, 'utf8') > maxBytes) throw new AppError('UPLOAD_TOO_LARGE', 'Text too large')
    return parsed.data
  }

  const parsed = appendContentSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid append content', parsed.error.flatten())
  if (Buffer.byteLength(parsed.data.text, 'utf8') > maxBytes) throw new AppError('UPLOAD_TOO_LARGE', 'Text too large')
  return parsed.data
}

booksRoutes.get('/search-authors', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  return c.json({ data: await listSearchAuthors(user.id, undefined, c.req.query('trash') === '1', requestShowHidden(c)) })
})

booksRoutes.get('/', async (c) => {
  const query = c.req.query()
  const parsed = paginationSchema.safeParse(query)
  if (!parsed.success) {
    throw new AppError('VALIDATION_ERROR', 'Invalid pagination', parsed.error.flatten())
  }
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const search = query['search']
  const searchScopeParsed = searchScopeSchema.safeParse(query['searchScope'] ?? 'basic')
  if (!searchScopeParsed.success) {
    throw new AppError('VALIDATION_ERROR', 'Invalid search scope')
  }
  const sortBy = query['sortBy']
  const sortOrder = query['sortOrder']
  const shelfId = query['shelfId']
  const category = parseCategoryQuery(query['category'])
  const tag = query['tag']
  const author = query['author']
  const series = query['series']
  const formatParsed = bookFormatSchema.safeParse(query['format'])
  const format = formatParsed.success ? formatParsed.data : undefined
  const readStatus = query['readStatus']
  const trash = query['trash'] === '1'
  // Opening the trash lazily runs both cleanup rules for the current user
  if (trash) {
    if (!isTrashEnabled(user.id)) throw new AppError('TRASH_DISABLED', 'Trash is disabled')
    const trashSettings = getTrashSettings(user.id)
    await purgeExpiredTrash(user.id, trashSettings.autoCleanDays)
    await purgeTrashToCapacity(user.id, trashSettings.maxTrashBytes ?? 0)
  }
  const result = await listBooks(user.id, parsed.data.page, parsed.data.pageSize, search, sortBy, sortOrder, shelfId, tag, format, readStatus, trash, author, series, requestShowHidden(c), query['expression'], category, false, searchScopeParsed.data, query['hasLastReadAt'] === '1')
  return c.json(result)
})

booksRoutes.post('/', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const body = await c.req.parseBody()
  const file = body['file']
  if (!file || !(file instanceof File)) {
    throw new AppError('VALIDATION_ERROR', 'File is required')
  }
  if (file.size > effectiveUploadMaxBytes()) {
    throw new AppError('UPLOAD_TOO_LARGE', 'File too large')
  }
  const membership = bookMembershipSchema.safeParse({
    shelfId: body['shelfId'],
    categoryPath: parseFormJson(body['categoryPath'], 'categoryPath'),
    tags: parseFormJson(body['tags'], 'tags'),
  })
  if (!membership.success) {
    throw new AppError('VALIDATION_ERROR', 'Invalid membership', membership.error.flatten())
  }
  const options = bookUploadOptionsSchema.safeParse({ allowCorresponding: body['allowCorresponding'] })
  if (!options.success) throw new AppError('VALIDATION_ERROR', 'Invalid upload options')
  const { book, duplicated, corresponding } = await uploadBook(user.id, file, membership.data, {
    normalizeTitle: isTitleNormalizeEnabled(user.id), allowCorresponding: options.data.allowCorresponding,
  })
  return c.json({ data: book, duplicated, ...(corresponding ? { corresponding } : {}) }, corresponding ? 200 : 201)
})

booksRoutes.post('/duplicate-check', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const parsed = localBookDuplicateCheckSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid duplicate check payload', parsed.error.flatten())
  return c.json({ data: await checkLocalBookDuplicate(user.id, parsed.data) })
})

booksRoutes.post('/import-from-local', async (c, next) => bodyLimit({
  maxSize: effectiveUploadMaxBytes() + 64 * 1024 * 1024,
  onError: () => { throw new AppError('UPLOAD_TOO_LARGE', 'Import payload exceeds maximum size') },
})(c, next), async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const body = await c.req.parseBody()
  const file = body['file']
  if (!file || !(file instanceof File)) throw new AppError('VALIDATION_ERROR', 'File is required')
  if (file.size > effectiveUploadMaxBytes()) throw new AppError('UPLOAD_TOO_LARGE', 'File too large')

  const rawPayload = body['payload']
  if (typeof rawPayload !== 'string') throw new AppError('VALIDATION_ERROR', 'Import payload is required')
  if (Buffer.byteLength(rawPayload, 'utf8') > LOCAL_IMPORT_MAX_PAYLOAD_BYTES) {
    throw new AppError('UPLOAD_TOO_LARGE', 'Import metadata payload is too large')
  }
  let jsonPayload: unknown
  try {
    jsonPayload = JSON.parse(rawPayload)
  } catch {
    throw new AppError('VALIDATION_ERROR', 'Invalid import payload JSON')
  }
  const parsed = localBookImportPayloadSchema.safeParse(jsonPayload)
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid import payload', parsed.error.flatten())

  const referencedImageIds = new Set(
    parsed.data.notes.flatMap((note) => (note.kind === 'idea' ? note.imageIds ?? [] : [])),
  )
  const cover = body['cover'] instanceof File ? body['cover'] : undefined
  const noteImages = new Map<string, File>()
  for (const [field, value] of Object.entries(body)) {
    if (!field.startsWith('image_') || !(value instanceof File)) continue
    const imageId = field.slice('image_'.length)
    if (!referencedImageIds.has(imageId)) continue
    if (noteImages.size >= LOCAL_IMPORT_MAX_IMAGES) {
      throw new AppError('VALIDATION_ERROR', `Too many note images (max ${LOCAL_IMPORT_MAX_IMAGES})`)
    }
    noteImages.set(imageId, value)
  }
  const result = await importLocalBookFromClient(user.id, file, parsed.data, { cover, noteImages })
  return c.json({ data: result }, 201)
})

booksRoutes.on(['GET', 'HEAD'], '/:id/file', async (c) => {
  const user = c.get('user')
  const id = c.req.param('id')
  if (!user && c.req.query('reader') !== '1') {
    throw new AppError('FORBIDDEN', 'Guest sessions cannot download books')
  }
  const book = await getActiveBook(requestUserId(c), id, { showHidden: requestShowHidden(c) })
  if (c.req.query('revisionId') && c.req.query('revisionId') !== book.revisionId) {
    throw new AppError('VALIDATION_ERROR', 'Content revision changed; reopen the book')
  }
  return streamBookFile(c, book)
})

booksRoutes.get('/:id/content', async (c) => {
  const user = c.get('user')
  if (!user) {
    throw new AppError('FORBIDDEN', 'Guest sessions cannot download books')
  }
  const id = c.req.param('id')
  const revisionId = c.req.query('revisionId')
  const content = await getBookContent(user.id, id, { showHidden: requestShowHidden(c), ...(revisionId ? { revisionId } : {}) })
  // A revision-pinned body can never change, so it is safe to reuse for a while.
  // This is not the same trade-off as `streamBookFile`, which refuses HTTP caching
  // because zip.js Range reads served from a multi-MB cache entry stall in Chrome;
  // this response is read once as text and never range-requested.
  // `private` keeps proxies out, and `Vary: Cookie` keeps one browser from handing a
  // cached body to another account that reaches the same book and revision through a
  // shared library — `private` alone does not split a browser cache per session.
  return c.newResponse(content, 200, revisionId
    ? { 'Cache-Control': 'private, max-age=300, immutable', Vary: 'Cookie' }
    : { 'Cache-Control': 'private, no-store' })
})

booksRoutes.get('/:id/editor-access', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  return c.json({ data: await getEditorAccess(user.id, c.req.param('id')) }, 200, { 'Cache-Control': 'private, no-store' })
})

booksRoutes.get('/:id/editor-content', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const parsed = readRevisionSchema.safeParse(c.req.query())
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid editor TXT revision')
  const data = await getEditorTxtOutline(user.id, c.req.param('id'), parsed.data.revisionId, requestShowHidden(c))
  return c.json({ data }, 200, { 'Cache-Control': 'private, no-store' })
})

booksRoutes.post('/:id/editor-txt-bodies', bodyLimit({ maxSize: CONTENT_EDITOR_MAX_REQUEST_BYTES, onError: () => { throw new AppError('UPLOAD_TOO_LARGE', 'Editor request is too large') } }), async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const parsed = readEditorTxtBodiesSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid editor TXT body request')
  const data = await getEditorTxtBodies(user.id, c.req.param('id'), parsed.data, requestShowHidden(c))
  return c.json({ data }, 200, { 'Cache-Control': 'private, no-store' })
})

booksRoutes.post('/:id/editor-txt-rechapter-preview', bodyLimit({ maxSize: CONTENT_EDITOR_MAX_REQUEST_BYTES, onError: () => { throw new AppError('UPLOAD_TOO_LARGE', 'Editor request is too large') } }), async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const parsed = editorTxtRechapterPreviewSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid editor TXT rechapter preview')
  const data = await previewEditorTxtRechapter(user.id, c.req.param('id'), parsed.data, requestShowHidden(c))
  return c.json({ data }, 200, { 'Cache-Control': 'private, no-store' })
})

booksRoutes.put('/:id/editor-content', bodyLimit({ maxSize: CONTENT_EDITOR_MAX_REQUEST_BYTES, onError: () => { throw new AppError('UPLOAD_TOO_LARGE', 'Editor draft is too large') } }), async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const parsed = editorTxtSparseSaveSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid editor draft', parsed.error.flatten())
  const result = await saveEditorTxtContent(user.id, c.req.param('id'), parsed.data)
  return c.json({ data: result })
})

booksRoutes.post('/:id/editor-txt-decode', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const id = c.req.param('id')
  await assertReadableBook(user.id, id, requestShowHidden(c))
  const book = await getActiveBook(user.id, id, { showHidden: requestShowHidden(c) })
  if (book.format !== 'txt') throw new AppError('UNSUPPORTED_FORMAT', 'TXT import decoding requires a TXT book')
  const body = await c.req.parseBody()
  const file = body['file']
  if (!(file instanceof File) || !file.name.toLowerCase().endsWith('.txt')) {
    throw new AppError('VALIDATION_ERROR', 'A TXT file is required')
  }
  const maxBytes = effectiveUploadMaxBytes()
  if (file.size > maxBytes) throw new AppError('UPLOAD_TOO_LARGE', 'File too large')
  const buffer = Buffer.from(await file.arrayBuffer())
  if (buffer.length > maxBytes) throw new AppError('UPLOAD_TOO_LARGE', 'File too large')
  return c.json({ data: { text: decodeTextBuffer(buffer) } }, 200, { 'Cache-Control': 'private, no-store' })
})

booksRoutes.get('/:id/editor-epub-content', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const parsed = readEditorEpubSchema.safeParse(c.req.query())
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid editor EPUB read')
  const result = await readEditorEpub(user.id, c.req.param('id'), parsed.data)
  return c.json({ data: result }, 200, { 'Cache-Control': 'private, no-store' })
})

booksRoutes.put('/:id/editor-epub-content', bodyLimit({ maxSize: CONTENT_EDITOR_MAX_REQUEST_BYTES, onError: () => { throw new AppError('UPLOAD_TOO_LARGE', 'Editor draft is too large') } }), async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const parsed = editorEpubSaveSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid EPUB editor draft', parsed.error.flatten())
  const result = await saveEditorEpubContent(user.id, c.req.param('id'), parsed.data)
  return c.json({ data: result })
})

booksRoutes.get('/:id/epub', async (c) => {
  const user = c.get('user')
  if (!user) {
    throw new AppError('FORBIDDEN', 'Guest sessions cannot download books')
  }
  const id = c.req.param('id')
  const book = await getActiveBook(user.id, id, { showHidden: requestShowHidden(c) })
  const storage = getStorage()
  if (!(await storage.exists(book.filePath))) {
    throw new AppError('BOOK_FILE_MISSING', 'Book file not found')
  }
  const body = new Uint8Array(await bufferFromStream(await storage.get(book.filePath)))
  // filePath is content-hash addressed; the payload never changes under the same URL.
  return c.newResponse(body, 200, {
    'Content-Type': 'application/epub+zip',
    'Content-Length': String(await storage.size(book.filePath)),
    'Cache-Control': 'private, immutable, max-age=31536000',
  })
})

// P4: edited TXT export — the book's normalized text with the requesting
// user's effective replacements applied. Both formats support TXT. `?plain=1` skips the
// replacements; without effective rules the filename falls back to 原文 too
// (the content is identical, the 校订版 label would be dishonest).
booksRoutes.get('/:id/export.txt', async (c) => {
  const user = c.get('user')
  if (!user) {
    throw new AppError('FORBIDDEN', 'Guest sessions cannot export books')
  }
  const id = c.req.param('id')
  const plain = c.req.query('plain') === '1'
  const { text, title, edited } = await exportTxtBook(user.id, id, plain, { showHidden: requestShowHidden(c) })
  const fileName = plain || !edited ? `${safeFileBase(title)}.txt` : `${safeFileBase(title)}.校订版.txt`
  const body = new TextEncoder().encode(text)
  return c.newResponse(body, 200, {
    'Content-Type': 'text/plain; charset=utf-8',
    'Content-Length': String(body.byteLength),
    'Cache-Control': 'private, no-store',
    'Content-Disposition': `attachment; filename*=UTF-8''${encodeURIComponent(fileName)}`,
  })
})

// P4: EPUB export — regenerated on demand (never a stored blob) from the
// book's chapters with the user's effective replacements applied. TXT books
// only; the 校订版 filename uses a hyphen (not the txt variant's dot) so the
// two stems stay distinct. `?plain=1` skips the replacements; without effective
// rules the filename is the 原文 form (same rule as export.txt above).
booksRoutes.get('/:id/export.epub', async (c) => {
  const user = c.get('user')
  if (!user) {
    throw new AppError('FORBIDDEN', 'Guest sessions cannot export books')
  }
  const id = c.req.param('id')
  const plain = c.req.query('plain') === '1'
  const { buffer, title, edited } = await exportEpubBook(user.id, id, plain, { showHidden: requestShowHidden(c) })
  const fileName = plain || !edited ? `${safeFileBase(title)}.epub` : `${safeFileBase(title)}-校订版.epub`
  const body = new Uint8Array(buffer)
  return c.newResponse(body, 200, {
    'Content-Type': 'application/epub+zip',
    'Content-Length': String(body.byteLength),
    'Cache-Control': 'private, no-store',
    'Content-Disposition': `attachment; filename*=UTF-8''${encodeURIComponent(fileName)}`,
  })
})

booksRoutes.put('/:id/read-revision', async (c) => {
  const userId = requestUserId(c)
  if (!userId) throw new AppError('FORBIDDEN')
  const parsed = readRevisionSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid content revision')
  const data = await acknowledgeReadRevision(userId, c.req.param('id'), parsed.data.revisionId, requestShowHidden(c))
  return c.json({ data })
})

booksRoutes.get('/:id', async (c) => {
  const id = c.req.param('id')
  const book = await getActiveBook(requestUserId(c), id, { showHidden: requestShowHidden(c) })
  const uid = requestUserId(c)
  const detailed = await attachUnreadUpdate(uid, await attachOwnsSource(uid, book))
  return c.json({ data: stripMetaChapters(await attachPublishedTo(uid, detailed)) })
})

booksRoutes.get('/:id/chapters', async (c) => {
  const readerId = requestUserId(c)
  const id = c.req.param('id')
  await getActiveBook(readerId, id, { showHidden: requestShowHidden(c) })
  const chapters = await getBookChapters(readerId, id, { showHidden: requestShowHidden(c) })
  return c.json({ data: chapters })
})

booksRoutes.patch('/:id/reader-settings', async (c) => {
  const user = c.get('user')
  if (!user) {
    throw new AppError('FORBIDDEN', 'Guest sessions cannot save reader settings')
  }
  const id = c.req.param('id')
  await assertReadableBook(user.id, id, requestShowHidden(c))
  const parsed = readerBookSettingsPatchSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) {
    throw new AppError('VALIDATION_ERROR', 'Invalid reader settings', parsed.error.flatten())
  }
  return c.json({ data: updateReaderBookSettings(user.id, id, parsed.data) })
})

booksRoutes.patch('/:id', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const id = c.req.param('id')
  const body = await c.req.json()
  const parsed = bookUpdateSchema.safeParse(body)
  if (!parsed.success) {
    throw new AppError('VALIDATION_ERROR', 'Invalid input', parsed.error.flatten())
  }
  const undo: { token?: string } = {}
  const book = await updateBook(user.id, id, parsed.data, undo)
  return c.json({ data: book, ...(undo.token ? { undo: undoReceipt(undo.token) } : {}) })
})

// One editor save: card metadata, classification and cover in a single
// transaction behind a single undo receipt. Replaces the old fan-out into
// PATCH /:id + PUT /:id/organization + PUT|DELETE /:id/cover, whose parallel
// receipts cancelled each other out and left the cover outside undo entirely.
booksRoutes.post('/:id/save', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const { payload, files } = await readJsonOrMultipartPayload(c)
  const parsed = bookSaveSchema.safeParse(payload)
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid save request', parsed.error.flatten())
  const undo: { token?: string } = {}
  const book = await savePrivateBook(user.id, c.req.param('id'), parsed.data, files['cover'], undo)
  return c.json({ data: book, ...(undo.token ? { undo: undoReceipt(undo.token) } : {}) })
})

booksRoutes.post('/:id/toc-preview', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const id = c.req.param('id')
  const body = await c.req.json().catch(() => ({}))
  const parsed = tocPreviewSchema.safeParse(body)
  if (!parsed.success) {
    throw new AppError('VALIDATION_ERROR', 'Invalid input', parsed.error.flatten())
  }
  const preview = await previewBookToc(user.id, id, parsed.data)
  return c.json({ data: preview })
})

booksRoutes.post('/:id/append-preview', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const { text, startOffset } = await parseAppendRequest(c)
  const preview = await previewAppendTxtBookContent(user.id, c.req.param('id'), text, startOffset)
  return c.json({ data: preview })
})

booksRoutes.post('/:id/append', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const { text, startOffset } = await parseAppendRequest(c)
  const book = await appendTxtBookContent(user.id, c.req.param('id'), text, startOffset)
  return c.json({ data: book })
})

booksRoutes.post('/:id/re-toc', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const id = c.req.param('id')
  const body = await c.req.json().catch(() => ({}))
  const parsed = reTocSchema.safeParse(body)
  if (!parsed.success) {
    throw new AppError('VALIDATION_ERROR', 'Invalid input', parsed.error.flatten())
  }
  await reTocBook(user.id, id, parsed.data.tocRuleId, parsed.data.customPatterns, parsed.data.excludedChapterIds)
  const book = await getActiveBook(user.id, id, { showHidden: true })
  return c.json({ data: stripMetaChapters(book) })
})

booksRoutes.delete('/trash', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  if (!isTrashEnabled(user.id)) throw new AppError('TRASH_DISABLED', 'Trash is disabled')
  const count = await emptyTrash(user.id)
  return c.json({ data: { count } })
})

booksRoutes.delete('/:id', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const id = c.req.param('id')
  // With trash disabled, deletion is immediate and unrecoverable.
  const deleteUserData = c.req.query('deleteUserData') === 'true'
  const bookInfo = resolveLibraryBook(user.id, id)
  const isCollected = bookInfo.kind === 'shared'

  if (isCollected) {
    await deleteBook(user.id, id, { deleteUserData })
  } else if (isTrashEnabled(user.id)) {
    const undo: { token?: string } = {}
    await trashBook(user.id, id, { deleteUserData }, undo)
    return c.json({ data: null, ...(undo.token ? { undo: undoReceipt(undo.token) } : {}) })
  } else {
    await deleteBook(user.id, id, { deleteUserData })
  }
  return c.json({ data: null })
})

booksRoutes.post('/:id/restore', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const id = c.req.param('id')
  if (!isTrashEnabled(user.id)) throw new AppError('TRASH_DISABLED', 'Trash is disabled')
  await restoreBook(user.id, id)
  return c.json({ data: null })
})

booksRoutes.delete('/:id/permanent', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const id = c.req.param('id')
  const deleteUserData = c.req.query('deleteUserData') === 'true'
  const query = permanentBookDeleteQuerySchema.safeParse(c.req.query())
  if (!query.success) throw new AppError('VALIDATION_ERROR', 'Invalid trash timestamp')
  await deleteBook(user.id, id, { deleteUserData, ...query.data })
  return c.json({ data: null })
})

booksRoutes.get('/:id/cover', async (c) => {
  const readerId = requestUserId(c)
  const id = c.req.param('id')
  const size = resolveCoverSizeParam(c.req.query('size'))
  const download = c.req.query('download') === '1' || c.req.query('download') === 'true'
  const cover = await getBookCoverContent(readerId, id, { size })
  if (!cover) {
    throw new AppError('BOOK_NOT_FOUND', 'No cover')
  }
  const etag = `"${createHash('sha256').update(cover.data).digest('base64url').slice(0, 22)}"`
  const cacheControl = c.req.query('v') ? 'private, immutable, max-age=31536000' : 'private, no-cache'
  if (c.req.header('if-none-match') === etag) {
    return c.body(null, 304, { ETag: etag, 'Cache-Control': cacheControl })
  }
  const headers: Record<string, string> = {
    'Content-Type': cover.contentType,
    'Cache-Control': cacheControl,
    ETag: etag,
  }
  if (download) {
    const book = await getActiveBook(readerId, id, { showHidden: requestShowHidden(c) })
    const safeTitle = (book.title || 'cover').replace(/[\\/:*?"<>|]/g, '_').trim()
    const filename = `${safeTitle}-cover.${cover.ext}`
    headers['Content-Disposition'] = `attachment; filename*=UTF-8''${encodeURIComponent(filename)}`
  }
  return c.newResponse(new Uint8Array(cover.data), 200, headers)
})

booksRoutes.put('/:id/cover', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const id = c.req.param('id')
  const body = await c.req.parseBody()
  const file = body['file']
  if (!file || !(file instanceof File)) {
    throw new AppError('VALIDATION_ERROR', 'File is required')
  }
  const book = await updateBookCover(user.id, id, file)
  return c.json({ data: book })
})

booksRoutes.delete('/:id/cover', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const id = c.req.param('id')
  const book = await removeBookCover(user.id, id)
  return c.json({ data: book })
})

booksRoutes.post('/:id/reset-metadata', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const id = c.req.param('id')
  const book = await resetBookMetadata(user.id, id, { normalizeTitle: isTitleNormalizeEnabled(user.id) })
  return c.json({ data: book })
})

booksRoutes.get('/:id/metadata-source', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const source = await getPrivateBookMetadataSource(user.id, c.req.param('id'))
  return c.json({ data: source })
})

// B rescue: fork a collected reference into an independent local copy.
// The same card swaps to a new BookVersion; the city copy is untouched.
booksRoutes.post('/:id/fork', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const result = await forkLocalBook(user.id, c.req.param('id'))
  return c.json({ data: result }, 201)
})



booksRoutes.put('/:id/organization', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const parsed = bookMembershipSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid book organization', parsed.error.flatten())
  const undo: { token?: string } = {}
  setBookOrganization(user.id, c.req.param('id'), parsed.data, undo)
  return c.json({ data: null, ...(undo.token ? { undo: undoReceipt(undo.token) } : {}) })
})

export default booksRoutes

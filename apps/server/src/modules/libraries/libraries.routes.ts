import { Hono, type Context } from 'hono'

import {
  appendContentSchema,
  catalogBookUpdateSchema,
  batchOrganizeSchema,
  batchSelectionSchema,
  catalogSimilarQuerySchema,
  catalogUploadSchema,
  catalogVersionMoveSchema,
  catalogVersionUpdateSchema,
  catalogWorkSaveSchema,
  collectBookSchema,
  editorEpubSaveSchema,
  editorTxtSparseSaveSchema,
  readEditorEpubSchema,
  pushVersionSchema,
  reTocSchema,
  tocPreviewSchema,
  categoryScopeSchema,
  searchScopeSchema,
  categoryValuePatchSchema,
  categoryValueOrderSchema,
  categoryValueClearSchema,
  libraryCreateSchema,
  libraryJoinSchema,
  libraryInviteTokenSchema,
  libraryUpdateSchema,
  membershipManageSchema,
  membershipRoleSchema,
  ownershipTransferSchema,
  publishPrivateBookSchema,
  tagValuePatchSchema,
  tagValueOrderSchema,
  tagValueClearSchema,
  parseCategoryQuery,
} from '@bookdock/shared'

import {
  attachOwnsSource,
  attachPublishedTo,
  attachUnreadUpdate,
  getActiveBook,
  stripMetaChapters,
} from '../books/books.service'
import {
  addMember,
  createLibrary,
  createLibraryInvite,
  deleteLibrary,
  getLibrary,
  getLibraryInviteStatus,
  getRelation,
  joinLibrary,
  joinLibraryByInvite,
  listLibraries,
  listMembers,
  previewLibraryInvite,
  removeMember,
  revokeLibraryInvite,
  setMemberRole,
  setVersionGuestReadable,
  transferLibraryOwnership,
  updateLibrary,
} from './libraries.service'
import {
  deleteCatalogVersion,
  deleteCatalogBook,
  emptyLibraryTrash,
  findSimilarWorks,
  getCatalogBook,
  listCatalogBooks,
  moveCatalogVersion,
  permanentDeleteCatalogBook,
  removeCatalogBookCover,
  removeCatalogVersionCover,
  restoreCatalogBook,
  updateCatalogBook,
  updateCatalogBookCover,
  updateCatalogVersion,
  saveCatalogWork,
  updateCatalogVersionCover,
  getCatalogBatchSelection,
  organizeCatalogBatch,
} from './catalog.service'
import { addToPrivateLibrary } from './collect.service'
import { publishPrivateBook } from './publish.service'
import { appendCityVersionContent, getVersionTocState, previewCityAppend, previewCityToc, pushPrivateToVersion, reTocCityVersion, uploadCatalogBook } from '../books/books.service'
import { listSearchAuthors } from './search-expression'
import { parseFormJson } from '../../lib/form-json'
import { AppError } from '../../middleware/error'
import { undoReceiptPayload } from '../../lib/undo'
import { readJsonOrMultipartPayload } from '../../lib/multipart-payload'
import { decodeTextBuffer } from '../../formats/txt'
import { getEditorAccess, readEditorEpub, saveManagedEditorEpubContent, saveManagedEditorTxtContent } from '../books/content-editor.service'

import { effectiveUploadMaxBytes } from '../auth/auth.service'
import { isTitleNormalizeEnabled } from '../settings/settings.service'
import {
  clearCategoryValue,
  clearTagValue,
  listCategoryValues,
  listTagValues,
  reorderCategoryValues,
  reorderTagValues,
  updateCategoryValue,
  updateTagValue,
} from '../classification/classification.service'

const librariesRoutes = new Hono()

librariesRoutes.get('/', async (c) => {
  const user = c.get('user')
  const items = await listLibraries({ userId: user?.id ?? null, isGuest: c.get('guest') === true })
  return c.json({ data: items })
})

librariesRoutes.post('/', async (c) => {
  const user = c.get('user')
  const parsed = libraryCreateSchema.safeParse(await c.req.json())
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  const library = await createLibrary({ userId: user?.id ?? null, isGuest: c.get('guest') === true }, parsed.data)
  return c.json({ data: library }, 201)
})

librariesRoutes.post('/invites/preview', async (c) => {
  const user = c.get('user')
  if (!user || c.get('guest') === true) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = libraryInviteTokenSchema.safeParse(await c.req.json().catch(() => ({})))
  if (!parsed.success) return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid invitation' } }, 400)
  return c.json({ data: previewLibraryInvite(user.id, parsed.data.token) })
})

librariesRoutes.post('/invites/join', async (c) => {
  const user = c.get('user')
  if (!user || c.get('guest') === true) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = libraryInviteTokenSchema.safeParse(await c.req.json().catch(() => ({})))
  if (!parsed.success) return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid invitation' } }, 400)
  return c.json({ data: joinLibraryByInvite(user.id, parsed.data.token) }, 201)
})

librariesRoutes.get('/:id', async (c) => {
  const user = c.get('user')
  const library = await getLibrary({ userId: user?.id ?? null, isGuest: c.get('guest') === true }, c.req.param('id'))
  return c.json({ data: library })
})

librariesRoutes.get('/:id/relation', async (c) => {
  const user = c.get('user')
  const result = await getRelation({ userId: user?.id ?? null, isGuest: c.get('guest') === true }, c.req.param('id'))
  return c.json({ data: result })
})

librariesRoutes.post('/:id/join', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = libraryJoinSchema.safeParse(await c.req.json().catch(() => ({})))
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  const result = await joinLibrary(user.id, c.req.param('id'), parsed.data.accessPassword)
  return c.json({ data: result }, 201)
})

librariesRoutes.get('/:id/invite', async (c) => {
  const user = c.get('user')
  if (!user || c.get('guest') === true) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  return c.json({ data: getLibraryInviteStatus(user.id, c.req.param('id')) })
})

librariesRoutes.post('/:id/invite', async (c) => {
  const user = c.get('user')
  if (!user || c.get('guest') === true) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  return c.json({ data: createLibraryInvite(user.id, c.req.param('id')) }, 201)
})

librariesRoutes.delete('/:id/invite', async (c) => {
  const user = c.get('user')
  if (!user || c.get('guest') === true) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  return c.json({ data: revokeLibraryInvite(user.id, c.req.param('id')) })
})

librariesRoutes.patch('/:id', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = libraryUpdateSchema.safeParse(await c.req.json())
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  const library = await updateLibrary(user.id, c.req.param('id'), parsed.data)
  return c.json({ data: library })
})

librariesRoutes.delete('/:id', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const result = await deleteLibrary(user.id, c.req.param('id'))
  return c.json({ data: result })
})

librariesRoutes.post('/:id/transfer', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = ownershipTransferSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  const library = await transferLibraryOwnership(user.id, c.req.param('id'), parsed.data.userId)
  return c.json({ data: library })
})

librariesRoutes.get('/:id/members', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const result = await listMembers(user.id, c.req.param('id'))
  return c.json({ data: result })
})

librariesRoutes.post('/:id/members', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = membershipManageSchema.safeParse(await c.req.json())
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  const member = await addMember(user.id, c.req.param('id'), parsed.data)
  return c.json({ data: member }, 201)
})

librariesRoutes.patch('/:id/members/:userId', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = membershipRoleSchema.safeParse((await c.req.json() as { role?: unknown }).role)
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  const member = await setMemberRole(user.id, c.req.param('id'), c.req.param('userId'), parsed.data)
  return c.json({ data: member })
})

librariesRoutes.delete('/:id/members/:userId', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const result = await removeMember(user.id, c.req.param('id'), c.req.param('userId'))
  return c.json({ data: result })
})

librariesRoutes.patch('/:id/versions/:versionId', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const body = await c.req.json().catch(() => ({})) as { guestReadable?: unknown }
  if (typeof body.guestReadable !== 'boolean') {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: 'guestReadable is required' } }, 400)
  }
  const result = await setVersionGuestReadable(user.id, c.req.param('id'), c.req.param('versionId'), body.guestReadable)
  return c.json({ data: result })
})

// ------------------------------------------------------------- Catalog (5.x)

librariesRoutes.get('/:id/search-authors', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  return c.json({ data: await listSearchAuthors(user.id, c.req.param('id'), c.req.query('trash') === '1') })
})

librariesRoutes.get('/:id/books', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const page = Number(c.req.query('page') ?? '1')
  const pageSize = Number(c.req.query('pageSize') ?? '')
  const format = c.req.query('format')
  const scope = categoryScopeSchema.safeParse(c.req.query('categoryScope') ?? 'direct')
  if (!scope.success) return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid category scope' } }, 400)
  const searchScope = searchScopeSchema.safeParse(c.req.query('searchScope') ?? 'basic')
  if (!searchScope.success) return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid search scope' } }, 400)
  const library = await getLibrary({ userId: user.id, isGuest: c.get('guest') === true }, c.req.param('id'))
  // Same query vocabulary as GET /books, so one library list and the other can
  // share a single UI without the two drifting apart. Reading-state dimensions
  // (read status, progress, last-read) are deliberately absent: they belong to
  // books someone owns, and a catalog has none.
  const includeContext = c.req.query('includeContext') === '1'
  const showHidden = c.get('guest') !== true && c.req.query('showHidden') === '1'
  const libraryId = c.req.param('id')
  const [result, context] = await Promise.all([
    listCatalogBooks(user.id, libraryId, {
      page: Number.isFinite(page) ? page : 1,
      pageSize: Number.isFinite(pageSize) ? pageSize : undefined,
      expression: c.req.query('expression'),
      search: c.req.query('q') ?? undefined,
      searchScope: searchScope.data,
      sortBy: c.req.query('sortBy') ?? undefined,
      sortOrder: c.req.query('sortOrder') ?? undefined,
      category: parseCategoryQuery(c.req.query('category')),
      shelfId: library.type === 'private' ? c.req.query('shelfId') ?? undefined : undefined,
      categoryScope: scope.data,
      tag: c.req.query('tag') ?? undefined,
      format: format === 'epub' || format === 'txt' ? format : undefined,
      author: c.req.query('author') ?? undefined,
      series: c.req.query('series') ?? undefined,
      trash: c.req.query('trash') === '1',
    }),
    includeContext
      ? Promise.all([
          getRelation({ userId: user.id, isGuest: c.get('guest') === true }, libraryId),
          listCategoryValues(user.id, libraryId, { showHidden }),
          listTagValues(user.id, libraryId, { showHidden }),
        ]).then(([rel, categories, tags]) => ({ relation: rel.relation, categories, tags }))
      : Promise.resolve(undefined),
  ])
  return c.json({ data: context ? { ...result, context } : result })
})

// Must be registered before `/books/:bookId`: Hono matches parameter routes in
// registration order, so `/books/similar` would be read as a book id otherwise.
librariesRoutes.get('/:id/books/similar', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = catalogSimilarQuerySchema.safeParse({
    title: c.req.query('title'),
    author: c.req.query('author') ?? undefined,
    excludeLibraryBookId: c.req.query('excludeLibraryBookId') ?? undefined,
  })
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  const items = await findSimilarWorks(user.id, c.req.param('id'), parsed.data)
  return c.json({ data: items })
})

librariesRoutes.get('/:id/books/:bookId', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const book = await getCatalogBook(user.id, c.req.param('id'), c.req.param('bookId'))
  if (c.req.query('includeVersionDetail') === '1') {
    const requestedId = c.req.query('selectedBookId')
    const defaultVersion = (book.defaultVersionLinkId
      ? book.versions.find((v) => v.id === book.defaultVersionLinkId)
      : undefined) ?? book.versions[0]
    const selectedVersion = requestedId ? book.versions.find((version) => version.bookVersionId === requestedId) : defaultVersion
    const targetBookId = selectedVersion?.bookVersionId
    if (targetBookId) {
      try {
        const showHidden = c.get('guest') !== true && c.req.query('showHidden') === '1'
        const active = await getActiveBook(user.id, targetBookId, { showHidden })
        const detailed = await attachOwnsSource(user.id, active)
          .then((value) => attachUnreadUpdate(user.id, value))
          .then((value) => attachPublishedTo(user.id, value))
        return c.json({ data: { ...book, selectedVersionDetail: stripMetaChapters(detailed) } })
      } catch {
        // Selected version may not be readable yet; return the catalog work cleanly.
      }
    }
  }
  return c.json({ data: book })
})

librariesRoutes.post('/:id/books/from-private', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = publishPrivateBookSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  const result = await publishPrivateBook(user.id, c.req.param('id'), parsed.data)
  return c.json({ data: result }, result.duplicated ? 200 : 201)
})

librariesRoutes.post('/:id/books', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const libraryId = c.req.param('id')
  const body = await c.req.parseBody()
  const file = body['file']
  if (!file || !(file instanceof File)) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'File is required' } }, 400)
  }
  if (file.size > effectiveUploadMaxBytes()) {
    return c.json({ error: { code: 'UPLOAD_TOO_LARGE', message: 'File too large' } }, 413)
  }
  const parsed = catalogUploadSchema.safeParse({
    libraryBookId: body['libraryBookId'],
    categoryPath: parseFormJson(body['categoryPath'], 'categoryPath'),
    shelfId: body['shelfId'],
    name: body['name'],
    title: body['title'],
    author: body['author'],
    tags: parseFormJson(body['tags'], 'tags'),
    operationId: body['operationId'],
  })
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  const result = await uploadCatalogBook(libraryId, user.id, file, {
    ...parsed.data,
    normalizeTitle: isTitleNormalizeEnabled(user.id),
  })
  const book = await getCatalogBook(user.id, libraryId, result.libraryBookId)
  // The new link id lets uploaders select the version they just added without
  // re-listing; duplicates carry no new link.
  return c.json({
    data: book,
    duplicated: result.duplicated,
    versionLinkId: result.duplicated ? undefined : result.versionLinkId,
  }, 201)
})

librariesRoutes.post('/:id/books/batch/selection', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('FORBIDDEN')
  const parsed = batchSelectionSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid selection', parsed.error.flatten())
  return c.json({ data: await getCatalogBatchSelection(user.id, c.req.param('id'), parsed.data.ids) })
})

librariesRoutes.patch('/:id/books/batch/organize', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('FORBIDDEN')
  const parsed = batchOrganizeSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid batch organization', parsed.error.flatten())
  return c.json({ data: await organizeCatalogBatch(user.id, c.req.param('id'), parsed.data) })
})

librariesRoutes.delete('/:id/books/:bookId', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('FORBIDDEN')
  const undo: { token?: string } = {}
  const result = await deleteCatalogBook(user.id, c.req.param('id'), c.req.param('bookId'), undo)
  return c.json({ data: result, ...(undo.token ? { undo: undoReceiptPayload(undo.token) } : {}) })
})

librariesRoutes.post('/:id/books/:bookId/restore', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('FORBIDDEN')
  return c.json({ data: await restoreCatalogBook(user.id, c.req.param('id'), c.req.param('bookId')) })
})

librariesRoutes.delete('/:id/books/:bookId/permanent', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('FORBIDDEN')
  return c.json({ data: await permanentDeleteCatalogBook(user.id, c.req.param('id'), c.req.param('bookId')) })
})

librariesRoutes.delete('/:id/trash', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('FORBIDDEN')
  return c.json({ data: await emptyLibraryTrash(user.id, c.req.param('id')) })
})

librariesRoutes.patch('/:id/books/:bookId', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = catalogBookUpdateSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success || Object.values(parsed.success ? parsed.data : {}).every((v) => v === undefined)) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.success ? 'empty patch' : parsed.error.flatten() } }, 400)
  }
  const book = await updateCatalogBook(user.id, c.req.param('id'), c.req.param('bookId'), parsed.data)
  return c.json({ data: book })
})

// One catalog-editor save: work patch, every version patch and every cover in
// a single transaction behind a single undo receipt. Replaces the dialog's old
// fan-out of one PATCH per row plus one upload per cover, which no receipt
// could describe as one action.
librariesRoutes.post('/:id/books/:bookId/save', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const { payload, files } = await readJsonOrMultipartPayload(c)
  const parsed = catalogWorkSaveSchema.safeParse(payload)
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid save request', details: parsed.error.flatten() } }, 400)
  }
  const undo: { token?: string } = {}
  const book = await saveCatalogWork(user.id, c.req.param('id'), c.req.param('bookId'), parsed.data, files, undo)
  return c.json({ data: book, ...(undo.token ? { undo: undoReceiptPayload(undo.token) } : {}) })
})

librariesRoutes.put('/:id/books/:bookId/cover', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const body = await c.req.parseBody()
  const file = body['file']
  if (!file || !(file instanceof File)) {
    throw new AppError('VALIDATION_ERROR', 'File is required')
  }
  const book = await updateCatalogBookCover(user.id, c.req.param('id'), c.req.param('bookId'), file)
  return c.json({ data: book })
})

librariesRoutes.get('/:id/books/:bookId/versions/:versionLinkId/content/:bookVersionId/editor-access', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const data = await getEditorAccess(user.id, c.req.param('bookVersionId'), {
    libraryId: c.req.param('id'), libraryBookId: c.req.param('bookId'), versionLinkId: c.req.param('versionLinkId'),
  })
  return c.json({ data }, 200, { 'Cache-Control': 'private, no-store' })
})

librariesRoutes.put('/:id/books/:bookId/versions/:versionLinkId/content/:bookVersionId/editor-content', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = editorTxtSparseSaveSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  const result = await saveManagedEditorTxtContent(
    user.id,
    c.req.param('id'),
    c.req.param('bookId'),
    c.req.param('versionLinkId'),
    c.req.param('bookVersionId'),
    parsed.data,
  )
  return c.json({ data: result })
})

librariesRoutes.get('/:id/books/:bookId/versions/:versionLinkId/content/:bookVersionId/editor-epub-content', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = readEditorEpubSchema.safeParse(c.req.query())
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid editor EPUB read')
  const result = await readEditorEpub(user.id, c.req.param('bookVersionId'), parsed.data)
  return c.json({ data: result }, 200, { 'Cache-Control': 'private, no-store' })
})

librariesRoutes.put('/:id/books/:bookId/versions/:versionLinkId/content/:bookVersionId/editor-epub-content', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = editorEpubSaveSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid EPUB editor draft', details: parsed.error.flatten() } }, 400)
  }
  const result = await saveManagedEditorEpubContent(
    user.id,
    c.req.param('id'),
    c.req.param('bookId'),
    c.req.param('versionLinkId'),
    c.req.param('bookVersionId'),
    parsed.data,
  )
  return c.json({ data: result })
})

librariesRoutes.delete('/:id/books/:bookId/cover', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const book = await removeCatalogBookCover(user.id, c.req.param('id'), c.req.param('bookId'))
  return c.json({ data: book })
})

librariesRoutes.patch('/:id/books/:bookId/versions/:versionLinkId', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = catalogVersionUpdateSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success || Object.values(parsed.success ? parsed.data : {}).every((v) => v === undefined)) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.success ? 'empty patch' : parsed.error.flatten() } }, 400)
  }
  const version = await updateCatalogVersion(
    user.id, c.req.param('id'), c.req.param('bookId'), c.req.param('versionLinkId'), parsed.data,
  )
  return c.json({ data: version })
})

librariesRoutes.patch('/:id/books/:bookId/versions/:versionLinkId/move', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = catalogVersionMoveSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  const book = await moveCatalogVersion(
    user.id, c.req.param('id'), c.req.param('bookId'), c.req.param('versionLinkId'), parsed.data.libraryBookId,
  )
  return c.json({ data: book })
})

librariesRoutes.delete('/:id/books/:bookId/versions/:versionLinkId', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const undo: { token?: string } = {}
  const result = await deleteCatalogVersion(user.id, c.req.param('id'), c.req.param('bookId'), c.req.param('versionLinkId'), undo)
  return c.json({ data: result, ...(undo.token ? { undo: undoReceiptPayload(undo.token) } : {}) })
})

librariesRoutes.put('/:id/books/:bookId/versions/:versionLinkId/cover', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const body = await c.req.parseBody()
  const file = body['file']
  if (!file || !(file instanceof File)) {
    throw new AppError('VALIDATION_ERROR', 'File is required')
  }
  const version = await updateCatalogVersionCover(
    user.id, c.req.param('id'), c.req.param('bookId'), c.req.param('versionLinkId'), file,
  )
  return c.json({ data: version })
})

librariesRoutes.delete('/:id/books/:bookId/versions/:versionLinkId/cover', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const version = await removeCatalogVersionCover(user.id, c.req.param('id'), c.req.param('bookId'), c.req.param('versionLinkId'))
  return c.json({ data: version })
})

librariesRoutes.get('/:id/books/:bookId/versions/:versionLinkId/metadata-source', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const { getCatalogVersionFileSource } = await import('./metadata-source.service')
  const source = await getCatalogVersionFileSource(user.id, c.req.param('id'), c.req.param('bookId'), c.req.param('versionLinkId'))
  return c.json({ data: source })
})

librariesRoutes.post('/:id/books/:bookId/versions/:versionLinkId/push', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = pushVersionSchema.safeParse(await c.req.json().catch(() => null))
  const revision = await pushPrivateToVersion(
    user.id, c.req.param('id'), c.req.param('bookId'), c.req.param('versionLinkId'),
    parsed.success ? parsed.data.sourceBookVersionId : undefined,
  )
  const book = await getCatalogBook(user.id, c.req.param('id'), c.req.param('bookId'))
  return c.json({ data: { ...revision, book } })
})

async function parseCityAppendRequest(c: Context) {
  const maxBytes = effectiveUploadMaxBytes()
  const contentType = c.req.header('content-type') ?? ''
  if (contentType.toLowerCase().includes('multipart/form-data')) {
    const body = await c.req.parseBody()
    const rawFile = body['file']
    if (rawFile === undefined) throw new AppError('VALIDATION_ERROR', 'File or text is required')
    if (!(rawFile instanceof File)) throw new AppError('VALIDATION_ERROR', 'File is invalid')
    if (!rawFile.name.toLowerCase().endsWith('.txt')) throw new AppError('UNSUPPORTED_FORMAT', 'Append file must be a TXT file')
    if (rawFile.size > maxBytes) throw new AppError('UPLOAD_TOO_LARGE', 'File too large')
    const buffer = Buffer.from(await rawFile.arrayBuffer())
    if (buffer.length > maxBytes) throw new AppError('UPLOAD_TOO_LARGE', 'File too large')
    const options = appendContentSchema.pick({ startOffset: true }).safeParse({ startOffset: body['startOffset'] })
    if (!options.success) throw new AppError('VALIDATION_ERROR', 'Invalid append start offset', options.error.flatten())
    return { text: decodeTextBuffer(buffer), startOffset: options.data.startOffset }
  }
  const parsed = appendContentSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) {
    throw new AppError('VALIDATION_ERROR', 'Invalid append content', parsed.error.flatten())
  }
  if (Buffer.byteLength(parsed.data.text, 'utf8') > maxBytes) throw new AppError('UPLOAD_TOO_LARGE', 'Text too large')
  return parsed.data
}

librariesRoutes.post('/:id/books/:bookId/versions/:versionLinkId/append-preview', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const { text, startOffset } = await parseCityAppendRequest(c)
  const preview = await previewCityAppend(user.id, c.req.param('id'), c.req.param('bookId'), c.req.param('versionLinkId'), text, startOffset)
  return c.json({ data: preview })
})

librariesRoutes.post('/:id/books/:bookId/versions/:versionLinkId/append', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const { text, startOffset } = await parseCityAppendRequest(c)
  const revision = await appendCityVersionContent(user.id, c.req.param('id'), c.req.param('bookId'), c.req.param('versionLinkId'), text, startOffset)
  const book = await getCatalogBook(user.id, c.req.param('id'), c.req.param('bookId'))
  return c.json({ data: { ...revision, book } })
})

librariesRoutes.post('/:id/books/:bookId/versions/:versionLinkId/toc-preview', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const body = await c.req.json().catch(() => ({}))
  const parsed = tocPreviewSchema.safeParse(body)
  if (!parsed.success) {
    throw new AppError('VALIDATION_ERROR', 'Invalid input', parsed.error.flatten())
  }
  const preview = await previewCityToc(user.id, c.req.param('id'), c.req.param('bookId'), c.req.param('versionLinkId'), parsed.data)
  return c.json({ data: preview })
})

librariesRoutes.post('/:id/books/:bookId/versions/:versionLinkId/re-toc', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const body = await c.req.json().catch(() => ({}))
  const parsed = reTocSchema.safeParse(body)
  if (!parsed.success) {
    throw new AppError('VALIDATION_ERROR', 'Invalid input', parsed.error.flatten())
  }
  const revision = await reTocCityVersion(
    user.id, c.req.param('id'), c.req.param('bookId'), c.req.param('versionLinkId'),
    parsed.data.tocRuleId, parsed.data.customPatterns, parsed.data.excludedChapterIds,
  )
  const book = await getCatalogBook(user.id, c.req.param('id'), c.req.param('bookId'))
  return c.json({ data: { ...revision, book } })
})

librariesRoutes.get('/:id/books/:bookId/versions/:versionLinkId/toc-state', async (c) => {
  const user = c.get('user')
  const state = await getVersionTocState(user?.id ?? null, c.req.param('id'), c.req.param('bookId'), c.req.param('versionLinkId'))
  return c.json({ data: state })
})

// -------------------------------------------------------------- Collect (7.x)

/**
 * Add-to-private. Registration order matters again: this static segment must
 * come before `/books/:bookId/versions/:versionLinkId/...` patterns that could
 * swallow "collect".
 */
librariesRoutes.post('/:id/versions/:versionLinkId/collect', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = collectBookSchema.safeParse(await c.req.json().catch(() => ({})))
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  const result = await addToPrivateLibrary(user.id, c.req.param('id'), c.req.param('versionLinkId'), parsed.data)
  return c.json({ data: result }, result.alreadyExists ? 200 : 201)
})

librariesRoutes.get('/:id/categories', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const showHidden = c.get('guest') !== true && c.req.query('showHidden') === '1'
  const items = await listCategoryValues(user.id, c.req.param('id'), { showHidden })
  return c.json({ data: items })
})

librariesRoutes.patch('/:id/categories', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = categoryValuePatchSchema.safeParse(await c.req.json())
  if (!parsed.success || (parsed.data.name === undefined && parsed.data.parentPath === undefined && parsed.data.pinned === undefined && parsed.data.hidden === undefined)) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.success ? 'name, parentPath, pinned or hidden is required' : parsed.error.flatten() } }, 400)
  }
  const items = await updateCategoryValue(user.id, c.req.param('id'), parsed.data)
  return c.json({ data: items })
})

librariesRoutes.put('/:id/categories/order', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = categoryValueOrderSchema.safeParse(await c.req.json())
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  await reorderCategoryValues(user.id, c.req.param('id'), parsed.data.keys)
  return c.json({ data: null })
})

// Clearing is a bulk book-metadata write, not an entity deletion: it keeps the
// value's hidden/pinned/order preferences and empties the branch.
librariesRoutes.post('/:id/categories/clear', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = categoryValueClearSchema.safeParse(await c.req.json())
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  const items = await clearCategoryValue(user.id, c.req.param('id'), parsed.data.path)
  return c.json({ data: items })
})

librariesRoutes.get('/:id/tags', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const showHidden = c.get('guest') !== true && c.req.query('showHidden') === '1'
  const items = await listTagValues(user.id, c.req.param('id'), { showHidden })
  return c.json({ data: items })
})

librariesRoutes.patch('/:id/tags', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = tagValuePatchSchema.safeParse(await c.req.json())
  if (!parsed.success || (parsed.data.renamedTo === undefined && parsed.data.pinned === undefined && parsed.data.hidden === undefined)) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.success ? 'renamedTo, pinned or hidden is required' : parsed.error.flatten() } }, 400)
  }
  const items = await updateTagValue(user.id, c.req.param('id'), parsed.data)
  return c.json({ data: items })
})

librariesRoutes.put('/:id/tags/order', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = tagValueOrderSchema.safeParse(await c.req.json())
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  await reorderTagValues(user.id, c.req.param('id'), parsed.data.names)
  return c.json({ data: null })
})

librariesRoutes.post('/:id/tags/clear', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const parsed = tagValueClearSchema.safeParse(await c.req.json())
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  const items = await clearTagValue(user.id, c.req.param('id'), parsed.data.name)
  return c.json({ data: items })
})

export default librariesRoutes

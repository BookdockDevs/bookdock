import { Hono } from 'hono'

import { BOOK_SORT_DEFAULT_DIR, paginationSchema, type BookSortPrefField, type CatalogHomeRes } from '@bookdock/shared'

import { AppError } from '../../middleware/error'
import { effectiveUploadMaxBytes, getInstanceInfo } from '../auth/auth.service'
import { listBooks } from '../books/books.service'
import { listCategoryValues, listTagValues } from '../classification/classification.service'
import { getSettingsProjection } from '../settings/settings.service'
import { listShelves } from '../shelves/shelves.service'
import { listLibraries } from './libraries.service'

const ALLOWED_SORT_FIELDS = new Set<BookSortPrefField>(['createdAt', 'title', 'author', 'size', 'progress', 'lastReadAt'])

const catalogHomeRoutes = new Hono()

catalogHomeRoutes.get('/home', async (c) => {
  const user = c.get('user')
  if (!user) throw new AppError('UNAUTHORIZED', 'Login required')
  const expectedUserId = c.req.query('expectedUserId')
  if (expectedUserId && user.id !== expectedUserId) throw new AppError('FORBIDDEN', 'Catalog belongs to another account')
  const page = paginationSchema.safeParse({ page: '1', pageSize: c.req.query('pageSize') })
  if (!page.success) throw new AppError('VALIDATION_ERROR', 'Invalid catalog page size')
  const showHidden = c.req.query('showHidden') === '1'
  const native = c.req.query('client') === 'ios'
  const settings = getSettingsProjection(user.id, effectiveUploadMaxBytes())
  const requestedSortBy = c.req.query('sortBy')
  const requestedSortOrder = c.req.query('sortOrder')
  const explicitField = requestedSortBy && ALLOWED_SORT_FIELDS.has(requestedSortBy as BookSortPrefField)
    ? (requestedSortBy as BookSortPrefField)
    : undefined
  const explicitDir = requestedSortOrder === 'asc' || requestedSortOrder === 'desc' ? requestedSortOrder : undefined
  const field = explicitField ?? (native ? 'lastReadAt' : settings.library?.bookSort?.field ?? 'createdAt')
  const dir = explicitDir ?? (explicitField
    ? BOOK_SORT_DEFAULT_DIR[explicitField]
    : (native ? 'desc' : settings.library?.bookSort?.dir ?? BOOK_SORT_DEFAULT_DIR[settings.library?.bookSort?.field ?? 'createdAt']))
  const libraries = await listLibraries({ userId: user.id, isGuest: false })
  const currentLibrary = libraries.find((library) => library.type === 'private')?.id
  const categories = currentLibrary ? listCategoryValues(user.id, currentLibrary, { showHidden: native || showHidden }) : Promise.resolve([])
  const tags = currentLibrary ? listTagValues(user.id, currentLibrary, { showHidden: native || showHidden }) : Promise.resolve([])
  const visibleCategories = native && currentLibrary ? listCategoryValues(user.id, currentLibrary) : categories
  const visibleTags = native && currentLibrary ? listTagValues(user.id, currentLibrary) : tags
  const [shelves, allCategories, allTags, visibleCategoryItems, visibleTagItems, books, recent] = await Promise.all([
    listShelves(user.id, native || showHidden),
    categories,
    tags,
    visibleCategories,
    visibleTags,
    listBooks(user.id, 1, page.data.pageSize, undefined, field, dir, undefined, undefined, undefined, undefined, false, undefined, undefined, showHidden, undefined, undefined, !native),
    native ? listBooks(user.id, 1, 24, undefined, 'lastReadAt', 'desc', undefined, undefined, undefined, 'reading') : Promise.resolve(null),
  ])
  const { sidebarCounts, ...firstPage } = books
  const result: CatalogHomeRes = {
    instance: getInstanceInfo(), session: { ...user, guest: false }, settings, libraries, shelves, categories: allCategories, tags: allTags,
    visibleCategories: visibleCategoryItems, visibleTags: visibleTagItems,
    books: firstPage, sidebarCounts, recent: recent?.data ?? [], sort: { field, dir }, showHidden,
  }
  return c.json({ data: result }, 200, { 'Cache-Control': 'private, no-store' })
})

export default catalogHomeRoutes

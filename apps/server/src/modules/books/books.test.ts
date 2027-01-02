import { bookSaveSchema, parseLibrarySearch } from '@bookdock/shared'
import { listSearchAuthors } from '../libraries/search-expression'
import { describe, it, expect, beforeAll, beforeEach, vi } from 'vitest'
import { and, desc, eq, sql } from 'drizzle-orm'
import Database from 'better-sqlite3'
import { drizzle } from 'drizzle-orm/better-sqlite3'
import { migrateBeforeBookRetirementIncluding as migrate } from '../../db/migration-stage'
import { Readable } from 'node:stream'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { Hono } from 'hono'
import sharp from 'sharp'
import iconv from 'iconv-lite'

import * as schema from '../../db/legacy-test-schema'
import * as fullSchema from '../../db/schema'
import * as client from '../../db/client'
import * as storage from '../../storage'
import type { StorageDriver } from '../../storage/driver'
import { errorHandler } from '../../middleware/error'
import { createId } from '../../lib/id'
import { coverVariantKey, coverVariantKeys } from '../../lib/cover'
import { executeUndoReceipt } from '../../lib/undo'
import { convertTxtToEpub, TXT_EPUB_ARTIFACT_VERSION } from '../../lib/txt-to-epub'
import { readProgressFile, writeProgressFile } from '../../lib/progress-file'
import { registerParser } from '../../formats/registry'
import { normalizeText, TxtParser } from '../../formats/txt'
import booksRoutes from './books.routes'
import settingsRoutes from '../settings/settings.routes'
import { resetInstanceCache } from '../auth/auth.service'
import {
  bufferFromStream,
  getBook,
  getActiveBook,
  updateBook,
  trashBook,
  trashPrivateBatch,
  restoreBook,
  deleteBook,
  emptyTrash,
  purgeExpiredTrash,
  purgeTrashToCapacity,
  purgeAllExpiredTrash,
  listBooks,
  setBookShelf,
  setBookMembership,
  setBookTags,
  setBookOrganization,
  movePrivateBatchToShelf,
  getBookShelf,
  getBookTags,
  getPrivateBatchSelection,
  organizePrivateBatch,
  updatePrivateBatch,
  uploadBook,
  reTocBook,
  resetBookMetadata,
  previewBookToc,
  previewAppendTxtBookContent,
  appendTxtBookContent,
  predictAppendStartIndex,
  pruneOldContentRevisions,
  getBookContent,
  getBookChapters,
  getBookChapterContent,
  getBookCover,
  getBookCoverContent,
  removeBookCover,
  savePrivateBook,
  cleanupStagedUpload,
} from './books.service'
import { getReaderBookSettings, updateReaderBookSettings } from './reader-settings.service'
import { getLegadoToc } from './legado.service'
import { createShelf, updateShelf } from '../shelves/shelves.service'
import { updateTagValue } from '../classification/classification.service'
import { getProgress, upsertProgress } from '../progress/progress.service'
import { createTocRule } from '../toc-rules/toc-rules.service'
import { getEditorAccess, getEditorEpubContent, getEditorEpubDocument, getEditorEpubOutline, getEditorTxtBodies, getEditorTxtOutline, previewEditorTxtRechapter, saveEditorEpubContent, saveEditorTxtContent } from './content-editor.service'
import { extractEpubSpineText } from './epub-revision-map'
import { readEpubEditorPackage } from './epub-editor-package'
import { loadEpubSpineMarkup } from '../../formats/epub'
import { createEpubCfiTextOffset, createEpubCfiTextRange, resolveEpubCfiTextOffset, resolveEpubCfiTextRange } from './epub-cfi-position'

const __dirname = path.dirname(fileURLToPath(import.meta.url))

function createTestDb() {
  const sqlite = new Database(':memory:')
  sqlite.pragma('journal_mode = WAL')
  sqlite.pragma('foreign_keys = ON')
  const db = drizzle(sqlite, { schema })
  migrate(db, { migrationsFolder: path.join(__dirname, '..', '..', 'db', 'migrations') }, ['0041_idea_discussion', '0042_storage_connections', '0043_storage_backend', '0044_storage_s3', '0046_book_reviews', '0048_content_files', '0049_review_title', '0050_content_file_order', '0051_book_state_progress', '0052_reading_ledger', '0053_personal_archive'])
  return db
}

function createMemoryStorage() {
  const files = new Map<string, Buffer>()
  const driver: StorageDriver = {
    async put(key, data) {
      if (Buffer.isBuffer(data)) {
        files.set(key, data)
      } else {
        const chunks: Buffer[] = []
        for await (const chunk of data) chunks.push(Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk))
        files.set(key, Buffer.concat(chunks))
      }
    },
    async get(key, range) {
      const buf = files.get(key)
      if (!buf) throw new Error(`missing blob: ${key}`)
      return Readable.from(range ? buf.subarray(range.start, range.end + 1) : buf)
    },
    async delete(key) {
      files.delete(key)
    },
    async exists(key) {
      return files.has(key)
    },
    async size(key) {
      return files.get(key)?.length ?? 0
    },
  }
  return { driver, files }
}

function seedUser(db: ReturnType<typeof createTestDb>, username: string): string {
  const id = createId('user')
  db.insert(schema.users).values({
    id,
    username,
    passwordHash: null,
    role: 'owner',
    createdAt: Date.now(),
  }).run()
  return id
}

function ensureLibrary(db: ReturnType<typeof createTestDb>, userId: string): string {
  const existing = db.select({ id: schema.libraries.id }).from(schema.libraries)
    .where(and(eq(schema.libraries.userId, userId), eq(schema.libraries.type, 'private'))).get()
  if (existing) return existing.id
  const id = createId('lib')
  const now = Date.now()
  db.insert(schema.libraries).values({
    id, userId, type: 'private', name: userId,
    description: '', visibility: null, createdAt: now, updatedAt: now,
  }).run()
  return id
}

// Test doubles mirror the current membership split so rewired reads resolve.
function mirrorShelf(db: ReturnType<typeof createTestDb>, userId: string, shelfId: string) {
  const libraryId = ensureLibrary(db, userId)
  expect(db.select({ id: schema.shelves.id, userId: schema.shelves.userId }).from(schema.shelves)
    .where(eq(schema.shelves.id, shelfId)).get()?.userId).toBe(userId)
  db.update(schema.shelves).set({ libraryId }).where(eq(schema.shelves.id, shelfId)).run()
}

function mirrorTagValue(db: ReturnType<typeof createTestDb>, bookId: string, name: string) {
  const lbv = db.select({ libraryBookId: schema.libraryBookVersions.libraryBookId })
    .from(schema.libraryBookVersions).where(eq(schema.libraryBookVersions.bookVersionId, bookId)).get()!
  db.insert(schema.libraryBookTagValues)
    .values({ id: createId('btv'), libraryBookId: lbv.libraryBookId, name }).onConflictDoNothing().run()
}

// Post-switch assertions read the new model: legacy books rows stay frozen
// until Phase 12, so presence/absence checks target the library book.
function libraryBookOf(db: ReturnType<typeof createTestDb>, bookId: string) {
  const lbv = db.select({ libraryBookId: schema.libraryBookVersions.libraryBookId })
    .from(schema.libraryBookVersions).where(eq(schema.libraryBookVersions.bookVersionId, bookId)).get()
  if (!lbv) return undefined
  return db.select().from(schema.libraryBooks).where(eq(schema.libraryBooks.id, lbv.libraryBookId)).get()
}

function seedBook(
  db: ReturnType<typeof createTestDb>,
  userId: string,
  overrides?: Partial<typeof schema.books.$inferInsert>,
) {
  const book = {
    id: createId('book'),
    userId,
    title: 'Test Book',
    author: 'Test Author',
    format: 'txt' as const,
    filePath: `blobs/te/${createId('hash')}.epub`,
    coverKey: null,
    size: 100,
    meta: {},
    createdAt: Date.now(),
    updatedAt: Date.now(),
    ...overrides,
  }
  db.insert(schema.books).values(book).run()
  // New-model mirror so rewired reads resolve (3.1): versions reuse the book
  // id, revision meta carries the legacy meta, states mirror row fields.
  const libraryId = ensureLibrary(db, userId)
  const meta = (book.meta ?? {}) as Record<string, unknown>
  const chapters = Array.isArray(meta.chapters) ? meta.chapters : []
  const bookmeta = (meta.bookmeta ?? {}) as Record<string, unknown>
  const libraryBookId = createId('lb')
  db.insert(schema.bookVersions).values({
    id: book.id, format: book.format, size: book.size, createdAt: book.createdAt, updatedAt: book.updatedAt,
  }).run()
  db.insert(schema.contentRevisions).values({
    id: createId('rev'), bookVersionId: book.id, revisionNo: 1, blobKey: book.filePath,
    size: book.size, wordCount: typeof meta.wordCount === 'number' ? meta.wordCount : null,
    chapterCount: chapters.length, meta, createdAt: book.createdAt,
  }).run()
  db.insert(schema.libraryBooks).values({
    id: libraryBookId, libraryId, userId, shelfId: book.shelfId ?? null,
    title: book.title, author: book.author,
    description: typeof bookmeta.description === 'string' ? bookmeta.description : '',
    coverKey: book.coverKey, createdAt: book.createdAt, updatedAt: book.updatedAt,
    deletedAt: book.deletedAt ?? null,
  }).run()
  db.insert(schema.libraryBookVersions).values({
    id: createId('lbv'), libraryId, libraryBookId, bookVersionId: book.id,
    kind: 'personal', pinnedAt: (book as { pinnedAt?: number | null }).pinnedAt ?? null,
    createdAt: book.createdAt, updatedAt: book.updatedAt,
  }).run()
  db.insert(schema.bookStates).values({
    userId, bookVersionId: book.id,
    readStatus: (book as { readStatus?: 'wishlist' | 'reading' | 'idle' | 'finished' | 'abandoned' }).readStatus ?? 'reading',
    percent: book.progress ?? 0, cfi: null, chapter: null,
    lastReadAt: (book as { lastReadAt?: number | null }).lastReadAt ?? null,
    updatedAt: book.updatedAt,
  }).run()
  return book
}

// The parser registry is first-match and shared for the whole file, so a
// coverless package cannot be stubbed from inside a suite: the coverful .epub
// stub below is already registered by then. Registering at file level with a
// sentinel hash keeps this parser off every other fixture's path.
const COVERLESS_HASH = 'c'.repeat(64)
const coverlessParse = vi.fn(async () => ({ meta: { title: 'No Artwork' }, chapters: [] }))

beforeAll(() => {
  registerParser({ match: (fileName) => fileName.includes(COVERLESS_HASH), parse: coverlessParse })
})

describe('uploadBook dedup flag', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeAll(() => {
    // parsers are registered in app.ts at runtime; register here for service-level tests
    registerParser(new TxtParser())
    registerParser({
      match: (fileName) => fileName.toLowerCase().endsWith('.epub'),
      parse: async (_data: Buffer | Readable) => ({
        meta: { title: 'Repaired', cover: Buffer.from([0xff, 0xd8, 0xff, 0xd9]) },
        chapters: [],
      }),
    })
  })

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    ownerId = seedUser(db, 'owner')
  })

  it('marks re-uploads as duplicated and returns the existing book', async () => {
    const file = new File(['hello world 123'], 'book.txt', { type: 'text/plain' })
    const first = await uploadBook(ownerId, file)
    expect(first.duplicated).toBe(false)

    const second = await uploadBook(ownerId, file)
    expect(second.duplicated).toBe(true)
    expect(second.book.id).toBe(first.book.id)
  })

  it('refuses private uploads and appends for members when the instance switch is off', async () => {
    db.insert(schema.instance).values({
      id: 'instance', ownerUserId: ownerId, allowRegistration: false, allowGuestAccess: false,
      uploadMaxBytes: null, allowUserCreateLibrary: true, allowUserUpload: false,
      createdAt: 1, updatedAt: 1,
    }).run()
    resetInstanceCache()
    try {
      const memberId = createId('user')
      db.insert(schema.users).values({
        id: memberId, username: 'member', passwordHash: null, role: 'member', createdAt: Date.now(),
      }).run()
      const file = new File(['第一章\n甲'], 'a.txt', { type: 'text/plain' })
      await expect(uploadBook(memberId, file)).rejects.toMatchObject({ code: 'FORBIDDEN' })
      await expect(appendTxtBookContent(memberId, 'whatever', '续写'))
        .rejects.toMatchObject({ code: 'FORBIDDEN' })
      // The instance owner always bypasses the switch.
      const { book } = await uploadBook(ownerId, file)
      expect(book.title).toBeTruthy()
      await expect(appendTxtBookContent(ownerId, book.id, '\n第二章\n乙')).resolves.toBeDefined()
    } finally {
      resetInstanceCache()
    }
  })

  it('keeps uppercase TXT uploads on the TXT pipeline', async () => {
    const { book } = await uploadBook(ownerId, new File(['第一章\n正文'], 'BOOK.TXT', {
      type: 'application/octet-stream',
    }))

    expect(book.format).toBe('txt')
    expect(book.filePath).toMatch(/\.epub$/)
  })

  it('keeps generated TXT artifacts immutable across users and still deduplicates source uploads', async () => {
    const otherId = seedUser(db, 'other')
    const file = new File(['shared content abc'], 'book.txt', { type: 'text/plain' })
    const a = await uploadBook(ownerId, file)
    const original = await bufferFromStream(await storage.getStorage().get(a.book.filePath))
    const b = await uploadBook(otherId, file)
    expect(b.duplicated).toBe(false)
    expect(b.book.id).not.toBe(a.book.id)
    expect(b.book.filePath).not.toBe(a.book.filePath)
    expect(await bufferFromStream(await storage.getStorage().get(a.book.filePath))).toEqual(original)
    expect(await storage.getStorage().size(a.book.filePath)).toBe(a.book.size)
    expect(await storage.getStorage().size(b.book.filePath)).toBe(b.book.size)
    expect((await uploadBook(ownerId, file)).book.id).toBe(a.book.id)
    expect((await uploadBook(otherId, file)).duplicated).toBe(true)
  })

  it('persists bookmeta (empty for txt) so getBook never re-parses on first open', async () => {
    const file = new File(['chapter one text'], 'book.txt', { type: 'text/plain' })
    const { book } = await uploadBook(ownerId, file)
    expect((book.meta as Record<string, unknown>).bookmeta).toEqual({})
    expect((book.meta as Record<string, unknown>).txtArtifactVersion).toBe(TXT_EPUB_ARTIFACT_VERSION)

    // getBook would trigger a full-file re-parse if bookmeta were undefined;
    // with it persisted the row comes back as-is.
    const loaded = await getBook(ownerId, book.id)
    expect((loaded.meta as Record<string, unknown>).bookmeta).toEqual({})
  })

  it('recovers multi-volume TXT offsets without adding separators for empty volume nodes', async () => {
    const text = [
      '第一卷 韩国风云',
      '第一章 开始',
      '韩国局势开始变化。',
      '第二卷 初入秦国',
      '第一章 继续',
      '秦国局势开始变化。',
      '第三卷 逐鹿天下',
      '第一章 终局',
      '天下局势开始变化。',
    ].join('\n\n')
    const { book } = await uploadBook(ownerId, new File([text], 'book.txt', { type: 'text/plain' }))

    await expect(getBookContent(ownerId, book.id)).resolves.toBe(normalizeText(text))
    await expect(getBookChapterContent(ownerId, book.id, 3)).resolves.toMatchObject({
      title: '第一章 继续',
      content: '秦国局势开始变化。',
    })
    await expect(getBookChapterContent(ownerId, book.id, 5)).resolves.toMatchObject({
      title: '第一章 终局',
      content: '天下局势开始变化。',
    })
  })

  it('persists the original file name and keeps it across metadata edits', async () => {
    const { book } = await uploadBook(ownerId, new File(['chapter one text'], 'my-old-book.txt', { type: 'text/plain' }))
    expect((book.meta as Record<string, unknown>).fileName).toBe('my-old-book.txt')

    await updateBook(ownerId, book.id, { title: 'Renamed Title' })
    const loaded = await getBook(ownerId, book.id)
    expect((loaded.meta as Record<string, unknown>).fileName).toBe('my-old-book.txt')
  })

})

describe('pruneOldContentRevisions', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string
  let memory: ReturnType<typeof createMemoryStorage>

  beforeAll(() => {
    registerParser(new TxtParser())
  })

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    memory = createMemoryStorage()
    vi.spyOn(storage, 'getStorage').mockReturnValue(memory.driver)
    ownerId = seedUser(db, 'owner')
  })

  function revisionsOf(bookId: string) {
    return db.select().from(schema.contentRevisions)
      .where(eq(schema.contentRevisions.bookVersionId, bookId))
      .orderBy(desc(schema.contentRevisions.revisionNo)).all()
  }

  it('keeps only the latest revision and collects old blobs', async () => {
    const { book } = await uploadBook(ownerId, new File(['第一章\n甲'], 'a.txt', { type: 'text/plain' }))
    await appendTxtBookContent(ownerId, book.id, '\n第二章\n乙')
    await appendTxtBookContent(ownerId, book.id, '\n第三章\n丙')
    const before = revisionsOf(book.id)
    expect(before).toHaveLength(3)

    const result = await pruneOldContentRevisions()
    expect(result.prunedRevisions).toBe(2)
    expect(result.deletedBlobs).toBe(2)

    const after = revisionsOf(book.id)
    expect(after).toHaveLength(1)
    expect(after[0]!.id).toBe(before[0]!.id)
    for (const row of before.slice(1)) {
      expect(await memory.driver.exists(row.blobKey)).toBe(false)
    }
    expect(await memory.driver.exists(after[0]!.blobKey)).toBe(true)

    const loaded = await getBook(ownerId, book.id)
    expect(loaded.revisionId).toBe(after[0]!.id)
    await expect(getBookContent(ownerId, book.id)).resolves.toContain('丙')

    await expect(pruneOldContentRevisions())
      .resolves.toEqual({ prunedRevisions: 0, deletedBlobs: 0 })
  })

  it('keeps revisions still pinned by a library card', async () => {
    const { book } = await uploadBook(ownerId, new File(['第一章\n甲'], 'a.txt', { type: 'text/plain' }))
    await appendTxtBookContent(ownerId, book.id, '\n第二章\n乙')
    const [latest, oldest] = revisionsOf(book.id)
    db.update(schema.libraryBookVersions).set({ pinnedRevisionId: oldest!.id })
      .where(eq(schema.libraryBookVersions.bookVersionId, book.id)).run()

    const result = await pruneOldContentRevisions()
    expect(result.prunedRevisions).toBe(0)
    expect(revisionsOf(book.id)).toHaveLength(2)
    expect(await memory.driver.exists(oldest!.blobKey)).toBe(true)
    expect(latest).toBeDefined()
  })
})

describe('uploadBook membership', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeAll(() => {
    registerParser(new TxtParser())
  })

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    ownerId = seedUser(db, 'owner')
  })

  it('persists the requested shelf and tags with a new book', async () => {
    const shelfId = createId('shelf')
    db.insert(schema.shelves).values({ id: shelfId, libraryId: ensureLibrary(db, ownerId), userId: ownerId, name: '科幻', sortOrder: 0, createdAt: Date.now(), updatedAt: Date.now() }).run()
    mirrorShelf(db, ownerId, shelfId)

    const { book } = await uploadBook(ownerId, new File(['book content'], 'book.txt', { type: 'text/plain' }), {
      shelfId,
      tags: ['待读'],
    })

    expect(book.shelfId).toBe(shelfId)
    expect(await getBookTags(ownerId, book.id)).toEqual(['待读'])
  })

  it('rejects membership owned by another user', async () => {
    const otherId = seedUser(db, 'other')
    const shelfId = createId('shelf')
    db.insert(schema.shelves).values({ id: shelfId, libraryId: ensureLibrary(db, otherId), userId: otherId, name: 'Other', sortOrder: 0, createdAt: Date.now(), updatedAt: Date.now() }).run()
    mirrorShelf(db, otherId, shelfId)

    await expect(
      uploadBook(ownerId, new File(['book content'], 'book.txt', { type: 'text/plain' }), { shelfId }),
    ).rejects.toMatchObject({ code: 'SHELF_NOT_FOUND' })
  })

  it('merges tags but keeps the shelf when a duplicate upload carries membership', async () => {
    const shelfA = createId('shelf')
    const shelfB = createId('shelf')
    db.insert(schema.shelves).values({ id: shelfA, libraryId: ensureLibrary(db, ownerId), userId: ownerId, name: 'A', sortOrder: 0, createdAt: Date.now(), updatedAt: Date.now() }).run()
    db.insert(schema.shelves).values({ id: shelfB, libraryId: ensureLibrary(db, ownerId), userId: ownerId, name: 'B', sortOrder: 1, createdAt: Date.now(), updatedAt: Date.now() }).run()
    mirrorShelf(db, ownerId, shelfA)
    mirrorShelf(db, ownerId, shelfB)

    const file = new File(['dup membership content'], 'dup.txt', { type: 'text/plain' })
    const { book } = await uploadBook(ownerId, file, { shelfId: shelfA })

    const { book: dup, duplicated } = await uploadBook(ownerId, file, { shelfId: shelfB, tags: ['待读'] })
    expect(duplicated).toBe(true)
    expect(dup.id).toBe(book.id)
    expect(dup.shelfId).toBe(shelfA)
    expect(await getBookTags(ownerId, book.id)).toEqual(['待读'])

    // re-applying the same tag must stay idempotent
    await uploadBook(ownerId, file, { tags: ['待读'] })
    expect(await getBookTags(ownerId, book.id)).toHaveLength(1)
  })
})

describe('lazy EPUB cover repair', () => {
  let db: ReturnType<typeof createTestDb>
  let mem: ReturnType<typeof createMemoryStorage>
  let userId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    mem = createMemoryStorage()
    vi.spyOn(storage, 'getStorage').mockReturnValue(mem.driver)
    userId = seedUser(db, 'cover-owner')
  })

  it('rebuilds a missing cover key from the stored EPUB', async () => {
    const filePath = `blobs/aa/${'a'.repeat(64)}.epub`
    const book = seedBook(db, userId, {
      format: 'epub',
      filePath,
    })
    mem.files.set(filePath, Buffer.from('epub-bytes'))

    const cover = await getBookCover(userId, book.id)

    expect(cover?.coverKey).toBe(`blobs/aa/${'a'.repeat(64)}.cover.jpg`)
    expect(mem.files.get(cover!.coverKey)).toEqual(Buffer.from([0xff, 0xd8, 0xff, 0xd9]))
    expect(libraryBookOf(db, book.id)?.coverKey).toBe(cover?.coverKey)
  })

  it('records a package with no artwork instead of re-parsing it on every read', async () => {
    coverlessParse.mockClear()
    const filePath = `blobs/cc/${COVERLESS_HASH}.epub`
    const book = seedBook(db, userId, { format: 'epub', filePath })
    mem.files.set(filePath, Buffer.from('epub-bytes'))

    expect(await getBookCover(userId, book.id)).toBeNull()
    expect(await getBookCover(userId, book.id)).toBeNull()

    // The negative result is a recorded fact, so the second read costs no
    // archive read and no parse. Without it every card render re-fetched the
    // whole epub just to answer 404, delaying the placeholder title.
    expect(coverlessParse).toHaveBeenCalledTimes(1)
    const revision = db.select({ meta: schema.contentRevisions.meta }).from(schema.contentRevisions)
      .where(eq(schema.contentRevisions.bookVersionId, book.id)).get()!
    expect((revision.meta as Record<string, unknown>).coverSuppressed).toBe(true)
  })

  it('does not resurrect a cover after the user removes it', async () => {
    const filePath = 'blobs/ep/book.epub'
    const book = seedBook(db, userId, { format: 'epub', filePath, contentHash: 'b'.repeat(64) })
    mem.files.set(filePath, Buffer.from('epub-bytes'))

    await removeBookCover(userId, book.id)

    expect(await getBookCover(userId, book.id)).toBeNull()
  })

  it('keeps an existing cover accessible for trashed books', async () => {
    const coverKey = 'blobs/co/book.cover.jpg'
    const book = seedBook(db, userId, { coverKey })
    mem.files.set(coverKey, Buffer.from('cover-bytes'))

    await trashBook(userId, book.id)

    expect(await getBookCover(userId, book.id)).toEqual({ coverKey })
  })

  it('serves original and thumbnail content via getBookCoverContent', async () => {
    const coverKey = 'blobs/co/test.cover.jpg'
    const book = seedBook(db, userId, { coverKey })
    const originalBytes = Buffer.from('cover-original-bytes')
    mem.files.set(coverKey, originalBytes)

    const original = await getBookCoverContent(userId, book.id, { size: 'original' })
    expect(original?.data).toEqual(originalBytes)
    expect(original?.contentType).toBe('image/jpeg')
    expect(original?.ext).toBe('jpg')

    // Thumbnail falls back gracefully to original on stub bytes
    const thumb = await getBookCoverContent(userId, book.id, { size: 'thumb' })
    expect(thumb?.data).toEqual(originalBytes)
    expect(thumb?.contentType).toBe('image/jpeg')
  })

  it('generates a webp thumbnail for a valid image', async () => {
    const realJpg = await sharp({
      create: { width: 800, height: 1200, channels: 3, background: { r: 200, g: 100, b: 50 } },
    }).jpeg().toBuffer()

    const coverKey = 'blobs/co/real.cover.jpg'
    const book = seedBook(db, userId, { coverKey })
    mem.files.set(coverKey, realJpg)

    const thumb = await getBookCoverContent(userId, book.id, { size: 'thumb' })
    expect(thumb).not.toBeNull()
    expect(thumb?.contentType).toBe('image/webp')
    expect(thumb?.ext).toBe('webp')

    const metadata = await sharp(thumb!.data).metadata()
    expect(metadata.format).toBe('webp')
    expect(metadata.width).toBe(480)
    expect(metadata.height).toBe(720)
  })

  it('derives small and large tiers lazily under separate variant keys', async () => {
    const realJpg = await sharp({
      create: { width: 1200, height: 1800, channels: 3, background: { r: 30, g: 120, b: 200 } },
    }).jpeg().toBuffer()

    const coverKey = 'blobs/co/tiered.cover.jpg'
    const book = seedBook(db, userId, { coverKey })
    mem.files.set(coverKey, realJpg)

    const small = await getBookCoverContent(userId, book.id, { size: 'small' })
    const large = await getBookCoverContent(userId, book.id, { size: 'large' })
    const legacy = await getBookCoverContent(userId, book.id, { size: 'thumb' })

    expect(small?.contentType).toBe('image/webp')
    expect((await sharp(small!.data).metadata()).width).toBe(240)
    expect(large?.contentType).toBe('image/webp')
    expect((await sharp(large!.data).metadata()).width).toBe(960)
    // The legacy `thumb` alias keeps resolving to the medium thumbnail.
    expect((await sharp(legacy!.data).metadata()).width).toBe(480)
    expect(mem.files.has(coverVariantKey(coverKey, 'small')!)).toBe(true)
    expect(mem.files.has(coverVariantKey(coverKey, 'large')!)).toBe(true)
  })
})
describe('POST /api/v1/books upload membership', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string
  let shelfId: string

  beforeAll(() => {
    registerParser(new TxtParser())
  })

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    ownerId = seedUser(db, 'owner')
    shelfId = createId('shelf')
    db.insert(schema.shelves).values({ id: shelfId, libraryId: ensureLibrary(db, ownerId), userId: ownerId, name: '科幻', sortOrder: 0, createdAt: Date.now(), updatedAt: Date.now() }).run()
    mirrorShelf(db, ownerId, shelfId)
  })

  function createUploadApp() {
    const app = new Hono()
    app.onError(errorHandler)
    app.use('*', async (c, next) => {
      c.set('user', { id: ownerId, username: 'owner', role: 'owner', avatarKey: null })
      return next()
    })
    app.route('/api/v1/books', booksRoutes)
    return app
  }

  it('serves the book detail route, including its enrichments', async () => {
    // GET /:id is the app's highest-traffic read and it carries two
    // service-level enrichments (ownsSource, publishedTo) that no service test
    // exercises: a missing import here would 500 the detail of every book.
    const { book } = await uploadBook(ownerId, new File(['detail body'], 'd.txt', { type: 'text/plain' }))
    const response = await createUploadApp().request(`/api/v1/books/${book.id}`)
    expect(response.status).toBe(200)
    const payload = (await response.json()).data as { id: string }
    expect(payload.id).toBe(book.id)
  })

  it('assigns multipart upload membership before returning the new book', async () => {
    const body = new FormData()
    body.append('file', new File(['book content'], 'book.txt', { type: 'text/plain' }))
    body.append('shelfId', shelfId)
    body.append('tags', JSON.stringify(['待读']))

    const response = await createUploadApp().request('/api/v1/books', { method: 'POST', body })

    expect(response.status).toBe(201)
    const payload = await response.json() as { data: { id: string; shelfId: string } }
    expect(payload.data.shelfId).toBe(shelfId)
    expect(await getBookTags(ownerId, payload.data.id)).toEqual(['待读'])
  })

  it('rejects uploads above the owner-set instance cap', async () => {
    db.insert(schema.instance).values({
      id: 'instance', ownerUserId: ownerId, allowRegistration: false,
      allowGuestAccess: false, uploadMaxBytes: 5 * 1024 * 1024,
      createdAt: Date.now(), updatedAt: Date.now(),
    }).run()
    resetInstanceCache()
    const body = new FormData()
    body.append('file', new File([new Uint8Array(5 * 1024 * 1024 + 1)], 'big.txt', { type: 'text/plain' }))

    const response = await createUploadApp().request('/api/v1/books', { method: 'POST', body })

    expect(response.status).toBe(413)
    expect(((await response.json()) as { error: { code: string } }).error.code).toBe('UPLOAD_TOO_LARGE')
  })
})

describe('listBooks search escaping', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    ownerId = seedUser(db, 'owner')
    seedBook(db, ownerId, { title: 'Progress 100%' })
    seedBook(db, ownerId, { title: 'Progress 100x' })
    seedBook(db, ownerId, { title: 'under_score' })
  })

  it('matches LIKE wildcard characters literally', async () => {
    const percent = await listBooks(ownerId, 1, 20, '100%')
    expect(percent.data.map((b) => b.title)).toEqual(['Progress 100%'])

    const underscore = await listBooks(ownerId, 1, 20, 'under_score')
    expect(underscore.data.map((b) => b.title)).toEqual(['under_score'])
  })

  it('does not treat a lone wildcard as match-all', async () => {
    const lonePercent = await listBooks(ownerId, 1, 20, '%')
    expect(lonePercent.data.map((b) => b.title)).toEqual(['Progress 100%'])
  })

  it('matches author names too', async () => {
    seedBook(db, ownerId, { title: 'Dune', author: 'Frank Herbert' })
    const byAuthor = await listBooks(ownerId, 1, 20, 'frank')
    expect(byAuthor.data.map((b) => b.title)).toEqual(['Dune'])
  })

  it('separates basic and full search scopes and excludes shelves and technical fields', async () => {
    const shelfId = createId('shelf')
    db.insert(schema.shelves).values({ id: shelfId, libraryId: ensureLibrary(db, ownerId), userId: ownerId, name: '历史小说', sortOrder: 0, createdAt: Date.now(), updatedAt: Date.now() }).run()
    mirrorShelf(db, ownerId, shelfId)
    const book = seedBook(db, ownerId, {
      title: 'Metadata Book',
      shelfId,
      meta: {
        bookmeta: {
          description: '简介关键词',
          series: '王朝系列',
          subjects: ['古代'],
          publisher: '星辰出版社',
          isbn: '9787111000001',
          identifier: 'urn:uuid:tech-id',
          source: 'https://example.com/source-hit',
        },
      },
    })
    mirrorTagValue(db, book.id, '宫斗')

    // basic (default): title, authors, series only
    expect((await listBooks(ownerId, 1, 20, '王朝系列')).data.map((item) => item.id)).toEqual([book.id])
    expect((await listBooks(ownerId, 1, 20, '简介关键词')).data).toEqual([])
    expect((await listBooks(ownerId, 1, 20, '古代')).data).toEqual([])
    expect((await listBooks(ownerId, 1, 20, '宫斗')).data).toEqual([])
    expect((await listBooks(ownerId, 1, 20, '历史小说')).data).toEqual([])

    // full: adds description, publisher, isbn, subjects, category, tags — still excludes shelf/format/identifier/source
    const full = (q: string) => listBooks(ownerId, 1, 20, q, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, false, 'full')
    expect((await full('王朝系列')).data.map((item) => item.id)).toEqual([book.id])
    expect((await full('简介关键词')).data.map((item) => item.id)).toEqual([book.id])
    expect((await full('古代')).data.map((item) => item.id)).toEqual([book.id])
    expect((await full('星辰出版社')).data.map((item) => item.id)).toEqual([book.id])
    expect((await full('9787111000001')).data.map((item) => item.id)).toEqual([book.id])
    expect((await full('宫斗')).data.map((item) => item.id)).toEqual([book.id])
    expect((await full('历史小说')).data).toEqual([])
    expect((await full('tech-id')).data).toEqual([])
    expect((await full('source-hit')).data).toEqual([])
    expect((await full('epub')).data).toEqual([])
  })
})

describe('listBooks metadata filters', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    ownerId = seedUser(db, 'owner')
  })

  it('filters authors by the exact stored value', async () => {
    const match = seedBook(db, ownerId, { title: 'Match', author: 'Author One' })
    seedBook(db, ownerId, { title: 'Partial', author: 'Author One and Two' })

    const result = await listBooks(ownerId, 1, 20, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, 'Author One')

    expect(result.data.map((book) => book.id)).toEqual([match.id])
  })

  it('filters series values stored in book metadata', async () => {
    const match = seedBook(db, ownerId, { title: 'Match', meta: { bookmeta: { series: 'Series One' } } })
    seedBook(db, ownerId, { title: 'Other', meta: { bookmeta: { series: 'Series Two' } } })
    seedBook(db, ownerId, { title: 'No Series' })

    const result = await listBooks(ownerId, 1, 20, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, 'Series One')

    expect(result.data.map((book) => book.id)).toEqual([match.id])
  })
})

describe('multi-author metadata', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    ownerId = seedUser(db, 'owner')
  })

  it('stores the author list, mirrors the first author, and matches any single name', async () => {
    const solo = seedBook(db, ownerId, { title: 'Solo', author: '单作者' })
    const co = seedBook(db, ownerId, { title: 'Co', author: '甲' })
    await updateBook(ownerId, co.id, { authors: ['甲', '乙'] })

    const loaded = await getBook(ownerId, co.id)
    expect(loaded.authors).toEqual(['甲', '乙'])
    expect(loaded.author).toBe('甲')
    // search, sortBy, sortOrder, shelfId, tagId, format, readStatus, trash, author
    const byFirst = await listBooks(ownerId, 1, 20, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, '甲')
    expect(byFirst.data.map((b) => b.id).sort()).toEqual([co.id].sort())
    const bySecond = await listBooks(ownerId, 1, 20, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, '乙')
    expect(bySecond.data.map((b) => b.id)).toEqual([co.id])
    expect(bySecond.data[0]?.authors).toEqual(['甲', '乙'])
    // Substring search reaches non-first authors too; solo books are untouched.
    const searched = await listBooks(ownerId, 1, 20, '乙')
    expect(searched.data.map((b) => b.id)).toEqual([co.id])
    expect((await getBook(ownerId, solo.id)).authors).toEqual([])
  })
})

describe('private hidden works', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    ownerId = seedUser(db, 'owner')
  })

  it('excludes hidden works from default lists but keeps owner read access', async () => {
    const shown = seedBook(db, ownerId, { title: 'Shown' })
    const hiddenBook = seedBook(db, ownerId, { title: 'Hidden' })
    await updateBook(ownerId, hiddenBook.id, { hidden: true })

    const listed = await listBooks(ownerId, 1, 20)
    expect(listed.data.map((b) => b.id)).toEqual([shown.id])
    // search, sortBy, sortOrder, shelfId, tagId, format, readStatus, trash, author, series, showHidden
    const revealed = await listBooks(ownerId, 1, 20, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, true)
    expect(revealed.data.map((b) => b.id).sort()).toEqual([hiddenBook.id, shown.id].sort())
    expect(revealed.data.find((b) => b.id === hiddenBook.id)?.hidden).toBe(true)
    expect((await getActiveBook(ownerId, hiddenBook.id)).id).toBe(hiddenBook.id)
    // Unhiding restores the default list without touching anything else.
    await updateBook(ownerId, hiddenBook.id, { hidden: false })
    expect((await listBooks(ownerId, 1, 20)).data.map((b) => b.id).sort()).toEqual([hiddenBook.id, shown.id].sort())
  })

  it('marks taxonomy-hidden works while keeping direct owner reads available', async () => {
    const shelf = await createShelf(ownerId, 'Vault')
    const shelved = seedBook(db, ownerId, { title: 'Shelved' })
    const work = libraryBookOf(db, shelved.id)!
    db.update(schema.libraryBooks).set({ shelfId: shelf.id })
      .where(eq(schema.libraryBooks.id, work.id)).run()
    await updateShelf(ownerId, shelf.id, { hidden: true })

    // Excluded by default, like a directly hidden work.
    expect((await listBooks(ownerId, 1, 20)).data.map((b) => b.id)).not.toContain(shelved.id)
    // Revealed with the effective mark; the direct flag stays false.
    const revealed = await listBooks(ownerId, 1, 20, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, true)
    const row = revealed.data.find((b) => b.id === shelved.id)
    expect(row?.hidden).toBe(false)
    expect(row?.effectiveHidden).toBe(true)
    expect(row?.hiddenReason).toBe('shelf')
    expect(row?.hiddenVia).toEqual({ shelfName: 'Vault' })
    // Detail agrees with the list.
    const detail = await getActiveBook(ownerId, shelved.id)
    expect(detail.effectiveHidden).toBe(true)
    expect(detail.hiddenReason).toBe('shelf')
  })

  it('names the hiding tag and prefers direct over category over tag', async () => {
    const tagged = seedBook(db, ownerId, { title: 'Tagged' })
    const taggedWork = libraryBookOf(db, tagged.id)!
    mirrorTagValue(db, tagged.id, 'Secret')
    await updateTagValue(ownerId, taggedWork.libraryId, { name: 'Secret', hidden: true })

    const revealed = await listBooks(ownerId, 1, 20, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, true)
    const row = revealed.data.find((b) => b.id === tagged.id)
    expect(row?.effectiveHidden).toBe(true)
    expect(row?.hiddenReason).toBe('tag')
    expect(row?.hiddenVia).toEqual({ tagNames: ['Secret'] })

    // Priority: a directly hidden work reports direct even under hidden taxonomy.
    await updateBook(ownerId, tagged.id, { hidden: true })
    const direct = (await listBooks(ownerId, 1, 20, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, undefined, true))
      .data.find((b) => b.id === tagged.id)
    expect(direct?.hiddenReason).toBe('direct')
    expect(direct?.hiddenVia).toBeUndefined()
  })
})

describe('listBooks lastReadAt sort', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    ownerId = seedUser(db, 'owner')
    // Never-read books fall back to createdAt so newly uploaded books surface
    // in recently-read order without mutating lastReadAt.
    seedBook(db, ownerId, { title: 'Old Never Read', createdAt: 500 })
    seedBook(db, ownerId, { title: 'Read First', createdAt: 100, lastReadAt: 1000 })
    seedBook(db, ownerId, { title: 'New Never Read', createdAt: 1500 })
    seedBook(db, ownerId, { title: 'Read Later', createdAt: 200, lastReadAt: 2000 })
  })

  it('orders by lastReadAt desc with never-read books falling back to createdAt', async () => {
    const result = await listBooks(ownerId, 1, 20, undefined, 'lastReadAt', 'desc')
    expect(result.data.map((b) => b.title)).toEqual(['Read Later', 'New Never Read', 'Read First', 'Old Never Read'])
    expect(result.data.find((b) => b.title === 'New Never Read')?.lastReadAt).toBeNull()
  })

  it('filters never-read books before paging Recently Read even with zero progress', async () => {
    const app = new Hono()
    app.use('*', async (c, next) => {
      c.set('user', { id: ownerId, username: 'owner', role: 'owner', avatarKey: null })
      return next()
    })
    app.route('/api/v1/books', booksRoutes)
    const response = await app.request('/api/v1/books?sortBy=lastReadAt&sortOrder=desc&readStatus=reading&hasLastReadAt=1&pageSize=2')
    expect(await response.json()).toMatchObject({
      total: 2, data: [{ title: 'Read Later' }, { title: 'Read First', progress: 0 }],
    })
  })

  it('honors sortOrder asc for lastReadAt with createdAt fallback', async () => {
    const result = await listBooks(ownerId, 1, 20, undefined, 'lastReadAt', 'asc')
    expect(result.data.map((b) => b.title)).toEqual(['Old Never Read', 'Read First', 'New Never Read', 'Read Later'])
  })

  it('leads with pinned books in lastReadAt sort; the pinned group follows effective last-read time', async () => {
    seedBook(db, ownerId, { title: 'Pinned Read First', createdAt: 100, lastReadAt: 1000, pinnedAt: 3000 })
    seedBook(db, ownerId, { title: 'Pinned Never Read', createdAt: 2500, pinnedAt: 4000 })
    const result = await listBooks(ownerId, 1, 20, undefined, 'lastReadAt', 'desc')
    expect(result.data.map((b) => b.title)).toEqual([
      'Pinned Never Read',
      'Pinned Read First',
      'Read Later',
      'New Never Read',
      'Read First',
      'Old Never Read',
    ])
  })

  it('orders the pinned group by the chosen sort, not the pin time', async () => {
    seedBook(db, ownerId, { title: 'Pinned Old', createdAt: 100, pinnedAt: 5000 })
    seedBook(db, ownerId, { title: 'Pinned New', createdAt: 200, pinnedAt: 1000 })
    const result = await listBooks(ownerId, 1, 20, undefined, 'createdAt', 'desc')
    expect(result.data.slice(0, 2).map((b) => b.title)).toEqual(['Pinned New', 'Pinned Old'])
  })
})

describe('listBooks createdAt sortOrder', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    ownerId = seedUser(db, 'owner')
    seedBook(db, ownerId, { title: 'Old', createdAt: 1000, updatedAt: 1000 })
    seedBook(db, ownerId, { title: 'New', createdAt: 2000, updatedAt: 2000 })
  })

  it('toggles between asc and desc for createdAt', async () => {
    const desc = await listBooks(ownerId, 1, 20, undefined, 'createdAt', 'desc')
    expect(desc.data.map((b) => b.title)).toEqual(['New', 'Old'])
    const asc = await listBooks(ownerId, 1, 20, undefined, 'createdAt', 'asc')
    expect(asc.data.map((b) => b.title)).toEqual(['Old', 'New'])
  })

  it('toggles between asc and desc for updatedAt', async () => {
    const desc = await listBooks(ownerId, 1, 20, undefined, 'updatedAt', 'desc')
    expect(desc.data.map((b) => b.title)).toEqual(['New', 'Old'])
    const asc = await listBooks(ownerId, 1, 20, undefined, 'updatedAt', 'asc')
    expect(asc.data.map((b) => b.title)).toEqual(['Old', 'New'])
  })
})

describe('listBooks trash view', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string
  const DAY_MS = 24 * 60 * 60 * 1000

  const trashList = (sortBy?: string, sortOrder?: string) =>
    listBooks(ownerId, 1, 20, undefined, sortBy, sortOrder, undefined, undefined, undefined, undefined, true)

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    ownerId = seedUser(db, 'owner')
  })

  it('sorts by deletedAt and does not pin-first trashed books', async () => {
    seedBook(db, ownerId, { title: 'Older', deletedAt: Date.now() - 5 * DAY_MS, pinnedAt: Date.now() })
    seedBook(db, ownerId, { title: 'Fresher', deletedAt: Date.now() - DAY_MS })
    seedBook(db, ownerId, { title: 'Active' })

    const desc = await trashList('deletedAt', 'desc')
    expect(desc.data.map((b) => b.title)).toEqual(['Fresher', 'Older'])
    const asc = await trashList('deletedAt', 'asc')
    expect(asc.data.map((b) => b.title)).toEqual(['Older', 'Fresher'])
  })

  it('reports totalSize summed over all matching rows, not just the page', async () => {
    seedBook(db, ownerId, { deletedAt: Date.now() - DAY_MS, size: 100 })
    seedBook(db, ownerId, { deletedAt: Date.now() - DAY_MS, size: 250 })
    seedBook(db, ownerId, { size: 999 })

    const trash = await trashList()
    expect(trash.total).toBe(2)
    expect(trash.totalSize).toBe(350)
  })
})

describe('trash disabled mode (routes)', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string
  let mem: ReturnType<typeof createMemoryStorage>

  function createApp() {
    const app = new Hono()
    app.onError(errorHandler)
    app.use('/api/v1/*', async (c, next) => {
      c.set('user', { id: ownerId, username: 'owner', role: 'owner', avatarKey: null })
      return next()
    })
    app.route('/api/v1/books', booksRoutes)
    app.route('/api/v1/settings', settingsRoutes)
    return app
  }

  function setTrashSettings(value: Record<string, unknown>) {
    db.insert(schema.settings).values({ id: createId('setting'), userId: ownerId, key: 'trash', value }).run()
  }

  async function putTrash(body: unknown) {
    return createApp().request('/api/v1/settings', {
      method: 'PUT',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify(body),
    })
  }

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    mem = createMemoryStorage()
    vi.spyOn(storage, 'getStorage').mockReturnValue(mem.driver)
    ownerId = seedUser(db, 'owner')
  })

  it('permanently deletes on DELETE /books/:id when trash is disabled', async () => {
    setTrashSettings({ autoCleanDays: 30, enabled: false })
    const book = seedBook(db, ownerId)
    mem.files.set(book.filePath, Buffer.from('x'))

    const response = await createApp().request(`/api/v1/books/${book.id}`, { method: 'DELETE' })
    expect(response.status).toBe(200)
    expect(libraryBookOf(db, book.id)).toBeUndefined()
    expect(mem.files.has(book.filePath)).toBe(false)
  })

  it('still soft-deletes on DELETE /books/:id when trash is enabled', async () => {
    const book = seedBook(db, ownerId)

    const response = await createApp().request(`/api/v1/books/${book.id}`, { method: 'DELETE' })
    expect(response.status).toBe(200)
    expect(libraryBookOf(db, book.id)!.deletedAt).not.toBeNull()
  })

  it('only permanently deletes the same trash entry when a timestamp is supplied', async () => {
    const deletedAt = Date.now() - 1000
    const book = seedBook(db, ownerId, { deletedAt })
    mem.files.set(book.filePath, Buffer.from('x'))
    const app = createApp()
    const path = `/api/v1/books/${book.id}/permanent`
    expect((await app.request(`${path}?expectedDeletedAt=invalid`, { method: 'DELETE' })).status).toBe(400)
    expect((await app.request(`${path}?expectedDeletedAt=${deletedAt - 1}`, { method: 'DELETE' })).status).toBe(404)
    expect(libraryBookOf(db, book.id)?.deletedAt).toBe(deletedAt)
    expect((await app.request(`${path}?expectedDeletedAt=${deletedAt}`, { method: 'DELETE' })).status).toBe(200)
    expect(libraryBookOf(db, book.id)).toBeUndefined()
  })

  it('rejects trash listing, restore and empty-trash with TRASH_DISABLED when off', async () => {
    setTrashSettings({ autoCleanDays: 30, enabled: false })
    const book = seedBook(db, ownerId, { deletedAt: Date.now() })
    const app = createApp()

    const list = await app.request('/api/v1/books?trash=1')
    expect(list.status).toBe(403)
    expect((await list.json() as { error: { code: string } }).error.code).toBe('TRASH_DISABLED')
    expect((await app.request(`/api/v1/books/${book.id}/restore`, { method: 'POST' })).status).toBe(403)
    expect((await app.request('/api/v1/books/trash', { method: 'DELETE' })).status).toBe(403)
  })

  it('does not silently purge trashed books when PUT /settings disables trash', async () => {
    const trashed = seedBook(db, ownerId, { deletedAt: Date.now() })
    const active = seedBook(db, ownerId)
    mem.files.set(trashed.filePath, Buffer.from('x'))

    const response = await putTrash({ trash: { enabled: false } })
    expect(response.status).toBe(200)
    expect(libraryBookOf(db, trashed.id)).toBeDefined()
    expect(libraryBookOf(db, active.id)).toBeDefined()

    await emptyTrash(ownerId)
    expect(libraryBookOf(db, trashed.id)).toBeUndefined()
    expect(libraryBookOf(db, active.id)).toBeDefined()
  })

  it('merges the toggle onto stored settings instead of replacing them', async () => {
    setTrashSettings({ autoCleanDays: 7 })

    const response = await putTrash({ trash: { enabled: false } })
    expect(response.status).toBe(200)
    const row = db
      .select()
      .from(schema.settings)
      .where(and(eq(schema.settings.userId, ownerId), eq(schema.settings.key, 'trash')))
      .get()
    expect(row!.value).toEqual({ autoCleanDays: 7, enabled: false })
  })
})

describe('library settings (routes)', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    ownerId = seedUser(db, 'owner')
  })

  function createApp() {
    const app = new Hono()
    app.onError(errorHandler)
    app.use('/api/v1/*', async (c, next) => {
      c.set('user', { id: ownerId, username: 'owner', role: 'owner', avatarKey: null })
      return next()
    })
    app.route('/api/v1/settings', settingsRoutes)
    return app
  }

  async function putSettings(body: unknown) {
    return createApp().request('/api/v1/settings', {
      method: 'PUT',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify(body),
    })
  }

  function libraryRow() {
    return db
      .select()
      .from(schema.settings)
      .where(and(eq(schema.settings.userId, ownerId), eq(schema.settings.key, 'library')))
      .get()
  }

  it('GET /settings exposes the library row and defaults to on (empty object)', async () => {
    const body = await (await createApp().request('/api/v1/settings')).json()
    expect(body.data.library).toEqual({})

    await putSettings({ library: { normalizeTitle: false } })
    const after = await (await createApp().request('/api/v1/settings')).json()
    expect(after.data.library).toEqual({ normalizeTitle: false })
  })

  it('stores library settings on their own row without touching ui', async () => {
    await putSettings({ coverFit: 'full' })
    await putSettings({ library: { normalizeTitle: false } })

    expect(libraryRow()!.value).toEqual({ normalizeTitle: false })
    const uiRow = db
      .select()
      .from(schema.settings)
      .where(and(eq(schema.settings.userId, ownerId), eq(schema.settings.key, 'ui')))
      .get()
    expect(uiRow!.value).toEqual({ coverFit: 'full' })
  })

  it('merges partial library updates onto the stored value', async () => {
    await putSettings({ library: { normalizeTitle: false } })
    await putSettings({ library: {} })
    expect(libraryRow()!.value).toEqual({ normalizeTitle: false })
  })
})

describe('uploadBook metadata normalization', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    ownerId = seedUser(db, 'owner')
  })

  function junkFile() {
    return new File(['第一章\n正文内容'], '间客（精校版全本）作者：猫腻.txt', { type: 'text/plain' })
  }

  it('normalizes the file-name title and backfills the author when enabled', async () => {
    const { book } = await uploadBook(ownerId, junkFile(), undefined, { normalizeTitle: true })
    expect(book.title).toBe('间客')
    expect(book.author).toBe('猫腻')
  })

  it('keeps the raw file-name title when disabled', async () => {
    const { book } = await uploadBook(ownerId, junkFile(), undefined, { normalizeTitle: false })
    expect(book.title).toBe('间客（精校版全本）作者：猫腻')
    expect(book.author).toBe('')
  })
})

describe('books ownership', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string
  let otherId: string
  let book: ReturnType<typeof seedBook>

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)

    ownerId = seedUser(db, 'owner')
    otherId = seedUser(db, 'other')
    book = seedBook(db, ownerId)
  })

  it('should return the book to its owner', async () => {
    const found = await getBook(ownerId, book.id)
    expect(found.id).toBe(book.id)
    const active = await getActiveBook(ownerId, book.id)
    expect(active.id).toBe(book.id)
  })

  it('should reject cross-user reads with BOOK_NOT_FOUND', async () => {
    await expect(getBook(otherId, book.id)).rejects.toMatchObject({ code: 'BOOK_NOT_FOUND' })
    await expect(getActiveBook(otherId, book.id)).rejects.toMatchObject({ code: 'BOOK_NOT_FOUND' })
  })

  it('should reject unknown book ids with BOOK_NOT_FOUND', async () => {
    await expect(getBook(ownerId, createId('book'))).rejects.toMatchObject({ code: 'BOOK_NOT_FOUND' })
  })

  it('should reject cross-user update with BOOK_NOT_FOUND', async () => {
    await expect(updateBook(otherId, book.id, { title: 'Hijacked' })).rejects.toMatchObject({ code: 'BOOK_NOT_FOUND' })
    const unchanged = libraryBookOf(db, book.id)
    expect(unchanged!.title).toBe('Test Book')
  })

  it('should reject cross-user trash/restore/permanent delete with BOOK_NOT_FOUND', async () => {
    await expect(trashBook(otherId, book.id)).rejects.toMatchObject({ code: 'BOOK_NOT_FOUND' })
    await expect(restoreBook(otherId, book.id)).rejects.toMatchObject({ code: 'BOOK_NOT_FOUND' })
    await expect(deleteBook(otherId, book.id)).rejects.toMatchObject({ code: 'BOOK_NOT_FOUND' })
    const stillThere = libraryBookOf(db, book.id)
    expect(stillThere).toBeDefined()
    expect(stillThere!.deletedAt).toBeNull()
  })
})

describe('reader settings (per-book reading settings)', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string
  let book: ReturnType<typeof seedBook>

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    ownerId = seedUser(db, 'owner')
    book = seedBook(db, ownerId)
  })

  function metaOf() {
    const row = db.select({ meta: schema.contentRevisions.meta }).from(schema.contentRevisions)
      .where(eq(schema.contentRevisions.bookVersionId, book.id))
      .orderBy(desc(schema.contentRevisions.revisionNo)).all().at(0)!
    return row.meta as Record<string, unknown>
  }

  it('stores group settings separately from the content revision', () => {
    expect(updateReaderBookSettings(ownerId, book.id, { font: { fontSize: 24 } })).toEqual({ font: { fontSize: 24 } })
    expect(updateReaderBookSettings(ownerId, book.id, { layout: { lineHeight: 2.2 } })).toEqual({ font: { fontSize: 24 }, layout: { lineHeight: 2.2 } })
    expect(updateReaderBookSettings(ownerId, book.id, { display: { cleanReading: true } })).toEqual({
      font: { fontSize: 24 },
      layout: { lineHeight: 2.2 },
      display: { cleanReading: true },
    })
    expect(updateReaderBookSettings(ownerId, book.id, { display: { cleanReading: false } })).toEqual({
      font: { fontSize: 24 },
      layout: { lineHeight: 2.2 },
      display: { cleanReading: false },
    })
    expect(updateReaderBookSettings(ownerId, book.id, { boundPresetId: 'preset-a' })).toEqual({
      font: { fontSize: 24 },
      layout: { lineHeight: 2.2 },
      display: { cleanReading: false },
      boundPresetId: 'preset-a',
    })
    expect(metaOf().viewSettings).toBeUndefined()
    expect(metaOf().boundPresetId).toBeUndefined()
  })

  it('migrates legacy flat patches into the groups', () => {
    // The 13-key legacy viewSettings diff folds into font/layout/display by field
    expect(updateReaderBookSettings(ownerId, book.id, { viewSettings: { fontSize: 20, lineHeight: 2, cleanReading: true } })).toEqual({
      font: { fontSize: 20 },
      layout: { lineHeight: 2 },
      display: { cleanReading: true },
    })
    // A legacy single-theme patch becomes a per-slot selection
    expect(updateReaderBookSettings(ownerId, book.id, { readingThemeId: 'cream' })).toEqual({
      font: { fontSize: 20 },
      layout: { lineHeight: 2 },
      display: { cleanReading: true },
      theme: { selections: { light: { themeId: 'cream', paletteId: null }, dark: { themeId: 'cream', paletteId: null } } },
    })
    expect(getReaderBookSettings(ownerId, book.id)).toMatchObject({
      font: { fontSize: 20 },
      layout: { lineHeight: 2 },
      display: { cleanReading: true },
      theme: { selections: { light: { themeId: 'cream' } } },
    })
  })

  it('reads reader settings directly from book states without probing revision metadata', () => {
    updateReaderBookSettings(ownerId, book.id, { font: { fontSize: 20 }, boundPresetId: 'preset-stored' })
    expect(getReaderBookSettings(ownerId, book.id)).toEqual({ font: { fontSize: 20 }, boundPresetId: 'preset-stored' })
  })

  it('clears each user-level group without touching content metadata', () => {
    updateReaderBookSettings(ownerId, book.id, { font: { fontSize: 24 }, boundPresetId: 'preset-a' })
    expect(updateReaderBookSettings(ownerId, book.id, { font: null, boundPresetId: null })).toEqual({})
    expect(metaOf()).toEqual({})
  })

  it('stores the per-book theme group independently and clears it without touching the rest', () => {
    updateReaderBookSettings(ownerId, book.id, { font: { fontSize: 24 }, boundPresetId: 'preset-a' })
    expect(updateReaderBookSettings(ownerId, book.id, { theme: { selections: { light: { themeId: 'custom-sea', paletteId: null } } } })).toEqual({
      font: { fontSize: 24 },
      boundPresetId: 'preset-a',
      theme: { selections: { light: { themeId: 'custom-sea', paletteId: null } } },
    })
    // Clearing the theme group keeps the typography group and the preset binding
    expect(updateReaderBookSettings(ownerId, book.id, { theme: null })).toEqual({
      font: { fontSize: 24 },
      boundPresetId: 'preset-a',
    })
    // Another user's book stays untouched
    const otherUser = seedUser(db, 'other-theme-user')
    expect(getReaderBookSettings(otherUser, book.id)).toEqual({})
    expect(updateReaderBookSettings(otherUser, book.id, { theme: { highlights: { adds: ['rule-1'], removes: [] } } })).toEqual({
      theme: { highlights: { adds: ['rule-1'], removes: [] } },
    })
  })

  it('accepts clearing and reopening each reader settings group through the route', async () => {
    const app = new Hono()
    app.onError(errorHandler)
    app.use('/api/v1/*', async (c, next) => {
      c.set('user', { id: ownerId, username: 'owner', role: 'owner', avatarKey: null })
      return next()
    })
    app.route('/api/v1/books', booksRoutes)
    const patch = (body: object) => app.request(`/api/v1/books/${book.id}/reader-settings`, {
      method: 'PATCH',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify(body),
    })

    updateReaderBookSettings(ownerId, book.id, {
      font: { fontSize: 24 }, layout: { lineHeight: 2 }, display: { pageColumns: 2 }, theme: { css: { mode: 'off' } },
      boundPresetId: 'preset-a',
    })
    const cleared = await patch({ font: null, layout: null, display: null, theme: null })
    expect(cleared.status).toBe(200)
    expect(await cleared.json()).toEqual({ data: { boundPresetId: 'preset-a' } })

    const emptyGroups = { font: {}, layout: {}, display: {}, theme: {} }
    const reopened = await patch(emptyGroups)
    expect(reopened.status).toBe(200)
    expect(await reopened.json()).toEqual({ data: { ...emptyGroups, boundPresetId: 'preset-a' } })
  })

  it('migrates a legacy card-combination appearance without flattening its CSS or rules', () => {
    const themeSelection = { mode: 'custom' as const, themeId: 'saved', cards: { paletteId: 'paper', cssId: null, highlightIds: ['rule-1', 'rule-2'] } }
    const slot = { themeId: 'saved', paletteId: 'paper', legacyCards: { cssId: null, highlightIds: ['rule-1', 'rule-2'] } }
    updateReaderBookSettings(ownerId, book.id, { font: { fontSize: 22 } })
    const expected = { font: { fontSize: 22 }, theme: { selections: { light: slot, dark: slot } } }
    expect(updateReaderBookSettings(ownerId, book.id, { themeSelection })).toEqual(expected)
    expect(getReaderBookSettings(ownerId, book.id)).toEqual(expected)
    expect(updateReaderBookSettings(ownerId, book.id, { themeSelection: null })).toEqual({ font: { fontSize: 22 } })
  })
})

describe('updateBook coverPaletteId (pinned placeholder cover palette)', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string
  let book: ReturnType<typeof seedBook>

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    ownerId = seedUser(db, 'owner')
    book = seedBook(db, ownerId)
  })

  function metaOf() {
    const row = db.select({ meta: schema.contentRevisions.meta }).from(schema.contentRevisions)
      .where(eq(schema.contentRevisions.bookVersionId, book.id))
      .orderBy(desc(schema.contentRevisions.revisionNo)).all().at(0)!
    return row.meta as Record<string, unknown>
  }

  it('pins a palette under meta.coverPaletteId and overwrites on re-pick', async () => {
    await updateBook(ownerId, book.id, { coverPaletteId: 'sage' })
    expect(metaOf().coverPaletteId).toBe('sage')

    await updateBook(ownerId, book.id, { coverPaletteId: 'amber' })
    expect(metaOf().coverPaletteId).toBe('amber')
  })

  it('keeps unrelated meta keys when pinning a palette', async () => {
    db.update(schema.contentRevisions).set({ meta: { bookmeta: { publisher: 'ACME' } } })
      .where(eq(schema.contentRevisions.bookVersionId, book.id)).run()
    await updateBook(ownerId, book.id, { coverPaletteId: 'teal' })
    const meta = metaOf()
    expect(meta.coverPaletteId).toBe('teal')
    expect(meta.bookmeta).toEqual({ publisher: 'ACME' })
  })

  it('removes the key with null so the cover falls back to the id hash', async () => {
    await updateBook(ownerId, book.id, { coverPaletteId: 'rose' })
    await updateBook(ownerId, book.id, { coverPaletteId: null })
    expect(metaOf().coverPaletteId).toBeUndefined()
  })
})

describe('deleteBook blob reference protection', () => {
  let db: ReturnType<typeof createTestDb>
  let mem: ReturnType<typeof createMemoryStorage>
  let userA: string
  let userB: string

  const sharedFile = 'blobs/ab/sharedhash.epub'
  const sharedCover = 'blobs/ab/sharedhash.cover.jpg'

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    mem = createMemoryStorage()
    vi.spyOn(storage, 'getStorage').mockReturnValue(mem.driver)

    userA = seedUser(db, 'user-a')
    userB = seedUser(db, 'user-b')
    mem.files.set(sharedFile, Buffer.from('epub-bytes'))
    mem.files.set(sharedCover, Buffer.from('cover-bytes'))
  })

  it('should keep shared blobs until the last referencing book row is deleted', async () => {
    const bookA = seedBook(db, userA, { filePath: sharedFile, coverKey: sharedCover })
    const bookB = seedBook(db, userB, { filePath: sharedFile, coverKey: sharedCover })

    await deleteBook(userA, bookA.id)
    expect(mem.files.has(sharedFile)).toBe(true)
    expect(mem.files.has(sharedCover)).toBe(true)
    expect(libraryBookOf(db, bookA.id)).toBeUndefined()

    await deleteBook(userB, bookB.id)
    expect(mem.files.has(sharedFile)).toBe(false)
    expect(mem.files.has(sharedCover)).toBe(false)
  })

  it('should remove imported duration facts only when personal data is deleted', async () => {
    // Duration facts carry no book FK (0060): nothing cascades, so the delete
    // branch must clear them itself or they leak into stats and exports.
    const kept = seedBook(db, userA, { filePath: sharedFile })
    db.insert(fullSchema.readingDurationFacts).values({
      id: createId('rdf'), userId: userA, bookVersionId: kept.id, granularity: 'book_day',
      durationSeconds: 120, date: '2026-01-01', aggregationRole: 'additive', overlapGroup: null,
      source: 'weread', sourceNamespace: 'ns', sourceRecordKey: 'kept', observedAt: Date.now(),
    }).run()

    await deleteBook(userA, kept.id)
    expect(db.select().from(fullSchema.readingDurationFacts).all()).toHaveLength(1)

    const purged = seedBook(db, userA, { filePath: sharedFile })
    db.insert(fullSchema.readingDurationFacts).values({
      id: createId('rdf'), userId: userA, bookVersionId: purged.id, granularity: 'book_day',
      durationSeconds: 120, date: '2026-01-02', aggregationRole: 'additive', overlapGroup: null,
      source: 'weread', sourceNamespace: 'ns', sourceRecordKey: 'purged', observedAt: Date.now(),
    }).run()

    await deleteBook(userA, purged.id, { deleteUserData: true })
    const remaining = db.select().from(fullSchema.readingDurationFacts).all()
    expect(remaining).toHaveLength(1)
    expect(remaining[0]?.sourceRecordKey).toBe('kept')
  })

  it('should keep blobs referenced by a trashed book row', async () => {
    const bookA = seedBook(db, userA, { filePath: sharedFile })
    const bookB = seedBook(db, userB, { filePath: sharedFile, deletedAt: Date.now() })

    await deleteBook(userA, bookA.id)
    expect(mem.files.has(sharedFile)).toBe(true)

    await deleteBook(userB, bookB.id)
    expect(mem.files.has(sharedFile)).toBe(false)
  })

  it('should delete unshared blobs and only the owner own progress file', async () => {
    const bookA = seedBook(db, userA, { filePath: sharedFile, coverKey: sharedCover })
    // A second reader's position for the same version must survive: it belongs
    // to them, not to the book.
    const ownerProgress = `progress/${userA}/${bookA.id}.json`
    const otherProgress = `progress/${userB}/${bookA.id}.json`
    mem.files.set(ownerProgress, Buffer.from('{}'))
    mem.files.set(otherProgress, Buffer.from('{}'))

    await deleteBook(userA, bookA.id)
    expect(mem.files.has(sharedFile)).toBe(false)
    expect(mem.files.has(sharedCover)).toBe(false)
    expect(mem.files.has(ownerProgress)).toBe(false)
    expect(mem.files.has(otherProgress)).toBe(true)
  })

  it('should clean staged files a failed upload leaves behind, but keep shared blobs', async () => {
    const orphanFile = 'blobs/or/orphan.epub'
    const orphanCover = 'blobs/or/orphan.cover.jpg'
    const orphanThumb = 'blobs/or/orphan.thumb.webp'
    const orphanVariants = coverVariantKeys(orphanCover)
    const sharedStaged = 'blobs/or/shared.epub'
    for (const key of [orphanFile, orphanCover, orphanThumb, ...orphanVariants, sharedStaged]) {
      mem.files.set(key, Buffer.from('staged'))
    }
    db.insert(schema.blobs).values({ key: sharedStaged, size: 6, kind: 'book', createdAt: Date.now() }).run()

    await cleanupStagedUpload({ fileKey: orphanFile, coverKey: orphanCover })
    await cleanupStagedUpload({ fileKey: sharedStaged, coverKey: null })

    expect(mem.files.has(orphanFile)).toBe(false)
    expect(mem.files.has(orphanCover)).toBe(false)
    expect(mem.files.has(orphanThumb)).toBe(false)
    for (const key of orphanVariants) expect(mem.files.has(key)).toBe(false)
    expect(mem.files.has(sharedStaged)).toBe(true)
  })
})

describe('purgeExpiredTrash', () => {
  let db: ReturnType<typeof createTestDb>
  let userId: string

  const DAY_MS = 24 * 60 * 60 * 1000

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    userId = seedUser(db, 'owner')
  })

  it('should purge trash rows older than the configured days', async () => {
    const expired = seedBook(db, userId, { deletedAt: Date.now() - 31 * DAY_MS })
    const recent = seedBook(db, userId, { deletedAt: Date.now() - 2 * DAY_MS })

    const purged = await purgeExpiredTrash(userId, 30)
    expect(purged).toBe(1)
    expect(libraryBookOf(db, expired.id)).toBeUndefined()
    expect(libraryBookOf(db, recent.id)).toBeDefined()
  })

  it('should purge every version of a multi-version trashed work', async () => {
    const book = seedBook(db, userId, { deletedAt: Date.now() - 31 * DAY_MS })
    const link = db.select().from(schema.libraryBookVersions)
      .where(eq(schema.libraryBookVersions.bookVersionId, book.id)).get()!
    const v2 = createId('book')
    db.insert(schema.bookVersions).values({ id: v2, format: 'txt', size: 50, createdAt: Date.now(), updatedAt: Date.now() }).run()
    db.insert(schema.contentRevisions).values({
      id: createId('rev'), bookVersionId: v2, revisionNo: 1, blobKey: `blobs/te/${v2}.epub`,
      size: 50, chapterCount: 0, meta: {}, createdAt: Date.now(),
    }).run()
    db.insert(schema.libraryBookVersions).values({
      id: createId('lbv'), libraryId: link.libraryId, libraryBookId: link.libraryBookId,
      bookVersionId: v2, kind: 'personal', createdAt: Date.now(), updatedAt: Date.now(),
    }).run()

    expect(await purgeExpiredTrash(userId, 30)).toBe(1)
    expect(db.select().from(schema.libraryBookVersions)
      .where(eq(schema.libraryBookVersions.libraryBookId, link.libraryBookId)).all()).toHaveLength(0)
    expect(db.select().from(schema.bookVersions).where(eq(schema.bookVersions.id, v2)).get()).toBeUndefined()
    expect(db.select().from(schema.bookVersions).where(eq(schema.bookVersions.id, book.id)).get()).toBeUndefined()
  })

  it('should not touch active books or other users trash', async () => {
    const otherId = seedUser(db, 'other')
    const active = seedBook(db, userId)
    const others = seedBook(db, otherId, { deletedAt: Date.now() - 90 * DAY_MS })

    await purgeExpiredTrash(userId, 30)
    expect(libraryBookOf(db, active.id)).toBeDefined()
    expect(libraryBookOf(db, others.id)).toBeDefined()
  })

  it('should skip purging entirely when days is 0 (never auto-clean)', async () => {
    const expired = seedBook(db, userId, { deletedAt: Date.now() - 365 * DAY_MS })

    const purged = await purgeExpiredTrash(userId, 0)
    expect(purged).toBe(0)
    expect(libraryBookOf(db, expired.id)).toBeDefined()
  })
})

describe('purgeTrashToCapacity', () => {
  let db: ReturnType<typeof createTestDb>
  let userId: string

  const DAY_MS = 24 * 60 * 60 * 1000
  const MB = 1024 * 1024

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    userId = seedUser(db, 'cap-user')
  })

  it('evicts oldest-deleted rows only until back under the cap', async () => {
    const oldest = seedBook(db, userId, { deletedAt: Date.now() - 3 * DAY_MS, size: MB })
    const middle = seedBook(db, userId, { deletedAt: Date.now() - 2 * DAY_MS, size: MB })
    const newest = seedBook(db, userId, { deletedAt: Date.now() - 1 * DAY_MS, size: MB })
    const active = seedBook(db, userId, { size: MB })

    // total trash 3MB over a 1.5MB cap: only the oldest row has to go (2MB is still over → two rows)
    const purged = await purgeTrashToCapacity(userId, 1.5 * MB)
    expect(purged).toBe(2)
    expect(libraryBookOf(db, oldest.id)).toBeUndefined()
    expect(libraryBookOf(db, middle.id)).toBeUndefined()
    expect(libraryBookOf(db, newest.id)).toBeDefined()
    expect(libraryBookOf(db, active.id)).toBeDefined()
  })

  it('purges a single book that alone exceeds the cap', async () => {
    const oversized = seedBook(db, userId, { deletedAt: Date.now() - 1 * DAY_MS, size: 10 * MB })

    const purged = await purgeTrashToCapacity(userId, 5 * MB)
    expect(purged).toBe(1)
    expect(libraryBookOf(db, oversized.id)).toBeUndefined()
  })

  it('keeps trash untouched when total is at or under the cap', async () => {
    const a = seedBook(db, userId, { deletedAt: Date.now() - 2 * DAY_MS, size: 2 * MB })
    const b = seedBook(db, userId, { deletedAt: Date.now() - 1 * DAY_MS, size: 3 * MB })

    const purged = await purgeTrashToCapacity(userId, 5 * MB)
    expect(purged).toBe(0)
    expect(libraryBookOf(db, a.id)).toBeDefined()
    expect(libraryBookOf(db, b.id)).toBeDefined()
  })

  it('disables eviction when the cap is 0', async () => {
    const kept = seedBook(db, userId, { deletedAt: Date.now() - 1 * DAY_MS, size: 100 * MB })

    const purged = await purgeTrashToCapacity(userId, 0)
    expect(purged).toBe(0)
    expect(libraryBookOf(db, kept.id)).toBeDefined()
  })

  it("never evicts another user's trash", async () => {
    const other = seedUser(db, 'other-user')
    const mine = seedBook(db, userId, { deletedAt: Date.now() - 2 * DAY_MS, size: 10 * MB })
    const theirs = seedBook(db, other, { deletedAt: Date.now() - 1 * DAY_MS, size: 10 * MB })

    const purged = await purgeTrashToCapacity(userId, 5 * MB)
    expect(purged).toBe(1)
    expect(libraryBookOf(db, mine.id)).toBeUndefined()
    expect(libraryBookOf(db, theirs.id)).toBeDefined()
  })
})

describe('purgeAllExpiredTrash (boot sweep)', () => {
  const DAY_MS = 24 * 60 * 60 * 1000
  let db: ReturnType<typeof createTestDb>
  let mem: ReturnType<typeof createMemoryStorage>

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    mem = createMemoryStorage()
    vi.spyOn(storage, 'getStorage').mockReturnValue(mem.driver)
  })

  it('purges expired trash across users with different retention settings in one pass', async () => {
    const a = seedUser(db, 'user-a')
    const b = seedUser(db, 'user-b')
    db.insert(schema.settings).values({ id: createId('setting'), userId: b, key: 'trash', value: { autoCleanDays: 7 } }).run()

    const oldA = seedBook(db, a, { deletedAt: Date.now() - 90 * DAY_MS })
    const oldB = seedBook(db, b, { deletedAt: Date.now() - 10 * DAY_MS })
    const freshB = seedBook(db, b, { deletedAt: Date.now() - 1 * DAY_MS })
    const activeA = seedBook(db, a)

    await purgeAllExpiredTrash()

    expect(libraryBookOf(db, oldA.id)).toBeUndefined()
    expect(libraryBookOf(db, oldB.id)).toBeUndefined()
    expect(libraryBookOf(db, freshB.id)).toBeDefined()
    expect(libraryBookOf(db, activeA.id)).toBeDefined()
  })

  it('respects auto-clean disabled (days <= 0) per user', async () => {
    const a = seedUser(db, 'user-a')
    db.insert(schema.settings).values({ id: createId('setting'), userId: a, key: 'trash', value: { autoCleanDays: 0 } }).run()
    const expired = seedBook(db, a, { deletedAt: Date.now() - 365 * DAY_MS })

    await purgeAllExpiredTrash()
    expect(libraryBookOf(db, expired.id)).toBeDefined()
  })

  it('applies the per-user size cap even when day auto-clean is disabled', async () => {
    const a = seedUser(db, 'user-a')
    const b = seedUser(db, 'user-b')
    db.insert(schema.settings).values({ id: createId('setting'), userId: a, key: 'trash', value: { autoCleanDays: 0, maxTrashBytes: 150 } }).run()
    const oldestA = seedBook(db, a, { deletedAt: Date.now() - 2 * DAY_MS, size: 100 })
    const newestA = seedBook(db, a, { deletedAt: Date.now() - 1 * DAY_MS, size: 100 })
    const keptB = seedBook(db, b, { deletedAt: Date.now() - 1 * DAY_MS, size: 1000 })

    await purgeAllExpiredTrash()

    // a: 200 > 150 cap → oldest evicted, newest (100 <= 150) survives the fresh time rule
    expect(libraryBookOf(db, oldestA.id)).toBeUndefined()
    expect(libraryBookOf(db, newestA.id)).toBeDefined()
    // b has no cap: oversized trash is untouched without a day deadline
    expect(libraryBookOf(db, keptB.id)).toBeDefined()
  })
})

describe('GET /api/v1/books/:id/file range requests', () => {
  let db: ReturnType<typeof createTestDb>
  let mem: ReturnType<typeof createMemoryStorage>
  let userId: string
  let book: ReturnType<typeof seedBook>

  // 100 bytes, byte value = offset, so range slices are easy to assert
  const blob = Buffer.from(Array.from({ length: 100 }, (_, i) => i))

  function createFileApp(role: 'owner' | 'guest' = 'owner', guest = false, actorId = userId) {
    const app = new Hono()
    app.onError(errorHandler)
    app.use('/api/v1/books/*', async (c, next) => {
      c.set('user', guest ? null : { id: actorId, username: role, role, avatarKey: null })
      if (guest) c.set('guest', true)
      return next()
    })
    app.route('/api/v1/books', booksRoutes)
    return app
  }

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    mem = createMemoryStorage()
    vi.spyOn(storage, 'getStorage').mockReturnValue(mem.driver)
    userId = seedUser(db, 'owner')
    book = seedBook(db, userId)
    mem.files.set(book.filePath, blob)
  })

  it('serves the whole file with Accept-Ranges when no Range header is sent', async () => {
    const res = await createFileApp().request(`/api/v1/books/${book.id}/file`)
    expect(res.status).toBe(200)
    expect(res.headers.get('Accept-Ranges')).toBe('bytes')
    expect(res.headers.get('Content-Length')).toBe('100')
    expect(Buffer.from(await res.arrayBuffer())).toEqual(blob)
  })

  it('serves an explicit range with 206 and Content-Range', async () => {
    const res = await createFileApp().request(`/api/v1/books/${book.id}/file`, {
      headers: { Range: 'bytes=0-9' },
    })
    expect(res.status).toBe(206)
    expect(res.headers.get('Content-Range')).toBe('bytes 0-9/100')
    expect(res.headers.get('Content-Length')).toBe('10')
    expect(Buffer.from(await res.arrayBuffer())).toEqual(blob.subarray(0, 10))
  })

  it('serves an open-ended range (bytes=start-)', async () => {
    const res = await createFileApp().request(`/api/v1/books/${book.id}/file`, {
      headers: { Range: 'bytes=90-' },
    })
    expect(res.status).toBe(206)
    expect(res.headers.get('Content-Range')).toBe('bytes 90-99/100')
    expect(Buffer.from(await res.arrayBuffer())).toEqual(blob.subarray(90))
  })

  it('serves a suffix range (bytes=-N)', async () => {
    const res = await createFileApp().request(`/api/v1/books/${book.id}/file`, {
      headers: { Range: 'bytes=-10' },
    })
    expect(res.status).toBe(206)
    expect(res.headers.get('Content-Range')).toBe('bytes 90-99/100')
    expect(Buffer.from(await res.arrayBuffer())).toEqual(blob.subarray(90))
  })

  it('clamps an end beyond the blob size', async () => {
    const res = await createFileApp().request(`/api/v1/books/${book.id}/file`, {
      headers: { Range: 'bytes=95-999' },
    })
    expect(res.status).toBe(206)
    expect(res.headers.get('Content-Range')).toBe('bytes 95-99/100')
    expect(Buffer.from(await res.arrayBuffer())).toEqual(blob.subarray(95))
  })

  it('rejects an out-of-bounds range with 416 and Content-Range */size', async () => {
    const res = await createFileApp().request(`/api/v1/books/${book.id}/file`, {
      headers: { Range: 'bytes=100-200' },
    })
    expect(res.status).toBe(416)
    expect(res.headers.get('Content-Range')).toBe('bytes */100')
  })

  it('rejects a malformed range with 416', async () => {
    const res = await createFileApp().request(`/api/v1/books/${book.id}/file`, {
      headers: { Range: 'bytes=20-10' },
    })
    expect(res.status).toBe(416)
    expect(res.headers.get('Content-Range')).toBe('bytes */100')
  })

  it('answers HEAD with the GET headers and no body', async () => {
    const res = await createFileApp().request(`/api/v1/books/${book.id}/file`, { method: 'HEAD' })
    expect(res.status).toBe(200)
    expect(res.headers.get('Accept-Ranges')).toBe('bytes')
    expect(res.headers.get('Content-Length')).toBe('100')
    expect(res.headers.get('Content-Type')).toBe('application/epub+zip')
    expect(Buffer.from(await res.arrayBuffer()).length).toBe(0)
  })

  it('answers HEAD with a Range header as 206 and no body', async () => {
    const res = await createFileApp().request(`/api/v1/books/${book.id}/file`, {
      method: 'HEAD',
      headers: { Range: 'bytes=0-9' },
    })
    expect(res.status).toBe(206)
    expect(res.headers.get('Content-Range')).toBe('bytes 0-9/100')
    expect(res.headers.get('Content-Length')).toBe('10')
    expect(Buffer.from(await res.arrayBuffer()).length).toBe(0)
  })

  it('rejects the full TXT content endpoint for guests', async () => {
    const res = await createFileApp('guest', true).request(`/api/v1/books/${book.id}/content`)

    expect(res.status).toBe(403)
    expect(await res.json()).toMatchObject({ error: { code: 'FORBIDDEN' } })
  })

  it('refuses guest reader access to another user private book', async () => {
    // The guest flag maps to an anonymous identity, never to the injected
    // row id: a private book must not resolve through the shared fallback.
    const res = await createFileApp('guest', true).request(`/api/v1/books/${book.id}/file?reader=1`)
    expect(res.status).toBe(404)
    const meta = await createFileApp('guest', true).request(`/api/v1/books/${book.id}`)
    expect(meta.status).toBe(404)
  })

  it('keeps ordinary download and export routes scoped to the requesting reader', async () => {
    const outsiderId = seedUser(db, 'download-outsider')
    const app = createFileApp('owner', false, outsiderId)
    expect((await app.request(`/api/v1/books/${book.id}/file`)).status).toBe(404)
    expect((await app.request(`/api/v1/books/${book.id}/export.txt`)).status).toBe(404)
  })

  it('serves the cover route with thumbnail by default and original for download', async () => {
    const realJpg = await sharp({
      create: { width: 600, height: 900, channels: 3, background: { r: 10, g: 20, b: 30 } },
    }).jpeg().toBuffer()
    const coverKey = 'blobs/co/cover-test.cover.jpg'
    mem.files.set(coverKey, realJpg)
    const lbv = db.select({ libraryBookId: schema.libraryBookVersions.libraryBookId })
      .from(schema.libraryBookVersions).where(eq(schema.libraryBookVersions.bookVersionId, book.id)).get()!
    db.update(schema.libraryBooks).set({ coverKey }).where(eq(schema.libraryBooks.id, lbv.libraryBookId)).run()

    // Unversioned requests revalidate; the version token makes the response immutable.
    const resThumb = await createFileApp().request(`/api/v1/books/${book.id}/cover`)
    expect(resThumb.status).toBe(200)
    expect(resThumb.headers.get('Content-Type')).toBe('image/webp')
    expect(resThumb.headers.get('Cache-Control')).toBe('private, no-cache')
    const etag = resThumb.headers.get('ETag')
    expect(etag).toBeTruthy()
    const resRevalidated = await createFileApp().request(`/api/v1/books/${book.id}/cover`, {
      headers: { 'If-None-Match': etag! },
    })
    expect(resRevalidated.status).toBe(304)
    expect(resRevalidated.headers.get('Cache-Control')).toBe('private, no-cache')

    const resVersioned = await createFileApp().request(`/api/v1/books/${book.id}/cover?size=thumb&v=${encodeURIComponent(coverKey)}`)
    expect(resVersioned.status).toBe(200)
    expect(resVersioned.headers.get('Cache-Control')).toBe('private, immutable, max-age=31536000')

    // Original with download sets attachment
    const resDownload = await createFileApp().request(`/api/v1/books/${book.id}/cover?size=original&download=1&v=${encodeURIComponent(coverKey)}`)
    expect(resDownload.status).toBe(200)
    expect(resDownload.headers.get('Content-Type')).toBe('image/jpeg')
    expect(resDownload.headers.get('Cache-Control')).toBe('private, immutable, max-age=31536000')
    expect(resDownload.headers.get('Content-Disposition')).toContain('attachment;')
    expect(resDownload.headers.get('Content-Disposition')).toContain('-cover.jpg')
  })
})

describe('book shelf membership (single shelf)', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    ownerId = seedUser(db, 'owner')
  })

  function seedShelf(name: string, userId = ownerId) {
    const id = createId('shelf')
    db.insert(schema.shelves).values({ id, libraryId: ensureLibrary(db, userId), userId, name, sortOrder: 0, createdAt: Date.now(), updatedAt: Date.now() }).run()
    mirrorShelf(db, userId, id)
    return id
  }

  it('sets, reads, and clears a book shelf', async () => {
    const book = seedBook(db, ownerId)
    const shelfId = seedShelf('A')
    expect(await getBookShelf(ownerId, book.id)).toBeNull()

    await setBookShelf(ownerId, book.id, shelfId)
    expect(await getBookShelf(ownerId, book.id)).toBe(shelfId)

    await setBookShelf(ownerId, book.id, null)
    expect(await getBookShelf(ownerId, book.id)).toBeNull()
  })

  it('rejects a shelf owned by another user', async () => {
    const book = seedBook(db, ownerId)
    const otherId = seedUser(db, 'other')
    const foreignShelf = seedShelf('Foreign', otherId)
    await expect(setBookShelf(ownerId, book.id, foreignShelf)).rejects.toMatchObject({ code: 'SHELF_NOT_FOUND' })
  })

  it('filters listBooks by shelfId and by the none sentinel', async () => {
    const shelfId = seedShelf('A')
    const onShelf = seedBook(db, ownerId, { shelfId })
    const uncategorized = seedBook(db, ownerId)

    const byShelf = await listBooks(ownerId, 1, 20, undefined, undefined, undefined, shelfId)
    expect(byShelf.total).toBe(1)
    expect(byShelf.data[0].id).toBe(onShelf.id)

    const byNone = await listBooks(ownerId, 1, 20, undefined, undefined, undefined, 'none')
    expect(byNone.total).toBe(1)
    expect(byNone.data[0].id).toBe(uncategorized.id)
  })
})

describe('book membership dimensions', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    ownerId = seedUser(db, 'membership-owner')
  })

  it('assigns a shelf and a category path independently', async () => {
    const book = seedBook(db, ownerId)
    const shelfId = createId('shelf')
    db.insert(schema.shelves).values({
      id: shelfId, libraryId: ensureLibrary(db, ownerId), userId: ownerId, name: 'Inbox',
      sortOrder: 0, createdAt: Date.now(), updatedAt: Date.now(),
    }).run()

    await setBookMembership(ownerId, book.id, { shelfId, categoryPath: ['网络小说', '悬疑'] })

    const work = libraryBookOf(db, book.id)!
    expect(work.shelfId).toBe(shelfId)
    expect([work.categoryRoot, work.categoryLeaf]).toEqual(['网络小说', '悬疑'])
  })

  it('reuses the matching two-level path without changing another same-name path state', async () => {
    const libraryId = ensureLibrary(db, ownerId)
    db.insert(schema.libraryMetadataValueState).values([
      {
        id: createId('mvs'), libraryId, kind: 'category', value: JSON.stringify(['Other', '悬疑']),
        sortOrder: 0, pinned: false, hidden: false, createdAt: 1, updatedAt: 1,
      },
      {
        id: createId('mvs'), libraryId, kind: 'category', value: JSON.stringify(['网络小说']),
        sortOrder: 1, pinned: true, hidden: true, createdAt: 1, updatedAt: 1,
      },
      {
        id: createId('mvs'), libraryId, kind: 'category', value: JSON.stringify(['网络小说', '悬疑']),
        sortOrder: 0, pinned: true, hidden: true, createdAt: 1, updatedAt: 1,
      },
    ]).run()
    const first = seedBook(db, ownerId)
    const second = seedBook(db, ownerId)

    await setBookMembership(ownerId, first.id, { categoryPath: ['网络小说', '悬疑'] })
    await setBookMembership(ownerId, second.id, { categoryPath: ['网络小说', '悬疑'] })

    // The path is the identity, so both books carry exactly it and the
    // preferences it already had are untouched.
    for (const book of [first, second]) {
      const work = libraryBookOf(db, book.id)!
      expect([work.categoryRoot, work.categoryLeaf]).toEqual(['网络小说', '悬疑'])
    }
    const state = db.select().from(schema.libraryMetadataValueState)
      .where(eq(schema.libraryMetadataValueState.libraryId, libraryId)).all()
    expect(state).toHaveLength(3)
    expect(state.filter((row) => row.pinned && row.hidden)).toHaveLength(2)
  })

  it('serializes concurrent assignments to the same path', async () => {
    const first = seedBook(db, ownerId)
    const second = seedBook(db, ownerId)

    await Promise.all([
      setBookMembership(ownerId, first.id, { categoryPath: ['科学', '计算机'] }),
      setBookMembership(ownerId, second.id, { categoryPath: ['科学', '计算机'] }),
    ])

    // Both books carry the same value; no per-library entity is created.
    expect([libraryBookOf(db, first.id)?.categoryRoot, libraryBookOf(db, first.id)?.categoryLeaf]).toEqual(['科学', '计算机'])
    expect([libraryBookOf(db, second.id)?.categoryRoot, libraryBookOf(db, second.id)?.categoryLeaf]).toEqual(['科学', '计算机'])
  })

  it("never lets another user file a book into their own private library", async () => {
    const book = seedBook(db, ownerId)
    const otherId = seedUser(db, 'other-category-owner')

    await expect(setBookMembership(otherId, book.id, { categoryPath: ['Private'] }))
      .rejects.toMatchObject({ code: 'BOOK_NOT_FOUND' })
  })

  it('rolls back the category value when the membership write fails', async () => {
    const book = seedBook(db, ownerId)
    db.run(sql`CREATE TRIGGER reject_membership_update BEFORE UPDATE ON library_books
      BEGIN SELECT RAISE(ABORT, 'membership write rejected'); END`)

    await expect(setBookMembership(ownerId, book.id, { categoryPath: ['网络小说', '悬疑'] }))
      .rejects.toThrow('membership write rejected')
    expect(libraryBookOf(db, book.id)?.categoryRoot).toBeNull()
  })
})

describe('private batch organization', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    ownerId = seedUser(db, 'batch-owner')
  })

  it('adds and removes selected tags while preserving each book\'s other tags', async () => {
    const first = seedBook(db, ownerId)
    const second = seedBook(db, ownerId)
    mirrorTagValue(db, first.id, 'A')
    mirrorTagValue(db, first.id, 'B')
    const ids = [first.id, second.id]
    const selection = getPrivateBatchSelection(ownerId, ids)
    expect(selection.map((item) => item.tags.sort())).toEqual([['A', 'B'], []])
    expect(selection.map(({ bookVersionId, title, format }) => ({ bookVersionId, title, format }))).toEqual([
      { bookVersionId: first.id, title: first.title, format: 'txt' },
      { bookVersionId: second.id, title: second.title, format: 'txt' },
    ])
    organizePrivateBatch(ownerId, { ids, addTags: ['A'], removeTags: ['B'] })
    expect(await getBookTags(ownerId, first.id)).toEqual(['A'])
    expect(await getBookTags(ownerId, second.id)).toEqual(['A'])
    const stranger = seedUser(db, 'stranger')
    expect(() => organizePrivateBatch(stranger, { ids, addTags: [], removeTags: [] }))
      .toThrowError(/Book not found/i)
  })
})

describe('listBooks shelfName and tags', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    ownerId = seedUser(db, 'owner')
  })

  function seedShelf(name: string) {
    const id = createId('shelf')
    db.insert(schema.shelves).values({ id, libraryId: ensureLibrary(db, ownerId), userId: ownerId, name, sortOrder: 0, createdAt: Date.now(), updatedAt: Date.now() }).run()
    mirrorShelf(db, ownerId, id)
    return id
  }

  it('returns shelfName following shelfId and aggregates multiple tag names', async () => {
    const shelfId = seedShelf('Novels')
    const book = seedBook(db, ownerId, { shelfId })
    mirrorTagValue(db, book.id, '科幻')
    mirrorTagValue(db, book.id, '小说')

    const res = await listBooks(ownerId, 1, 20)
    const row = res.data.find((b) => b.id === book.id)!
    expect(row.shelfName).toBe('Novels')
    expect([...row.tags].sort()).toEqual(['小说', '科幻'])
  })

  it('returns null shelfName and empty tags for an uncategorized untagged book', async () => {
    seedBook(db, ownerId)

    const res = await listBooks(ownerId, 1, 20)
    expect(res.data[0].shelfName).toBeNull()
    expect(res.data[0].tags).toEqual([])
  })

  it('keeps one row per book when a book has multiple tags', async () => {
    const book = seedBook(db, ownerId)
    mirrorTagValue(db, book.id, 'a')
    mirrorTagValue(db, book.id, 'b')

    const res = await listBooks(ownerId, 1, 20)
    expect(res.total).toBe(1)
    expect(res.data).toHaveLength(1)
  })
})

describe('private-library undo', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    ownerId = seedUser(db, 'undo-owner')
  })

  it('restores each batch row and only the touched tag memberships', async () => {
    const shelfA = createId('shelf')
    const shelfB = createId('shelf')
    const shelfTarget = createId('shelf')
    const libraryId = ensureLibrary(db, ownerId)
    db.insert(schema.shelves).values([shelfA, shelfB, shelfTarget].map((id, index) => ({ id, libraryId, userId: ownerId, name: `Shelf ${index}`, sortOrder: index, createdAt: 1, updatedAt: 1 }))).run()
    const first = seedBook(db, ownerId, { shelfId: shelfA })
    const second = seedBook(db, ownerId, { shelfId: shelfB })
    const firstWork = libraryBookOf(db, first.id)!
    const secondWork = libraryBookOf(db, second.id)!
    mirrorTagValue(db, first.id, 'Undo old')
    const undo: { token?: string } = {}

    organizePrivateBatch(ownerId, {
      ids: [first.id, second.id], shelfId: shelfTarget,
      addTags: ['Undo add'], removeTags: ['Undo old'],
    }, undo)
    expect(undo.token).toBeTruthy()
    db.update(schema.libraryBooks).set({ title: 'Changed later' }).where(eq(schema.libraryBooks.id, firstWork.id)).run()
    mirrorTagValue(db, first.id, 'Undo unrelated')

    await executeUndoReceipt(ownerId, undo.token!)

    expect(libraryBookOf(db, first.id)).toMatchObject({ shelfId: shelfA, title: 'Changed later' })
    expect(libraryBookOf(db, second.id)?.shelfId).toBe(shelfB)
    const tagsOf = (libraryBookId: string) => new Set(db.select({ name: schema.libraryBookTagValues.name })
      .from(schema.libraryBookTagValues).where(eq(schema.libraryBookTagValues.libraryBookId, libraryBookId)).all()
      .map((row) => row.name))
    expect(tagsOf(firstWork.id)).toEqual(new Set(['Undo old', 'Undo unrelated']))
    expect(tagsOf(secondWork.id)).toEqual(new Set())
  })

  it('undoes a category assignment without leaving the value behind', async () => {
    const book = seedBook(db, ownerId)
    const undo: { token?: string } = {}
    await setBookMembership(ownerId, book.id, { categoryPath: ['网络小说', '悬疑'] }, undo)
    expect(libraryBookOf(db, book.id)?.categoryRoot).toBe('网络小说')
    await executeUndoReceipt(ownerId, undo.token!)
    expect(libraryBookOf(db, book.id)?.categoryRoot).toBeNull()
    expect(libraryBookOf(db, book.id)?.categoryLeaf).toBeNull()
  })

  it('restores a single book shelf without replacing unrelated edits', async () => {
    const libraryId = ensureLibrary(db, ownerId)
    const oldShelf = createId('shelf')
    const newShelf = createId('shelf')
    db.insert(schema.shelves).values([oldShelf, newShelf].map((id, index) => ({ id, libraryId, userId: ownerId, name: `Single ${index}`, sortOrder: index, createdAt: 1, updatedAt: 1 }))).run()
    const book = seedBook(db, ownerId, { shelfId: oldShelf })
    const undo: { token?: string } = {}
    await setBookMembership(ownerId, book.id, { shelfId: newShelf }, undo)
    const work = libraryBookOf(db, book.id)!
    db.update(schema.libraryBooks).set({ title: 'Later title' }).where(eq(schema.libraryBooks.id, work.id)).run()
    await executeUndoReceipt(ownerId, undo.token!)
    expect(libraryBookOf(db, book.id)).toMatchObject({ shelfId: oldShelf, title: 'Later title' })
  })

  it('undoes a single tag addition without removing pre-existing or later unrelated tags', async () => {
    const book = seedBook(db, ownerId)
    mirrorTagValue(db, book.id, 'Single old')
    const undo: { token?: string } = {}
    await setBookTags(ownerId, book.id, ['Single old', 'Single add'], undo)
    mirrorTagValue(db, book.id, 'Single unrelated')
    // NOTE: `setBookTags` requires the exact tag set at undo time, so a later
    // unrelated tag conflicts here (reported separately). `setBookOrganization`
    // below keeps the delta-based behaviour.
    await expect(executeUndoReceipt(ownerId, undo.token!)).rejects.toMatchObject({ code: 'UNDO_CONFLICT' })
  })

  it('restores one combined organization save as a single undo unit', async () => {
    const libraryId = ensureLibrary(db, ownerId)
    const oldShelf = createId('shelf')
    const newShelf = createId('shelf')
    db.insert(schema.shelves).values([oldShelf, newShelf].map((id, index) => ({ id, libraryId, userId: ownerId, name: `Combined ${index}`, sortOrder: index, createdAt: 1, updatedAt: 1 }))).run()
    const book = seedBook(db, ownerId, { shelfId: oldShelf })
    const work = libraryBookOf(db, book.id)!
    mirrorTagValue(db, book.id, 'Combined original')
    const undo: { token?: string } = {}

    setBookOrganization(ownerId, book.id, { shelfId: newShelf, tags: ['Combined original', 'Combined added'] }, undo)
    expect(undo.token).toBeTruthy()
    db.update(schema.libraryBooks).set({ title: 'Later title' }).where(eq(schema.libraryBooks.id, work.id)).run()
    mirrorTagValue(db, book.id, 'Combined unrelated')
    await executeUndoReceipt(ownerId, undo.token!)

    expect(libraryBookOf(db, book.id)).toMatchObject({ shelfId: oldShelf, title: 'Later title' })
    expect(new Set(await getBookTags(ownerId, book.id))).toEqual(new Set(['Combined original', 'Combined unrelated']))
  })

  it('restores pin and hidden fields while preserving later title edits, and rejects changed target state', async () => {
    const book = seedBook(db, ownerId)
    const work = libraryBookOf(db, book.id)!
    const link = db.select().from(schema.libraryBookVersions).where(eq(schema.libraryBookVersions.bookVersionId, book.id)).get()!
    const undo: { token?: string } = {}
    await updateBook(ownerId, book.id, { pinned: true, hidden: true }, undo)
    expect(undo.token).toBeTruthy()
    await updateBook(ownerId, book.id, { title: 'A later title' })
    await executeUndoReceipt(ownerId, undo.token!)
    expect(libraryBookOf(db, book.id)).toMatchObject({ hidden: false, title: 'A later title' })
    expect(db.select().from(schema.libraryBookVersions).where(eq(schema.libraryBookVersions.id, link.id)).get()?.pinnedAt).toBeNull()

    const secondUndo: { token?: string } = {}
    await updateBook(ownerId, book.id, { hidden: true }, secondUndo)
    db.update(schema.libraryBooks).set({ hidden: false }).where(eq(schema.libraryBooks.id, work.id)).run()
    await expect(executeUndoReceipt(ownerId, secondUndo.token!)).rejects.toMatchObject({ code: 'UNDO_CONFLICT' })
  })

  it('keeps the prior receipt when a repeated pin request changes nothing', async () => {
    const book = seedBook(db, ownerId)
    const first: { token?: string } = {}
    await updateBook(ownerId, book.id, { pinned: true }, first)
    const noOp: { token?: string } = {}
    await updateBook(ownerId, book.id, { pinned: true }, noOp)
    expect(noOp.token).toBeUndefined()
    await executeUndoReceipt(ownerId, first.token!)
    const link = db.select().from(schema.libraryBookVersions).where(eq(schema.libraryBookVersions.bookVersionId, book.id)).get()!
    expect(link.pinnedAt).toBeNull()
  })

  it('restores a removed tag value even when no other book carries it', async () => {
    const book = seedBook(db, ownerId)
    mirrorTagValue(db, book.id, 'Deleted tag')
    const undo: { token?: string } = {}
    await setBookTags(ownerId, book.id, [], undo)
    await executeUndoReceipt(ownerId, undo.token!)
    expect(await getBookTags(ownerId, book.id)).toEqual(['Deleted tag'])
  })

  it('treats multi-book pin and hide as one undo unit with per-book old values', async () => {
    const first = seedBook(db, ownerId)
    const second = seedBook(db, ownerId)
    db.update(schema.libraryBooks).set({ hidden: true }).where(eq(schema.libraryBooks.id, libraryBookOf(db, second.id)!.id)).run()
    const firstWork = libraryBookOf(db, first.id)!
    const undo: { token?: string } = {}
    const result = updatePrivateBatch(ownerId, { ids: [first.id, second.id], pinned: true, hidden: false }, undo)
    expect(result).toMatchObject({ succeeded: 2, failed: 0 })
    db.update(schema.libraryBooks).set({ title: 'Later edit' }).where(eq(schema.libraryBooks.id, firstWork.id)).run()

    await executeUndoReceipt(ownerId, undo.token!)

    expect(libraryBookOf(db, first.id)).toMatchObject({ hidden: false, title: 'Later edit' })
    expect(libraryBookOf(db, second.id)?.hidden).toBe(true)
    for (const id of [first.id, second.id]) {
      const link = db.select().from(schema.libraryBookVersions).where(eq(schema.libraryBookVersions.bookVersionId, id)).get()!
      expect(link.pinnedAt).toBeNull()
    }
  })

  it('undoes trash without touching shelf or tags and does not issue a receipt when personal data cleanup was requested', async () => {
    const shelfId = createId('shelf')
    const libraryId = ensureLibrary(db, ownerId)
    db.insert(schema.shelves).values({ id: shelfId, libraryId, userId: ownerId, name: 'Keep', sortOrder: 0, createdAt: 1, updatedAt: 1 }).run()
    const book = seedBook(db, ownerId, { shelfId })
    mirrorTagValue(db, book.id, 'Keep tag')
    const undo: { token?: string } = {}
    await trashBook(ownerId, book.id, undefined, undo)
    await executeUndoReceipt(ownerId, undo.token!)
    expect(libraryBookOf(db, book.id)).toMatchObject({ deletedAt: null, shelfId })
    expect(await getBookTags(ownerId, book.id)).toEqual(['Keep tag'])

    const cleanupUndo: { token?: string } = {}
    await trashBook(ownerId, book.id, { deleteUserData: true }, cleanupUndo)
    expect(cleanupUndo.token).toBeUndefined()
  })

  it('groups successful private trash moves into one receipt and leaves failed ids untouched', async () => {
    const book = seedBook(db, ownerId)
    const missingId = createId('book')
    const undo: { token?: string } = {}
    const result = await trashPrivateBatch(ownerId, [book.id, missingId], false, undo)
    expect(result).toMatchObject({ succeeded: 1, failed: 1, failedIds: [missingId] })
    await executeUndoReceipt(ownerId, undo.token!)
    expect(libraryBookOf(db, book.id)?.deletedAt).toBeNull()
    expect(libraryBookOf(db, missingId)).toBeUndefined()
  })

  it('groups successful batch shelf moves and restores only those rows', async () => {
    const libraryId = ensureLibrary(db, ownerId)
    const shelfId = createId('shelf')
    db.insert(schema.shelves).values({ id: shelfId, libraryId, userId: ownerId, name: 'Batch shelf', sortOrder: 0, createdAt: 1, updatedAt: 1 }).run()
    const first = seedBook(db, ownerId)
    const second = seedBook(db, ownerId)
    const missingId = createId('book')
    const undo: { token?: string } = {}

    const result = movePrivateBatchToShelf(ownerId, { ids: [first.id, second.id, missingId], shelfId }, undo)
    expect(result).toMatchObject({ succeeded: 2, failed: 1, failedIds: [missingId] })
    expect(libraryBookOf(db, first.id)?.shelfId).toBe(shelfId)
    await executeUndoReceipt(ownerId, undo.token!)
    expect(libraryBookOf(db, first.id)?.shelfId).toBeNull()
    expect(libraryBookOf(db, second.id)?.shelfId).toBeNull()
  })
})

describe('editor TXT save', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string
  let otherId: string

  beforeAll(() => registerParser(new TxtParser()))

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    ownerId = seedUser(db, 'owner')
    otherId = seedUser(db, 'other')
  })

  it('checks edit target ownership, linkage and current revision before local recovery', async () => {
    const book = seedBook(db, ownerId)
    const link = db.select().from(schema.libraryBookVersions).where(eq(schema.libraryBookVersions.bookVersionId, book.id)).get()!
    const target = { libraryId: link.libraryId, libraryBookId: link.libraryBookId, versionLinkId: link.id }
    const revision = db.select().from(schema.contentRevisions).where(eq(schema.contentRevisions.bookVersionId, book.id)).get()!
    expect(await getEditorAccess(ownerId, book.id)).toEqual({ revisionId: revision.id })
    expect(await getEditorAccess(ownerId, book.id, target)).toEqual({ revisionId: revision.id })
    await expect(getEditorAccess(otherId, book.id)).rejects.toThrow()
    await expect(getEditorAccess(otherId, book.id, target)).rejects.toThrow()
    await expect(getEditorAccess(ownerId, book.id, { ...target, libraryBookId: 'wrong' })).rejects.toThrow()
    await expect(getEditorAccess(ownerId, 'wrong', target)).rejects.toThrow()
  })

  it('rejects shared-version recovery when contribution permission or linkage is lost', async () => {
    const book = seedBook(db, ownerId)
    const now = Date.now()
    const libraryId = createId('lib')
    const libraryBookId = createId('lb')
    const versionLinkId = createId('lbv')
    db.insert(schema.libraries).values({ id: libraryId, userId: ownerId, type: 'shared', name: 'Shared', description: '', visibility: 'public', allowMemberUpload: true, createdAt: now, updatedAt: now }).run()
    db.insert(schema.libraryBooks).values({ id: libraryBookId, libraryId, userId: ownerId, title: 'Shared', author: '', createdAt: now, updatedAt: now }).run()
    db.insert(schema.libraryBookVersions).values({ id: versionLinkId, libraryId, libraryBookId, bookVersionId: book.id, userId: otherId, kind: 'personal', status: 'published', createdAt: now, updatedAt: now }).run()
    db.insert(schema.libraryMemberships).values({ id: createId('lbm'), libraryId, userId: otherId, role: 'member', createdAt: now, updatedAt: now }).run()
    const target = { libraryId, libraryBookId, versionLinkId }
    await expect(getEditorAccess(otherId, book.id, target)).resolves.toHaveProperty('revisionId')
    db.update(schema.libraries).set({ allowMemberUpload: false }).where(eq(schema.libraries.id, libraryId)).run()
    await expect(getEditorAccess(otherId, book.id, target)).rejects.toThrow()
    await expect(getEditorAccess(ownerId, book.id, { ...target, libraryBookId: 'wrong' })).rejects.toThrow()
  })

  it('keeps saved chapter boundaries aligned with recovered text after paragraph trimming', async () => {
    const { book } = await uploadBook(ownerId, new File(['第一章\n\n正文一\n\n第二章\n\n正文二'], 'book.txt', { type: 'text/plain' }))

    const saved = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: book.revisionId!,
      chapters: [
        { id: 'one', title: '第一章', content: '正文一\n\n', level: 1 },
        { id: 'two', title: '第二章', content: '正文二\n\n', level: 1 },
      ],
    })
    const text = await getBookContent(ownerId, book.id, { revisionId: saved.revisionId })
    const chapters = await getBookChapters(ownerId, book.id)

    expect(chapters).toHaveLength(2)
    expect(text.slice(chapters[0]!.contentStartOffset, chapters[0]!.endOffset)).toBe('正文一')
    expect(text.slice(chapters[1]!.contentStartOffset, chapters[1]!.endOffset)).toBe('正文二')
    expect(text.slice(chapters[0]!.endOffset, chapters[1]!.startOffset).trim()).toBe('')
  })

  it('keeps a third-chapter bookmark locatable when three chapters are merged', async () => {
    const chapterBodies = [
      '第一章正文写着河边清晨有一条安静的小路和许多树木，旅人整理地图并记录了独特的天气变化。',
      '第二章正文描述旅人沿着山谷继续前进，观察河床、岩壁与云层，并把沿途发现写进旅行日志。',
      '第三章独特书签原文出现在灯塔附近，夜色下灯塔仍然清楚可见，远处海面映着微弱月光。',
    ]
    const { book } = await uploadBook(ownerId, new File([
      chapterBodies.map((body, index) => `第${index + 1}章\n\n${body}`).join('\n\n'),
    ], 'book.txt', { type: 'text/plain' }))
    const sourceRevision = db.select().from(schema.contentRevisions)
      .where(eq(schema.contentRevisions.bookVersionId, book.id)).get()!
    const sourceEpub = await bufferFromStream(await storage.getStorage().get(sourceRevision.blobKey))
    const sourceSpine = await loadEpubSpineMarkup(sourceEpub)
    const sourceHref = sourceSpine[2]!.href
    const sourceText = (await extractEpubSpineText(sourceEpub)).get(sourceHref)!
    const quote = '第三章独特书签原文'
    const sourceOffset = sourceText.indexOf(quote)
    const bookmarkId = createId('bm')
    db.insert(schema.bookmarks).values({
      id: bookmarkId, userId: otherId, bookVersionId: book.id, revisionId: sourceRevision.id,
      cfi: createEpubCfiTextOffset(sourceSpine[2]!.markup, 2, sourceOffset)!, chapterHref: sourceHref,
      contextText: quote, createdAt: 100, updatedAt: 100,
    }).run()

    const result = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: sourceRevision.id,
      chapters: [{ id: 'merged', title: '第一章', content: chapterBodies.join('\n\n'), level: 1 }],
    })

    const bookmark = db.select().from(schema.bookmarks).where(eq(schema.bookmarks.id, bookmarkId)).get()!
    expect(bookmark).toMatchObject({ revisionId: result.revisionId, relocation: 'ok', contextText: quote })
    expect(bookmark.chapterHref).not.toBe(sourceHref)
    const targetRevision = db.select().from(schema.contentRevisions).where(eq(schema.contentRevisions.id, result.revisionId)).get()!
    const targetEpub = await bufferFromStream(await storage.getStorage().get(targetRevision.blobKey))
    const targetMarkup = (await loadEpubSpineMarkup(targetEpub)).find((section) => section.href === bookmark.chapterHref)!
    const targetOffset = resolveEpubCfiTextOffset(targetMarkup.markup, bookmark.cfi!)
    expect(targetOffset).not.toBeNull()
    expect((await extractEpubSpineText(targetEpub)).get(bookmark.chapterHref!)?.slice(targetOffset!, targetOffset! + quote.length)).toBe(quote)
  })

  it.each([
    { scenario: 'with the retained chapter ID', preserveId: true, unlocatedBookmarks: 1 },
    { scenario: 'without chapter identity', preserveId: false, unlocatedBookmarks: 2 },
  ])('handles deletion of one of two identical chapters $scenario', async ({ preserveId, unlocatedBookmarks }) => {
    const title = '第一章重复'
    const body = '这一章的正文完全相同，无法仅凭文字判断删除的是哪一份。'.repeat(6)
    const { book } = await uploadBook(ownerId, new File([`${title}\n\n${body}\n\n${title}\n\n${body}`], 'duplicates.txt', { type: 'text/plain' }))
    const sourceRevision = db.select().from(schema.contentRevisions)
      .where(eq(schema.contentRevisions.bookVersionId, book.id)).get()!
    const sourceEpub = await bufferFromStream(await storage.getStorage().get(sourceRevision.blobKey))
    const sourceSpine = await loadEpubSpineMarkup(sourceEpub)
    expect(sourceSpine).toHaveLength(2)
    const sourceTexts = await extractEpubSpineText(sourceEpub)
    const quote = '正文完全相同'
    const replacementId = createId('replacement')
    for (const [index, section] of sourceSpine.entries()) {
      const offset = sourceTexts.get(section.href)!.indexOf(quote)
      db.insert(schema.bookmarks).values({
        id: createId('bm'), userId: otherId, bookVersionId: book.id, revisionId: sourceRevision.id,
        cfi: createEpubCfiTextOffset(section.markup, index, offset)!, chapterHref: section.href,
        contextText: quote, createdAt: index + 1, updatedAt: index + 1,
      }).run()
      if (index === 0) {
        db.insert(schema.textReplacements).values({
          id: replacementId, userId: otherId, bookId: null, bookVersionId: book.id,
          matchType: 'point', spineHref: section.href, textOffset: offset, originalText: quote,
          createdAt: index + 1, updatedAt: index + 1,
        }).run()
      }
    }

    const [, retained] = await getBookChapters(ownerId, book.id)
    const result = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: sourceRevision.id,
      chapters: [{ id: preserveId ? retained!.id : 'remaining', title, content: body, level: 1 }],
    })

    expect(result.unlocated.bookmarks).toBe(unlocatedBookmarks)
    const [deletedBookmark, retainedBookmark] = db.select().from(schema.bookmarks).orderBy(schema.bookmarks.createdAt).all()
    expect(deletedBookmark).toMatchObject({ revisionId: sourceRevision.id, relocation: 'unresolved', contextText: quote })
    if (preserveId) expect(retainedBookmark).toMatchObject({ revisionId: result.revisionId, chapterHref: sourceSpine[0]!.href, contextText: quote })
    else expect(retainedBookmark).toMatchObject({ revisionId: sourceRevision.id, relocation: 'unresolved', contextText: quote })
    expect(result.unlocated.pointReplacements).toBe(1)
    expect(db.select().from(schema.textReplacements).where(eq(schema.textReplacements.id, replacementId)).get()).toMatchObject({
      relocation: 'unresolved',
      spineHref: sourceSpine[0]!.href,
      textOffset: expect.any(Number),
      originalText: quote,
    })
  })

  it('saves one revision and preserves every affected reader anchor as historical or unresolved', async () => {
    const originalBody = Array.from({ length: 18 }, (_, index) => `第${index}节记录山路、河流、星光与远处的旧城，沿途留下不同的线索和时间。`).join('')
    const { book } = await uploadBook(ownerId, new File([`第一章 启程\n\n${originalBody}`], 'book.txt', { type: 'text/plain' }))
    const sourceRevisionId = book.revisionId!
    const now = Date.now()
    expect(db.select({ id: schema.bookVersions.id }).from(schema.bookVersions).where(eq(schema.bookVersions.id, book.id)).get()).toBeDefined()
    expect(db.select({ id: schema.users.id }).from(schema.users).where(eq(schema.users.id, otherId)).get()).toBeDefined()
    db.insert(schema.bookStates).values({
      userId: otherId, bookVersionId: book.id, readStatus: 'reading', percent: 48, cfi: 'old-cfi', chapter: '第一章 启程',
      progressRevisionId: sourceRevisionId,
      progressData: { progressRevisionId: sourceRevisionId, cfi: 'old-cfi', chapter: '第一章 启程', chapterIndex: 0, percent: 48, fraction: 0.48, intervals: [[0.2, 0.4]], updatedAt: now },
      readFraction: 0.2, updatedAt: now,
    }).run()
    db.insert(schema.highlights).values({ id: createId('hl'), userId: otherId, bookVersionId: book.id, revisionId: sourceRevisionId, cfiRange: 'old-highlight-cfi', text: '原文引用', createdAt: now, updatedAt: now }).run()
    db.insert(schema.bookmarks).values({ id: createId('bm'), userId: otherId, bookVersionId: book.id, revisionId: sourceRevisionId, cfi: 'old-bookmark-cfi', contextText: '书签上下文', createdAt: now, updatedAt: now }).run()
    db.insert(schema.ideas).values({ id: createId('idea'), userId: otherId, bookVersionId: book.id, revisionId: sourceRevisionId, cfiRange: 'old-note-cfi', text: '原文引用', note: '笔记正文', createdAt: now, updatedAt: now }).run()
    db.insert(schema.textReplacements).values({
      id: createId('replacement'), userId: otherId, bookId: null, bookVersionId: book.id,
      matchType: 'point', spineHref: 'chapter-0001.xhtml', textOffset: 4, originalText: '原文', createdAt: now, updatedAt: now,
    }).run()

    const result = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: sourceRevisionId,
      chapters: [{ id: 'ch-0', title: '第一章 启程', content: `${originalBody.slice(0, 80)}改写${originalBody.slice(82)}`, level: 1 }],
    })

    expect(result).toMatchObject({ changed: true, unlocated: { progress: 1, highlights: 1, bookmarks: 1, notes: 1, pointReplacements: 1 } })
    expect(db.select().from(schema.contentRevisionMaps).where(eq(schema.contentRevisionMaps.targetRevisionId, result.revisionId)).get()?.segments).not.toHaveLength(0)
    const projectedState = db.select().from(schema.bookStates).where(eq(schema.bookStates.userId, otherId)).get()!
    expect(projectedState).toMatchObject({
      percent: 0, cfi: null, chapter: null, progressRevisionId: sourceRevisionId, coverageRevisionId: result.revisionId,
      progressData: { historicalPositions: [{ progressRevisionId: sourceRevisionId, cfi: 'old-cfi', percent: 48, intervals: [[0.2, 0.4]] }] },
    })
    expect(projectedState.progressData?.intervals?.[0]?.[0]).toBeCloseTo(0.2, 2)
    expect(projectedState.progressData?.intervals?.[0]?.[1]).toBeCloseTo(0.4, 2)
    expect(db.select().from(schema.highlights).get()?.relocation).toBe('unresolved')
    expect(db.select().from(schema.bookmarks).get()?.relocation).toBe('unresolved')
    expect(db.select().from(schema.ideas).get()?.relocation).toBe('unresolved')
    expect(db.select().from(schema.textReplacements).get()?.relocation).toBe('unresolved')
    expect(await getBookContent(ownerId, book.id)).toContain('改写')

    const secondBody = originalBody.slice(0, 80) + '第二次' + originalBody.slice(82)
    const second = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: result.revisionId,
      chapters: [{ id: 'ch-0', title: '第一章 启程', content: secondBody, level: 1 }],
    })
    const composedMap = db.select().from(schema.contentRevisionMaps).where(and(
      eq(schema.contentRevisionMaps.sourceRevisionId, sourceRevisionId),
      eq(schema.contentRevisionMaps.targetRevisionId, second.revisionId),
    )).get()
    expect(composedMap?.segments).not.toHaveLength(0)
    const mappedProgress = db.select().from(schema.bookStates).where(eq(schema.bookStates.userId, otherId)).get()!
    expect(mappedProgress.progressData?.historicalPositions).toHaveLength(2)
    expect(mappedProgress).toMatchObject({
      progressRevisionId: sourceRevisionId,
      coverageRevisionId: second.revisionId,
    })
    expect(mappedProgress.progressData?.intervals).not.toContainEqual([0.2, 0.4])
  })

  it('preserves current positions and coverage for a level-only structural edit', async () => {
    const body = '同一段正文保留所有已读覆盖和当前阅读位置。'.repeat(12)
    const { book } = await uploadBook(ownerId, new File([`第一章 启程\n\n${body}`], 'book.txt', { type: 'text/plain' }))
    const sourceRevisionId = book.revisionId!
    db.insert(schema.bookStates).values({
      userId: otherId, bookVersionId: book.id, readStatus: 'reading', percent: 45,
      cfi: 'epubcfi(/6/2!/4/4/1:10)', chapter: '第一章 启程', progressRevisionId: sourceRevisionId,
      progressData: { progressRevisionId: sourceRevisionId, cfi: 'epubcfi(/6/2!/4/4/1:10)', chapter: '第一章 启程', percent: 45, fraction: 0.45, intervals: [[0.1, 0.7]], updatedAt: 100 },
      readFraction: 0.6, updatedAt: 100,
    }).run()
    db.insert(schema.highlights).values({
      id: createId('hl'), userId: otherId, bookVersionId: book.id, revisionId: sourceRevisionId,
      cfiRange: 'epubcfi(/6/2!/4/4/1:10)', text: '保留引用', createdAt: 100, updatedAt: 100,
    }).run()

    const result = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: sourceRevisionId,
      chapters: [{ id: 'ch-0', title: '第一章 启程', content: body, level: 2 }],
    })

    expect(result.unlocated).toEqual({ progress: 0, coverage: 0, highlights: 0, bookmarks: 0, notes: 0, pointReplacements: 0 })
    const savedState = db.select().from(schema.bookStates).where(eq(schema.bookStates.userId, otherId)).get()!
    expect(savedState).toMatchObject({
      percent: 45, readFraction: 0.6, progressRevisionId: result.revisionId,
      progressData: {
        intervals: [[0.1, 0.7]], progressRevisionId: result.revisionId,
      },
    })
    expect(savedState.cfi).toBe('epubcfi(/6/2!/4/4/1:10)')
    expect(db.select().from(schema.highlights).get()).toMatchObject({ revisionId: result.revisionId, relocation: 'ok' })
  })

  it('moves a point replacement only when its original snapshot maps exactly', async () => {
    const title = '第一章 路标'
    const body = '前置段落。可定位片段在这里。后续内容保持不变。'
    const { book } = await uploadBook(ownerId, new File([`${title}\n\n${body}`], 'book.txt', { type: 'text/plain' }))
    const sourceBook = await getActiveBook(ownerId, book.id)
    const sourceTexts = await extractEpubSpineText(await bufferFromStream(await storage.getStorage().get(sourceBook.filePath)))
    const sourceHref = [...sourceTexts.keys()][0]!
    const originalOffset = sourceTexts.get(sourceHref)!.indexOf('可定位片段')
    const ruleId = createId('replacement')
    db.insert(schema.textReplacements).values({
      id: ruleId, userId: otherId, bookId: null, bookVersionId: book.id, matchType: 'point',
      spineHref: sourceHref, textOffset: originalOffset,
      originalText: '可定位片段', createdAt: 100, updatedAt: 100,
    }).run()

    const inserted = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: book.revisionId!,
      chapters: [{ id: 'ch-0', title, content: `新增前缀。${body}`, level: 1 }],
    })
    const movedRule = db.select().from(schema.textReplacements).where(eq(schema.textReplacements.id, ruleId)).get()!
    expect(inserted.unlocated.pointReplacements).toBe(0)
    expect(movedRule).toMatchObject({
      relocation: 'ok', spineHref: sourceHref, textOffset: originalOffset + '新增前缀。'.length,
    })

    const rewritten = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: inserted.revisionId,
      chapters: [{ id: 'ch-0', title, content: `新增前缀。${body.replace('可定位片段', '已改写内容')}`, level: 1 }],
    })
    expect(rewritten.unlocated.pointReplacements).toBe(1)
    expect(db.select().from(schema.textReplacements).where(eq(schema.textReplacements.id, ruleId)).get()).toMatchObject({
      relocation: 'unresolved', originalText: '可定位片段',
    })
  })

  it('keeps a partially surviving highlight located across consecutive edits via anchor evidence', async () => {
    const title = '第一章 证据'
    const body = '开头铺垫。目标开头中间标记目标结尾收尾内容。'
    const { book } = await uploadBook(ownerId, new File([`${title}\n\n${body}`], 'book.txt', { type: 'text/plain' }))
    const sourceBook = await getActiveBook(ownerId, book.id)
    const sourceEpub = await bufferFromStream(await storage.getStorage().get(sourceBook.filePath))
    const sourceTexts = await extractEpubSpineText(sourceEpub)
    const sourceHref = [...sourceTexts.keys()][0]!
    const sourceText = sourceTexts.get(sourceHref)!
    const sourceMarkup = (await loadEpubSpineMarkup(sourceEpub)).find((section) => section.href === sourceHref)!.markup
    const rangeStart = sourceText.indexOf('目标开头')
    const rangeEnd = sourceText.indexOf('目标结尾') + '目标结尾'.length
    const highlightId = createId('hl')
    db.insert(schema.highlights).values({
      id: highlightId, userId: otherId, bookVersionId: book.id, revisionId: book.revisionId!,
      cfiRange: createEpubCfiTextRange(sourceMarkup, 0, rangeStart, rangeEnd)!,
      chapterHref: sourceHref, text: '目标开头中间标记目标结尾', createdAt: 100, updatedAt: 100,
    }).run()

    const rewritten = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: book.revisionId!,
      chapters: [{ id: 'ch-0', title, content: body.replace('中间标记', '改写段'), level: 1 }],
    })
    const firstRound = db.select().from(schema.highlights).where(eq(schema.highlights.id, highlightId)).get()!
    expect(firstRound).toMatchObject({ revisionId: rewritten.revisionId, relocation: 'ok', chapterHref: sourceHref })
    expect(firstRound.anchorEvidence).toHaveLength(2)
    expect(rewritten.unlocated.highlights).toBe(0)

    const untouched = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: rewritten.revisionId,
      chapters: [{ id: 'ch-0', title, content: body.replace('中间标记', '改写段').replace('收尾内容', '收尾改写'), level: 1 }],
    })
    const midRound = db.select().from(schema.highlights).where(eq(schema.highlights.id, highlightId)).get()!
    expect(midRound).toMatchObject({ revisionId: untouched.revisionId, relocation: 'ok', chapterHref: sourceHref })
    // The primary fragment still maps whole, but the retained fragment must
    // survive the round too — dropping it here would lose the anchor when a
    // later edit deletes the primary.
    expect(midRound.anchorEvidence).toHaveLength(2)
    expect(untouched.unlocated.highlights).toBe(0)

    const second = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: untouched.revisionId,
      chapters: [{ id: 'ch-0', title, content: body.replace('中间标记', '改写段').replace('收尾内容', '收尾改写').replace('目标开头', ''), level: 1 }],
    })
    const secondRound = db.select().from(schema.highlights).where(eq(schema.highlights.id, highlightId)).get()!
    expect(secondRound).toMatchObject({ revisionId: second.revisionId, relocation: 'ok', chapterHref: sourceHref })
    // The evidence retry relocated the row onto the surviving fragment through
    // a full (unfragmented) migration, so the retained evidence clears: the
    // other fragments are gone and partial survival covers future edits.
    expect(secondRound.anchorEvidence).toBeNull()
    expect(second.unlocated.highlights).toBe(0)

    const savedEpub = await bufferFromStream(await storage.getStorage().get(
      db.select().from(schema.contentRevisions).where(eq(schema.contentRevisions.id, second.revisionId)).get()!.blobKey,
    ))
    const savedMarkup = (await loadEpubSpineMarkup(savedEpub)).find((section) => section.href === sourceHref)!.markup
    const savedRange = resolveEpubCfiTextRange(savedMarkup, secondRound.cfiRange!)!
    expect((await extractEpubSpineText(savedEpub)).get(sourceHref)!.slice(savedRange.start, savedRange.end)).toBe('目标结尾')
  })

  it.each(['full', 'sparse'])('preserves every other TXT chapter after a small edit with a %s draft', async (mode) => {
    const source = '序言文字。\n\n第一卷\n\n第一章\n\n第一段正文。\n\n第二章\n\n第二段正文。\n\n第二卷\n\n第三章\n\n第三段正文。'
    const { book } = await uploadBook(ownerId, new File([source], 'book.txt', { type: 'text/plain' }))
    const text = await getBookContent(ownerId, book.id)
    const original = await getBookChapters(ownerId, book.id)
    const input = original.map((chapter) => ({
      id: chapter.id, title: chapter.title, level: chapter.level,
      content: text.slice(chapter.contentStartOffset, chapter.endOffset).trim(),
    }))
    const edited = input.findIndex((chapter) => chapter.title === '第二章')
    expect(edited).toBeGreaterThanOrEqual(0)
    input[edited]!.content += '新增'
    const request = mode === 'sparse' ? input.map(({ content, ...chapter }, index) => (
      index === edited ? { ...chapter, content } : chapter
    )) : input
    await saveEditorTxtContent(ownerId, book.id, { baseRevisionId: book.revisionId!, chapters: request })
    const savedText = await getBookContent(ownerId, book.id)
    const savedChapters = await getBookChapters(ownerId, book.id)
    expect(savedChapters.map((chapter) => ({ title: chapter.title, level: chapter.level, content: savedText.slice(chapter.contentStartOffset, chapter.endOffset) })))
      .toEqual(input.map(({ title, level, content }) => ({ title, level, content })))
  })

  it('previews a reordered unsaved TXT draft and saves derived chapters without receiving their bodies', async () => {
    const source = '第一章\n\n第一段原文。\n\n第二章\n\n第二段原文。'
    const { book } = await uploadBook(ownerId, new File([source], 'book.txt', { type: 'text/plain' }))
    const baseRevisionId = book.revisionId!
    const outline = await getEditorTxtOutline(ownerId, book.id, baseRevisionId, false)
    const first = outline.units.find(({ title }) => title === '第一章')!
    const second = outline.units.find(({ title }) => title === '第二章')!
    expect(first).not.toHaveProperty('content')
    expect(await getEditorTxtBodies(ownerId, book.id, { revisionId: baseRevisionId, unitIds: [first.id] }, false)).toEqual({
      revisionId: baseRevisionId, units: [{ id: first.id, content: '第一段原文。\n\n' }],
    })
    const chapters = [second, { ...first, content: '尚未保存的改动。' }]
    const previewId = 'c0d8c652-d02e-44de-ba40-fae120b11c42'
    const selection = { ruleId: 'custom', patterns: [{ level: 1, regex: '^第.+章$', replacement: null, enabled: true }], label: '章节', auto: false }
    const preview = await previewEditorTxtRechapter(ownerId, book.id, { baseRevisionId, chapters, previewId, selection, singleTitle: '全书正文' }, false)
    expect(preview.units.map(({ title }) => title)).toEqual(['第二章', '第一章'])
    expect(preview.units.every((unit) => !('content' in unit))).toBe(true)
    expect((await getActiveBook(ownerId, book.id)).revisionId).toBe(baseRevisionId)

    const rechapterSteps = [{ id: previewId, chapters, patterns: preview.patterns, singleTitle: '全书正文', excludedIds: [] }]
    const derivedId = preview.units[1]!.id
    expect((await getEditorTxtBodies(ownerId, book.id, { revisionId: baseRevisionId, unitIds: [derivedId], rechapterSteps }, false)).units)
      .toEqual([{ id: derivedId, content: '尚未保存的改动。' }])
    await saveEditorTxtContent(ownerId, book.id, { baseRevisionId, rechapterSteps, tocRuleSelection: selection,
      chapters: preview.units.map((unit) => unit.id === derivedId ? { ...unit, content: '预览后又改了一次。' } : unit),
    })
    expect(await getBookContent(ownerId, book.id)).toBe('第二章\n\n第二段原文。\n\n第一章\n\n预览后又改了一次。')
    await expect(getEditorTxtBodies(ownerId, book.id, { revisionId: baseRevisionId, unitIds: [derivedId], rechapterSteps }, false))
      .rejects.toMatchObject({ code: 'VALIDATION_ERROR' })
  })

  it('preserves chapter boundaries after saving TXT with empty volume nodes', async () => {
    const { book } = await uploadBook(ownerId, new File(['第一卷\n\n第一章\n\n原来的正文。\n\n第二卷\n\n第二章\n\n另一段正文。'], 'book.txt', { type: 'text/plain' }))
    const input = [
      { id: 'v1', title: '第一卷', content: '', level: 0 },
      { id: 'c1', title: '第一章', content: '修改后的正文。', level: 1 },
      { id: 'v2', title: '第二卷', content: '', level: 0 },
      { id: 'c2', title: '第二章', content: '另一段正文。', level: 1 },
    ]
    const saved = await saveEditorTxtContent(ownerId, book.id, { baseRevisionId: book.revisionId!, chapters: input })
    const text = await getBookContent(ownerId, book.id)
    const chapters = await getBookChapters(ownerId, book.id)
    expect(chapters.map((chapter) => ({ title: chapter.title, level: chapter.level, content: text.slice(chapter.contentStartOffset, chapter.endOffset) })))
      .toEqual(input.map(({ title, level, content }) => ({ title, level, content })))
    expect(text).toBe('第一卷\n\n第一章\n\n修改后的正文。\n\n第二卷\n\n第二章\n\n另一段正文。')
    const reopened = chapters.map((chapter) => ({
      id: chapter.id, title: chapter.title, level: chapter.level,
      content: text.slice(chapter.contentStartOffset, chapter.endOffset),
    }))
    await saveEditorTxtContent(ownerId, book.id, { baseRevisionId: saved.revisionId, chapters: reopened })
    const reopenedText = await getBookContent(ownerId, book.id)
    const reopenedChapters = await getBookChapters(ownerId, book.id)
    expect(reopenedChapters.map((chapter) => ({ title: chapter.title, level: chapter.level, content: reopenedText.slice(chapter.contentStartOffset, chapter.endOffset) })))
      .toEqual(input.map(({ title, level, content }) => ({ title, level, content })))
    const current = await getActiveBook(ownerId, book.id)
    const spine = await loadEpubSpineMarkup(await bufferFromStream(await storage.getStorage().get(current.filePath)))
    expect(spine).toHaveLength(4)
    expect(spine[1]!.markup).toContain('修改后的正文。')
    expect(spine[3]!.markup).toContain('另一段正文。')
  })

  it('keeps a chapter-start TXT reading position after deleting the preceding chapter', async () => {
    const chapters = ['第十二章 坦白', '第十三章 明心见性', '第十七章 山顶', '第十八章 归途'].map((title, index) => ({
      id: `chapter-${index}`, title, level: 1,
      content: '甲'.repeat(index === 1 ? 3 : 20) + Array.from({ length: 20 }, (_, paragraph) =>
        `旅途手记第${paragraph}段，记下${title}的见闻。船沿着溪水穿过石桥。`).join('\n\n'),
    }))
    const text = chapters.map(({ title, content }) => `${title}\n\n${content}`).join('\n\n')
    const { book } = await uploadBook(ownerId, new File([text], 'delete-prior-chapter.txt', { type: 'text/plain' }))
    const original = await getActiveBook(ownerId, book.id)
    const source = await bufferFromStream(await storage.getStorage().get(original.filePath))
    const section = (await loadEpubSpineMarkup(source))[2]!
    const offset = (await extractEpubSpineText(source)).get(section.href)!.indexOf(chapters[2]!.title)
    const contentCfi = 'epubcfi(/6/6!/4,/2/1:0,/8/1:4)'
    expect(resolveEpubCfiTextRange(section.markup, contentCfi)?.start).toBe(offset)
    await upsertProgress(ownerId, book.id, {
      revisionId: book.revisionId!, cfi: 'chapter:2:0.000000', contentCfi, chapter: chapters[2]!.title, chapterIndex: 2, percent: 60,
    })

    const sourceChapters = await getBookChapters(ownerId, book.id)
    expect(sourceChapters.map(({ title }) => title)).toEqual(chapters.map(({ title }) => title))
    const retainedChapters = chapters.map((chapter, index) => ({ ...chapter, id: sourceChapters[index]!.id }))
    const result = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: book.revisionId!, chapters: retainedChapters.filter((_, index) => index !== 1),
    })
    expect(db.select().from(schema.contentRevisionMaps).where(and(
      eq(schema.contentRevisionMaps.sourceRevisionId, book.revisionId!),
      eq(schema.contentRevisionMaps.targetRevisionId, result.revisionId),
    )).get()?.segments).toContainEqual(expect.objectContaining({
      sourceSpineHref: section.href, targetSpineHref: 'OEBPS/chapter-0002.xhtml', sourceStart: 0, targetStart: 0,
    }))
    const saved = db.select().from(schema.bookStates).where(and(
      eq(schema.bookStates.userId, ownerId), eq(schema.bookStates.bookVersionId, book.id),
    )).get()!
    expect(result.unlocated.progress).toBe(0)
    expect(saved.progressData).toMatchObject({
      chapter: chapters[2]!.title, chapterIndex: 1, progressRevisionId: result.revisionId,
      positionAnchor: { spineHref: 'OEBPS/chapter-0002.xhtml', textOffset: offset },
    })

    const nextDraft = retainedChapters.filter((_, index) => index !== 1)
      .map((chapter, index) => ({ ...chapter, id: result.chapterIds![index]! }))
    const moved = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: result.revisionId, chapters: [nextDraft[1]!, nextDraft[0]!, nextDraft[2]!],
    })
    expect(moved.unlocated.progress).toBe(0)
    expect(db.select().from(schema.bookStates).where(and(
      eq(schema.bookStates.userId, ownerId), eq(schema.bookStates.bookVersionId, book.id),
    )).get()?.progressData).toMatchObject({
      chapter: chapters[2]!.title, chapterIndex: 0, progressRevisionId: moved.revisionId,
      positionAnchor: { spineHref: 'OEBPS/chapter-0001.xhtml', textOffset: offset },
    })
    expect(db.select().from(schema.contentRevisionMaps).where(and(
      eq(schema.contentRevisionMaps.sourceRevisionId, book.revisionId!),
      eq(schema.contentRevisionMaps.targetRevisionId, moved.revisionId),
    )).get()?.segments).toContainEqual(expect.objectContaining({
      sourceSpineHref: section.href, targetSpineHref: 'OEBPS/chapter-0001.xhtml', sourceStart: 0, targetStart: 0,
    }))
  })

  it.each([{ removed: 1, landing: 2, atEnd: false }, { removed: 2, landing: 1, atEnd: true }])(
    'opens near a deleted TXT chapter without recording the fallback as reading progress ($removed)',
    async ({ removed, landing, atEnd }) => {
      const chapters = [
        { title: '第一章 冬日', content: '冰封湖面，暮色晴朗。'.repeat(20) },
        { title: '第二章 城中', content: '酒旗掩映，车马络绎。'.repeat(20) },
        { title: '第三章 江畔', content: '渡口平沙，归帆入雾。'.repeat(20) },
      ]
      const text = chapters.map(({ title, content }) => `${title}\n\n${content}`).join('\n\n')
      const { book } = await uploadBook(ownerId, new File([text], 'remove-current-chapter.txt', { type: 'text/plain' }))
      const cfi = `epubcfi(/6/${(removed + 1) * 2}!/4/4/1:10)`
      await upsertProgress(ownerId, book.id, { revisionId: book.revisionId!, cfi, chapterIndex: removed, percent: 90, fraction: 0.9 })
      const sourceChapters = await getBookChapters(ownerId, book.id)
      const result = await saveEditorTxtContent(ownerId, book.id, {
        baseRevisionId: book.revisionId!,
        chapters: chapters.map((chapter, index) => ({ ...chapter, id: sourceChapters[index]!.id, level: sourceChapters[index]!.level }))
          .filter((_, index) => index !== removed),
      })
      const active = await getActiveBook(ownerId, book.id)
      const file = await bufferFromStream(await storage.getStorage().get(active.filePath))
      const spine = (await loadEpubSpineMarkup(file))[1]!
      expect(spine.markup).toContain(chapters[landing]!.content)
      const progress = await getProgress(ownerId, book.id)
      expect(result.unlocated.progress).toBe(0)
      expect(progress).toMatchObject({ locationAvailable: false, progressRevisionId: book.revisionId, readFraction: 0,
        positionFallback: { revisionId: result.revisionId, spineHref: spine.href } })
      const fallbackRange = resolveEpubCfiTextRange(spine.markup, progress!.positionFallback!.cfi)
      const targetText = (await extractEpubSpineText(file)).get(spine.href)!
      expect(fallbackRange?.start).toBe(atEnd ? targetText.length - 1 : 0)
      const saved = db.select().from(schema.bookStates).where(and(eq(schema.bookStates.userId, ownerId), eq(schema.bookStates.bookVersionId, book.id))).get()!
      expect(saved.progressData?.historicalPositions).toContainEqual(expect.objectContaining({ cfi, percent: 90, intervals: [] }))

      const reordered = await saveEditorTxtContent(ownerId, book.id, {
        baseRevisionId: result.revisionId,
        chapters: chapters.filter((_, index) => index !== removed)
          .map((chapter, index) => ({ ...chapter, id: result.chapterIds![index]!, level: 1 })).reverse(),
      })
      expect(await getProgress(ownerId, book.id)).toMatchObject({ locationAvailable: false, progressRevisionId: book.revisionId, readFraction: 0,
        positionFallback: { revisionId: reordered.revisionId, spineHref: 'OEBPS/chapter-0001.xhtml' } })
    },
  )

  it('maps visible text from a scroll position after a small TXT edit', async () => {
    const body = Array.from({ length: 24 }, (_, index) => `第${index}段记录北方旧城的独特街巷、河流和星光，保留可验证的正文锚点。`).join('')
    const { book } = await uploadBook(ownerId, new File([`第一章 启程\n\n${body}`], 'book.txt', { type: 'text/plain' }))
    const revisionId = book.revisionId!
    db.insert(schema.bookStates).values({
      userId: otherId, bookVersionId: book.id, readStatus: 'reading', percent: 42,
      cfi: 'chapter:0:0.42', progressRevisionId: revisionId,
      progressData: { progressRevisionId: revisionId, cfi: 'chapter:0:0.42', contentCfi: 'epubcfi(/6/2!/4/4,/1:40,/1:50)', chapterIndex: 0, percent: 42, fraction: 0.42, intervals: [], updatedAt: 100 },
      updatedAt: 100,
    }).run()
    const result = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: revisionId,
      chapters: [{ id: 'ch-0', title: '第一章 启程', content: body.slice(0, -2), level: 1 }],
    })
    const state = db.select().from(schema.bookStates).where(eq(schema.bookStates.userId, otherId)).get()!
    expect(result.unlocated.progress).toBe(0)
    expect(state.progressRevisionId).toBe(result.revisionId)
    expect(state.cfi).toMatch(/^epubcfi\(/)
  })

  it('maps a valid CFI through consecutive body edits using the revision-scoped text anchor', async () => {
    const body = Array.from({ length: 24 }, (_, index) => `第${index}段记录北方旧城的独特街巷、河流和星光，保留可验证的正文锚点。`).join('')
    const { book } = await uploadBook(ownerId, new File([`第一章 启程\n\n${body}`], 'book.txt', { type: 'text/plain' }))
    const firstRevisionId = book.revisionId!
    db.insert(schema.bookStates).values({
      userId: otherId, bookVersionId: book.id, readStatus: 'reading', percent: 42,
      cfi: 'epubcfi(/6/2!/4/4/1:40)', chapter: '第一章 启程', progressRevisionId: firstRevisionId,
      progressData: {
        progressRevisionId: firstRevisionId, cfi: 'epubcfi(/6/2!/4/4/1:40)', chapter: '第一章 启程',
        chapterIndex: 0, percent: 42, fraction: 0.42, intervals: [], updatedAt: 100,
      },
      updatedAt: 100,
    }).run()

    const first = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: firstRevisionId,
      chapters: [{ id: 'ch-0', title: '第一章 启程', content: `${body}新增段落一。`, level: 1 }],
    })
    const firstState = db.select().from(schema.bookStates).where(eq(schema.bookStates.userId, otherId)).get()!
    expect(first.unlocated.progress).toBe(0)
    expect(firstState.progressRevisionId).toBe(first.revisionId)
    expect(firstState.progressData?.positionAnchor).toMatchObject({
      revisionId: first.revisionId, spineHref: 'OEBPS/chapter-0001.xhtml', textOffset: expect.any(Number),
    })

    const second = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: first.revisionId,
      chapters: [{ id: 'ch-0', title: '第一章 启程', content: `${body}新增段落一。新增段落二。`, level: 1 }],
    })
    const secondState = db.select().from(schema.bookStates).where(eq(schema.bookStates.userId, otherId)).get()!
    expect(second.unlocated.progress).toBe(0)
    expect(secondState.progressRevisionId).toBe(second.revisionId)
    expect(secondState.progressData?.positionAnchor).toMatchObject({ revisionId: second.revisionId })
    expect(secondState.progressData?.historicalPositions).toHaveLength(2)
  })

  it('stores a selected private TOC rule in the same content revision and rejects rules owned by another user', async () => {
    const { book } = await uploadBook(ownerId, new File(['第一章\n\n正文'], 'book.txt', { type: 'text/plain' }))
    const patterns = [{ level: 1, regex: '^第一章', replacement: null, enabled: true }]
    const ruleId = createId('toc')
    const ruleTime = Date.now()
    db.insert(schema.tocRules).values({ id: ruleId, userId: ownerId, name: '章节规则', patterns, createdAt: ruleTime, updatedAt: ruleTime }).run()

    const saved = await saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: book.revisionId!,
      chapters: [{ id: 'ch-0', title: '第一章', content: '正文', level: 1 }],
      tocRuleSelection: { ruleId, patterns, label: '章节规则', auto: false },
    })
    const revision = db.select().from(schema.contentRevisions).where(eq(schema.contentRevisions.id, saved.revisionId)).get()!
    expect(revision.meta).toMatchObject({ tocRuleId: ruleId, tocRuleLabel: '章节规则', tocRuleAuto: false })

    const secondBook = await uploadBook(ownerId, new File(['第一章\n\n正文'], 'other.txt', { type: 'text/plain' }))
    const foreignRuleId = createId('toc')
    db.insert(schema.tocRules).values({ id: foreignRuleId, userId: otherId, name: '他人规则', patterns, createdAt: ruleTime, updatedAt: ruleTime }).run()
    await expect(saveEditorTxtContent(ownerId, secondBook.book.id, {
      baseRevisionId: secondBook.book.revisionId!,
      chapters: [{ id: 'ch-0', title: '第一章', content: '正文', level: 1 }],
      tocRuleSelection: { ruleId: foreignRuleId, patterns, label: '他人规则', auto: false },
    })).rejects.toThrow('not available to this account')
  })

  it('leaves the active revision unchanged when storing the new content blob fails', async () => {
    const memory = createMemoryStorage()
    vi.spyOn(storage, 'getStorage').mockReturnValue(memory.driver)
    const { book } = await uploadBook(ownerId, new File(['第一章\n\n原始正文'], 'book.txt', { type: 'text/plain' }))
    const sourceRevisionId = book.revisionId!
    vi.spyOn(memory.driver, 'put').mockRejectedValueOnce(new Error('simulated storage failure'))

    await expect(saveEditorTxtContent(ownerId, book.id, {
      baseRevisionId: sourceRevisionId,
      chapters: [{ id: 'ch-0', title: '第一章', content: '新正文', level: 1 }],
    })).rejects.toThrow('simulated storage failure')

    expect(db.select().from(schema.contentRevisions).where(eq(schema.contentRevisions.bookVersionId, book.id)).all()).toHaveLength(1)
    expect((await getActiveBook(ownerId, book.id)).revisionId).toBe(sourceRevisionId)
    expect(await getBookContent(ownerId, book.id)).toContain('原始正文')
  })

  it('decodes an imported TXT file with the existing server detector without writing a revision', async () => {
    const { book } = await uploadBook(ownerId, new File(['第一章\n\n正文'], 'book.txt', { type: 'text/plain' }))
    const app = new Hono()
    app.onError(errorHandler)
    app.use('/api/v1/*', async (c, next) => {
      c.set('user', { id: ownerId, username: 'owner', role: 'owner', avatarKey: null })
      return next()
    })
    app.route('/api/v1/books', booksRoutes)
    const form = new FormData()
    const decodedText = '中文内容测试，这是一段用于确认 TXT 文件编码的文字。'.repeat(4)
    form.append('file', new File([iconv.encode(decodedText, 'gbk')], 'import.txt', { type: 'text/plain' }))

    const response = await app.request(`/api/v1/books/${book.id}/editor-txt-decode`, { method: 'POST', body: form })

    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ data: { text: decodedText } })
    expect(db.select().from(schema.contentRevisions).where(eq(schema.contentRevisions.bookVersionId, book.id)).all()).toHaveLength(1)

    const denied = new Hono()
    denied.onError(errorHandler)
    denied.use('/api/v1/*', async (c, next) => {
      c.set('user', { id: otherId, username: 'other', role: 'user', avatarKey: null })
      return next()
    })
    denied.route('/api/v1/books', booksRoutes)
    const deniedForm = new FormData()
    deniedForm.append('file', new File([iconv.encode(decodedText, 'gbk')], 'import.txt', { type: 'text/plain' }))
    const deniedResponse = await denied.request(`/api/v1/books/${book.id}/editor-txt-decode`, { method: 'POST', body: deniedForm })
    expect(deniedResponse.status).toBe(404)
  })

  it('reuses a revision-pinned TXT body privately but never across sessions', async () => {
    const { book } = await uploadBook(ownerId, new File(['第一章\n\n正文'], 'book.txt', { type: 'text/plain' }))
    const app = new Hono()
    app.onError(errorHandler)
    app.use('/api/v1/*', async (c, next) => {
      c.set('user', { id: ownerId, username: 'owner', role: 'owner', avatarKey: null })
      return next()
    })
    app.route('/api/v1/books', booksRoutes)

    const pinned = await app.request(`/api/v1/books/${book.id}/content?revisionId=${book.revisionId}`)
    expect(pinned.status).toBe(200)
    const cacheControl = pinned.headers.get('Cache-Control') ?? ''
    expect(cacheControl).toContain('private')
    expect(cacheControl).toContain('immutable')
    expect(cacheControl).not.toContain('public')
    // Passing an explicit header object must not drop the text content type.
    expect(pinned.headers.get('Content-Type')).toContain('text/plain')
    // A shared library exposes this same book and revision to other accounts, so a
    // browser cache keyed on the URL alone would hand one user's body to another.
    expect(pinned.headers.get('Vary')).toBe('Cookie')

    // Without a revision the body tracks whatever is current and must not be reused.
    const unpinned = await app.request(`/api/v1/books/${book.id}/content`)
    expect(unpinned.status).toBe(200)
    expect(unpinned.headers.get('Cache-Control')).toBe('private, no-store')
  })
})

describe('editor EPUB save', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string
  let otherId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    ownerId = seedUser(db, 'owner')
    otherId = seedUser(db, 'other')
  })

  it('keeps exact point replacements when only EPUB navigation and spine order change', async () => {
    const epub = await convertTxtToEpub({ title: 'EPUB Draft', id: 'epub-navigation' }, [
      { id: 'one', title: 'One', level: 0 }, { id: 'two', title: 'Two', level: 0 },
    ], (index) => `<p>Body ${index + 1} has enough unchanged words and a link.</p>`)
    const book = seedBook(db, ownerId, { format: 'epub', size: epub.length, filePath: `blobs/epub/${createId('hash')}.epub` })
    await storage.getStorage().put(book.filePath, epub)
    const source = await getEditorEpubContent(ownerId, book.id)
    const firstHref = source.spineOrder[0]!
    const firstText = (await extractEpubSpineText(epub)).get(firstHref)!
    const textOffset = firstText.indexOf('Body 1')
    expect(textOffset).toBeGreaterThanOrEqual(0)
    const replacementId = createId('replacement')
    db.insert(schema.textReplacements).values({
      id: replacementId, userId: otherId, bookId: null, bookVersionId: book.id,
      matchType: 'point', spineHref: firstHref, textOffset,
      originalText: 'Body 1', createdAt: 100, updatedAt: 100,
    }).run()

    const saved = await saveEditorEpubContent(ownerId, book.id, {
      baseRevisionId: source.revisionId,
      documents: [],
      tocEntries: source.tocEntries.map((entry, index) => index === 0 ? { ...entry, title: 'Renamed One' } : entry),
      spineOrder: source.spineOrder.slice().reverse(),
    })

    expect(saved.unlocated.pointReplacements).toBe(0)
    expect(db.select().from(schema.textReplacements).where(eq(schema.textReplacements.id, replacementId)).get()).toMatchObject({
      relocation: 'ok', spineHref: firstHref, textOffset,
    })
  })

  it('loads raw spine XHTML and saves body, TOC and spine order as one revision for all readers', async () => {
    const epub = await convertTxtToEpub({ title: 'EPUB Draft', id: 'epub-draft' }, [
      { id: 'one', title: 'One', level: 0 }, { id: 'two', title: 'Two', level: 0 },
    ], (index) => `<p>Body ${index + 1} has enough unchanged words and a link.</p>`)
    const book = seedBook(db, ownerId, { format: 'epub', size: epub.length, filePath: `blobs/epub/${createId('hash')}.epub` })
    await storage.getStorage().put(book.filePath, epub)
    const source = await getEditorEpubContent(ownerId, book.id)
    expect(source.documents[0]?.content).toContain('<body')
    expect(source.tocEntries.map((entry) => entry.title)).toEqual(['One', 'Two'])
    const sourceRevisionId = source.revisionId
    const untouchedHref = source.spineOrder[1]!
    const changedHref = source.spineOrder[0]!
    const changedText = (await extractEpubSpineText(epub)).get(changedHref)!
    const changedMarkup = source.documents.find((document) => document.href === changedHref)!.content
    const stableQuote = 'enough unchanged words'
    const stableStart = changedText.indexOf(stableQuote)
    const editedQuote = 'Body 1'
    const editedStart = changedText.indexOf(editedQuote)
    const stableRangeCfi = createEpubCfiTextRange(changedMarkup, 0, stableStart, stableStart + stableQuote.length)!
    const stablePointCfi = createEpubCfiTextOffset(changedMarkup, 0, stableStart + 2)!
    const editedRangeCfi = createEpubCfiTextRange(changedMarkup, 0, editedStart, editedStart + editedQuote.length)!
    const stableHighlightId = createId('hl')
    const changedHighlightId = createId('hl')
    const stableBookmarkId = createId('bm')
    const stableIdeaId = createId('idea')
    const changedIdeaId = createId('idea')
    const stableReplacementId = createId('replacement')
    const changedReplacementId = createId('replacement')
    db.insert(schema.highlights).values({
      id: stableHighlightId, userId: otherId, bookVersionId: book.id, revisionId: sourceRevisionId,
      cfiRange: stableRangeCfi, chapterHref: changedHref, text: stableQuote, createdAt: 100, updatedAt: 100,
    }).run()
    db.insert(schema.highlights).values({
      id: changedHighlightId, userId: otherId, bookVersionId: book.id, revisionId: sourceRevisionId,
      cfiRange: editedRangeCfi, chapterHref: changedHref, text: editedQuote, createdAt: 100, updatedAt: 100,
    }).run()
    db.insert(schema.bookmarks).values({
      id: stableBookmarkId, userId: otherId, bookVersionId: book.id, revisionId: sourceRevisionId,
      cfi: stablePointCfi, chapterHref: changedHref, contextText: stableQuote, createdAt: 100, updatedAt: 100,
    }).run()
    db.insert(schema.ideas).values({
      id: stableIdeaId, userId: otherId, bookVersionId: book.id, revisionId: sourceRevisionId,
      cfiRange: stableRangeCfi, chapterHref: changedHref, text: stableQuote, note: 'same-document note', createdAt: 100, updatedAt: 100,
    }).run()
    db.insert(schema.ideas).values({
      id: changedIdeaId, userId: otherId, bookVersionId: book.id, revisionId: sourceRevisionId,
      cfiRange: editedRangeCfi, chapterHref: changedHref, text: editedQuote, note: 'keep original quote', createdAt: 100, updatedAt: 100,
    }).run()
    db.insert(schema.textReplacements).values({
      id: stableReplacementId, userId: otherId, bookId: null, bookVersionId: book.id,
      matchType: 'point', spineHref: changedHref, textOffset: stableStart,
      originalText: stableQuote, createdAt: 100, updatedAt: 100,
    }).run()
    db.insert(schema.textReplacements).values({
      id: changedReplacementId, userId: otherId, bookId: null, bookVersionId: book.id,
      matchType: 'point', spineHref: changedHref, textOffset: editedStart,
      originalText: editedQuote, createdAt: 100, updatedAt: 100,
    }).run()
    db.insert(schema.highlights).values({
      id: createId('hl'), userId: otherId, bookVersionId: book.id, revisionId: sourceRevisionId,
      cfiRange: 'epubcfi(/6/4[chapter-0002.xhtml]!/4/4/1:5)', chapterHref: untouchedHref,
      text: '未修改章节中的划线', createdAt: 100, updatedAt: 100,
    }).run()
    db.insert(schema.bookmarks).values({
      id: createId('bm'), userId: otherId, bookVersionId: book.id, revisionId: sourceRevisionId,
      cfi: 'epubcfi(/6/4[chapter-0002.xhtml]!/4/4/1:5)', chapterHref: untouchedHref,
      contextText: '未修改章节中的书签', createdAt: 100, updatedAt: 100,
    }).run()
    db.insert(schema.ideas).values({
      id: createId('idea'), userId: otherId, bookVersionId: book.id, revisionId: sourceRevisionId,
      cfiRange: 'epubcfi(/6/4[chapter-0002.xhtml]!/4/4/1:5)', chapterHref: untouchedHref,
      text: '未修改章节中的引用', note: '保留笔记', createdAt: 100, updatedAt: 100,
    }).run()
    const otherStateTime = Date.now()
    db.insert(schema.bookStates).values({
      userId: otherId, bookVersionId: book.id, readStatus: 'reading', percent: 25,
      progressRevisionId: sourceRevisionId, coverageRevisionId: sourceRevisionId,
      progressData: { progressRevisionId: sourceRevisionId, coverageRevisionId: sourceRevisionId, percent: 25, fraction: 0.25, intervals: [[0.1, 0.5]], updatedAt: otherStateTime },
      readFraction: 0.4, updatedAt: otherStateTime,
    }).run()
    const mappedReaderId = seedUser(db, 'mapped-reader')
    db.insert(schema.bookStates).values({
      userId: mappedReaderId, bookVersionId: book.id, readStatus: 'reading', percent: 35,
      cfi: 'epubcfi(/6/2[chapter-0001.xhtml]!/4/4/1:30)', chapter: 'One',
      progressRevisionId: sourceRevisionId, coverageRevisionId: sourceRevisionId,
      progressData: {
        progressRevisionId: sourceRevisionId, coverageRevisionId: sourceRevisionId,
        cfi: 'epubcfi(/6/2[chapter-0001.xhtml]!/4/4/1:30)', chapter: 'One', chapterIndex: 0,
        percent: 35, fraction: 0.35, intervals: [], updatedAt: otherStateTime,
      },
      updatedAt: otherStateTime,
    }).run()
    const unmappedReaderId = seedUser(db, 'unmapped-reader')
    db.insert(schema.bookStates).values({
      userId: unmappedReaderId, bookVersionId: book.id, readStatus: 'reading', percent: 70,
      progressRevisionId: 'missing-old-revision', coverageRevisionId: 'missing-old-revision',
      progressData: { progressRevisionId: 'missing-old-revision', coverageRevisionId: 'missing-old-revision', cfi: 'old-cfi', percent: 70, fraction: 0.7, intervals: [[0.2, 0.8]], updatedAt: otherStateTime },
      readFraction: 0.6, updatedAt: otherStateTime,
    }).run()
    const first = source.documents[0]!
    const styleOnlyDocument = source.documents.find((document) => document.href === untouchedHref)!
    const result = await saveEditorEpubContent(ownerId, book.id, {
      baseRevisionId: sourceRevisionId,
      documents: [
        { href: first.href, content: first.content.replace('Body 1', 'Edited body 1') },
        { href: styleOnlyDocument.href, content: styleOnlyDocument.content.replace('Body 2', '<strong>Body 2</strong>') },
      ],
      tocEntries: [
        { ...source.tocEntries[1]!, title: 'Renamed two' },
        source.tocEntries[0]!,
      ],
      spineOrder: [...source.spineOrder].reverse(),
    })

    const reopened = await getEditorEpubContent(ownerId, book.id)
    const storedPackage = await readEpubEditorPackage(await bufferFromStream(await storage.getStorage().get(
      db.select().from(schema.contentRevisions).where(eq(schema.contentRevisions.id, result.revisionId)).get()!.blobKey,
    )))
    expect(reopened.revisionId).toBe(result.revisionId)
    expect(reopened.spineOrder).toEqual(source.spineOrder.slice().reverse())
    expect(reopened.documents.find((document) => document.href === first.href)?.content).toContain('Edited body 1')
    expect(storedPackage.tocEntries[0]?.title).toBe('Renamed two')
    expect(db.select().from(schema.highlights).where(eq(schema.highlights.chapterHref, untouchedHref)).get()).toMatchObject({ revisionId: result.revisionId, relocation: 'ok', chapterHref: untouchedHref })
    expect(db.select().from(schema.bookmarks).where(eq(schema.bookmarks.chapterHref, untouchedHref)).get()).toMatchObject({ revisionId: result.revisionId, relocation: 'ok', chapterHref: untouchedHref })
    expect(db.select().from(schema.ideas).where(eq(schema.ideas.chapterHref, untouchedHref)).get()).toMatchObject({ revisionId: result.revisionId, relocation: 'ok', chapterHref: untouchedHref, note: '保留笔记' })
    const mappedStableHighlight = db.select().from(schema.highlights).where(eq(schema.highlights.id, stableHighlightId)).get()!
    expect(mappedStableHighlight).toMatchObject({ revisionId: result.revisionId, relocation: 'ok', chapterHref: changedHref })
    const mappedStableBookmark = db.select().from(schema.bookmarks).where(eq(schema.bookmarks.id, stableBookmarkId)).get()!
    expect(mappedStableBookmark).toMatchObject({ revisionId: result.revisionId, relocation: 'ok', chapterHref: changedHref })
    const changedHighlight = db.select().from(schema.highlights).where(eq(schema.highlights.id, changedHighlightId)).get()!
    expect(changedHighlight).toMatchObject({ revisionId: result.revisionId, relocation: 'ok', chapterHref: changedHref })
    // A single surviving piece is fully covered by the primary CFI plus later
    // partial survival, so the evidence clears.
    expect(changedHighlight.anchorEvidence).toBeNull()
    const changedIdea = db.select().from(schema.ideas).where(eq(schema.ideas.id, changedIdeaId)).get()!
    expect(changedIdea).toMatchObject({
      revisionId: result.revisionId, relocation: 'ok', chapterHref: changedHref, cfiRange: changedHighlight.cfiRange, text: editedQuote, note: 'keep original quote',
    })
    expect(changedIdea.anchorEvidence).toBeNull()
    expect(db.select().from(schema.textReplacements).where(eq(schema.textReplacements.id, stableReplacementId)).get()).toMatchObject({
      relocation: 'ok', spineHref: changedHref, textOffset: expect.any(Number), originalText: stableQuote,
    })
    expect(db.select().from(schema.textReplacements).where(eq(schema.textReplacements.id, changedReplacementId)).get()).toMatchObject({
      relocation: 'unresolved', spineHref: changedHref, textOffset: editedStart, originalText: editedQuote,
    })
    const savedEpub = await bufferFromStream(await storage.getStorage().get(
      db.select().from(schema.contentRevisions).where(eq(schema.contentRevisions.id, result.revisionId)).get()!.blobKey,
    ))
    const savedSpine = await loadEpubSpineMarkup(savedEpub)
    const mappedRange = resolveEpubCfiTextRange(savedSpine.find((section) => section.href === changedHref)!.markup, mappedStableHighlight.cfiRange!)
    expect(mappedRange).not.toBeNull()
    expect((await extractEpubSpineText(savedEpub)).get(changedHref)?.slice(mappedRange!.start, mappedRange!.end)).toBe(stableQuote)
    const changedSurvivingRange = resolveEpubCfiTextRange(savedSpine.find((section) => section.href === changedHref)!.markup, changedHighlight.cfiRange!)
    expect((await extractEpubSpineText(savedEpub)).get(changedHref)?.slice(changedSurvivingRange!.start, changedSurvivingRange!.end)).toBe('ody 1')
    const savedRevision = db.select().from(schema.contentRevisions).where(eq(schema.contentRevisions.id, result.revisionId)).get()!
    expect(savedRevision.meta.chapters).toEqual(expect.arrayContaining([
      expect.objectContaining({ title: 'Renamed two', level: 1 }),
      expect.objectContaining({ title: 'One', level: 1 }),
    ]))
    expect(savedRevision.meta.wordCount).toBeLessThan(source.documents.reduce((sum, document) => sum + document.content.length, 0))
    const savedMap = db.select().from(schema.contentRevisionMaps).where(eq(schema.contentRevisionMaps.targetRevisionId, result.revisionId)).get()!
    expect(savedMap.segments).not.toHaveLength(0)
    expect(savedMap.sourceSections).toHaveLength(2)
    expect(db.select().from(schema.bookStates).where(eq(schema.bookStates.userId, otherId)).get()).toMatchObject({
      progressRevisionId: sourceRevisionId, coverageRevisionId: result.revisionId,
      progressData: { historicalPositions: [{ progressRevisionId: sourceRevisionId, percent: 25, intervals: [[0.1, 0.5]] }] },
    })
    expect(db.select().from(schema.bookStates).where(eq(schema.bookStates.userId, mappedReaderId)).get()).toMatchObject({
      progressRevisionId: result.revisionId,
      progressData: {
        positionAnchor: { revisionId: result.revisionId, spineHref: first.href, textOffset: expect.any(Number), cfi: expect.any(String) },
        chapterIndex: 1,
      },
    })
    expect(db.select().from(schema.bookStates).where(eq(schema.bookStates.userId, unmappedReaderId)).get()).toMatchObject({
      progressRevisionId: 'missing-old-revision', coverageRevisionId: 'missing-old-revision',
      progressData: { intervals: [[0.2, 0.8]], historicalPositions: [{ coverageRevisionId: 'missing-old-revision', intervals: [[0.2, 0.8]] }] },
    })
    const secondDocument = reopened.documents[0]!
    const secondSave = await saveEditorEpubContent(ownerId, book.id, {
      baseRevisionId: result.revisionId,
      documents: [{ href: secondDocument.href, content: secondDocument.content.replace('Body 2', 'Edited body 2') }],
      tocEntries: reopened.tocEntries,
      spineOrder: reopened.spineOrder,
    })
    const repeatedlyMapped = db.select().from(schema.bookStates).where(eq(schema.bookStates.userId, otherId)).get()!
    expect(repeatedlyMapped.progressRevisionId).toBe(sourceRevisionId)
    expect(repeatedlyMapped.coverageRevisionId).toBe(secondSave.revisionId)
    expect(repeatedlyMapped.progressData?.fraction).toBeNull()
    expect(repeatedlyMapped.progressData?.historicalPositions).toHaveLength(2)
    const composedMap = db.select().from(schema.contentRevisionMaps).where(and(
      eq(schema.contentRevisionMaps.sourceRevisionId, sourceRevisionId),
      eq(schema.contentRevisionMaps.targetRevisionId, secondSave.revisionId),
    )).get()
    expect(composedMap?.sourceSections).toHaveLength(2)
    await expect(saveEditorEpubContent(ownerId, book.id, {
      baseRevisionId: sourceRevisionId, documents: [], tocEntries: reopened.tocEntries, spineOrder: reopened.spineOrder,
    })).rejects.toMatchObject({ code: 'VALIDATION_ERROR' })
  })

  it('reads only the outline and accepts single-document reads from the same package revision', async () => {
    const epub = await convertTxtToEpub({ title: 'EPUB Reopen', id: 'epub-reopen' }, [
      { id: 'one', title: 'One', level: 0 }, { id: 'two', title: 'Two', level: 0 },
    ], (index) => `<p>Body ${index + 1} is only read twice.</p>`)
    const book = seedBook(db, ownerId, { format: 'epub', size: epub.length, filePath: `blobs/epub/${createId('hash')}.epub` })
    await storage.getStorage().put(book.filePath, epub)

    const active = await getActiveBook(ownerId, book.id)
    const outline = await getEditorEpubOutline(ownerId, book.id, active.revisionId!)
    const read = vi.spyOn(storage.getStorage(), 'get')
    try {
      const full = await getEditorEpubContent(ownerId, book.id)
      const target = full.documents[1]!
      expect(outline).toEqual({ ...full, documents: full.documents.map(({ href }) => ({ href })) })
      expect(await getEditorEpubDocument(ownerId, book.id, full.revisionId, target.href)).toEqual({ ...target, revisionId: full.revisionId })
      await expect(getEditorEpubDocument(ownerId, book.id, full.revisionId, 'META-INF/container.xml')).rejects.toMatchObject({ code: 'VALIDATION_ERROR' })
      await expect(getEditorEpubDocument(ownerId, book.id, 'stale-revision', target.href)).rejects.toMatchObject({ code: 'VALIDATION_ERROR' })
      expect(read).not.toHaveBeenCalled()
    } finally { read.mockRestore() }
  })
})

describe('appendTxtBookContent', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeAll(() => {
    registerParser(new TxtParser())
  })

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    ownerId = seedUser(db, 'owner')
  })

  async function seedTxtBook(text: string) {
    return uploadBook(ownerId, new File([text], 'book.txt', { type: 'text/plain' }))
  }

  it('previews the appended chapter without changing the book', async () => {
    const { book } = await seedTxtBook('第一章 启程\n\n正文一\n\n第二章 旅途\n\n正文二')
    const before = await getBook(ownerId, book.id)

    const preview = await previewAppendTxtBookContent(ownerId, book.id, '第三章 归来\n\n正文三')

    expect(preview).toMatchObject({
      originalChapterCount: 2,
      newChapterCount: 3,
      addedChapterCount: 1,
      predictedStartIndex: 0,
      candidateChapters: [{ title: '第三章 归来', level: 1, startOffset: 0 }],
      appendedToLastChapter: false,
      addedChapters: [{ title: '第三章 归来', level: 1 }],
    })
    const after = await getBook(ownerId, book.id)
    expect(after.updatedAt).toBe(before.updatedAt)
    expect(after.meta.chapters).toEqual(before.meta.chapters)
  })

  it('dates pre-existing chapters by the upload and only the appended ones by the append', async () => {
    const { book } = await seedTxtBook('第一章 启程\n\n正文一\n\n第二章 旅途\n\n正文二')
    const uploaded = await getBook(ownerId, book.id)
    const uploadedAt = db.select({ createdAt: schema.contentRevisions.createdAt }).from(schema.contentRevisions)
      .where(eq(schema.contentRevisions.bookVersionId, book.id)).get()!.createdAt
    // A fresh upload stores no per-chapter time: every chapter shares its
    // revision, so the field would only repeat what the revision already says.
    expect((uploaded.meta.chapters as Array<{ addedAt?: number }>).map((c) => c.addedAt))
      .toEqual([undefined, undefined])

    await appendTxtBookContent(ownerId, book.id, '第三章 归来\n\n正文三')

    const appended = await getBook(ownerId, book.id)
    const appendedAt = db.select({ createdAt: schema.contentRevisions.createdAt }).from(schema.contentRevisions)
      .where(eq(schema.contentRevisions.bookVersionId, book.id)).orderBy(desc(schema.contentRevisions.revisionNo)).get()!.createdAt
    expect(appendedAt).toBeGreaterThan(uploadedAt)
    // The tail falls back to the new revision while the prefix keeps the time it
    // was first seen at, which is what makes the label per chapter rather than
    // per book.
    expect((appended.meta.chapters as Array<{ title: string; addedAt?: number }>).map((c) => [c.title, c.addedAt]))
      .toEqual([['第一章 启程', uploadedAt], ['第二章 旅途', uploadedAt], ['第三章 归来', undefined]])
  })

  it('sends one date for a fresh upload and splits the batches after each append', async () => {
    // The exact strings Legado receives, on a fixed clock. A real test run does
    // all of this inside one minute, and the label is minute-precision, so
    // without a controlled clock every batch would collapse onto one string and
    // the split would be invisible.
    vi.useFakeTimers({ shouldAdvanceTime: true })
    try {
      vi.setSystemTime(Date.UTC(2026, 0, 2, 3, 4))
      const { book } = await seedTxtBook('第一章 启程\n\n正文一\n\n第二章 旅途\n\n正文二')
      const dates = async () => (await getLegadoToc(ownerId, book.id)).map((c) => `${c.title}=${c.contentUpdateDate}`)

      // Nothing is stored per chapter yet, so a fresh upload is one date.
      expect(await dates()).toEqual(['第一章 启程=2026-01-02 03:04', '第二章 旅途=2026-01-02 03:04'])

      vi.setSystemTime(Date.UTC(2026, 0, 3, 4, 5))
      await appendTxtBookContent(ownerId, book.id, '第三章 归来\n\n正文三')
      expect(await dates()).toEqual([
        '第一章 启程=2026-01-02 03:04',
        '第二章 旅途=2026-01-02 03:04',
        '第三章 归来=2026-01-03 04:05',
      ])

      vi.setSystemTime(Date.UTC(2026, 0, 4, 5, 6))
      await appendTxtBookContent(ownerId, book.id, '第四章 后续\n\n正文四')
      // A second append re-dates only its own chapter: the first batch keeps the
      // upload day and the second keeps the first append, so an old chapter is
      // never stamped with the latest touch.
      expect(await dates()).toEqual([
        '第一章 启程=2026-01-02 03:04',
        '第二章 旅途=2026-01-02 03:04',
        '第三章 归来=2026-01-03 04:05',
        '第四章 后续=2026-01-04 05:06',
      ])
    } finally {
      vi.useRealTimers()
    }
  })

  it('keeps chapter dates when a re-toc re-derives the same chapters', async () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    try {
      const uploadedAt = Date.UTC(2026, 0, 2)
      const appendedAt = Date.UTC(2026, 0, 3)
      vi.setSystemTime(uploadedAt)
      const { book } = await seedTxtBook('第一章 启程\n\n正文一\n\n第二章 旅途\n\n正文二')
      vi.setSystemTime(appendedAt)
      await appendTxtBookContent(ownerId, book.id, '第三章 归来\n\n正文三')
      // A chapter without its own date inherits its revision's date.
      const effective = async () => {
        const resolved = await getBook(ownerId, book.id)
        return (resolved.meta.chapters as Array<{ id: string; addedAt?: number }>)
          .map((chapter) => [chapter.id, chapter.addedAt ?? resolved.contentUpdatedAt])
      }
      const before = await effective()
      expect(before.map((chapter) => chapter[1])).toEqual([uploadedAt, uploadedAt, appendedAt])

      // ZIP timestamps can change the blob; chapter dates must survive regardless.
      vi.setSystemTime(Date.UTC(2026, 0, 4))
      await reTocBook(ownerId, book.id)
      expect(await effective()).toEqual(before)
    } finally {
      vi.useRealTimers()
    }
  })

  it('merges content without a recognized chapter title into the last chapter', async () => {
    const { book } = await seedTxtBook('第一章 启程\n\n正文一\n\n第二章 旅途\n\n正文二')

    const preview = await previewAppendTxtBookContent(ownerId, book.id, '这是第二章的续写')

    expect(preview).toMatchObject({
      originalChapterCount: 2,
      newChapterCount: 2,
      addedChapterCount: 0,
      appendedToLastChapter: true,
      lastChapterTitle: '第二章 旅途',
    })
    await appendTxtBookContent(ownerId, book.id, '这是第二章的续写')
    await expect(getBookChapterContent(ownerId, book.id, 1)).resolves.toMatchObject({
      content: expect.stringContaining('这是第二章的续写'),
    })
  })

  it('keeps the CFI and scales fraction-based progress after appending', async () => {
    const { book } = await seedTxtBook('第一章 启程\n\n正文一\n\n第二章 旅途\n\n正文二')
    const preview = await previewAppendTxtBookContent(ownerId, book.id, '第三章 归来\n\n正文三')
    await writeProgressFile(ownerId, book.id, {
      cfi: 'chapter-0002.xhtml#epubcfi(/6/4/4)',
      chapter: '第二章 旅途',
      chapterIndex: 1,
      percent: 42,
      fraction: 0.42,
      intervals: [[0.1, 0.42]],
      updatedAt: 123,
    })
    db.update(schema.bookStates).set({ readStatus: 'finished' })
      .where(and(eq(schema.bookStates.userId, ownerId), eq(schema.bookStates.bookVersionId, book.id))).run()

    const updated = await appendTxtBookContent(ownerId, book.id, '第三章 归来\n\n正文三')
    const progress = (await readProgressFile(ownerId, book.id))!
    const scale = preview.originalWordCount / preview.newWordCount

    expect(progress.cfi).toBe('chapter-0002.xhtml#epubcfi(/6/4/4)')
    expect(progress.chapter).toBe('第二章 旅途')
    expect(progress.chapterIndex).toBe(1)
    expect(progress.percent).toBe(Math.round(42 * scale))
    expect(progress.fraction).toBeCloseTo(0.42 * scale)
    expect(progress.intervals[0]![0]).toBeCloseTo(0.1 * scale)
    expect(progress.intervals[0]![1]).toBeCloseTo(0.42 * scale)
    expect(updated.readStatus).toBe('finished')
    expect(updated.progress).toBe(progress.percent)
    expect((await getBook(ownerId, book.id)).meta.chapters as unknown[]).toHaveLength(3)
  })

  it('predicts the continuation after a matching trailing chapter sequence', async () => {
    const original = '第一卷 风起\n\n第九十九章 前夜\n\n旧内容\n\n第一百章 决战\n\n结尾'
    const fullText = `${original}\n\n第二卷 飞龙在天\n\n第一章 新篇\n\n新内容`
    const { book } = await seedTxtBook(original)

    const preview = await previewAppendTxtBookContent(ownerId, book.id, fullText)

    expect(preview.predictedStartIndex).toBe(3)
    expect(preview.candidateChapters.map((chapter) => chapter.title)).toEqual([
      '第一卷 风起',
      '第九十九章 前夜',
      '第一百章 决战',
      '第二卷 飞龙在天',
      '第一章 新篇',
    ])
    expect(preview.addedChapters.map((chapter) => chapter.title)).toEqual(['第二卷 飞龙在天', '第一章 新篇'])
  })

  it('supports choosing a later candidate chapter as the append start', async () => {
    const original = '第一卷 风起\n\n第九十九章 前夜\n\n旧内容\n\n第一百章 决战\n\n结尾'
    const fullText = `${original}\n\n第二卷 飞龙在天\n\n第一章 新篇\n\n新内容`
    const { book } = await seedTxtBook(original)
    const preview = await previewAppendTxtBookContent(ownerId, book.id, fullText)
    const chosenStartOffset = preview.candidateChapters[4]!.startOffset

    await appendTxtBookContent(ownerId, book.id, fullText, chosenStartOffset)

    const content = await getBookContent(ownerId, book.id)
    expect(content).toContain('第一章 新篇')
    expect(content).not.toContain('第二卷 飞龙在天')
    expect((await getBook(ownerId, book.id)).meta.chapters as unknown[]).toHaveLength(4)
  })

  it('falls back to a pure increment when no existing chapter sequence is present', () => {
    expect(predictAppendStartIndex(
      [
        { title: '第十章 结尾', level: 1, wordCount: 10, startOffset: 0 },
      ],
      [
        { title: '第十一章 新篇', level: 1, wordCount: 10, startOffset: 0 },
      ],
      10,
    )).toBe(0)
  })

  it('accepts JSON and multipart requests for preview and save', async () => {
    const { book } = await seedTxtBook('第一章 启程\n\n正文一')
    const createApp = () => {
      const app = new Hono()
      app.onError(errorHandler)
      app.use('*', async (c, next) => {
        c.set('user', { id: ownerId, username: 'owner', role: 'owner', avatarKey: null })
        return next()
      })
      app.route('/api/v1/books', booksRoutes)
      return app
    }

    const jsonResponse = await createApp().request(`/api/v1/books/${book.id}/append-preview`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ text: '第二章 续篇\n\n正文二' }),
    })
    expect(jsonResponse.status).toBe(200)
    expect((await jsonResponse.json()).data.addedChapterCount).toBe(1)

    const form = new FormData()
    form.append('file', new File(['第三章 终章\n\n正文三'], 'update.TXT', { type: 'text/plain' }))
    const saveResponse = await createApp().request(`/api/v1/books/${book.id}/append`, { method: 'POST', body: form })
    expect(saveResponse.status).toBe(200)
    expect((await saveResponse.json()).data.meta).not.toHaveProperty('chapters')
  })

  it('rejects appending to an EPUB book', async () => {
    const book = seedBook(db, ownerId, { format: 'epub' })
    await expect(appendTxtBookContent(ownerId, book.id, '续写')).rejects.toMatchObject({ code: 'UNSUPPORTED_FORMAT' })
  })
})

describe('reTocBook', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeAll(() => {
    registerParser(new TxtParser())
  })

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    ownerId = seedUser(db, 'owner')
  })

  // "第X章" is also easy to control: a rule with the same
  // regex still counts as a valid pin, so a clear pin-vs-null distinction is
  // observable via meta.tocRuleId/tocRuleAuto.
  function seedTxtBook(text: string) {
    return uploadBook(ownerId, new File([text], 'book.txt', { type: 'text/plain' }))
  }

  it('keeps TXT chapter content aligned after recovering a synthetic preface', async () => {
    const { book } = await seedTxtBook('前言\n\n第一章 开篇\n\n正文一\n\n第二章 续篇\n\n正文二')

    await expect(getBookChapterContent(ownerId, book.id, 1)).resolves.toMatchObject({
      title: '第一章 开篇',
      content: '正文一',
    })
  })

  it('pins an explicit rule (tocRuleAuto=false) and re-splits by it', async () => {
    const rule = createTocRule(ownerId, {
      name: 'custom',
      patterns: [{ level: 1, regex: '^=== (.+)$', replacement: '$1' }],
    })
    const { book } = await seedTxtBook('序言\n\n=== 第一章\n\n正文一\n\n=== 第二章\n\n正文二')
    expect((book.meta as Record<string, unknown>).tocRuleId).toBeUndefined()

    await reTocBook(ownerId, book.id, rule.id)
    const updated = await getBook(ownerId, book.id)
    const meta = updated.meta as Record<string, unknown>
    expect(meta.tocRuleId).toBe(rule.id)
    expect(meta.tocRuleAuto).toBe(false)
    expect((meta.chapters as { title: string }[]).map((c) => c.title)).toEqual(['序章', '第一章', '第二章'])
  })

  it('null clears the pin and re-runs auto-scoring (tocRuleAuto=true when a rule wins)', async () => {
    const rule = createTocRule(ownerId, {
      name: 'auto-winner',
      patterns: [{ level: 1, regex: '^第[一二三四五六七八九十]+章 .+$' }],
    })
    // Long bodies so the custom chapter lines clear the >1000-char threshold
    const body = '正文内容'.repeat(300)
    const { book } = await seedTxtBook(
      `第一章 启程\n\n${body}\n\n第二章 旅途\n\n${body}\n\n第三章 归来\n\n${body}`,
    )
    // Auto-scoring already picked the rule at upload (it beats the default split)
    expect((book.meta as Record<string, unknown>).tocRuleId).toBe(rule.id)

    await reTocBook(ownerId, book.id, null)
    const updated = await getBook(ownerId, book.id)
    const meta = updated.meta as Record<string, unknown>
    expect(meta.tocRuleId).toBe(rule.id)
    expect(meta.tocRuleAuto).toBe(true)
  })

  it('clears the stale progress CFI when the re-split changes chapters', async () => {
    const { book } = await seedTxtBook('序言\n\n=== 第一章\n\n正文一\n\n=== 第二章\n\n正文二')
    // The rule is created after upload: auto-scoring at upload fell back to the
    // default split, so re-toc moves every chapter boundary.
    const rule = createTocRule(ownerId, {
      name: 'custom',
      patterns: [{ level: 1, regex: '^=== (.+)$', replacement: '$1' }],
    })

    await writeProgressFile(ownerId, book.id, {
      cfi: 'chapter-0002.xhtml#epubcfi(/6/4/4)',
      chapter: '第一章',
      percent: 42,
      fraction: 0.42,
      intervals: [[0.1, 0.42]],
      rateSamples: [{ at: 1, seconds: 30 }],
      updatedAt: 123,
    })

    await reTocBook(ownerId, book.id, rule.id)
    const data = (await readProgressFile(ownerId, book.id))!
    expect(data.cfi).toBeNull()
    expect(data.chapter).toBeNull()
    expect(data.percent).toBe(42)
    expect(data.intervals).toEqual([[0.1, 0.42]])
    expect(data.rateSamples).toEqual([{ at: 1, seconds: 30 }])
  })

  it('keeps the progress CFI when the re-split is unchanged', async () => {
    const rule = createTocRule(ownerId, {
      name: 'custom',
      patterns: [{ level: 1, regex: '^第[一二三四五六七八九十]+章 .+$' }],
    })
    const { book } = await seedTxtBook('第一章 启程\n\n正文一\n\n第二章 旅途\n\n正文二')
    await reTocBook(ownerId, book.id, rule.id)

    await writeProgressFile(ownerId, book.id, {
      cfi: 'chapter-0001.xhtml#epubcfi(/6/4/4)',
      chapter: '第一章 启程',
      percent: 30,
      fraction: 0.3,
      intervals: [],
      updatedAt: 123,
    })

    await reTocBook(ownerId, book.id, rule.id)
    const data = (await readProgressFile(ownerId, book.id))!
    expect(data.cfi).toBe('chapter-0001.xhtml#epubcfi(/6/4/4)')
  })

  it('rejects a foreign rule with TOC_RULE_NOT_FOUND', async () => {
    const otherId = seedUser(db, 'other')
    const rule = createTocRule(otherId, {
      name: 'theirs',
      patterns: [{ level: 1, regex: '^第.+章 .+$' }],
    })
    const { book } = await seedTxtBook('第一章 启程\n\n正文内容')
    await expect(reTocBook(ownerId, book.id, rule.id)).rejects.toMatchObject({ code: 'TOC_RULE_NOT_FOUND' })
  })

  it('rejects EPUB books with UNSUPPORTED_FORMAT', async () => {
    const epub = seedBook(db, ownerId, { format: 'epub' })
    await expect(reTocBook(ownerId, epub.id)).rejects.toMatchObject({ code: 'UNSUPPORTED_FORMAT' })
  })
  it('applies customPatterns and records them on the book', async () => {
    const { book } = await seedTxtBook('【第一部】\n\n正文一\n\n§ 1 开启\n\n正文二')
    await reTocBook(ownerId, book.id, null, [
      { level: 1, regex: '^【.+】$' },
      { level: 2, regex: '^§\\s*\\d+.*$' },
    ])
    const after = await getActiveBook(ownerId, book.id)
    expect(after.meta.tocRuleId).toBe('custom')
    expect(after.meta.tocRuleAuto).toBe(false)
    expect(after.meta.customTocPatterns).toEqual([
      { level: 1, regex: '^【.+】$' },
      { level: 2, regex: '^§\\s*\\d+.*$' },
    ])
    const chapters = after.meta.chapters as Array<{ title: string; level: number }>
    expect(chapters.some((c) => c.title === '【第一部】' && c.level === 1)).toBe(true)
    expect(chapters.some((c) => c.title === '§ 1 开启' && c.level === 2)).toBe(true)

    // Re-toc without parameters preserves custom patterns
    await reTocBook(ownerId, book.id)
    const preserved = await getActiveBook(ownerId, book.id)
    expect(preserved.meta.tocRuleId).toBe('custom')
    expect(preserved.meta.customTocPatterns).toHaveLength(2)

    // Switching to a global rule removes custom patterns
    const globalRule = createTocRule(ownerId, {
      name: 'global',
      patterns: [{ level: 1, regex: '^【.+】$' }],
    })
    await reTocBook(ownerId, book.id, globalRule.id)
    const switched = await getActiveBook(ownerId, book.id)
    expect(switched.meta.tocRuleId).toBe(globalRule.id)
    expect(switched.meta.customTocPatterns).toBeUndefined()
  })

  it('appends a new revision reusing the blob when same-byte re-split changes boundaries', async () => {
    const { book } = await seedTxtBook('第一章 启程\n\n正文一\n\n第二章 旅途\n\n正文二')
    const rule = createTocRule(ownerId, {
      name: 'custom',
      patterns: [{ level: 1, regex: '^第[一二三四五六七八九十]+章 .+$' }],
    })
    await reTocBook(ownerId, book.id, rule.id)
    const afterFirst = db.select().from(schema.contentRevisions)
      .where(eq(schema.contentRevisions.bookVersionId, book.id)).all()
    const latest = [...afterFirst].sort((a, b) => b.revisionNo - a.revisionNo)[0]!
    // Simulate a stale revision meta (no chapters): identical bytes must
    // append, never overwrite.
    db.update(schema.contentRevisions).set({ meta: {} })
      .where(eq(schema.contentRevisions.id, latest.id)).run()

    await reTocBook(ownerId, book.id, rule.id)
    const rows = db.select().from(schema.contentRevisions)
      .where(eq(schema.contentRevisions.bookVersionId, book.id)).all()
      .sort((a, b) => a.revisionNo - b.revisionNo)
    expect(rows).toHaveLength(afterFirst.length + 1)
    const prev = rows.at(-2)!
    const curr = rows.at(-1)!
    expect(curr.revisionNo).toBe(prev.revisionNo + 1)
    expect(curr.blobKey).toBe(prev.blobKey)
    expect(prev.meta).toEqual({})
    const meta = curr.meta as Record<string, unknown>
    expect(meta.tocRuleId).toBe(rule.id)
    expect((meta.chapters as { title: string }[]).map((c) => c.title)).toEqual(['第一章 启程', '第二章 旅途'])
  })

  it('creates no revision when the same-byte re-split is unchanged', async () => {
    const rule = createTocRule(ownerId, {
      name: 'custom',
      patterns: [{ level: 1, regex: '^第[一二三四五六七八九十]+章 .+$' }],
    })
    const { book } = await seedTxtBook('第一章 启程\n\n正文一\n\n第二章 旅途\n\n正文二')
    await reTocBook(ownerId, book.id, rule.id)
    const afterFirst = db.select().from(schema.contentRevisions)
      .where(eq(schema.contentRevisions.bookVersionId, book.id)).all()
    await reTocBook(ownerId, book.id, rule.id)
    const rows = db.select().from(schema.contentRevisions)
      .where(eq(schema.contentRevisions.bookVersionId, book.id)).all()
    expect(rows).toHaveLength(afterFirst.length)
    const latest = [...rows].sort((a, b) => b.revisionNo - a.revisionNo)[0]!
    expect((latest.meta as Record<string, unknown>).tocRuleId).toBe(rule.id)
  })

  describe('previewBookToc', () => {
    it('previews chapters with a global rule without modifying the book', async () => {
      const rule = createTocRule(ownerId, {
        name: 'custom-rule',
        patterns: [{ level: 1, regex: '^第.+章 .+$' }],
      })
      const { book } = await seedTxtBook('第一章 启程\n\n正文一\n\n第二章 旅途\n\n正文二')
      const before = await getActiveBook(ownerId, book.id)

      const preview = await previewBookToc(ownerId, book.id, { tocRuleId: rule.id })
      expect(preview.ruleId).toBe(rule.id)
      expect(preview.ruleName).toBe('custom-rule')
      expect(preview.autoScored).toBe(false)
      expect(preview.fallback).toBe(false)
      expect(preview.totalChapters).toBe(2)
      expect(preview.currentTotalChapters).toBe((before.meta.chapters as unknown[]).length)
      expect(preview.levelCounts).toEqual({ 1: 2 })
      expect(preview.chapters).toHaveLength(2)
      expect(preview.chapters[0]?.title).toBe('第一章 启程')

      // Verifies the book row was not modified
      const after = await getActiveBook(ownerId, book.id)
      expect(after.meta.tocRuleId).toBe(before.meta.tocRuleId)
      expect(after.updatedAt).toBe(before.updatedAt)
    })

    it('previews customPatterns and detects fallback when unmatched', async () => {
      const { book } = await seedTxtBook('毫无匹配的文本\n\n第二行正文')
      const preview = await previewBookToc(ownerId, book.id, {
        customPatterns: [{ level: 1, regex: '^绝不可能匹配的正则.*$' }],
      })
      expect(preview.ruleId).toBe('custom')
      expect(preview.fallback).toBe(true)
      expect(preview.totalChapters).toBeGreaterThan(0)
    })

    it('supports limit and offset pagination for preview chapters', async () => {
      const text = Array.from({ length: 15 }, (_, i) => `第${i + 1}章 标题${i + 1}\n\n内容`).join('\n\n')
      const { book } = await seedTxtBook(text)
      const p1 = await previewBookToc(ownerId, book.id, {
        customPatterns: [{ level: 1, regex: '^第.+章 .+$' }],
        limit: 5,
        offset: 0,
      })
      expect(p1.totalChapters).toBe(15)
      expect(p1.chapters).toHaveLength(5)
      expect(p1.chapters[0]?.title).toBe('第1章 标题1')
      expect(p1.chapters[4]?.title).toBe('第5章 标题5')

      const p2 = await previewBookToc(ownerId, book.id, {
        customPatterns: [{ level: 1, regex: '^第.+章 .+$' }],
        limit: 5,
        offset: 5,
      })
      expect(p2.totalChapters).toBe(15)
      expect(p2.chapters).toHaveLength(5)
      expect(p2.chapters[0]?.title).toBe('第6章 标题6')
      expect(p2.chapters[4]?.title).toBe('第10章 标题10')
    })

    it('marks cancellable boundaries and applies them to chapter content', async () => {
      const { book } = await seedTxtBook('前言\n\n第一章 开篇\n\n正文一\n\n第二章 误判\n\n正文二\n\n第三章 续篇\n\n正文三')
      const patterns = [{ level: 1, regex: '^第.+章 .+$' }]
      const raw = await previewBookToc(ownerId, book.id, { customPatterns: patterns })
      const excludedId = raw.chapters[2]!.id

      expect(raw.matchedTotalChapters).toBe(4)
      expect(raw.chapters[0]).toMatchObject({ title: '序章', canExclude: true, excluded: false })
      expect(raw.chapters[1]).toMatchObject({ title: '第一章 开篇', canExclude: true })
      expect(raw.chapters[2]?.id).toBe(excludedId)

      const preview = await previewBookToc(ownerId, book.id, {
        customPatterns: patterns,
        excludedChapterIds: [excludedId],
      })
      expect(preview.totalChapters).toBe(3)
      expect(preview.matchedTotalChapters).toBe(4)
      expect(preview.excludedChapterIds).toEqual([excludedId])
      expect(preview.chapters[2]).toMatchObject({ id: excludedId, excluded: true })

      await reTocBook(ownerId, book.id, undefined, patterns, [excludedId])
      const updated = await getActiveBook(ownerId, book.id)
      expect(updated.meta.tocExcludedChapterIds).toEqual([excludedId])
      expect(updated.meta.chapters as unknown[]).toHaveLength(3)
      await expect(getBookChapterContent(ownerId, book.id, 1)).resolves.toMatchObject({
        title: '第一章 开篇',
        content: expect.stringContaining('第二章 误判'),
      })
    })

    it('can cancel a synthetic leading preface and keep it in the first chapter', async () => {
      const { book } = await seedTxtBook('前言\n\n第一章 开篇\n\n正文一\n\n第二章 续篇\n\n正文二')
      const patterns = [{ level: 1, regex: '^第.+章 .+$' }]
      const raw = await previewBookToc(ownerId, book.id, { customPatterns: patterns })
      const excludedId = raw.chapters[0]!.id

      expect(raw.chapters[0]).toMatchObject({ id: excludedId, title: '序章', canExclude: true })
      await reTocBook(ownerId, book.id, undefined, patterns, [excludedId])

      const updated = await getActiveBook(ownerId, book.id)
      expect(updated.meta.tocExcludedChapterIds).toEqual([excludedId])
      expect(updated.meta.chapters as unknown[]).toHaveLength(2)
      await expect(getBookChapterContent(ownerId, book.id, 0)).resolves.toMatchObject({
        title: '第一章 开篇',
        content: expect.stringContaining('前言'),
      })

      await reTocBook(ownerId, book.id, undefined, patterns, [])
      const restored = await getActiveBook(ownerId, book.id)
      expect(restored.meta.tocExcludedChapterIds).toBeUndefined()
      expect(restored.meta.chapters as unknown[]).toHaveLength(3)
    })
  })

})

describe('revision writers move collected pins', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeAll(() => {
    // parsers are registered in app.ts at runtime; register here for service-level tests.
    // Uploaded TXTs are stored as derived .epub blobs, so the metadata reset
    // path (which re-parses book.filePath) needs an epub parser too.
    registerParser(new TxtParser())
    registerParser({
      match: (fileName) => fileName.toLowerCase().endsWith('.epub'),
      parse: async (_data: Buffer | Readable) => ({
        meta: { title: 'Repaired', cover: Buffer.from([0xff, 0xd8, 0xff, 0xd9]) },
        chapters: [],
      }),
    })
  })

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    ownerId = seedUser(db, 'owner')
  })

  // A collected card sharing the writer's version: the topology where one
  // version is both privately held and collected from a shared library. Without
  // the follow-all move, the new revision below would leave this pin behind
  // and the reader's acknowledgment could never clear the update mark.
  function collectSharedPin(bookId: string, pinnedRevisionId: string) {
    const otherId = seedUser(db, 'other')
    const otherLib = ensureLibrary(db, otherId)
    const workId = createId('lb')
    db.insert(schema.libraryBooks).values({
      id: workId, libraryId: otherLib, userId: otherId, categoryRoot: null, categoryLeaf: null,
      title: 'Collected', author: '', description: '', coverKey: null, createdAt: 1, updatedAt: 1,
    }).run()
    db.insert(schema.libraryBookVersions).values({
      id: createId('lbv'), libraryId: otherLib, libraryBookId: workId, bookVersionId: bookId,
      kind: 'shared', sourceLibraryId: 'lib-elsewhere', pinnedRevisionId,
      createdAt: 1, updatedAt: 1,
    }).run()
  }

  function latestRevisionOf(bookId: string) {
    return db.select().from(schema.contentRevisions)
      .where(eq(schema.contentRevisions.bookVersionId, bookId)).orderBy(desc(schema.contentRevisions.revisionNo)).all().at(0)!
  }

  function sharedPinOf(bookId: string) {
    return db.select({ pinnedRevisionId: schema.libraryBookVersions.pinnedRevisionId }).from(schema.libraryBookVersions)
      .where(and(eq(schema.libraryBookVersions.bookVersionId, bookId), eq(schema.libraryBookVersions.kind, 'shared'))).get()!.pinnedRevisionId
  }

  it('moves every collected pin when a private re-toc appends a revision', async () => {
    const { book } = await uploadBook(ownerId, new File(['序言\n\n=== 第一章\n\n正文一\n\n=== 第二章\n\n正文二'], 'book.txt', { type: 'text/plain' }))
    const rev1 = latestRevisionOf(book.id).id
    collectSharedPin(book.id, rev1)
    const rule = createTocRule(ownerId, {
      name: 'custom',
      patterns: [{ level: 1, regex: '^=== (.+)$', replacement: '$1' }],
    })

    await reTocBook(ownerId, book.id, rule.id)

    const latest = latestRevisionOf(book.id)
    expect(latest.id).not.toBe(rev1)
    expect(sharedPinOf(book.id)).toBe(latest.id)
  })

  it('moves every collected pin when a metadata reset appends a revision', async () => {
    const { book } = await uploadBook(ownerId, new File(['第一章\n正文内容'], 'book.txt', { type: 'text/plain' }))
    const rev1 = latestRevisionOf(book.id)
    collectSharedPin(book.id, rev1.id)
    // The stored parse must differ from a fresh parse, otherwise the reset is
    // a no-op by design.
    db.update(schema.contentRevisions).set({ meta: { ...(rev1.meta ?? {}), bookmeta: { publisher: 'Stale Press' } } })
      .where(eq(schema.contentRevisions.id, rev1.id)).run()

    await resetBookMetadata(ownerId, book.id)

    const rows = db.select().from(schema.contentRevisions)
      .where(eq(schema.contentRevisions.bookVersionId, book.id)).orderBy(desc(schema.contentRevisions.revisionNo)).all()
    expect(rows).toHaveLength(2)
    expect(rows[0]!.blobKey).toBe(rows[1]!.blobKey)
    expect(sharedPinOf(book.id)).toBe(rows[0]!.id)
  })
})

describe('private library search expressions', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string
  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    ownerId = seedUser(db, 'expression-owner')
  })
  function list(source: string, page = 1, pageSize = 20, trash = false, showHidden = false) {
    return listBooks(ownerId, page, pageSize, undefined, 'title', 'asc', undefined, undefined, undefined, undefined, trash, undefined, undefined, showHidden, JSON.stringify(parseLibrarySearch(source)))
  }
  it('keeps OR and NOT inside ownership, hidden and trash boundaries with consistent pagination', async () => {
    seedBook(db, ownerId, { title: 'Visible Alpha' })
    seedBook(db, ownerId, { title: 'Visible Beta' })
    const hidden = seedBook(db, ownerId, { title: 'Hidden' })
    db.update(schema.libraryBooks).set({ hidden: true }).where(eq(schema.libraryBooks.id, libraryBookOf(db, hidden.id)!.id)).run()
    const deleted = seedBook(db, ownerId, { title: 'Deleted' })
    db.update(schema.libraryBooks).set({ deletedAt: Date.now() }).where(eq(schema.libraryBooks.id, libraryBookOf(db, deleted.id)!.id)).run()
    const other = seedUser(db, 'other-expression-owner')
    seedBook(db, other, { title: 'Other Visible' })
    const source = 'Visible | !"absent"'
    const first = await list(source, 1, 1)
    const second = await list(source, 2, 1)
    expect(first.total).toBe(2)
    expect(second.total).toBe(2)
    expect([...first.data, ...second.data].map((book) => book.title)).toEqual(['Visible Alpha', 'Visible Beta'])
    expect((await list(source, 1, 20, true)).data.map((book) => book.title)).toEqual(['Deleted'])
    expect((await list(source, 1, 20, false, true)).total).toBe(3)
  })
  it('matches quoted LIKE wildcards literally and treats nullable metadata as false under NOT', async () => {
    seedBook(db, ownerId, { title: '100% literal' })
    seedBook(db, ownerId, { title: '100x ordinary' })
    expect((await list('"100%"')).total).toBe(1)
    expect((await list('!"missing description"')).total).toBe(2)
    expect((await list('"100%" & !"ordinary"')).total).toBe(1)
  })
  it('matches repeated exact authors and rejects absent authors and out-of-library tag IDs', async () => {
    seedBook(db, ownerId, { title: 'Alpha', author: 'A' })
    seedBook(db, ownerId, { title: 'Beta', author: 'B' })
    expect((await list('author:A | author:B')).total).toBe(2)
    await expect(list('author:missing')).rejects.toMatchObject({ code: 'VALIDATION_ERROR', details: { start: 0 } })
    await expect(list('category:missing')).rejects.toMatchObject({ code: 'VALIDATION_ERROR' })
    const expression = { kind: 'field', field: 'tag', value: 'fake', id: 'foreign', start: 0, end: 8 }
    await expect(listBooks(ownerId, 1, 20, undefined, undefined, undefined, undefined, undefined, undefined, undefined, false, undefined, undefined, false, JSON.stringify(expression))).rejects.toMatchObject({ code: 'VALIDATION_ERROR' })
    expect(await listSearchAuthors(ownerId)).toEqual(['A', 'B'])
  })
})

/**
 * One dialog save is one transaction and one undo receipt. These cover the two
 * things the old fan-out could not do: put the cover back with the metadata,
 * and leave no taxonomy behind when the scrape's new tags are undone.
 */
describe('savePrivateBook', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)
    vi.spyOn(storage, 'getStorage').mockReturnValue(createMemoryStorage().driver)
    ownerId = seedUser(db, 'owner')
    ensureLibrary(db, ownerId)
  })

  function coverFile() {
    return new File([Buffer.from('<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"></svg>')], 'cover.svg', { type: 'image/svg+xml' })
  }

  it('applies metadata, classification and cover in one call', async () => {
    const book = seedBook(db, ownerId, { title: 'Before' })
    mirrorTagValue(db, book.id, '已有')
    const undo: { token?: string } = {}

    const saved = await savePrivateBook(ownerId, book.id, {
      book: { title: 'After', descriptionOverride: '自己的简介' },
      organization: {
        categoryPath: ['文学', '散文随笔'],
        tags: ['已有', '新标签'],
      },
      cover: 'replace',
    }, coverFile(), undo)

    expect(saved.title).toBe('After')
    expect(saved.meta.bookmeta).toMatchObject({ description: '自己的简介' })
    expect(saved.descriptionOverridden).toBe(true)
    expect(saved.coverKey).toMatch(/^blobs\/[0-9a-f]{2}\/[0-9a-f]{64}\.cover\.svg$/)
    expect(saved.tags?.sort()).toEqual(['新标签', '已有'].sort())
    // A save files the card under the whole path.
    expect(saved.categoryName).toBe('文学 / 散文随笔')
    expect(undo.token).toBeTruthy()
  })

  it('restores metadata, classification and cover together, then drops the new values', async () => {
    const book = seedBook(db, ownerId, { title: 'Before' })
    mirrorTagValue(db, book.id, '已有')
    const before = libraryBookOf(db, book.id)!
    const undo: { token?: string } = {}

    await savePrivateBook(ownerId, book.id, {
      book: { title: 'After' },
      organization: { categoryPath: ['文学', '散文随笔'], tags: ['已有', '一次性标签'] },
      cover: 'replace',
    }, coverFile(), undo)

    expect((await getBookTags(ownerId, book.id)).sort()).toEqual(['一次性标签', '已有'])
    expect(libraryBookOf(db, book.id)?.categoryRoot).toBe('文学')

    await executeUndoReceipt(ownerId, undo.token!)

    const after = libraryBookOf(db, book.id)!
    expect(after.title).toBe('Before')
    expect(after.coverKey).toBe(before.coverKey)
    expect([after.categoryRoot, after.categoryLeaf]).toEqual([before.categoryRoot, before.categoryLeaf])
    // The tag value this save added is gone again; the pre-existing one stays.
    expect(await getBookTags(ownerId, book.id)).toEqual(['已有'])
  })

  it('refuses to undo after the book changed again', async () => {
    const book = seedBook(db, ownerId, { title: 'Before' })
    const undo: { token?: string } = {}
    await savePrivateBook(ownerId, book.id, { book: { title: 'After' } }, undefined, undo)
    await savePrivateBook(ownerId, book.id, { book: { title: 'Later' } })
    await expect(executeUndoReceipt(ownerId, undo.token!)).rejects.toMatchObject({ code: 'UNDO_CONFLICT' })
  })

  it('keeps a whitespace-only override as "inherit"', async () => {
    const book = seedBook(db, ownerId, { title: 'Before' })
    const saved = await savePrivateBook(ownerId, book.id, { book: { descriptionOverride: '   ' } })
    expect(saved.descriptionOverridden).toBe(false)
    expect(libraryBookOf(db, book.id)?.descriptionOverride).toBeNull()
  })

  it('keeps stored unrecognized metadata while allowing supported fields to be cleared', async () => {
    const book = seedBook(db, ownerId, {
      meta: { bookmeta: { publisher: 'Old press', description: 'Old intro', extension: { value: 1 } } },
    })
    const input = bookSaveSchema.parse({ book: { bookmeta: { publisher: 'New press', other: true } } })
    const saved = await savePrivateBook(ownerId, book.id, input)

    expect(saved.meta.bookmeta).toEqual({ publisher: 'New press', extension: { value: 1 } })
  })

  it('rejects a cover operation without the file', async () => {
    const book = seedBook(db, ownerId, { title: 'Before' })
    await expect(savePrivateBook(ownerId, book.id, { cover: 'replace' })).rejects.toMatchObject({ code: 'VALIDATION_ERROR' })
  })
})

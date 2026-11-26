import { describe, it, expect, beforeEach, vi } from 'vitest'
import Database from 'better-sqlite3'
import { drizzle } from 'drizzle-orm/better-sqlite3'
import { eq } from 'drizzle-orm'
import { IDEA_DISCUSSION_TAG, migrateBeforeBookRetirementIncluding as migrate } from '../../db/migration-stage'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

import * as schema from '../../db/legacy-test-schema'
import * as client from '../../db/client'
import { createId } from '../../lib/id'
import { createAnnotation, batchDeleteAnnotations, deleteAnnotation, listAnnotations, searchAnnotations, updateAnnotation } from './annotations.service'
import { executeUndoReceipt } from '../../lib/undo'

const __dirname = path.dirname(fileURLToPath(import.meta.url))

function createTestDb() {
  const sqlite = new Database(':memory:')
  sqlite.pragma('journal_mode = WAL')
  sqlite.pragma('foreign_keys = ON')
  const db = drizzle(sqlite, { schema })
  // Pre-retirement base plus the current discussion and managed-file tables,
  // tag so later migrations cannot silently leave this schema behind.
  migrate(db, { migrationsFolder: path.join(__dirname, '..', '..', 'db', 'migrations') }, [IDEA_DISCUSSION_TAG, '0042_storage_connections', '0043_storage_backend', '0046_book_reviews', '0048_content_files', '0049_review_title', '0050_content_file_order', '0051_book_state_progress', '0052_reading_ledger', '0053_personal_archive', '0072_idea_create_receipts'])
  return db
}

describe('annotations service', () => {
  let db: ReturnType<typeof createTestDb>
  let ownerId: string
  let otherId: string
  let bookId: string

  beforeEach(() => {
    db = createTestDb()
    vi.spyOn(client, 'getDb').mockReturnValue(db)

    ownerId = createId('user')
    db.insert(schema.users).values({
      id: ownerId,
      username: 'owner',
      passwordHash: null,
      role: 'owner',
      createdAt: Date.now(),
    }).run()
    otherId = createId('user')
    db.insert(schema.users).values({
      id: otherId,
      username: 'other',
      passwordHash: null,
      role: 'owner',
      createdAt: Date.now(),
    }).run()

    bookId = createId('book')
    db.insert(schema.books).values({
      id: bookId,
      userId: ownerId,
      title: 'Test Book',
      author: 'Author',
      format: 'txt',
      filePath: 'books/test/test.txt',
      coverKey: null,
      size: 100,
      meta: {},
      createdAt: Date.now(),
      updatedAt: Date.now(),
    }).run()
    // New-model mirror for the rewired service: private library, version, work, card.
    const libraryId = createId('lib')
    const now = Date.now()
    db.insert(schema.libraries).values({
      id: libraryId, userId: ownerId, type: 'private', name: 'owner',
      description: '', visibility: null, createdAt: now, updatedAt: now,
    }).run()
    db.insert(schema.bookVersions).values({ id: bookId, format: 'txt', size: 100, createdAt: now, updatedAt: now }).run()
    db.insert(schema.contentRevisions).values({ id: createId('rev'), bookVersionId: bookId, revisionNo: 1, blobKey: 'test.txt', size: 100, createdAt: now }).run()
    const libraryBookId = createId('lb')
    db.insert(schema.libraryBooks).values({
      id: libraryBookId, libraryId, userId: ownerId, title: 'Test Book', createdAt: now, updatedAt: now,
    }).run()
    db.insert(schema.libraryBookVersions).values({
      id: createId('lbv'), libraryId, libraryBookId, bookVersionId: bookId,
      kind: 'personal', createdAt: now, updatedAt: now,
    }).run()
  })

  it('replays the same idea create request while separate ideas may share a range', async () => {
    const input = { type: 'note', cfiRange: 'epubcfi(/6/2!/4/2)', note: 'A private idea', requestId: 'lost-response' } as const
    const [created, retried] = await Promise.all([
      createAnnotation(ownerId, bookId, { ...input, expectedUserId: ownerId }),
      createAnnotation(ownerId, bookId, input),
    ])
    expect(retried.id).toBe(created.id)
    expect(await listAnnotations(ownerId, bookId)).toHaveLength(1)
    await expect(createAnnotation(ownerId, bookId, { ...input, note: 'Different idea' }))
      .rejects.toMatchObject({ code: 'VALIDATION_ERROR' })
    const independent = await createAnnotation(ownerId, bookId, { ...input, requestId: 'another-idea' })
    expect(independent.id).not.toBe(created.id)

    await deleteAnnotation(ownerId, created.id)
    await expect(createAnnotation(ownerId, bookId, input)).rejects.toMatchObject({ code: 'ANNOTATION_NOT_FOUND' })
    expect((await listAnnotations(ownerId, bookId)).map((item) => item.id)).toEqual([independent.id])
  })

  it('should create an annotation on the owner\'s book', async () => {
    const annotation = await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/2)',
      type: 'highlight',
      text: 'hello',
    })
    expect(annotation.bookId).toBe(bookId)

    const items = await listAnnotations(ownerId, bookId)
    expect(items).toHaveLength(1)
  })

  it.each(['highlight', 'bookmark'] as const)('creates a new %s when an older revision used the same CFI', async (type) => {
    const cfiRange = 'epubcfi(/6/2!/4/2/1:0)'
    const earlier = await createAnnotation(ownerId, bookId, { type, cfiRange, text: 'old chapter' })
    const revisionId = createId('rev')
    db.insert(schema.contentRevisions).values({
      id: revisionId, bookVersionId: bookId, revisionNo: 2, blobKey: 'second.epub', size: 100, createdAt: Date.now(),
    }).run()

    const current = await createAnnotation(ownerId, bookId, { type, cfiRange, revisionId, text: 'current chapter' })
    expect(current).toMatchObject({ revisionId, text: 'current chapter' })
    expect(current.id).not.toBe(earlier.id)
    expect(await listAnnotations(ownerId, bookId)).toEqual(expect.arrayContaining([
      expect.objectContaining({ id: earlier.id, text: 'old chapter', locationAvailable: false }),
      expect.objectContaining({ id: current.id, text: 'current chapter', locationAvailable: true }),
    ]))
  })

  it('should reject annotation creation on another user\'s book with BOOK_NOT_FOUND', async () => {
    await expect(createAnnotation(otherId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/2)',
      type: 'highlight',
    })).rejects.toMatchObject({ code: 'BOOK_NOT_FOUND' })
    expect(await listAnnotations(ownerId, bookId)).toHaveLength(0)
  })

  it('hides other users annotations without leaking', async () => {
    const saved = await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/2)',
      type: 'highlight',
      text: 'secret',
    })
    expect(await listAnnotations(otherId, bookId)).toHaveLength(0)
    await expect(updateAnnotation(otherId, saved.id, { text: 'x' }))
      .rejects.toMatchObject({ code: 'ANNOTATION_NOT_FOUND' })
    await expect(deleteAnnotation(otherId, saved.id))
      .rejects.toMatchObject({ code: 'ANNOTATION_NOT_FOUND' })
    expect((await listAnnotations(ownerId, bookId))[0].text).toBe('secret')
  })

  it('allows multiple notes on the same range without overwriting earlier ideas', async () => {
    await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/2)',
      type: 'note',
      text: 'hello',
      note: 'first idea',
    })
    await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/2)',
      type: 'note',
      text: 'hello',
      note: 'second idea',
    })
    const items = await listAnnotations(ownerId, bookId)
    expect(items).toHaveLength(2)
    expect(items.map((i) => i.note).sort()).toEqual(['first idea', 'second idea'])
  })

  it('restores the existing highlight on the same range instead of duplicating', async () => {
    await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/2)',
      type: 'highlight',
      text: 'hello',
    })
    await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/2)',
      type: 'highlight',
      text: 'hello',
      color: 'red',
    })
    const items = await listAnnotations(ownerId, bookId)
    expect(items).toHaveLength(1)
    expect(items[0].color).toBe('red')
  })

  it('replaces overlapping highlights atomically and preserves other annotation kinds', async () => {
    const oldHighlight = await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/2)',
      type: 'highlight',
      text: 'old',
    })
    const note = await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/2)',
      type: 'note',
      text: 'quoted',
      note: 'keep this idea',
    })
    const bookmark = await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/4)',
      type: 'bookmark',
      text: 'keep this bookmark',
    })

    const replacement = await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/6)',
      type: 'highlight',
      text: 'new',
      replaceAnnotationIds: [oldHighlight.id],
    })

    const items = await listAnnotations(ownerId, bookId)
    expect(items.map((item) => item.id)).toEqual(expect.arrayContaining([replacement.id, note.id, bookmark.id]))
    expect(items.map((item) => item.id)).not.toContain(oldHighlight.id)
  })

  it('rolls back replacement retirement when the new highlight insert fails', async () => {
    const oldHighlight = await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/2)',
      type: 'highlight',
      text: 'keep after failure',
    })
    db.$client.exec("CREATE TRIGGER reject_highlight_replacement BEFORE INSERT ON highlights BEGIN SELECT RAISE(ABORT, 'forced replacement failure'); END")

    await expect(createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/6)',
      type: 'highlight',
      text: 'new',
      replaceAnnotationIds: [oldHighlight.id],
    })).rejects.toThrow('forced replacement failure')

    expect(await listAnnotations(ownerId, bookId)).toEqual([expect.objectContaining({ id: oldHighlight.id, text: 'keep after failure' })])
  })

  it('does not retire a foreign highlight named in replacement IDs', async () => {
    const foreignHighlightId = createId('hl')
    const now = Date.now()
    db.insert(schema.highlights).values({
      id: foreignHighlightId,
      userId: otherId,
      bookVersionId: bookId,
      revisionId: null,
      cfiRange: 'epubcfi(/6/2!/4/2)',
      cfiAnchor: null,
      color: 'yellow',
      style: 'highlight',
      text: 'foreign',
      chapter: null,
      chapterHref: null,
      relocation: 'ok',
      createdAt: now,
      updatedAt: now,
      deletedAt: null,
    }).run()

    await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/6)',
      type: 'highlight',
      replaceAnnotationIds: [foreignHighlightId],
    })

    expect(db.select().from(schema.highlights).where(eq(schema.highlights.id, foreignHighlightId)).get()?.deletedAt).toBeNull()
  })

  it('keeps the row id stable when restoring a soft-deleted highlight', async () => {
    const first = await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/2)',
      type: 'highlight',
      text: 'hello',
    })
    await deleteAnnotation(ownerId, first.id)
    const restored = await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/2)',
      type: 'highlight',
      text: 'restored text',
    })
    expect(restored).toBeDefined()
    expect(restored.id).toBe(first.id)
    expect(restored.text).toBe('restored text')
    expect(restored.deletedAt).toBeNull()
  })

  it('searches active annotations for the owner without treating query characters as wildcards', async () => {
    const match = await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/2)',
      type: 'note',
      text: '命中的正文 %',
      note: '关于线索的想法',
      chapter: '第一章',
    })
    await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/4)',
      type: 'highlight',
      text: '另一个正文',
      chapter: '第二章',
    })
    await deleteAnnotation(ownerId, match.id)
    await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/6)',
      type: 'note',
      text: '保留的正文 %',
      note: '只匹配字面量百分号',
      chapter: '第一章',
    })

    const notes = await searchAnnotations(ownerId, bookId, '%')
    expect(notes).toHaveLength(1)
    expect(notes[0]?.text).toBe('保留的正文 %')
    expect(await searchAnnotations(otherId, bookId, '正文')).toEqual([])
  })

  it('persists the TOC href for duplicate chapter labels', async () => {
    const saved = await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/8)',
      type: 'bookmark',
      chapter: '第二十七章',
      chapterHref: 'chapter:second-27',
    })
    expect(saved.chapter).toBe('第二十七章')
    expect(saved.chapterHref).toBe('chapter:second-27')
    // The href must survive a fresh read, not just ride along in the create
    // response object.
    const listed = await listAnnotations(ownerId, bookId)
    expect(listed.find((a) => a.id === saved.id)).toMatchObject({
      chapter: '第二十七章',
      chapterHref: 'chapter:second-27',
    })
  })

  it('persists the current revision on bookmarks in create responses and lists', async () => {
    const revisionId = db.select().from(schema.contentRevisions).get()!.id
    const saved = await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/9)',
      type: 'bookmark',
      revisionId,
    })

    expect(saved.revisionId).toBe(revisionId)
    expect((await listAnnotations(ownerId, bookId)).find((item) => item.id === saved.id)?.revisionId).toBe(revisionId)
  })

  it('rejects bookmarks created against a stale reading revision', async () => {
    await expect(createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/9)',
      type: 'bookmark',
      revisionId: 'stale-revision',
    })).rejects.toMatchObject({ code: 'READER_REVISION_CHANGED' })
  })

  it('keeps the snippet text on bookmarks through create, rename and list', async () => {
    const saved = await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/10)',
      type: 'bookmark',
      text: '上下文片段',
      chapter: '第三章',
    })
    expect(saved.text).toBe('上下文片段')
    const renamed = await updateAnnotation(ownerId, saved.id, { text: '改名后的书签' })
    expect(renamed.text).toBe('改名后的书签')
    const listed = await listAnnotations(ownerId, bookId)
    expect(listed.find((a) => a.id === saved.id)?.text).toBe('改名后的书签')
  })

  it('keeps the author color and style on ideas through create, update and list', async () => {
    const saved = await createAnnotation(ownerId, bookId, {
      cfiRange: 'epubcfi(/6/2!/4/12)',
      type: 'note',
      color: 'green',
      style: 'highlight',
      text: 'quoted text',
      note: 'a thought',
    })
    expect(saved).toMatchObject({ color: 'green', style: 'highlight' })
    const updated = await updateAnnotation(ownerId, saved.id, { color: 'red', style: 'underline' })
    expect(updated).toMatchObject({ color: 'red', style: 'underline' })
    const listed = await listAnnotations(ownerId, bookId)
    expect(listed.find((a) => a.id === saved.id)).toMatchObject({ color: 'red', style: 'underline' })
  })
  it('preserves long multi-paragraph quotes through creation and listing', async () => {
    const text = '　　第一段' + '正文'.repeat(1000) + '\n\n第二段\n换行';
    for (const type of ['highlight', 'note'] as const) {
      const saved = await createAnnotation(ownerId, bookId, { type, cfiRange: `long-${type}`, text, note: type === 'note' ? 'idea' : undefined })
      expect(saved.text).toBe(text)
      expect((await listAnnotations(ownerId, bookId)).find((item) => item.id === saved.id)?.text).toBe(text)
    }
  })

  it('keeps independent bookmark context after rename and finds it in search', async () => {
    const saved = await createAnnotation(ownerId, bookId, { type: 'bookmark', cfiRange: 'context-cfi', text: 'Title', contextText: '第一段\n\ncontext-only phrase' })
    expect(saved.contextText).toBe('第一段\n\ncontext-only phrase')
    const renamed = await updateAnnotation(ownerId, saved.id, { text: 'New title' })
    expect(renamed.contextText).toBe(saved.contextText)
    expect((await searchAnnotations(ownerId, bookId, 'context-only phrase')).map((item) => item.id)).toContain(saved.id)
    expect((await listAnnotations(ownerId, bookId)).find((item) => item.id === saved.id)?.contextText).toBe(saved.contextText)
    await expect(updateAnnotation(otherId, saved.id, { text: 'Unauthorized' })).rejects.toThrow()
  })

  it('restores a soft-deleted highlight through its undo receipt', async () => {
    const saved = await createAnnotation(ownerId, bookId, { type: 'highlight', cfiRange: 'undo-cfi', text: 'undo me' })
    const undo: { token?: string } = {}
    await deleteAnnotation(ownerId, saved.id, undo)
    expect(undo.token).toBeTruthy()
    expect((await listAnnotations(ownerId, bookId)).find((item) => item.id === saved.id)).toBeUndefined()

    await executeUndoReceipt(ownerId, undo.token!)

    const restored = (await listAnnotations(ownerId, bookId)).find((item) => item.id === saved.id)
    expect(restored).toMatchObject({ text: 'undo me', deletedAt: null })
    // Retried undo is an idempotent success.
    await executeUndoReceipt(ownerId, undo.token!)
  })

  it('treats undo after a same-spot re-create as an idempotent success', async () => {
    const saved = await createAnnotation(ownerId, bookId, { type: 'highlight', cfiRange: 'reuse-cfi', text: 'first' })
    const undo: { token?: string } = {}
    await deleteAnnotation(ownerId, saved.id, undo)
    await createAnnotation(ownerId, bookId, { type: 'highlight', cfiRange: 'reuse-cfi', text: 'second' })

    await executeUndoReceipt(ownerId, undo.token!)

    const current = (await listAnnotations(ownerId, bookId)).find((item) => item.id === saved.id)
    expect(current).toMatchObject({ text: 'second', deletedAt: null })
  })

  it('reports a conflict when the deleted row is gone before undo', async () => {
    const saved = await createAnnotation(ownerId, bookId, { type: 'bookmark', cfiRange: 'gone-cfi', text: 'gone' })
    const undo: { token?: string } = {}
    await deleteAnnotation(ownerId, saved.id, undo)
    db.delete(schema.bookmarks).where(eq(schema.bookmarks.id, saved.id)).run()

    await expect(executeUndoReceipt(ownerId, undo.token!)).rejects.toMatchObject({ code: 'UNDO_CONFLICT' })
  })

  it('batch-deletes with one receipt that restores only the undoable rows', async () => {
    const highlight = await createAnnotation(ownerId, bookId, { type: 'highlight', cfiRange: 'batch-hl', text: 'keep me' })
    const bookmark = await createAnnotation(ownerId, bookId, { type: 'bookmark', cfiRange: 'batch-bm', text: 'keep me too' })
    const idea = await createAnnotation(ownerId, bookId, { type: 'note', cfiRange: 'batch-idea', text: 'idea body', note: 'idea note' })
    const undo: { token?: string } = {}
    const result = await batchDeleteAnnotations(ownerId, [highlight.id, bookmark.id, idea.id, 'missing-id'], undo)

    expect(result).toEqual({ succeeded: 3, failed: 1 })
    expect(undo.token).toBeTruthy()
    expect((await listAnnotations(ownerId, bookId)).map((item) => item.id)).not.toContain(highlight.id)

    await executeUndoReceipt(ownerId, undo.token!)

    const listed = (await listAnnotations(ownerId, bookId)).map((item) => item.id)
    expect(listed).toContain(highlight.id)
    expect(listed).toContain(bookmark.id)
    // Ideas cascade hard and stay outside the receipt.
    expect(listed).not.toContain(idea.id)
  })

  it('applies chapter and type scope before limiting matching notes', async () => {
    const early = await createAnnotation(ownerId, bookId, { type: 'highlight', cfiRange: 'early', text: 'needle', chapter: 'Repeated', chapterHref: 'OEBPS/early.xhtml#part' })
    for (let index = 0; index < 25; index++) {
      await createAnnotation(ownerId, bookId, { type: 'highlight', cfiRange: `later-${index}`, text: 'needle', chapter: 'Repeated', chapterHref: 'OEBPS/later.xhtml' })
    }
    const stale = await createAnnotation(ownerId, bookId, { type: 'highlight', cfiRange: 'unresolved', text: 'needle', chapter: 'Repeated', chapterHref: 'OEBPS/early.xhtml' })
    db.update(schema.highlights).set({ relocation: 'unresolved' }).where(eq(schema.highlights.id, stale.id)).run()
    const scope = { type: 'highlight' as const, chapterHrefs: ['OEBPS/early.xhtml'], chapterTitles: [], limit: 1 }
    expect((await searchAnnotations(ownerId, bookId, 'needle', 1, scope)).map((item) => item.id)).toEqual([early.id])
    expect((await listAnnotations(ownerId, bookId, scope)).map((item) => item.id)).toEqual([early.id])
    expect(await searchAnnotations(otherId, bookId, 'needle', 1, scope)).toEqual([])
    expect(await searchAnnotations(ownerId, bookId, 'needle', 1, { ...scope, type: 'note' })).toEqual([])
  })

})

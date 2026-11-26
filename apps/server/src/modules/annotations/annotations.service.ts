import { and, desc, eq, inArray, isNull, ne, or, sql } from 'drizzle-orm'

import type { AnySQLiteColumn } from 'drizzle-orm/sqlite-core'

import { getDb } from '../../db/client'
import { publishedContentFiles, syncContentFiles } from '../../db/content-files'
import { bookmarks, contentFiles, highlights, ideas, ideaCreateReceipts, ideaComments, ideaLikes, libraryBooks, libraryBookVersions, settings } from '../../db/schema'
import { AppError } from '../../middleware/error'
import { recordActivityEvent } from '../../lib/activity-events'
import { sha256 } from '../../lib/hash'
import { createId } from '../../lib/id'
import { issueUndoReceipt } from '../../lib/undo'
import { savePersonalBookSnapshot } from '../../lib/personal-book-archive'
import { cleanContentBlobs } from '../../lib/content-file-lifecycle'
import { assertReadableBook, getBook } from '../books/books.service'
import type { AnnotationCreateReq, AnnotationQueryScope, AnnotationRes, AnnotationUpdateReq, ContentFile } from '@bookdock/shared'
import { assertIdeaSource, IDEA_VISIBILITY_KEY, ideaComposerContext, ideaRevision, privateIdeaLink, readableIdea } from './idea-access'

export function toRes(kind: 'highlight' | 'bookmark' | 'idea', row: {
  id: string
  userId: string
  bookVersionId: string | null
  cfiRange?: string | null
  cfiAnchor?: string | null
  cfi?: string | null
  color?: string
  style?: string
  text?: string | null
  note?: string | null
  title?: string | null
  contextText?: string | null
  chapter?: string | null
  chapterHref?: string | null
  createdAt: number
  updatedAt: number
  deletedAt?: number | null
  visibility?: 'private' | 'shared'
  revisionId?: string | null
  editedAt?: number | null
  importLocator?: string | null
  importChapterIndex?: number | null
}, options?: { images?: ContentFile[] }): AnnotationRes {
  if (kind === 'highlight') {
    return {
      id: row.id, bookId: row.bookVersionId ?? '', cfiRange: row.cfiRange ?? null, cfiAnchor: row.cfiAnchor ?? null,
      type: 'highlight', color: row.color ?? 'yellow', style: (row.style ?? 'highlight') as AnnotationRes['style'],
      text: row.text ?? '', note: null, chapter: row.chapter ?? null, chapterHref: row.chapterHref ?? null,
      revisionId: row.revisionId ?? null, importLocator: row.importLocator ?? null, importChapterIndex: row.importChapterIndex ?? null,
      createdAt: row.createdAt, updatedAt: row.updatedAt, deletedAt: row.deletedAt ?? null,
    }
  }
  if (kind === 'bookmark') {
    return {
      id: row.id, bookId: row.bookVersionId ?? '', cfiRange: row.cfi ?? null, cfiAnchor: null,
      type: 'bookmark', color: 'yellow', style: 'underline',
      text: row.title ?? '', contextText: row.contextText ?? null, note: null, chapter: row.chapter ?? null, chapterHref: row.chapterHref ?? null,
      revisionId: row.revisionId ?? null, createdAt: row.createdAt, updatedAt: row.updatedAt, deletedAt: row.deletedAt ?? null,
    }
  }
  return {
    id: row.id, bookId: row.bookVersionId ?? '', cfiRange: row.cfiRange ?? null, cfiAnchor: row.cfiAnchor ?? null,
    type: 'note', color: row.color ?? 'yellow', style: (row.style ?? 'underline') as AnnotationRes['style'],
    images: options?.images ?? publishedContentFiles(getDb(), 'idea', row.id),
    visibility: row.visibility ?? 'private', revisionId: row.revisionId ?? null, editedAt: row.editedAt ?? null,
    text: row.text ?? '', note: row.note ?? null, chapter: row.chapter ?? null, chapterHref: row.chapterHref ?? null,
    importLocator: row.importLocator ?? null, importChapterIndex: row.importChapterIndex ?? null,
    createdAt: row.createdAt, updatedAt: row.updatedAt, deletedAt: row.deletedAt ?? null,
  }
}

function scopedChapter(scope: AnnotationQueryScope | undefined, type: AnnotationRes['type'], href: AnySQLiteColumn, title: AnySQLiteColumn) {
  if (!scope) return undefined
  if (scope.type && scope.type !== type) return sql`0`
  const path = sql`CASE WHEN instr(${href}, '#') > 0 THEN substr(${href}, 1, instr(${href}, '#') - 1) ELSE ${href} END`
  return or(
    scope.chapterHrefs.length ? inArray(path, scope.chapterHrefs) : sql`0`,
    and(or(isNull(href), eq(href, '')), scope.chapterTitles.length ? inArray(title, scope.chapterTitles) : sql`0`),
  )
}

function scopedLocation(scope: AnnotationQueryScope | undefined, revisionId: AnySQLiteColumn, relocation: AnySQLiteColumn, currentRevisionId: string | null) {
  if (!scope) return undefined
  return and(or(isNull(relocation), ne(relocation, 'unresolved')), or(isNull(revisionId), currentRevisionId ? eq(revisionId, currentRevisionId) : sql`0`))
}

export async function listAnnotations(userId: string, bookId: string, scope?: AnnotationQueryScope) {
  const db = getDb()
  const currentRevisionId = ideaRevision(userId, bookId)?.id ?? null
  const [hl, bm, ideaRows] = await Promise.all([
    db.select().from(highlights)
      .where(and(eq(highlights.userId, userId), eq(highlights.bookVersionId, bookId), isNull(highlights.deletedAt), scopedChapter(scope, 'highlight', highlights.chapterHref, highlights.chapter), scopedLocation(scope, highlights.revisionId, highlights.relocation, currentRevisionId)))
      .orderBy(desc(scope ? highlights.updatedAt : highlights.createdAt), desc(highlights.id)).limit(scope?.limit ?? -1).all(),
    db.select().from(bookmarks)
      .where(and(eq(bookmarks.userId, userId), eq(bookmarks.bookVersionId, bookId), isNull(bookmarks.deletedAt), scopedChapter(scope, 'bookmark', bookmarks.chapterHref, bookmarks.chapter), scopedLocation(scope, bookmarks.revisionId, bookmarks.relocation, currentRevisionId)))
      .orderBy(desc(scope ? bookmarks.updatedAt : bookmarks.createdAt), desc(bookmarks.id)).limit(scope?.limit ?? -1).all(),
    db.select().from(ideas)
      .where(and(eq(ideas.userId, userId), eq(ideas.bookVersionId, bookId), isNull(ideas.deletedAt), scopedChapter(scope, 'note', ideas.chapterHref, ideas.chapter), scopedLocation(scope, ideas.revisionId, ideas.relocation, currentRevisionId)))
      .orderBy(desc(scope ? ideas.updatedAt : ideas.createdAt), desc(ideas.id)).limit(scope?.limit ?? -1).all(),
  ])
  const ideaIds = ideaRows.map((row) => row.id)
  const likes = ideaIds.length
    ? db.select({ ideaId: ideaLikes.ideaId, userId: ideaLikes.userId })
        .from(ideaLikes)
        .where(inArray(ideaLikes.ideaId, ideaIds))
        .all()
    : []
  const comments = ideaIds.length
    ? db.select({ ideaId: ideaComments.ideaId })
        .from(ideaComments)
        .where(and(inArray(ideaComments.ideaId, ideaIds), isNull(ideaComments.deletedAt)))
        .all()
    : []

  const likesByIdea = new Map<string, { count: number; liked: boolean }>()
  for (const like of likes) {
    const entry = likesByIdea.get(like.ideaId) ?? { count: 0, liked: false }
    entry.count += 1
    if (like.userId === userId) entry.liked = true
    likesByIdea.set(like.ideaId, entry)
  }

  const commentsByIdea = new Map<string, number>()
  for (const c of comments) {
    commentsByIdea.set(c.ideaId, (commentsByIdea.get(c.ideaId) ?? 0) + 1)
  }

  return [
    ...hl.map((row) => ({ ...toRes('highlight', row), revisionId: row.revisionId, locationAvailable: row.relocation !== 'unresolved' && (!row.revisionId || row.revisionId === currentRevisionId) })),
    ...bm.map((row) => ({ ...toRes('bookmark', row), revisionId: row.revisionId, locationAvailable: row.relocation !== 'unresolved' && (!row.revisionId || row.revisionId === currentRevisionId) })),
    // Legacy ideas predate revision provenance (revisionId null): they remain
    // locatable via CFI, so only an explicit revision mismatch disables them.
    ...ideaRows.map((row) => {
      const ideaLike = likesByIdea.get(row.id)
      const commentCount = commentsByIdea.get(row.id) ?? 0
      return {
        ...toRes('idea', row),
        likeCount: ideaLike?.count ?? 0,
        liked: ideaLike?.liked ?? false,
        commentCount,
        locationAvailable: row.relocation !== 'unresolved' && (!row.revisionId || !currentRevisionId || row.revisionId === currentRevisionId),
      }
    }),
  ]
}

export async function searchAnnotations(userId: string, bookId: string, query: string, limit = 8, scope?: AnnotationQueryScope) {
  const normalized = query.trim().slice(0, 200)
  if (!normalized) return []
  const db = getDb()
  const currentRevisionId = ideaRevision(userId, bookId)?.id ?? null
  const hl = db.select().from(highlights)
    .where(and(
      eq(highlights.userId, userId),
      eq(highlights.bookVersionId, bookId),
      isNull(highlights.deletedAt),
      scopedChapter(scope, 'highlight', highlights.chapterHref, highlights.chapter), scopedLocation(scope, highlights.revisionId, highlights.relocation, currentRevisionId),
      sql`(
        instr(lower(${highlights.text}), lower(${normalized})) > 0
        OR instr(lower(coalesce(${highlights.chapter}, '')), lower(${normalized})) > 0
      )`,
    ))
    .orderBy(desc(highlights.updatedAt), desc(highlights.id))
    .limit(Math.min(Math.max(scope?.limit ?? limit, 1), 20))
    .all()
  const bm = db.select().from(bookmarks)
    .where(and(
      eq(bookmarks.userId, userId),
      eq(bookmarks.bookVersionId, bookId),
      isNull(bookmarks.deletedAt),
      scopedChapter(scope, 'bookmark', bookmarks.chapterHref, bookmarks.chapter), scopedLocation(scope, bookmarks.revisionId, bookmarks.relocation, currentRevisionId),
      sql`(
        instr(lower(coalesce(${bookmarks.title}, '')), lower(${normalized})) > 0
        OR instr(lower(coalesce(${bookmarks.chapter}, '')), lower(${normalized})) > 0
        OR instr(lower(coalesce(${bookmarks.contextText}, '')), lower(${normalized})) > 0
      )`,
    ))
    .orderBy(desc(bookmarks.updatedAt), desc(bookmarks.id))
    .limit(Math.min(Math.max(scope?.limit ?? limit, 1), 20))
    .all()
  const ideaRows = db.select().from(ideas)
    .where(and(
      eq(ideas.userId, userId),
      eq(ideas.bookVersionId, bookId),
      isNull(ideas.deletedAt),
      scopedChapter(scope, 'note', ideas.chapterHref, ideas.chapter), scopedLocation(scope, ideas.revisionId, ideas.relocation, currentRevisionId),
      sql`(
        instr(lower(${ideas.text}), lower(${normalized})) > 0
        OR instr(lower(coalesce(${ideas.note}, '')), lower(${normalized})) > 0
        OR instr(lower(coalesce(${ideas.chapter}, '')), lower(${normalized})) > 0
      )`,
    ))
    .orderBy(desc(ideas.updatedAt), desc(ideas.id))
    .limit(Math.min(Math.max(scope?.limit ?? limit, 1), 20))
    .all()
  return [
    ...hl.map((row) => ({ ...toRes('highlight', row), locationAvailable: row.relocation !== 'unresolved' && (!row.revisionId || row.revisionId === currentRevisionId) })),
    ...bm.map((row) => ({ ...toRes('bookmark', row), locationAvailable: row.relocation !== 'unresolved' && (!row.revisionId || row.revisionId === currentRevisionId) })),
    ...ideaRows.map((row) => ({ ...toRes('idea', row), locationAvailable: row.relocation !== 'unresolved' && (!row.revisionId || row.revisionId === currentRevisionId) })),
  ]
}

export async function createAnnotation(userId: string, bookId: string, data: AnnotationCreateReq, showHidden = false) {
  const db = getDb()
  if (data.type !== 'note' && (data.imageIds !== undefined || data.draftId !== undefined)) throw new AppError('VALIDATION_ERROR', 'Only ideas accept images')
  if (data.type !== 'highlight' && data.replaceAnnotationIds !== undefined) throw new AppError('VALIDATION_ERROR', 'Only highlights accept replacement IDs')
  // Reading data belongs to User x BookVersion, not to a private card: anyone
  // with read rights may annotate, with or without collecting first. Guests
  // never reach here (mutations are guest-refused at the guard).
  await assertReadableBook(userId, bookId, showHidden)
  const snapshot = await getBook(userId, bookId, { showHidden })
  const now = Date.now()
  const activeRevision = data.type !== 'note' ? ideaRevision(userId, bookId)?.id ?? null : null
  if (data.type !== 'note' && data.revisionId && data.revisionId !== activeRevision) {
    throw new AppError('READER_REVISION_CHANGED', 'The reading revision has changed')
  }
  const revisionId = data.revisionId === null ? null : activeRevision
  if (data.type === 'highlight') {
    return db.transaction((tx) => {
      savePersonalBookSnapshot(tx as unknown as ReturnType<typeof getDb>, userId, bookId, snapshot)
      if (data.replaceAnnotationIds && data.replaceAnnotationIds.length > 0) {
        tx.update(highlights).set({ deletedAt: now, updatedAt: now }).where(and(
          inArray(highlights.id, data.replaceAnnotationIds),
          eq(highlights.userId, userId),
          eq(highlights.bookVersionId, bookId),
        )).run()
      }

      // A soft-deleted highlight at this CFI is restored instead of forked.
      const existing = tx.select().from(highlights)
        .where(and(
          eq(highlights.userId, userId),
          eq(highlights.bookVersionId, bookId),
          eq(highlights.cfiRange, data.cfiRange),
          eq(highlights.relocation, 'ok'),
          or(isNull(highlights.revisionId), revisionId ? eq(highlights.revisionId, revisionId) : undefined),
        )).orderBy(desc(highlights.revisionId)).get()
      if (existing) {
        tx.update(highlights).set({
          cfiAnchor: data.cfiAnchor ?? existing.cfiAnchor,
          color: data.color ?? existing.color,
          style: data.style ?? existing.style,
          text: data.text ?? existing.text,
          chapter: data.chapter ?? existing.chapter,
          chapterHref: data.chapterHref ?? existing.chapterHref,
          revisionId,
          deletedAt: null,
          updatedAt: now,
        }).where(eq(highlights.id, existing.id)).run()
        return toRes('highlight', tx.select().from(highlights).where(eq(highlights.id, existing.id)).get()!)
      }
      const row = {
        id: createId('hl'),
        userId,
        bookVersionId: bookId,
        revisionId,
        cfiRange: data.cfiRange,
        cfiAnchor: data.cfiAnchor ?? null,
        color: data.color ?? 'yellow',
        style: data.style ?? 'highlight',
        text: data.text ?? '',
        chapter: data.chapter ?? null,
        chapterHref: data.chapterHref ?? null,
        relocation: 'ok' as const,
        createdAt: now,
        updatedAt: now,
        deletedAt: null,
      }
      tx.insert(highlights).values(row).run()
      return toRes('highlight', row)
    })
  }
  if (data.type === 'bookmark') {
    savePersonalBookSnapshot(db, userId, bookId, snapshot)
    const existing = db.select().from(bookmarks)
      .where(and(
        eq(bookmarks.userId, userId),
        eq(bookmarks.bookVersionId, bookId),
        eq(bookmarks.cfi, data.cfiRange),
        eq(bookmarks.relocation, 'ok'),
        or(isNull(bookmarks.revisionId), revisionId ? eq(bookmarks.revisionId, revisionId) : undefined),
      )).orderBy(desc(bookmarks.revisionId)).get()
    if (existing) {
      db.update(bookmarks).set({
        chapter: data.chapter ?? existing.chapter,
        chapterHref: data.chapterHref ?? existing.chapterHref,
        // Restoring refreshes the snippet like the legacy path did: an
        // explicit new text wins, otherwise the surviving title stays.
        title: data.text ?? existing.title,
        contextText: data.contextText ?? existing.contextText,
        revisionId,
        deletedAt: null,
        updatedAt: now,
      }).where(eq(bookmarks.id, existing.id)).run()
      return toRes('bookmark', db.select().from(bookmarks).where(eq(bookmarks.id, existing.id)).get()!)
    }
    const row = {
      id: createId('bm'),
      userId,
      bookVersionId: bookId,
      revisionId,
      cfi: data.cfiRange,
      chapter: data.chapter ?? null,
      chapterHref: data.chapterHref ?? null,
      title: data.text ?? null,
      contextText: data.contextText ?? null,
      createdAt: now,
      updatedAt: now,
      deletedAt: null,
    }
    db.insert(bookmarks).values(row).run()
    return toRes('bookmark', row)
  }
  // Notes are exempt from dedup: rereads produce new ideas on the same range.
  const context = await ideaComposerContext(userId, bookId)
  const visibility = data.visibility ?? context.defaultVisibility
  const link = privateIdeaLink(userId, bookId)
  if (visibility === 'shared' && (!context.eligible || !context.sourceReadable)) throw new AppError('ANNOTATION_NOT_FOUND')
  const revision = ideaRevision(userId, bookId)
  const { requestId, expectedUserId: _expectedUserId, ...payload } = data
  const payloadHash = requestId ? sha256(Buffer.from(JSON.stringify(payload, Object.keys(payload).sort()))) : null
  const row = {
    id: createId('idea'),
    userId,
    bookVersionId: bookId,
    cfiRange: data.cfiRange,
    cfiAnchor: data.cfiAnchor ?? null,
    color: data.color ?? 'yellow',
    style: data.style ?? 'underline',
    text: data.text ?? '',
    note: data.note ?? null,
    visibility,
    sharedLibraryId: context.eligible ? link!.sourceLibraryId : null,
    sourceLibraryBookVersionId: context.eligible ? link!.sourceLibraryBookVersionId : null,
    revisionId: data.revisionId === null ? null : revision?.id ?? null,
    chapter: data.chapter ?? null,
    chapterHref: data.chapterHref ?? null,
    createdAt: now,
    updatedAt: now,
    deletedAt: null,
  }
  return db.transaction((tx) => {
    if (requestId && payloadHash) {
      const receipt = tx.select().from(ideaCreateReceipts).where(and(
        eq(ideaCreateReceipts.userId, userId), eq(ideaCreateReceipts.requestId, requestId),
      )).get()
      if (receipt) {
        if (receipt.bookVersionId !== bookId || receipt.payloadHash !== payloadHash) {
          throw new AppError('VALIDATION_ERROR', 'Request ID was already used for another idea')
        }
        const existing = tx.select().from(ideas).where(eq(ideas.id, receipt.ideaId)).get()
        if (!existing || existing.deletedAt) throw new AppError('ANNOTATION_NOT_FOUND')
        return toRes('idea', existing)
      }
    }
    if (data.revisionId && data.revisionId !== revision?.id) {
      throw new AppError('READER_REVISION_CHANGED', 'The reading revision has changed')
    }
    savePersonalBookSnapshot(tx as unknown as ReturnType<typeof getDb>, userId, bookId, snapshot)
    tx.insert(ideas).values(row).run()
    if (requestId && payloadHash) tx.insert(ideaCreateReceipts).values({
      userId, requestId, bookVersionId: bookId, payloadHash, ideaId: row.id,
    }).run()
    syncContentFiles(tx, { userId, domain: 'idea', targetId: row.id, bookVersionId: bookId, draftId: data.draftId, ids: data.imageIds ?? [], imageIds: data.imageIds ?? [] })
    if (visibility === 'shared' && row.sharedLibraryId && row.sourceLibraryBookVersionId) {
      const listing = tx.select().from(libraryBookVersions).where(and(
        eq(libraryBookVersions.id, row.sourceLibraryBookVersionId),
        eq(libraryBookVersions.libraryId, row.sharedLibraryId),
      )).get()
      const work = listing ? tx.select().from(libraryBooks).where(and(
        eq(libraryBooks.id, listing.libraryBookId),
        eq(libraryBooks.libraryId, row.sharedLibraryId!),
      )).get() : null
      if (listing && work && !work.deletedAt) {
        recordActivityEvent(tx, {
          idempotencyKey: `idea.published:${row.id}`,
          eventType: 'idea.published',
          audience: 'library',
          libraryId: row.sharedLibraryId,
          actorUserId: userId,
          targetKind: 'idea',
          targetId: row.id,
          workId: listing.libraryBookId,
          versionId: row.bookVersionId,
          occurredAt: row.createdAt,
        })
      }
    }
    if (context.eligible) {
      tx.insert(settings).values({ id: createId('setting'), userId, key: IDEA_VISIBILITY_KEY, value: visibility })
        .onConflictDoUpdate({ target: [settings.userId, settings.key], set: { value: visibility } }).run()
    }
    return toRes('idea', row)
  })
}

type OwnedAnnotation =
  | { kind: 'highlight'; row: typeof highlights.$inferSelect }
  | { kind: 'bookmark'; row: typeof bookmarks.$inferSelect }
  | { kind: 'idea'; row: typeof ideas.$inferSelect }

async function ownedAnnotation(userId: string, annotationId: string): Promise<OwnedAnnotation> {
  const db = getDb()
  const highlight = db.select().from(highlights).where(eq(highlights.id, annotationId)).get()
  if (highlight && highlight.userId === userId) return { kind: 'highlight', row: highlight }
  const bookmark = db.select().from(bookmarks).where(eq(bookmarks.id, annotationId)).get()
  if (bookmark && bookmark.userId === userId) return { kind: 'bookmark', row: bookmark }
  const idea = db.select().from(ideas).where(eq(ideas.id, annotationId)).get()
  if (idea && idea.userId === userId) return { kind: 'idea', row: idea }
  throw new AppError('ANNOTATION_NOT_FOUND')
}

export async function updateAnnotation(userId: string, annotationId: string, data: AnnotationUpdateReq) {
  const db = getDb()
  const owned = await ownedAnnotation(userId, annotationId)
  if (owned.kind !== 'idea' && (data.imageIds !== undefined || data.draftId !== undefined)) throw new AppError('VALIDATION_ERROR', 'Only ideas accept images')
  const now = Date.now()
  if (owned.kind === 'highlight') {
    db.update(highlights).set({
      color: data.color ?? owned.row.color,
      style: data.style ?? owned.row.style,
      text: data.text ?? owned.row.text,
      updatedAt: now,
    }).where(eq(highlights.id, owned.row.id)).run()
    return toRes('highlight', { ...owned.row, color: data.color ?? owned.row.color, style: data.style ?? owned.row.style, text: data.text ?? owned.row.text, updatedAt: now })
  }
  if (owned.kind === 'bookmark') {
    // The rename entry point writes the title through text; nothing else on
    // a bookmark is user-editable.
    db.update(bookmarks).set({
      title: data.text ?? owned.row.title,
      updatedAt: now,
    }).where(eq(bookmarks.id, owned.row.id)).run()
    return toRes('bookmark', { ...owned.row, title: data.text ?? owned.row.title, updatedAt: now })
  }
  const visibility = data.visibility ?? owned.row.visibility
  let source = { sharedLibraryId: owned.row.sharedLibraryId, sourceLibraryBookVersionId: owned.row.sourceLibraryBookVersionId }
  if (visibility === 'shared' && owned.row.visibility !== 'shared') {
    const link = privateIdeaLink(userId, owned.row.bookVersionId ?? '')
    if (!link || link.kind !== 'shared') throw new AppError('ANNOTATION_NOT_FOUND')
    if (!source.sharedLibraryId && !source.sourceLibraryBookVersionId) {
      source = { sharedLibraryId: link.sourceLibraryId, sourceLibraryBookVersionId: link.sourceLibraryBookVersionId }
    }
    if (source.sharedLibraryId !== link.sourceLibraryId || source.sourceLibraryBookVersionId !== link.sourceLibraryBookVersionId) throw new AppError('ANNOTATION_NOT_FOUND')
  }
  if (visibility === 'shared') await assertIdeaSource(userId, { ...source, bookVersionId: owned.row.bookVersionId })
  if (data.text !== undefined && data.text !== owned.row.text) throw new AppError('VALIDATION_ERROR', 'The original quotation is immutable')
  const imageIdsChanged = data.imageIds !== undefined
    && data.imageIds.join('\0') !== publishedContentFiles(db, 'idea', owned.row.id).map((file) => file.id).join('\0')
  const patch = {
    ...source, visibility,
    color: data.color ?? owned.row.color,
    style: data.style ?? owned.row.style,
    text: data.text ?? owned.row.text,
    note: data.note ?? owned.row.note,
    updatedAt: now,
    editedAt: (data.note !== undefined && data.note !== owned.row.note) || imageIdsChanged ? now : owned.row.editedAt,
  }
  db.transaction((tx) => {
    tx.update(ideas).set(patch).where(eq(ideas.id, owned.row.id)).run()
    if (data.imageIds !== undefined) syncContentFiles(tx, { userId, domain: 'idea', targetId: owned.row.id, draftId: data.draftId, ids: data.imageIds, imageIds: data.imageIds })
    if (owned.row.visibility !== 'shared' && visibility === 'shared' && source.sharedLibraryId && source.sourceLibraryBookVersionId) {
      const listing = tx.select().from(libraryBookVersions).where(and(
        eq(libraryBookVersions.id, source.sourceLibraryBookVersionId),
        eq(libraryBookVersions.libraryId, source.sharedLibraryId),
      )).get()
      const work = listing ? tx.select().from(libraryBooks).where(and(
        eq(libraryBooks.id, listing.libraryBookId),
        eq(libraryBooks.libraryId, source.sharedLibraryId!),
      )).get() : null
      if (listing && work && !work.deletedAt) {
        recordActivityEvent(tx, {
          idempotencyKey: `idea.published:${owned.row.id}`,
          eventType: 'idea.published',
          audience: 'library',
          libraryId: source.sharedLibraryId,
          actorUserId: userId,
          targetKind: 'idea',
          targetId: owned.row.id,
          workId: listing.libraryBookId,
          versionId: owned.row.bookVersionId,
          occurredAt: now,
        })
      }
    }
  })
  await cleanContentBlobs()
  return toRes('idea', { ...owned.row, ...patch })
}

type DeletedAnnotation = { response: AnnotationRes; restore?: () => void }

async function deleteAnnotationInternal(userId: string, annotationId: string): Promise<DeletedAnnotation> {
  const db = getDb()
  let owned: OwnedAnnotation
  try {
    owned = await ownedAnnotation(userId, annotationId)
  } catch (error) {
    if (!(error instanceof AppError)) throw error
    const access = await readableIdea(userId, annotationId)
    if (!access.manager) throw new AppError('ANNOTATION_NOT_FOUND')
    owned = { kind: 'idea', row: access.row }
  }
  const now = Date.now()
  if (owned.kind === 'highlight') {
    const row = owned.row
    const previousUpdatedAt = row.updatedAt
    db.update(highlights).set({ deletedAt: now, updatedAt: now }).where(eq(highlights.id, row.id)).run()
    return {
      response: toRes('highlight', { ...row, deletedAt: now, updatedAt: now }),
      restore: () => db.transaction((tx) => {
        const current = tx.select().from(highlights).where(eq(highlights.id, row.id)).get()
        if (!current || current.userId !== userId) throw new AppError('UNDO_CONFLICT', 'The highlight changed after deletion')
        if (current.deletedAt === null) return
        tx.update(highlights).set({ deletedAt: null, updatedAt: previousUpdatedAt }).where(eq(highlights.id, row.id)).run()
      }),
    }
  }
  if (owned.kind === 'bookmark') {
    const row = owned.row
    const previousUpdatedAt = row.updatedAt
    db.update(bookmarks).set({ deletedAt: now, updatedAt: now }).where(eq(bookmarks.id, row.id)).run()
    return {
      response: toRes('bookmark', { ...row, deletedAt: now, updatedAt: now }),
      restore: () => db.transaction((tx) => {
        const current = tx.select().from(bookmarks).where(eq(bookmarks.id, row.id)).get()
        if (!current || current.userId !== userId) throw new AppError('UNDO_CONFLICT', 'The bookmark changed after deletion')
        if (current.deletedAt === null) return
        tx.update(bookmarks).set({ deletedAt: null, updatedAt: previousUpdatedAt }).where(eq(bookmarks.id, row.id)).run()
      }),
    }
  }
  if (owned.row.visibility === 'shared') await assertIdeaSource(userId, owned.row)
  db.transaction((tx) => {
    if (owned.kind === 'idea' && owned.row.visibility === 'shared' && owned.row.sharedLibraryId && owned.row.sourceLibraryBookVersionId) {
      const listing = tx.select().from(libraryBookVersions).where(and(
        eq(libraryBookVersions.id, owned.row.sourceLibraryBookVersionId),
        eq(libraryBookVersions.libraryId, owned.row.sharedLibraryId),
      )).get()
      const work = listing ? tx.select().from(libraryBooks).where(and(
        eq(libraryBooks.id, listing.libraryBookId),
        eq(libraryBooks.libraryId, owned.row.sharedLibraryId!),
      )).get() : null
      if (listing && work) {
        recordActivityEvent(tx, {
          idempotencyKey: `idea.deleted:${owned.row.id}`,
          eventType: 'idea.deleted',
          audience: 'manager',
          libraryId: owned.row.sharedLibraryId,
          actorUserId: userId,
          targetKind: 'idea',
          targetId: owned.row.id,
          workId: listing.libraryBookId,
          versionId: owned.row.bookVersionId,
          occurredAt: now,
          snapshotWorkTitle: work.title,
          snapshotAuthorId: owned.row.userId,
        })
      }
    }
    tx.delete(ideaComments).where(eq(ideaComments.ideaId, owned.row.id)).run()
    tx.delete(ideaLikes).where(eq(ideaLikes.ideaId, owned.row.id)).run()
    tx.delete(contentFiles).where(eq(contentFiles.ideaId, owned.row.id)).run()
    tx.update(ideas).set({ deletedAt: now, updatedAt: now }).where(eq(ideas.id, owned.row.id)).run()
  })
  await cleanContentBlobs()
  // Ideas cascade hard (comments, likes, files), so they keep the confirm
  // dialog and stay outside the undo receipts.
  return { response: toRes('idea', { ...owned.row, deletedAt: now, updatedAt: now }) }
}

export async function deleteAnnotation(userId: string, annotationId: string, undo?: { token?: string }) {
  const { response, restore } = await deleteAnnotationInternal(userId, annotationId)
  if (restore && undo) undo.token = issueUndoReceipt(userId, restore)
  return response
}

export async function batchDeleteAnnotations(userId: string, ids: string[], undo?: { token?: string }) {
  let succeeded = 0
  let failed = 0
  const restorers: Array<() => void> = []
  for (const id of [...new Set(ids)]) {
    try {
      const { restore } = await deleteAnnotationInternal(userId, id)
      if (restore) restorers.push(restore)
      succeeded += 1
    } catch {
      failed += 1
    }
  }
  if (restorers.length > 0 && undo) {
    undo.token = issueUndoReceipt(userId, () => {
      for (const restore of restorers) restore()
    })
  }
  return { succeeded, failed }
}

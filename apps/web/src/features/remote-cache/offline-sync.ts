import type {
  AnnotationRes,
  ContentFile,
  ReadingProgressRes,
  ReadingProgressUpdateReq,
} from '@bookdock/shared'
import { isAppliedAnnotationDelete, readingSyncRejection } from '@bookdock/shared'

import { ApiError, apiDelete, apiGet, apiPost, apiPut, apiUpload } from '@/api/client'
import { retryReadingRecords } from '@/features/reader/lib/reading-record-queue'
import { notify } from '@/lib/notifications'
import { queryClient } from '@/lib/query-client'
import { withReveal } from '@/lib/reveal-hidden'
import { useAuthStore } from '@/stores/auth.store'

import {
  remoteBookCache,
  remoteCacheScopeKey,
  type OfflineNoteOp,
  type OfflinePendingProgress,
  type RemoteBookCacheRepository,
} from './remote-book-cache'
import { useRemoteCacheStore } from './remote-cache.store'

const inFlightFlushes = new Set<string>()
const inFlightProgress = new Map<string, Promise<boolean>>()
let initialized = false

export function isOfflineOrNetworkError(error: unknown): boolean {
  if (typeof navigator !== 'undefined' && navigator.onLine === false) return true
  if (error instanceof ApiError) {
    return error.code === 'NETWORK_ERROR' || error.status === 0
  }
  return error instanceof TypeError || (error instanceof Error && /network|fetch|offline|load failed/i.test(error.message))
}

export function mergePendingProgress(
  serverProgress: ReadingProgressRes | null,
  pending: OfflinePendingProgress | null,
): ReadingProgressRes | null {
  if (!pending) return serverProgress
  if (serverProgress) {
    const expected = pending.body.expectedUpdatedAt
    if (expected !== undefined ? expected !== serverProgress.updatedAt : pending.updatedAt <= serverProgress.updatedAt) {
      return serverProgress
    }
  }
  return {
    id: serverProgress?.id ?? `prog-${pending.bookId}`,
    bookId: pending.bookId,
    progressRevisionId: pending.revisionId ?? serverProgress?.progressRevisionId ?? null,
    coverageRevisionId: pending.revisionId ?? serverProgress?.coverageRevisionId ?? null,
    cfi: pending.body.cfi ?? serverProgress?.cfi ?? null,
    contentCfi: pending.body.contentCfi ?? pending.body.cfi ?? serverProgress?.contentCfi ?? null,
    chapter: pending.body.chapter ?? serverProgress?.chapter ?? null,
    chapterIndex: pending.body.chapterIndex ?? (pending.body.cfi === undefined || pending.body.cfi === serverProgress?.cfi ? serverProgress?.chapterIndex : undefined),
    percent: pending.body.percent,
    fraction: pending.body.fraction ?? serverProgress?.fraction ?? pending.body.percent / 100,
    readFraction: serverProgress?.readFraction ?? 0,
    locationAvailable: true,
    coverageAvailable: serverProgress?.coverageAvailable ?? true,
    contentUpdateUnseen: serverProgress?.contentUpdateUnseen ?? false,
    updatedAt: pending.updatedAt,
  }
}

export function applyOfflineNoteOps(
  baseNotes: AnnotationRes[],
  ops: OfflineNoteOp[],
): AnnotationRes[] {
  let list = [...baseNotes]
  for (const op of ops) {
    if (op.type === 'create') {
      if (!list.some((item) => item.id === op.tempId)) {
        list.push(op.optimistic)
      }
    } else if (op.type === 'update') {
      list = list.map((item) =>
        item.id === op.noteId
          ? {
              ...item,
              ...(op.body.text !== undefined ? { text: op.body.text } : {}),
              ...(op.body.note !== undefined ? { note: op.body.note } : {}),
              ...(op.body.color !== undefined ? { color: op.body.color } : {}),
              ...(op.body.style !== undefined ? { style: op.body.style } : {}),
              updatedAt: op.updatedAt,
            }
          : item,
      )
    } else if (op.type === 'delete') {
      list = list.filter((item) => item.id !== op.noteId)
    }
  }
  return list
}

export function flushRemotePendingProgress(
  accountId: string,
  bookId: string,
  repository: RemoteBookCacheRepository = remoteBookCache,
): Promise<boolean> {
  if (typeof navigator !== 'undefined' && navigator.onLine === false) return Promise.resolve(false)
  const scopeKey = remoteCacheScopeKey(accountId)
  const key = JSON.stringify([scopeKey, bookId])
  const running = inFlightProgress.get(key)
  if (running) return running

  const sync = async () => {
    const progressPath = `/progress/${encodeURIComponent(bookId)}`
    const readProgress = () => apiGet<{ data: ReadingProgressRes | null }>(
      withReveal(`${progressPath}?expectedUserId=${encodeURIComponent(accountId)}`),
      { priority: 'background' },
    )
    while (useAuthStore.getState().user?.id === accountId) {
      const pending = await repository.beginPendingProgress(scopeKey, bookId)
      if (!pending) return true
      try {
        const expected = pending.body.expectedUpdatedAt
        const latest = expected === undefined && !pending.body.requestId ? await readProgress() : undefined
        if (latest?.data) await repository.finishPendingProgress(pending, 'progressConflict')
        if (useAuthStore.getState().user?.id !== accountId) return false
        const res = latest?.data ? latest : await apiPut<{ data: ReadingProgressRes | null }>(
          withReveal(progressPath),
          { ...pending.body, expectedUserId: pending.body.expectedUserId ?? accountId, expectedUpdatedAt: expected ?? null },
          { priority: 'background' },
        )
        if (!res.data) return false
        await repository.finishPendingProgress(pending, res.data, !latest?.data)
        await projectProgress(res.data)
      } catch (error) {
        if (isOfflineOrNetworkError(error) || !(error instanceof ApiError)) return false
        const reason = readingSyncRejection(error.status ?? 0, error.code)
        if (!reason) return true
        await repository.finishPendingProgress(pending, reason)
        if (reason === 'progressConflict' && useAuthStore.getState().user?.id === accountId) {
          const latest = await readProgress().catch(() => null)
          if (latest?.data) await repository.finishPendingProgress(pending, latest.data)
          if (latest) await projectProgress(latest.data)
          void queryClient.invalidateQueries({ queryKey: ['reader-live-progress', accountId, bookId] })
        }
      }
    }
    return false
  }

  async function projectProgress(confirmed: ReadingProgressRes | null) {
    const newer = await repository.getPendingProgress(scopeKey, bookId)
    if (useAuthStore.getState().user?.id !== accountId) return
    queryClient.setQueryData(['progress', bookId, 'user'], { data: mergePendingProgress(confirmed, newer) })
    if (!newer) void queryClient.invalidateQueries({ queryKey: ['progress', bookId, 'user'] })
  }

  const started = sync().finally(() => { inFlightProgress.delete(key) })
  inFlightProgress.set(key, started)
  return started
}

function isUserAuthoredNoteOp(op: OfflineNoteOp): boolean {
  if (op.type === 'create') {
    return op.body.type === 'note' || Boolean(op.body.note?.trim())
  }
  if (op.type === 'update') {
    return Boolean(op.body.note?.trim())
  }
  return false
}

export async function flushRemoteOfflineOutbox(
  accountId: string,
  targetBookId?: string,
  repository: RemoteBookCacheRepository = remoteBookCache,
): Promise<void> {
  if (!accountId) return
  if (typeof navigator !== 'undefined' && navigator.onLine === false) return
  const scopeKey = remoteCacheScopeKey(accountId)
  if (inFlightFlushes.has(scopeKey)) return
  inFlightFlushes.add(scopeKey)

  let rejectedUserNotes = 0
  try {
    void retryReadingRecords()
    const summary = await repository.getOutboxSummary(scopeKey)
    const bookIds = targetBookId ? (summary[targetBookId] ? [targetBookId] : []) : Object.keys(summary)
    for (const bookId of bookIds) {
      if (useAuthStore.getState().user?.id !== accountId) break
      if (!await flushRemotePendingProgress(accountId, bookId, repository)) continue

      let ops = await repository.getPendingNoteOps(scopeKey, bookId)
      if (ops.length > 0) {
        let networkBlocked = false

        while (ops.length > 0) {
          if (useAuthStore.getState().user?.id !== accountId) break
          let op = ops[0]!
          if (op.type === 'create') {
            const submitted = await repository.beginNoteCreate(scopeKey, bookId, op.opId)
            if (!submitted) {
              ops = await repository.getPendingNoteOps(scopeKey, bookId)
              continue
            }
            op = submitted
          }
          if (useAuthStore.getState().user?.id !== accountId) break
          try {
            if (op.type === 'create') {
              let draftId = op.body.draftId
              const uploadedImageIds: string[] = [...(op.body.imageIds ?? [])]
              if (op.pendingImageIds?.length) {
                draftId = draftId ?? op.opId
                for (const pendingId of op.pendingImageIds) {
                  const previous = op.uploadedImages?.[pendingId]
                  if (previous) {
                    uploadedImageIds.push(previous)
                    continue
                  }
                  const blob = await repository.getOutboxImage(scopeKey, bookId, pendingId)
                  if (!blob) continue
                  const query = new URLSearchParams({
                    domain: 'idea',
                    bookVersionId: bookId,
                    draftId,
                    kind: 'image',
                  })
                  const file = new File([blob], `${pendingId}.webp`, { type: blob.type || 'image/webp' })
                  const uploaded = await apiUpload<{ data: ContentFile }>(`/content-files?${query}`, file, 'POST')
                  await repository.acknowledgeOutboxImage(scopeKey, bookId, op.opId, pendingId, uploaded.data.id)
                  uploadedImageIds.push(uploaded.data.id)
                }
              }
              const created = await apiPost<{ data: AnnotationRes }>(
                withReveal(`/annotations/book/${encodeURIComponent(bookId)}`),
                {
                  ...op.body,
                  expectedUserId: op.body.expectedUserId ?? accountId,
                  ...(op.body.type === 'note' ? { requestId: op.body.requestId ?? op.opId } : {}),
                  ...(draftId ? { draftId } : {}),
                  ...(uploadedImageIds.length > 0 ? { imageIds: uploadedImageIds } : {}),
                },
                { priority: 'background' },
              )
              if (created.data?.id) {
                ops = await repository.resolveCreatedNoteOp(scopeKey, bookId, op.opId, op.tempId, created.data)
              } else {
                networkBlocked = true
                break
              }
            } else if (op.type === 'update') {
              const updated = await apiPut<{ data: AnnotationRes }>(
                `/annotations/${encodeURIComponent(op.noteId)}`,
                op.body,
                { priority: 'background' },
              )
              if (!updated.data?.id) {
                networkBlocked = true
                break
              }
              ops = await repository.finishNoteOp(scopeKey, bookId, op, updated.data)
            } else {
              await apiDelete(`/annotations/${encodeURIComponent(op.noteId)}`, { priority: 'background' })
              ops = await repository.finishNoteOp(scopeKey, bookId, op, null)
            }
          } catch (error) {
            if (isOfflineOrNetworkError(error)) {
              networkBlocked = true
              break
            }
            if (error instanceof ApiError) {
              const status = error.status ?? 0
              if (op.type === 'delete' && isAppliedAnnotationDelete(status, error.code)) {
                ops = await repository.finishNoteOp(scopeKey, bookId, op, null)
                continue
              }
              const reason = readingSyncRejection(status, error.code)
              if (reason) {
                if (isUserAuthoredNoteOp(op)) rejectedUserNotes += 1
                ops = await repository.finishNoteOp(scopeKey, bookId, op, reason)
                continue
              }
            }
            networkBlocked = true
            break
          }
        }

        if (!networkBlocked && ops.length === 0 && useAuthStore.getState().user?.id === accountId) {
          void queryClient.invalidateQueries({ queryKey: ['annotations', bookId] })
          void queryClient.invalidateQueries({ queryKey: ['note-archive'] })
          void queryClient.invalidateQueries({ queryKey: ['reader-ideas', bookId] })
        }
      }
    }
    await useRemoteCacheStore.getState().refreshPendingSync(accountId, repository)
    if (rejectedUserNotes > 0 && useAuthStore.getState().user?.id === accountId) {
      notify.warning({ key: 'reader.offlineNotesRejected', params: { count: rejectedUserNotes } })
    }
  } finally {
    inFlightFlushes.delete(scopeKey)
  }
}

export function initRemoteOfflineSync(): () => void {
  if (initialized || typeof window === 'undefined') return () => {}
  initialized = true

  const startAccountSync = (userId: string | null) => {
    const cache = useRemoteCacheStore.getState()
    cache.setScope(userId)
    void cache.refreshPendingSync(userId)
    if (userId) void flushRemoteOfflineOutbox(userId)
  }
  startAccountSync(useAuthStore.getState().user?.id ?? null)

  const onOnlineOrVisible = () => {
    if (document.visibilityState === 'hidden') return
    const activeUserId = useAuthStore.getState().user?.id ?? null
    if (activeUserId) void flushRemoteOfflineOutbox(activeUserId)
  }

  window.addEventListener('online', onOnlineOrVisible)
  document.addEventListener('visibilitychange', onOnlineOrVisible)
  const unsubscribeAuth = useAuthStore.subscribe((state, previous) => {
    const nextId = state.user?.id ?? null
    if (nextId === (previous.user?.id ?? null)) return
    startAccountSync(nextId)
  })

  return () => {
    initialized = false
    window.removeEventListener('online', onOnlineOrVisible)
    document.removeEventListener('visibilitychange', onOnlineOrVisible)
    unsubscribeAuth()
  }
}

export function createPendingProgressBody(body: ReadingProgressUpdateReq, bookId: string, scopeKey: string): OfflinePendingProgress {
  return {
    bookId,
    scopeKey,
    revisionId: body.revisionId ?? null,
    body,
    updatedAt: Date.now(),
  }
}

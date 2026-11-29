import type { BookDetailRes, ReaderBookGroupsPatch, ReaderBookSettings, ReadingThemeSelectionState, ReadingProgressRes, ReadingProgressUpdateReq } from '@bookdock/shared'
import { migrateLegacyReaderBookSettings, readerBookSettingsSchema, readingSyncRejection } from '@bookdock/shared'
import { ApiError, apiGet, apiPatch, apiPut } from '@/api/client'
import { interactionRequestId } from '@/lib/interaction-request'
import { notify } from '@/lib/notifications'
import { withReveal } from '@/lib/reveal-hidden'
import { getAuthSessionRevision, useAuthStore } from '@/stores/auth.store'
import { remoteBookCache, remoteCacheScopeKey } from '@/features/remote-cache/remote-book-cache'
import { useRemoteCacheStore } from '@/features/remote-cache/remote-cache.store'
import { createPendingProgressBody, flushRemoteOfflineOutbox, flushRemotePendingProgress, isOfflineOrNetworkError, mergePendingProgress } from '@/features/remote-cache/offline-sync'
import { getGuestProgress, saveGuestProgress } from '../reader/lib/guest-progress'

export function remoteReaderSession(bookId: string, guest: boolean) {
  const base = `/books/${encodeURIComponent(bookId)}`
  const currentUserId = () => (guest ? null : useAuthStore.getState().user?.id ?? null)
  const progressPath = `/progress/${encodeURIComponent(bookId)}`
  let observed: { userId: string; data: ReadingProgressRes | null } | undefined
  let writeGeneration = 0
  let writeTail = Promise.resolve<unknown>(undefined)

  async function readServerProgress(userId: string | null) {
    const before = observed
    const epoch = getAuthSessionRevision()
    const query = userId ? `?expectedUserId=${encodeURIComponent(userId)}` : ''
    const res = await apiGet<{ data: ReadingProgressRes | null }>(withReveal(progressPath + query))
    if (epoch !== getAuthSessionRevision() || userId !== currentUserId()) {
      throw new DOMException('Progress account changed', 'AbortError')
    }
    if (userId && observed === before) observed = { userId, data: res.data }
    return res
  }

  return {
    getBook: async () => {
      const userId = currentUserId()
      const scope = remoteCacheScopeKey(userId)
      try {
        const res = await apiGet<{ data: BookDetailRes }>(withReveal(base))
        const cached = await remoteBookCache.getBookRecord(scope, bookId).catch(() => null)
        if (cached) {
          const remoteRev = res.data.revisionId ?? ''
          if (remoteRev && cached.revisionId === remoteRev) {
            void remoteBookCache.updateCachedSnapshot(scope, bookId, (curr) => ({ ...curr, detail: res.data })).catch(() => {})
          } else if (remoteRev && cached.revisionId !== remoteRev && cached.promptedUpdateRevisionId !== remoteRev) {
            notify.info({ key: 'reader.cachedBookUpdateAvailable' }, { dedupeKey: `cached-update:${bookId}:${remoteRev}` })
            void useRemoteCacheStore.getState().markUpdatePrompted(bookId, remoteRev, userId).catch(() => {})
          }
        }
        return res
      } catch (error) {
        if (!isOfflineOrNetworkError(error)) throw error
        const cached = await remoteBookCache.getBookRecord(scope, bookId).catch(() => null)
        if (!cached) throw error
        // A snapshot cached before the four-group upgrade still carries the
        // legacy readerSettings fields; migrate at this boundary (idempotent,
        // repeated every offline open) so per-book settings survive offline.
        const detail = cached.detail
        return {
          data: {
            ...detail,
            readerSettings: migrateLegacyReaderBookSettings(readerBookSettingsSchema.catch({}).parse(detail.readerSettings ?? {})),
          },
        }
      }
    },
    getProgress: async () => {
      if (guest) return { data: getGuestProgress(bookId) }
      const userId = currentUserId()
      const scope = remoteCacheScopeKey(userId)
      const pending = await remoteBookCache.getPendingProgress(scope, bookId).catch(() => null)
      try {
        const res = await readServerProgress(userId)
        const canProject = pending?.body.expectedUpdatedAt === (res.data?.updatedAt ?? null)
        const merged = canProject ? mergePendingProgress(res.data, pending) : res.data
        if (pending && userId) void flushRemoteOfflineOutbox(userId, bookId)
        else void remoteBookCache.updateCachedSnapshot(scope, bookId, (current) =>
          (current.progress?.updatedAt ?? 0) <= (res.data?.updatedAt ?? 0) ? { ...current, progress: res.data } : current,
        ).catch(() => {})
        return { data: merged }
      } catch (error) {
        if (!isOfflineOrNetworkError(error)) throw error
        const cached = await remoteBookCache.getBookRecord(scope, bookId).catch(() => null)
        if (!cached && !pending) throw error
        if (cached && !pending && userId && userId === currentUserId()) {
          observed ??= { userId, data: cached.progress }
        }
        return { data: mergePendingProgress(cached?.progress ?? null, pending) }
      }
    },
    saveProgress: (body: ReadingProgressUpdateReq) => {
      if (guest) return Promise.resolve({ data: saveGuestProgress(bookId, body) })
      const userId = currentUserId()
      const epoch = getAuthSessionRevision()
      const generation = writeGeneration
      const save = writeTail.then(() => writeProgress(body, userId, epoch, generation))
      writeTail = save.catch(() => {})
      return save
    },
    saveSettings: (patch: ReaderBookGroupsPatch) => apiPatch<{ data: ReaderBookSettings }>(withReveal(`${base}/reader-settings`), patch),
    bindPreset: (boundPresetId: string | null) => apiPatch<{ data: ReaderBookSettings }>(withReveal(`${base}/reader-settings`), { boundPresetId }),
    setThemeSelection: (themeSelection: ReadingThemeSelectionState | null) => apiPatch<{ data: ReaderBookSettings }>(withReveal(`${base}/reader-settings`), { themeSelection }),
    setReadingTheme: (themeId: string | null) => apiPatch<{ data: ReaderBookSettings }>(withReveal(`${base}/reader-settings`), {
      readingThemeId: themeId,
    }),
    contentUrl: (book: Pick<BookDetailRes, 'revisionId' | 'updatedAt'>) => withReveal(`/api/v1/books/${encodeURIComponent(bookId)}/file?reader=1&revisionId=${encodeURIComponent(book.revisionId ?? '')}&v=${book.updatedAt}`),
  }

  async function writeProgress(body: ReadingProgressUpdateReq, userId: string | null, epoch: number, generation: number) {
    if (!userId || epoch !== getAuthSessionRevision() || userId !== currentUserId()) {
      throw new DOMException('Progress account changed', 'AbortError')
    }
    if (generation !== writeGeneration) return { data: observed?.userId === userId ? observed.data : null }
    const scope = remoteCacheScopeKey(userId)
    const request = { ...body, expectedUserId: userId, requestId: interactionRequestId() }
    const afterPending = createPendingProgressBody(request, bookId, scope)
    const queued = await remoteBookCache.savePendingProgress(afterPending, 'afterPending').catch(() => null)
    if (queued) {
      const cached = await remoteBookCache.getBookRecord(scope, bookId).catch(() => null)
      const current = await remoteBookCache.getPendingProgress(scope, bookId).catch(() => null)
      await useRemoteCacheStore.getState().refreshPendingSync(userId)
      if (epoch === getAuthSessionRevision() && userId === currentUserId()) {
        void flushRemotePendingProgress(userId, bookId)
          .then(() => useRemoteCacheStore.getState().refreshPendingSync(userId))
          .catch(() => {})
      }
      return { data: mergePendingProgress(cached?.progress ?? null, current ?? queued) }
    }

    let expected = observed?.userId === userId ? observed.data?.updatedAt ?? null : undefined
    if (expected === undefined) {
      try {
        const res = await readServerProgress(userId)
        expected = res.data?.updatedAt ?? null
      } catch (error) {
        if (!isOfflineOrNetworkError(error)) throw error
        const cached = await remoteBookCache.getBookRecord(scope, bookId).catch(() => null)
        if (cached) expected = cached.progress?.updatedAt ?? null
      }
    }
    const pending = createPendingProgressBody({ ...request, expectedUpdatedAt: expected }, bookId, scope)
    const persistOffline = async (submitted = false) => {
      await remoteBookCache.savePendingProgress(pending, submitted ? 'submitted' : 'pending')
      const cached = await remoteBookCache.getBookRecord(scope, bookId).catch(() => null)
      const optimistic = mergePendingProgress(cached?.progress ?? null, pending)
      await useRemoteCacheStore.getState().refreshPendingSync(userId)
      return { data: optimistic }
    }

    if (epoch !== getAuthSessionRevision() || userId !== currentUserId()) {
      throw new DOMException('Progress account changed', 'AbortError')
    }
    if (expected === undefined || (typeof navigator !== 'undefined' && navigator.onLine === false)) {
      return persistOffline()
    }
    try {
      const res = await apiPut<{ data: ReadingProgressRes | null }>(withReveal(progressPath), pending.body)
      if (epoch === getAuthSessionRevision() && userId === currentUserId()) observed = { userId, data: res.data }
      if (res.data) await remoteBookCache.finishPendingProgress(pending, res.data).catch(() => {})
      return res
    } catch (error) {
      if (isOfflineOrNetworkError(error)) return persistOffline(true)
      if (error instanceof ApiError) {
        const reason = readingSyncRejection(error.status ?? 0, error.code)
        if (reason === 'progressConflict') {
          writeGeneration++
          observed = undefined
          await remoteBookCache.finishPendingProgress(pending, reason).catch(() => {})
          try {
            const latest = await readServerProgress(userId)
            if (latest.data) await remoteBookCache.finishPendingProgress(pending, latest.data).catch(() => {})
          } catch {
            // The next navigation will query the baseline again.
          }
          throw error
        }
        if (reason) await remoteBookCache.finishPendingProgress(pending, reason).catch(() => {})
      }
      throw error
    }
  }
}

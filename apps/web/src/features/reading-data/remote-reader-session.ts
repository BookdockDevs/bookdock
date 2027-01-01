import type { QueryClient } from '@tanstack/react-query'

import type { BookDetailRes, ReaderBookGroupsPatch, ReaderBookSettings, ReadingThemeSelectionState, ReadingProgressRes, ReadingProgressUpdateReq } from '@bookdock/shared'
import { migrateLegacyReaderBookSettings, readerBookSettingsSchema, readingSyncRejection } from '@bookdock/shared'
import { ApiError, apiGet, apiPatch, apiPut } from '@/api/client'
import { supplyOpeningManifest } from '@/features/reader/lib/reader-content-client'
import { interactionRequestId } from '@/lib/interaction-request'
import { isAccessRevocationError } from '@/lib/error-message'
import { notify } from '@/lib/notifications'
import { assertSessionEpoch, getSessionEpoch } from '@/lib/session-scope'
import { withReveal } from '@/lib/reveal-hidden'
import { getAuthSessionRevision, useAuthStore } from '@/stores/auth.store'
import { remoteBookCache, remoteCacheScopeKey } from '@/features/remote-cache/remote-book-cache'
import { useRemoteCacheStore } from '@/features/remote-cache/remote-cache.store'
import { remoteBookCacheQueryKey } from '@/features/remote-cache/use-cached-remote-book'
import { createPendingProgressBody, flushRemoteOfflineOutbox, flushRemotePendingProgress, isOfflineOrNetworkError, mergePendingProgress } from '@/features/remote-cache/offline-sync'
import { getGuestProgress, saveGuestProgress } from '../reader/lib/guest-progress'
import { fetchRemoteReaderOpening, invalidateReaderOpeningAfterEdit, loadPersonalOpening, revalidateRemoteReaderOpening, revokePersonalOpening, savePersonalOpeningProgress } from './remote-reader-opening'
import { calibrateProgressInCaches } from './write-receipt-calibration'

export function remoteReaderSession(
  bookId: string, guest: boolean, queryClient?: QueryClient, localOpeningUserId?: string,
  sessionRevision = getAuthSessionRevision(),
) {
  const base = `/books/${encodeURIComponent(bookId)}`
  const currentUserId = () => (guest ? null : useAuthStore.getState().user?.id ?? null)
  const progressPath = `/progress/${encodeURIComponent(bookId)}`
  let observed: { userId: string; data: ReadingProgressRes | null } | undefined
  let writeGeneration = 0
  let writeTail = Promise.resolve<unknown>(undefined)
  let readInitialBook = false
  let readInitialProgress = false
  let readInitialLiveProgress = false
  let readInitialFonts = false
  let readInitialReplacements = false
  let localOpening: ReturnType<typeof loadPersonalOpening> | undefined
  const getLocalOpening = (userId: string) => localOpeningUserId === userId
    ? localOpening ??= loadPersonalOpening(bookId, userId, queryClient) : Promise.resolve(null)

  async function readServerProgress(userId: string | null, signal?: AbortSignal, initializeBaseline = false) {
    const before = observed
    const epoch = getAuthSessionRevision()
    const query = userId ? `?expectedUserId=${encodeURIComponent(userId)}` : ''
    const res = await apiGet<{ data: ReadingProgressRes | null }>(withReveal(progressPath + query), signal)
    signal?.throwIfAborted()
    if (epoch !== getAuthSessionRevision() || userId !== currentUserId()) {
      throw new DOMException('Progress account changed', 'AbortError')
    }
    if (initializeBaseline && userId && observed === before) observed = { userId, data: res.data }
    return res
  }

  async function reconcileWithWrites(progress: ReadingProgressRes | null, signal: AbortSignal) {
    // A server read can see our own write before its receipt has reached this tab.
    await writeTail
    signal.throwIfAborted()
    if (getAuthSessionRevision() !== sessionRevision) throw new DOMException('Progress account changed', 'AbortError')
    return progress
  }

  return {
    async readLatestProgress(signal: AbortSignal) {
      const userId = currentUserId()
      if (!userId || getAuthSessionRevision() !== sessionRevision) return null
      const epoch = getSessionEpoch()
      const local = await getLocalOpening(userId)
      if (!local || !queryClient) {
        const initial = !readInitialLiveProgress
        readInitialLiveProgress = true
        if (initial && queryClient) {
          const opening = await fetchRemoteReaderOpening(queryClient, bookId, userId, signal, 'foreground', true)
          if (opening) return reconcileWithWrites(opening.progress, signal)
        }
        return reconcileWithWrites((await readServerProgress(userId, signal)).data, signal)
      }
      const { snapshot } = local
      signal.throwIfAborted()
      try {
        // Revalidating an open reader only needs ownership, revision and progress;
        // manifest, fonts and replacements are refreshed by a real open.
        const revalidated = await revalidateRemoteReaderOpening(bookId, userId, signal)
        signal.throwIfAborted()
        assertSessionEpoch(epoch)
        // An older server can still confirm current ownership and progress.
        const [details, progress] = revalidated?.details
          ? [revalidated.details, revalidated.progress]
          : await Promise.all([
            apiGet<{ data: BookDetailRes }>(withReveal(base), signal).then(({ data }) => data),
            apiGet<{ data: ReadingProgressRes | null }>(withReveal(`${progressPath}?expectedUserId=${encodeURIComponent(userId)}`), signal).then(({ data }) => data),
          ])
        signal.throwIfAborted()
        assertSessionEpoch(epoch)
        if (details.kind !== 'personal' || details.source || details.collected === false) {
          throw new ApiError('FORBIDDEN', 'Personal reader access changed', undefined, 403)
        }
        if (details.revisionId !== snapshot.details.revisionId) {
          await invalidateReaderOpeningAfterEdit(queryClient, bookId, userId, epoch, 'revalidation')
          signal.throwIfAborted()
          assertSessionEpoch(epoch)
          notify.info({ key: 'reader.contentUpdated' }, { dedupeKey: `reader-revision:${bookId}:${details.revisionId}` })
        } else if (progress && progress.updatedAt !== (snapshot.progress?.updatedAt ?? null)) {
          await savePersonalOpeningProgress(userId, bookId, progress, epoch)
        }
        return reconcileWithWrites(progress, signal)
      } catch (error) {
        signal.throwIfAborted()
        assertSessionEpoch(epoch)
        if (isAccessRevocationError(error) || error instanceof ApiError && error.code === 'BOOK_NOT_FOUND') {
          revokePersonalOpening(bookId, userId, epoch)
        }
        throw error
      }
    },
    isNewerProgress(progress: ReadingProgressRes) {
      const userId = currentUserId()
      return Boolean(userId && getAuthSessionRevision() === sessionRevision && progress.bookId === bookId
        && progress.updatedAt > (observed?.data?.updatedAt ?? 0))
    },
    acceptRemoteProgress(progress: ReadingProgressRes, replacesLocalPosition = true) {
      const userId = currentUserId()
      if (!userId || getAuthSessionRevision() !== sessionRevision || progress.bookId !== bookId
        || progress.updatedAt <= (observed?.data?.updatedAt ?? 0)) return false
      observed = { userId, data: progress }
      if (replacesLocalPosition) writeGeneration++
      const scope = remoteCacheScopeKey(userId)
      const revisionId = progress.locationAvailable === false ? progress.positionFallback?.revisionId : progress.progressRevisionId
      void remoteBookCache.updateCachedSnapshot(scope, bookId, (current) =>
        current.revisionId === revisionId && (current.progress?.updatedAt ?? 0) <= progress.updatedAt
          ? { ...current, progress } : current,
      ).catch(() => {})
      void savePersonalOpeningProgress(userId, bookId, progress, getSessionEpoch()).catch(() => {})
      return true
    },
    async getOpeningFonts(signal?: AbortSignal) {
      const userId = currentUserId()
      if (readInitialFonts || !userId || !queryClient) return undefined
      readInitialFonts = true
      return (await getLocalOpening(userId))?.snapshot.fonts ?? (await fetchRemoteReaderOpening(queryClient, bookId, userId, signal))?.fonts
    },
    async getOpeningReplacements(signal?: AbortSignal) {
      const userId = currentUserId()
      if (readInitialReplacements || !userId || !queryClient) return undefined
      readInitialReplacements = true
      return (await getLocalOpening(userId))?.snapshot.replacements ?? (await fetchRemoteReaderOpening(queryClient, bookId, userId, signal))?.replacements
    },
    getBook: async (prefetched?: { data: BookDetailRes }, signal?: AbortSignal) => {
      const userId = currentUserId()
      const scope = remoteCacheScopeKey(userId)
      try {
        const initial = !readInitialBook
        const local = initial && userId && await getLocalOpening(userId)
        signal?.throwIfAborted()
        readInitialBook = true
        if (local) {
          supplyOpeningManifest(local.manifest, local.epoch, local.entry)
          return { data: local.snapshot.details }
        }
        const opening = initial && userId && queryClient && !prefetched
          ? await fetchRemoteReaderOpening(queryClient, bookId, userId, signal) : null
        const res = prefetched ?? (opening?.details ? { data: opening.details } : await apiGet<{ data: BookDetailRes }>(withReveal(base), signal))
        signal?.throwIfAborted()
        const cached = await remoteBookCache.getBookRecord(scope, bookId).catch(() => null)
        if (cached) {
          const remoteRev = res.data.revisionId ?? ''
          if (remoteRev && cached.revisionId === remoteRev) {
            void remoteBookCache.updateCachedSnapshot(scope, bookId, (curr) => ({ ...curr, detail: res.data })).catch(() => {})
          } else if (remoteRev && cached.revisionId !== remoteRev && cached.promptedUpdateRevisionId !== remoteRev) {
            notify.info({ key: 'reader.cachedBookUpdateAvailable' }, { dedupeKey: `cached-update:${bookId}:${remoteRev}` })
            void remoteBookCache.markUpdatePrompted(scope, bookId, remoteRev).then(() =>
              queryClient?.invalidateQueries({ queryKey: remoteBookCacheQueryKey(scope, bookId), exact: true }),
            ).catch(() => {})
          }
        }
        return res
      } catch (error) {
        signal?.throwIfAborted()
        if (isAccessRevocationError(error) || error instanceof ApiError && error.code === 'BOOK_NOT_FOUND') throw error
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
    getProgress: async (signal?: AbortSignal) => {
      if (guest) return { data: getGuestProgress(bookId) }
      const userId = currentUserId()
      const scope = remoteCacheScopeKey(userId)
      const initial = !readInitialProgress
      const local = initial && userId && await getLocalOpening(userId)
      signal?.throwIfAborted()
      readInitialProgress = true
      if (local && userId === currentUserId()) {
        observed = { userId, data: local.snapshot.progress }
        return { data: local.progress }
      }
      const pending = await remoteBookCache.getPendingProgress(scope, bookId).catch(() => null)
      try {
        const before = observed
        const opening = initial && userId && queryClient ? await fetchRemoteReaderOpening(queryClient, bookId, userId, signal) : null
        const res = opening ? { data: opening.progress } : await readServerProgress(userId, signal, initial)
        if (opening && userId && observed === before && userId === currentUserId()) observed = { userId, data: res.data }
        const canProject = pending?.body.expectedUpdatedAt === (res.data?.updatedAt ?? null)
        const merged = canProject ? mergePendingProgress(res.data, pending) : res.data
        if (pending && userId) void flushRemoteOfflineOutbox(userId, bookId)
        else void remoteBookCache.updateCachedSnapshot(scope, bookId, (current) =>
          (current.progress?.updatedAt ?? 0) <= (res.data?.updatedAt ?? 0) ? { ...current, progress: res.data } : current,
        ).catch(() => {})
        return { data: merged }
      } catch (error) {
        signal?.throwIfAborted()
        if (isAccessRevocationError(error) || error instanceof ApiError && error.code === 'BOOK_NOT_FOUND') throw error
        if (!isOfflineOrNetworkError(error)) throw error
        const cached = await remoteBookCache.getBookRecord(scope, bookId).catch(() => null)
        if (!cached && !pending) throw error
        if (cached && !pending && userId && userId === currentUserId()) {
          observed ??= { userId, data: cached.progress }
        }
        return { data: mergePendingProgress(cached?.progress ?? null, pending) }
      }
    },
    progressWriteGeneration: () => writeGeneration,
    saveProgress: (body: ReadingProgressUpdateReq, generation = writeGeneration) => {
      if (guest) return Promise.resolve({ data: saveGuestProgress(bookId, body) })
      const userId = currentUserId()
    const epoch = sessionRevision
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
    contentUrl: (book: Pick<BookDetailRes, 'revisionId' | 'updatedAt'>) => {
      const version = book.revisionId ? `revisionId=${encodeURIComponent(book.revisionId)}` : `v=${book.updatedAt}`
      return withReveal(`/api/v1/books/${encodeURIComponent(bookId)}/file?reader=1&${version}`)
    },
  }

  async function writeProgress(body: ReadingProgressUpdateReq, userId: string | null, epoch: number, generation: number) {
    if (!userId || epoch !== getAuthSessionRevision() || userId !== currentUserId()) {
      throw new DOMException('Progress account changed', 'AbortError')
    }
    if (generation !== writeGeneration) throw new DOMException('Progress position changed', 'AbortError')
    const scope = remoteCacheScopeKey(userId)
    const request = { ...body, expectedUserId: userId, requestId: interactionRequestId() }
    const observedVersion = observed?.userId === userId ? observed.data?.updatedAt ?? null : undefined
    const afterPending = createPendingProgressBody({ ...request, expectedUpdatedAt: observedVersion }, bookId, scope)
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

    if (generation !== writeGeneration) throw new DOMException('Progress position changed', 'AbortError')
    let expected = observed?.userId === userId ? observed.data?.updatedAt ?? null : undefined
    if (expected === undefined) {
      try {
        const res = await readServerProgress(userId, undefined, true)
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
    if (generation !== writeGeneration) throw new DOMException('Progress position changed', 'AbortError')
    if (expected === undefined || (typeof navigator !== 'undefined' && navigator.onLine === false)) {
      return persistOffline()
    }
    try {
      const res = await apiPut<{ data: ReadingProgressRes | null }>(withReveal(progressPath), pending.body)
      if (epoch === getAuthSessionRevision() && userId === currentUserId()
        && (res.data?.updatedAt ?? 0) >= (observed?.data?.updatedAt ?? 0)) observed = { userId, data: res.data }
      if (res.data) {
        await remoteBookCache.finishPendingProgress(pending, res.data).catch(() => {})
        if (epoch === getAuthSessionRevision() && userId === currentUserId()) {
          void savePersonalOpeningProgress(userId, bookId, res.data, getSessionEpoch()).catch(() => {})
          if (queryClient) calibrateProgressInCaches(queryClient, bookId, res.data)
        }
      }
      return res
    } catch (error) {
      if (isOfflineOrNetworkError(error)) return persistOffline(true)
      if (error instanceof ApiError) {
        const reason = readingSyncRejection(error.status ?? 0, error.code)
        if (reason === 'progressConflict') {
          writeGeneration++
          await remoteBookCache.finishPendingProgress(pending, reason).catch(() => {})
          try {
            const latest = await readServerProgress(userId)
            if (latest.data) await remoteBookCache.finishPendingProgress(pending, latest.data).catch(() => {})
          } catch {
            // The live progress check will retry on return to the reader.
          }
          throw error
        }
        if (reason) await remoteBookCache.finishPendingProgress(pending, reason).catch(() => {})
      }
      throw error
    }
  }
}

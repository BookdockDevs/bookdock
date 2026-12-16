import { useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query'

import type { ClientBookRef, ClientDataScope, RuleBatchDeleteReq, TextReplacementRes, ReplacementCreateReq, ReplacementImportReq, ReplacementOverrideReq, ReplacementUpdateReq } from '@bookdock/shared'

import { accountRules, deviceBookReplacements, type RuleList } from '@/features/reading-data/rule-library'
import { useLocalReader } from '@/features/reading-data/reader-source-context'
import { useLocalCatalog } from '@/features/reading-data/catalog-source-context'
import { deviceScope, isDeviceBook } from '@/features/reading-data/book-source'
import { DEVICE_VAULT_SCOPE } from '@/features/local-library/catalog'
import { localLibraryRepository as repository } from '@/features/local-library/repository'
import { localRecordId } from '@/features/local-library/id'
import { remoteBookCache, remoteCacheScopeKey } from '@/features/remote-cache/remote-book-cache'
import { useCachedRemoteBook } from '@/features/remote-cache/use-cached-remote-book'
import { isOfflineOrNetworkError } from '@/features/remote-cache/offline-sync'
import { getAuthSessionRevision, useAuthStore } from '@/stores/auth.store'

import { apiDelete, apiGet, apiPost, apiPut } from '../client'

const REPLACEMENTS_KEY = ['replacements'] as const

type ReplacementsCache = RuleList<'replacements'>

// Optimistic row patch shared by the toggle mutations: both the plain list and
// the per-book queries live under ['replacements'], so a prefix setQueriesData
// keeps every open view in sync until the refetch lands.
function patchReplacementRows(queryClient: QueryClient, id: string, patch: (row: TextReplacementRes) => TextReplacementRes) {
  queryClient.setQueriesData<ReplacementsCache>({ queryKey: REPLACEMENTS_KEY }, (old) =>
    old ? { ...old, data: old.data.map((r) => (r.id === id ? patch(r) : r)) } : old,
  )
}

function snapshotReplacements(queryClient: QueryClient) {
  return queryClient.getQueriesData<ReplacementsCache>({ queryKey: REPLACEMENTS_KEY })
}

function rollbackReplacements(queryClient: QueryClient, previous: ReturnType<typeof snapshotReplacements>) {
  for (const [key, data] of previous) queryClient.setQueryData(key, data)
}

type RuleScope = Extract<ClientDataScope, { kind: 'local' }>

/**
 * Where a replacement rule is stored is decided by what the rule applies to,
 * never by the session:
 *
 * - a global rule is one set - the account's when signed in (the device copy is
 *   a cache), the device's for a guest;
 * - a rule bound to a book belongs to that book, so it lives wherever the book
 *   lives.
 *
 * That split is why a signed-in reader of a device book still reads the
 * account's global rules, while this book's own rules stay on this device. The
 * server has never seen a device book id - it answers BOOK_NOT_FOUND - so
 * asking it for the book's rules was leaving the reader with none.
 */
function useReplacementSource() {
  const contextLocal = useLocalCatalog()
  const reader = useLocalReader()
  const user = useAuthStore((state) => state.user)
  const signedIn = Boolean(user)

  const bookScope = reader && isDeviceBook(reader.ref) ? reader.ref.scope : null
  const globalDevice: RuleScope | null = signedIn ? null : contextLocal?.scope ?? DEVICE_VAULT_SCOPE
  const surfaceDevice = reader ? bookScope : globalDevice

  const deviceFor = (bookId: string | null | undefined, ref?: ClientBookRef | null): RuleScope | null => {
    // A global rule is one set and follows the global owner.
    if (bookId == null) return globalDevice
    // A book rule follows its book. The reader knows its own book; a caller
    // outside the reader must hand in the book's ref, otherwise the rule has no
    // device home and the account answers.
    return bookScope ?? deviceScope(ref)
  }

  const queryClient = useQueryClient()
  const epoch = getAuthSessionRevision()
  const local = surfaceDevice ? { scope: surfaceDevice } : null
  const globalLocal = globalDevice ? { scope: globalDevice } : null

  const activeLists = () => [
    ...queryClient.getQueriesData<ReplacementsCache>({ queryKey: REPLACEMENTS_KEY }),
    ...queryClient.getQueriesData<ReplacementsCache>({ queryKey: ['client-replacements'] }),
  ].filter(([key]) => key[0] === 'client-replacements' && key.length === 2
    ? key[1] === globalDevice?.vaultId
    : key.at(-1) === (user?.id ?? null))
  const findRule = (id: string) => activeLists()
    .flatMap(([, data]) => data?.data ?? [])
    .find((row) => row.id === id)

  return { local, globalLocal, reader, account: user?.id, deviceFor, findRule,
    assertCurrent() { if (getAuthSessionRevision() !== epoch) throw new DOMException('Replacement account changed', 'AbortError') },
    async writeAccount<T>(global: boolean, write: () => Promise<T>) {
      if (!user || getAuthSessionRevision() !== epoch) throw new DOMException('Replacement account changed', 'AbortError')
      if (global && queryClient.getQueryData<ReplacementsCache>([...REPLACEMENTS_KEY, user.id])?.readOnly) {
        throw new Error('Offline rules are read-only')
      }
      const result = await write()
      if (getAuthSessionRevision() !== epoch) throw new DOMException('Replacement account changed', 'AbortError')
      if (global) await repository.ruleSnapshot(user.id, 'replacements', null).catch(() => {})
      return result
    },
    version(id: string) {
      const row = findRule(id)
      if (row?.clientVersion === undefined) throw new Error('Replacement version is unavailable')
      return row.clientVersion
    },
    async saved() {
      if (getAuthSessionRevision() !== epoch) return
      // A device book also reads the account's global rules, so both prefixes
      // have to be refreshed for the merged view to stay honest.
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: REPLACEMENTS_KEY }),
        queryClient.invalidateQueries({ queryKey: ['client-replacements'] }),
      ])
    },
  }
}

/** All replacements owned by the current user */
export function useReplacements() {
  const source = useReplacementSource()
  // This list is the global rule set, so it follows the global owner even when
  // it is opened beside a device book.
  const local = source.globalLocal
  return useQuery<ReplacementsCache>({
    queryKey: local ? ['client-replacements', local.scope.vaultId] : [...REPLACEMENTS_KEY, source.account],
    networkMode: 'always', retry: false, refetchOnReconnect: 'always',
    queryFn: ({ signal }) => local ? repository.readReplacements(local.scope.vaultId) : accountRules('replacements', source.account!, signal),
  })
}

/** All pattern rules (with per-book override applied) + the book's point patches */
export function useBookReplacements(bookId: string | undefined, ref?: ClientBookRef | null,
  getOpeningReplacements?: (signal: AbortSignal) => Promise<TextReplacementRes[] | undefined>) {
  const source = useReplacementSource()
  // The book decides, not the surface it is shown on: a device book reads the
  // vault even when the reader is not the current context, and a server book
  // reads the account even for a guest.
  const scope = source.deviceFor(bookId, ref)
  const local = scope ? { scope } : null
  const userId = useAuthStore((s) => s.user?.id ?? null)
  const cache = useCachedRemoteBook(bookId, userId, !local)
  const isCachedRemote = !local && Boolean(cache.data)
  const key = scope ? ['client-replacements', scope.vaultId] : REPLACEMENTS_KEY
  return useQuery({
    queryKey: [...key, 'book', bookId, userId], refetchOnReconnect: 'always', networkMode: local || isCachedRemote || getOpeningReplacements ? 'always' : 'online',
    queryFn: async ({ signal }) => {
      if (!local) {
        source.assertCurrent()
        try {
          const opening = await getOpeningReplacements?.(signal)
          signal.throwIfAborted()
          const result = opening ? { data: opening } : await apiGet<ReplacementsCache>(`/replacements?bookId=${bookId}`, signal)
          source.assertCurrent()
          if (bookId && isCachedRemote) {
            void remoteBookCache.updateCachedSnapshot(remoteCacheScopeKey(userId), bookId, (curr) => ({ ...curr, replacements: result.data })).catch(() => {})
          }
          return result
        } catch (error) {
          signal.throwIfAborted()
          source.assertCurrent()
          if (error instanceof Error && 'status' in error && error.status) throw error
          if (!isOfflineOrNetworkError(error) || !bookId) throw error
          const cached = await remoteBookCache.getBookRecord(remoteCacheScopeKey(userId), bookId).catch(() => null)
          source.assertCurrent()
          if (!cached) throw error
          return { data: cached.replacements }
        }
      }
      if (!bookId) return { data: [] }
      source.assertCurrent()
      return deviceBookReplacements(repository, local.scope.vaultId, bookId, signal)
    },
    enabled: !!bookId && (!!local || !!getOpeningReplacements || !cache.isLoading),
  })
}

export function useCreateReplacement() {
  const source = useReplacementSource()
  return useMutation({
    networkMode: 'always',
    mutationFn: async (body: ReplacementCreateReq) => {
      source.assertCurrent()
      const scope = source.deviceFor(body.bookId)
      if (scope) { const id = localRecordId(); await repository.mutateReplacement(scope.vaultId, id, { create: body, expectedContentId: source.reader?.content?.contentId }); return { data: (await repository.readReplacements(scope.vaultId, body.bookId ?? undefined)).data.find((row) => row.id === id)! } }
      return source.writeAccount(body.bookId == null, () => apiPost<{ data: TextReplacementRes }>('/replacements', body))
    },
    onSuccess: () => {
      return source.saved()
    },
  })
}

export function useUpdateReplacement() {
  const source = useReplacementSource()
  const queryClient = useQueryClient()
  // An edit follows the rule it touches: promoting a rule to global hands it to
  // the global owner, a book-scoped edit stays with the book.
  const scopeOf = (id: string, body?: ReplacementUpdateReq) => {
    if (body?.bookId !== undefined) return source.deviceFor(body.bookId)
    const row = source.findRule(id)
    return row ? source.deviceFor(row.bookId) : source.local?.scope ?? null
  }
  return useMutation({
    networkMode: 'always',
    mutationFn: async ({ id, body, expectedVersion }: { id: string; body: ReplacementUpdateReq; expectedVersion?: number }) => {
      source.assertCurrent()
      const scope = scopeOf(id, body)
      if (scope) { await repository.mutateReplacement(scope.vaultId, id, { update: body, expectedVersion: expectedVersion ?? source.version(id) }); return }
      return source.writeAccount(source.findRule(id)?.bookId == null || body.bookId === null, () => apiPut<{ data: TextReplacementRes }>(`/replacements/${id}`, body))
    },
    onMutate: async ({ id, body }) => {
      // Only the enabled flip is optimistic; edits go through the refetch
      if (scopeOf(id, body) || body.enabled === undefined) return undefined
      const previous = snapshotReplacements(queryClient)
      const applyOptimisticPatch = () => patchReplacementRows(queryClient, id, (r) => {
        const next = { ...r, enabled: body.enabled! }
        // Book-scoped rows show the effective value: a per-book override still
        // wins; without one the global flip is the effective flip
        if (r.effectiveEnabled !== undefined) {
          next.effectiveEnabled = r.hasOverride ? r.effectiveEnabled : body.enabled!
        }
        return next
      })
      // Apply before awaiting cancellation so a slow in-flight query cannot
      // delay the switch feedback; reapply after cancellation to prevent it
      // from overwriting the optimistic value.
      applyOptimisticPatch()
      await queryClient.cancelQueries({ queryKey: REPLACEMENTS_KEY })
      applyOptimisticPatch()
      return { previous }
    },
    onError: (_err, _vars, ctx) => {
      if (ctx?.previous) rollbackReplacements(queryClient, ctx.previous)
    },
    onSuccess: () => {
      return source.saved()
    },
  })
}

export function useDeleteReplacement() {
  const source = useReplacementSource()
  return useMutation({
    networkMode: 'always',
    mutationFn: async (target: string | { id: string; expectedVersion?: number }) => {
      source.assertCurrent()
      const id = typeof target === 'string' ? target : target.id
      const row = source.findRule(id)
      const scope = row ? source.deviceFor(row.bookId) : source.local?.scope ?? null
      if (scope) return repository.mutateReplacement(scope.vaultId, id, { delete: true, expectedVersion: typeof target === 'string' ? source.version(id) : target.expectedVersion ?? source.version(id) })
      return source.writeAccount(row?.bookId == null, () => apiDelete(`/replacements/${id}`))
    },
    onSuccess: () => {
      return source.saved()
    },
  })
}

export function useImportReplacements() {
  const source = useReplacementSource()
  return useMutation({
    networkMode: 'always',
    mutationFn: async (body: ReplacementImportReq) => {
      source.assertCurrent()
      const scope = source.deviceFor(null)
      if (scope) return repository.importReplacements(scope.vaultId, body)
      return source.writeAccount(true, () => apiPost<{ data: TextReplacementRes[] }>('/replacements/import', body))
    },
    onSuccess: () => {
      return source.saved()
    },
  })
}

/**
 * Personal execution order of the global rule list. It never rewrites a
 * definition: the server keeps the order in the account's settings document,
 * the device store keeps it as the array order of its own rules.
 */
export function useReorderReplacements() {
  const source = useReplacementSource()
  return useMutation({
    networkMode: 'always',
    mutationFn: async (replacementIds: string[]) => {
      source.assertCurrent()
      const scope = source.deviceFor(null)
      if (scope) return repository.reorderReplacements(scope.vaultId, replacementIds)
      return source.writeAccount(true, () => apiPut<{ data: TextReplacementRes[] }>('/replacements/reorder', { replacementIds }))
    },
    onSuccess: () => {
      return source.saved()
    },
  })
}

/** Null restores inheritance from the global rule. */
export function useSetReplacementOverride() {
  const source = useReplacementSource()
  const queryClient = useQueryClient()
  return useMutation({
    networkMode: 'always',
    mutationFn: async ({ replacementId, body }: { replacementId: string; body: ReplacementOverrideReq }) => {
      source.assertCurrent()
      // An override is per-book state, so it lives with the book.
      const scope = source.deviceFor(body.bookId)
      if (scope && source.account && source.findRule(replacementId)?.bookId === null) {
        return repository.accountOverrides(scope.vaultId, body.bookId, source.account, { id: replacementId, enabled: body.enabled })
      }
      if (scope) return repository.overrideReplacement(scope.vaultId, replacementId, body.bookId, body.enabled, source.version(replacementId))
      return source.writeAccount(false, () => apiPut<{ data: TextReplacementRes }>(`/replacements/${replacementId}/override`, body))
    },
    onMutate: async ({ replacementId, body }) => {
      if (source.deviceFor(body.bookId)) return undefined
      const previous = snapshotReplacements(queryClient)
      const applyOptimisticPatch = () => patchReplacementRows(queryClient, replacementId, (r) =>
        body.enabled === null
          ? { ...r, hasOverride: false, effectiveEnabled: r.enabled }
          : { ...r, hasOverride: true, effectiveEnabled: body.enabled },
      )
      applyOptimisticPatch()
      await queryClient.cancelQueries({ queryKey: REPLACEMENTS_KEY })
      applyOptimisticPatch()
      return { previous }
    },
    onError: (_err, _vars, ctx) => {
      if (ctx?.previous) rollbackReplacements(queryClient, ctx.previous)
    },
    onSuccess: () => {
      return source.saved()
    },
  })
}

export function useDeleteGlobalReplacements() {
  const source = useReplacementSource()
  return useMutation({
    networkMode: 'always',
    mutationFn: async (body: RuleBatchDeleteReq & { expectedVersions?: Record<string, number> }) => {
      source.assertCurrent()
      // Batch delete is offered for the global set, so it follows the global owner.
      const scope = source.deviceFor(null)
      if (scope) { await repository.deleteReplacements(scope.vaultId, body.ruleIds.map((id) => ({ id, version: body.expectedVersions?.[id] ?? source.version(id) }))); return { data: null } }
      return source.writeAccount(true, () => apiPost<{ data: null }>('/replacements/batch-delete', { ruleIds: body.ruleIds }))
    },
    onSuccess: () => {
      return source.saved()
    },
  })
}

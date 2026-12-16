import { useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query'

import type { RuleBatchDeleteReq, BookDetailRes, CatalogBook, ReTocReq, TocPreviewReq, TocPreviewRes, TocRuleCreateReq, TocRuleImportReq, TocRuleRes, TocRuleUpdateReq } from '@bookdock/shared'

import { DEVICE_VAULT_SCOPE } from '@/features/local-library/catalog'
import { deviceTocChanges, restorePresets } from '@/features/local-library/device-rules'
import { localLibraryRepository as repository } from '@/features/local-library/repository'
import { useLocalCatalog } from '@/features/reading-data/catalog-source-context'
import { accountRules, ruleSession, type RuleList } from '@/features/reading-data/rule-library'
import { useAuthStore } from '@/stores/auth.store'
import { apiPost, apiPut } from '../client'

function useTocSource() {
  const account = useAuthStore((s) => s.user?.id)
  const vault = useLocalCatalog()?.scope.vaultId ?? DEVICE_VAULT_SCOPE.vaultId
  return { account, vault, key: ['toc-rules', account ?? null, account ? null : vault] }
}

export function useTocRules(enabled = true) {
  const { account, vault, key } = useTocSource()
  return useQuery<RuleList<'toc-rules'>>({
    queryKey: key, enabled, networkMode: 'always', retry: false, refetchOnReconnect: 'always',
    queryFn: ({ signal }) => account ? accountRules('toc-rules', account, signal) : repository.readTocRules(vault),
  })
}

function useRuleChange<T, R>(device: (vault: string, input: T) => Promise<R>, remote: (input: T) => Promise<R>) {
  const queryClient = useQueryClient()
  const { account, vault, key } = useTocSource()
  const session = ruleSession()
  return useMutation({
    networkMode: 'always',
    mutationFn: async (input: T) => {
      session.check()
      if (!account) return device(vault, input)
      if (queryClient.getQueryData<RuleList<'toc-rules'>>(key)?.readOnly) throw new Error('Offline rules are read-only')
      const result = await remote(input)
      session.check()
      await repository.ruleSnapshot(account, 'toc-rules', null).catch(() => {})
      return result
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: key }),
  })
}

export function useCreateTocRule() {
  return useRuleChange((vault, body: TocRuleCreateReq) => repository.changeTocRules(vault, deviceTocChanges.create(body)),
    (body) => apiPost<{ data: TocRuleRes }>('/toc-rules', body))
}

export function useUpdateTocRule() {
  const queryClient = useQueryClient()
  const { account, vault, key } = useTocSource()
  const session = ruleSession()
  const mutationKey = ['toc-rules-update', ...key] as const
  return useMutation({
    mutationKey,
    networkMode: 'always',
    onMutate: async ({ id, body }: { id: string; body: TocRuleUpdateReq }) => {
      if (body.enabled === undefined) return undefined
      const current = queryClient.getQueryData<RuleList<'toc-rules'>>(key)
      if (!current || current.readOnly) return undefined
      const previousEnabled = current.data.find((rule) => rule.id === id)?.enabled
      if (previousEnabled === undefined) return undefined
      const apply = () => queryClient.setQueryData<RuleList<'toc-rules'>>(key, (prev) =>
        prev ? { ...prev, data: prev.data.map((rule) => rule.id === id ? { ...rule, enabled: body.enabled! } : rule) } : prev,
      )
      apply()
      await queryClient.cancelQueries({ queryKey: key })
      apply()
      return { id, previousEnabled }
    },
    mutationFn: async ({ id, body }: { id: string; body: TocRuleUpdateReq }) => {
      session.check()
      if (!account) return repository.changeTocRules(vault, deviceTocChanges.update(id, body))
      if (queryClient.getQueryData<RuleList<'toc-rules'>>(key)?.readOnly) throw new Error('Offline rules are read-only')
      const result = await apiPut<{ data: TocRuleRes }>('/toc-rules/' + id, body)
      session.check()
      await repository.ruleSnapshot(account, 'toc-rules', null).catch(() => {})
      return result
    },
    onError: (_error, _vars, context) => {
      if (!context) return
      queryClient.setQueryData<RuleList<'toc-rules'>>(key, (prev) =>
        prev ? { ...prev, data: prev.data.map((rule) => rule.id === context.id ? { ...rule, enabled: context.previousEnabled } : rule) } : prev,
      )
    },
    onSettled: () => {
      if (queryClient.isMutating({ mutationKey }) <= 1) {
        void queryClient.invalidateQueries({ queryKey: key })
      }
    },
  })
}

export function useReorderTocRules() {
  return useRuleChange((vault, ids: string[]) => repository.changeTocRules(vault, deviceTocChanges.reorder(ids)),
    (tocRuleIds) => apiPut<{ data: TocRuleRes[] }>('/toc-rules/reorder', { tocRuleIds }))
}

export function useSeedTocRules() {
  return useRuleChange((vault, _input: void) => repository.changeTocRules(vault, restorePresets),
    () => apiPost<{ data: TocRuleRes[] }>('/toc-rules/seed'))
}

export function useImportTocRules() {
  return useRuleChange((vault, body: TocRuleImportReq) => repository.changeTocRules(vault, deviceTocChanges.import(body)),
    (body) => apiPost<{ data: TocRuleRes[] }>('/toc-rules/import', body))
}

export function useDeleteTocRules() {
  return useRuleChange((vault, body: RuleBatchDeleteReq) => repository.changeTocRules(vault, deviceTocChanges.delete(body.ruleIds)),
    (body) => apiPost<{ data: null }>('/toc-rules/batch-delete', body))
}

/** Content target for TOC/append operations: a private book, or a city version. */
export type TocTarget =
  | { bookId: string }
  | { libraryId: string; libraryBookId: string; versionLinkId: string }

export function tocBasePath(target: TocTarget): string {
  return 'bookId' in target
    ? `/books/${target.bookId}`
    : `/libraries/${target.libraryId}/books/${target.libraryBookId}/versions/${target.versionLinkId}`
}

/** Reads the version's own rule by id; used to page a preview past its first window. */
export function tocPreviewPost(target: TocTarget, req: TocPreviewReq): Promise<unknown> {
  return apiPost(`${tocBasePath(target)}/toc-preview`, req)
}

/** Pin + re-split (POST re-toc). Private books refresh their own caches; city targets invalidate the catalog. */
export function useReToc(target: TocTarget | undefined) {
  const queryClient = useQueryClient()
  const bookId = target && 'bookId' in target ? target.bookId : undefined
  return useMutation({
    mutationFn: (body: ReTocReq) => {
      if (!target) throw new Error('re-toc requires a target')
      return apiPost<{ data: BookDetailRes & { book?: CatalogBook } }>(`${tocBasePath(target)}/re-toc`, body)
    },
    onSuccess: (response) => {
      void queryClient.invalidateQueries({ queryKey: ['books'] })
      if (!target || 'bookId' in target) {
        queryClient.setQueryData(['books', 'detail', bookId], response)
        queryClient.setQueryData(['book', bookId], response)
        void queryClient.invalidateQueries({ queryKey: ['book', bookId] })
        void queryClient.invalidateQueries({ queryKey: ['chapters', bookId] })
        void queryClient.invalidateQueries({ queryKey: ['progress', bookId] })
      } else {
        void queryClient.invalidateQueries({ queryKey: ['libraries', target.libraryId, 'catalog'] })
        invalidateCityVersionQueries(queryClient, response.data.book, target.versionLinkId)
      }
    },
  })
}

/**
 * Shared-library content writes answer the catalog work, not the private detail: resolve
 * its version id to retire the same version-scoped caches private writes do.
 * Without this the reader keeps painting the pre-write chapters (staleTime is
 * Infinity) until its renderer re-parses the new bytes — a stale-TOC flash on
 * every entry.
 */
export function invalidateCityVersionQueries(
  queryClient: QueryClient,
  book: CatalogBook | undefined,
  versionLinkId: string,
) {
  const versionId = book?.versions.find((version) => version.id === versionLinkId)?.bookVersionId
  if (!versionId) return
  void queryClient.invalidateQueries({ queryKey: ['book', versionId] })
  void queryClient.invalidateQueries({ queryKey: ['books', 'detail', versionId] })
  void queryClient.invalidateQueries({ queryKey: ['chapters', versionId] })
  void queryClient.invalidateQueries({ queryKey: ['progress', versionId] })
}

export function useTocPreview(
  target: TocTarget | undefined,
  req: TocPreviewReq,
  options?: { enabled?: boolean; ruleRevision?: number },
) {
  return useQuery({
    queryKey: ['toc-preview', target, req, options?.ruleRevision],
    queryFn: () => {
      if (!target) throw new Error('toc preview requires a target')
      return apiPost<{ data: TocPreviewRes }>(`${tocBasePath(target)}/toc-preview`, req)
    },
    enabled: options?.enabled !== false && Boolean(target),
    staleTime: 60 * 1000,
  })
}

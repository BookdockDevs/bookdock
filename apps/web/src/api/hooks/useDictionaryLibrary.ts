import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'

import type { DictionaryLibrary, DictionaryRule } from '@bookdock/shared'

import {
  changeStandaloneRules,
  readSnapshot,
  rememberDictionary,
  saveSnapshot,
  standaloneLibrary,
  type RuleCommand,
} from '@/features/dictionaries/library'
import { lookupEntry, previewRule } from '@/features/dictionaries/lookup'
import { assertSessionEpoch, getSessionEpoch, onSessionScopeChange } from '@/lib/session-scope'
import { useAuthStore } from '@/stores/auth.store'

import { ApiError, apiDelete, apiGet, apiPatch, apiPost, apiPut } from '../client'
import { dictionaryListKey } from './useDictionaries'

export interface ActiveDictionaryLibrary extends DictionaryLibrary {
  account: string | null
  epoch: number
  source: 'device' | 'account' | 'snapshot'
}

function assertOwner(account: string | null, epoch: number) {
  assertSessionEpoch(epoch)
  if ((useAuthStore.getState().user?.id ?? null) !== account) throw new DOMException('Dictionary account changed', 'AbortError')
}

const libraryKey = (account: string | null, epoch: number) => [...dictionaryListKey(account), 'library', epoch] as const

async function loadLibrary(account: string | null, epoch: number, signal: AbortSignal): Promise<ActiveDictionaryLibrary> {
  assertOwner(account, epoch)
  if (!account) return { ...await standaloneLibrary(), account, epoch, source: 'device' }
  let library: DictionaryLibrary
  try {
    library = (await apiGet<{ data: DictionaryLibrary }>('/dictionaries/library', { signal, timeoutMs: 8000 })).data
  } catch (error) {
    if (error instanceof ApiError && (error.status === 401 || error.status === 403)) {
      await saveSnapshot(account, null).catch(() => {})
    }
    signal.throwIfAborted()
    assertOwner(account, epoch)
    if (!(error instanceof TypeError || (error instanceof DOMException && error.name === 'TimeoutError') ||
      (error instanceof ApiError && error.code === 'NETWORK_ERROR'))) throw error
    const cached = await readSnapshot(account)
    if (!cached) throw error
    return { ...cached, account, epoch, source: 'snapshot' }
  }
  signal.throwIfAborted()
  assertOwner(account, epoch)
  // Storage may be unavailable in private browsing. Live account reads still work.
  const recent = await saveSnapshot(account, library).catch(() => null)
  return { ...library, lastUsedId: recent ?? library.lastUsedId, account, epoch, source: 'account' }
}

export function useDictionaryLibrary(enabled = true) {
  const account = useAuthStore((state) => state.user?.id ?? null)
  const epoch = getSessionEpoch()
  const query = useQuery({
    queryKey: libraryKey(account, epoch),
    queryFn: async ({ signal }) => {
      const library = await loadLibrary(account, epoch, signal)
      signal.throwIfAborted()
      assertOwner(account, epoch)
      return library
    },
    enabled, networkMode: 'always', retry: false, gcTime: 0,
  })
  return { ...query, data: query.isError ? undefined : query.data }
}

function isEnabledToggle(command: RuleCommand): command is { kind: 'update'; id: string; patch: { enabled: boolean; revision?: string } } {
  return command.kind === 'update'
    && command.patch.enabled !== undefined
    && command.patch.name === undefined
    && command.patch.scope === undefined
    && command.patch.rule === undefined
}

export function useRuleMutation(library: ActiveDictionaryLibrary | undefined) {
  const client = useQueryClient()
  const mutationKey = ['dictionary-change', library?.account, library?.epoch] as const
  return useMutation({
    mutationKey,
    networkMode: 'always', retry: false, gcTime: 0,
    onMutate: async (command: RuleCommand) => {
      if (!library || library.source === 'snapshot') return undefined
      const { account, epoch } = library
      if ((useAuthStore.getState().user?.id ?? null) !== account || getSessionEpoch() !== epoch) return undefined
      const key = libraryKey(account, epoch)
      if (isEnabledToggle(command)) {
        const previousEnabled = client.getQueryData<ActiveDictionaryLibrary>(key)?.items.find((item) => item.id === command.id)?.enabled
        if (previousEnabled === undefined) return undefined
        const apply = () => client.setQueryData<ActiveDictionaryLibrary>(key, (prev) =>
          prev ? { ...prev, items: prev.items.map((item) => item.id === command.id ? { ...item, enabled: command.patch.enabled } : item) } : prev,
        )
        apply()
        await client.cancelQueries({ queryKey: key })
        apply()
        return { kind: 'toggle' as const, account, epoch, id: command.id, previousEnabled }
      }
      if (command.kind === 'order') {
        const previousItems = client.getQueryData<ActiveDictionaryLibrary>(key)?.items
        if (!previousItems) return undefined
        const apply = () => client.setQueryData<ActiveDictionaryLibrary>(key, (prev) => {
          if (!prev) return prev
          const byId = new Map(prev.items.map((item) => [item.id, item]))
          const ordered = command.ids.map((id) => byId.get(id)).filter((item): item is NonNullable<typeof item> => Boolean(item))
          const rest = prev.items.filter((item) => !command.ids.includes(item.id))
          return { ...prev, items: [...ordered, ...rest] }
        })
        apply()
        await client.cancelQueries({ queryKey: key })
        apply()
        return { kind: 'order' as const, account, epoch, previousItems }
      }
      return undefined
    },
    mutationFn: async (command: RuleCommand) => {
      if (!library || library.source === 'snapshot') throw new ApiError('NETWORK_ERROR', 'A writable dictionary library is required')
      const { account, epoch } = library
      assertOwner(account, epoch)
      let createdIds: string[] = []
      if (!account) {
        const before = new Set(library.items.map((item) => item.id))
        const next = await changeStandaloneRules(command)
        if (command.kind === 'import') {
          createdIds = next.items.filter((item) => !before.has(item.id)).map((item) => item.id)
        }
      } else {
        const ids = command.kind === 'order' ? command.ids : command.kind === 'import' || command.kind === 'restore' ? [] : [command.id]
        if (ids.some((id) => !library.items.some((item) => item.id === id))) {
          throw new ApiError('DICTIONARY_NOT_FOUND', 'Unknown account dictionary')
        }
        switch (command.kind) {
          case 'import': {
            const response = await apiPost<{ data: { id: string }[] }>('/dictionaries/rules/import', command.files)
            createdIds = response?.data?.map((entry) => entry.id) ?? []
            if (command.scope === 'instance') {
              for (const createdId of createdIds) {
                await apiPatch('/dictionaries/' + encodeURIComponent(createdId), { scope: 'instance' })
              }
            }
            break
          }
          case 'restore': await apiPost('/dictionaries/rules/restore', {}); break
          case 'order': await apiPut('/dictionaries/order', { ids: command.ids }); break
          case 'update': await apiPatch('/dictionaries/' + encodeURIComponent(command.id), command.patch); break
          case 'delete': await apiDelete('/dictionaries/' + encodeURIComponent(command.id)); break
        }
        // Never reuse a previous consent revision after a successful change.
        await saveSnapshot(account, null).catch(() => {})
      }
      assertOwner(account, epoch)
      return createdIds
    },
    onError: (_error, _command, context) => {
      if (!context) return
      if ((useAuthStore.getState().user?.id ?? null) !== context.account || getSessionEpoch() !== context.epoch) return
      const key = libraryKey(context.account, context.epoch)
      if (context.kind === 'toggle') {
        client.setQueryData<ActiveDictionaryLibrary>(key, (prev) =>
          prev ? { ...prev, items: prev.items.map((item) => item.id === context.id ? { ...item, enabled: context.previousEnabled } : item) } : prev,
        )
      } else if (context.kind === 'order') {
        client.setQueryData<ActiveDictionaryLibrary>(key, (prev) =>
          prev ? { ...prev, items: context.previousItems } : prev,
        )
      }
    },
    onSettled: () => {
      if (!library || library.source === 'snapshot') return
      const { account, epoch } = library
      if ((useAuthStore.getState().user?.id ?? null) !== account || getSessionEpoch() !== epoch) return
      if (client.isMutating({ mutationKey: ['dictionary-change', account, epoch] }) <= 1) {
        void client.invalidateQueries({ queryKey: dictionaryListKey(account) })
      }
    },
  })
}

type DictionaryAction =
  | { kind: 'lookup'; id: string; word: string; throughServer?: boolean; signal: AbortSignal }
  | { kind: 'preview'; rule: DictionaryRule; word: string; throughServer?: boolean; signal: AbortSignal }

// A lookup transmits selected text. Only a deliberate action may run it, never a query refetch.
export function useDictionaryAction(library: ActiveDictionaryLibrary | undefined) {
  const client = useQueryClient()
  return useMutation({
    mutationKey: ['dictionary-action', library?.account, library?.epoch],
    networkMode: 'always', retry: false, gcTime: 0,
    mutationFn: async (action: DictionaryAction) => {
      if (!library) throw new ApiError('DICTIONARY_NOT_FOUND', 'No active dictionary library')
      const { account, epoch } = library
      assertOwner(account, epoch)
      if (action.throughServer && library.source !== 'account') throw new ApiError('NETWORK_ERROR', 'An active connection is required')
      const controller = new AbortController()
      const unsubscribe = onSessionScopeChange(() => controller.abort())
      const signal = AbortSignal.any([controller.signal, action.signal])
      try {
        signal.throwIfAborted()
        if (action.kind === 'preview') {
          const result = await previewRule(action.rule, action.word, signal, action.throughServer)
          signal.throwIfAborted()
          assertOwner(account, epoch)
          return result
        }
        const key = libraryKey(account, epoch)
        const selected = library.items.find((item) => item.id === action.id)
        const revision = selected && 'revision' in selected ? selected.revision : undefined
        const check = (current?: DictionaryLibrary) => {
          signal.throwIfAborted()
          assertOwner(account, epoch)
          const item = current?.items.find((entry) => entry.id === action.id)
          if (!item?.enabled || ('revision' in item && item.revision !== revision)) {
            throw new ApiError('DICTIONARY_CHANGED', 'Dictionary changed during lookup')
          }
        }
        // A different tab can disable a standalone rule without touching this QueryClient.
        check(account ? client.getQueryData(key) : await standaloneLibrary())
        const result = await lookupEntry(library, action.id, action.word, signal, action.throughServer)
        check(client.getQueryData(key))
        await rememberDictionary(account, action.id, revision).catch((error) => {
          if (error instanceof ApiError) throw error
        })
        check(client.getQueryData(key))
        client.setQueryData<ActiveDictionaryLibrary>(key, (previous) => previous && { ...previous, lastUsedId: action.id })
        return result
      } finally { unsubscribe() }
    },
  })
}

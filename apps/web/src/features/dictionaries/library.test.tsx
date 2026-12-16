import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, renderHook, waitFor } from '@testing-library/react'
import { IDBFactory } from 'fake-indexeddb'
import type { ReactNode } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { dictionaryRulePresets } from '@bookdock/shared'
import { extractDictionary } from '@bookdock/shared/dictionary-extract'

import { useDictionaryAction, useDictionaryLibrary, useRuleMutation } from '@/api/hooks/useDictionaryLibrary'
import { useAuthStore } from '@/stores/auth.store'

import { changeStandaloneRules, exportRuleFiles, readSnapshot, standaloneLibrary } from './library'
import { directLookup, lookupEntry } from './lookup'

const preset = (id: string) => dictionaryRulePresets.find((p) => p.id === id)!.file
const google = preset('google-search')
const wiki = preset('free-dictionary-en')
const user = (id: string) => ({ id, username: id, role: 'member' })
let client: QueryClient

function mount() {
  return renderHook(() => {
    const library = useDictionaryLibrary()
    return { library, change: useRuleMutation(library.data), action: useDictionaryAction(library.data) }
  }, { wrapper: ({ children }: { children: ReactNode }) => <QueryClientProvider client={client}>{children}</QueryClientProvider> })
}

beforeEach(() => {
  vi.stubGlobal('indexedDB', new IDBFactory())
  vi.stubGlobal('fetch', vi.fn())
  client = new QueryClient()
})
afterEach(() => {
  cleanup()
  client.clear()
  useAuthStore.getState().clearAuth()
  vi.unstubAllGlobals()
})

describe('device dictionary ownership', () => {
  it('seeds built-in presets disabled on first read and restores only missing ones', async () => {
    const initial = await standaloneLibrary()
    expect(initial.items).toHaveLength(dictionaryRulePresets.length)
    expect(initial.items.every((item) => !item.enabled)).toBe(true)
    expect(initial.restoreAvailable).toBe(false)
    const removed = initial.items[0]!
    const afterDelete = await changeStandaloneRules({ kind: 'delete', id: removed.id })
    expect(afterDelete.items).toHaveLength(dictionaryRulePresets.length - 1)
    expect(afterDelete.restoreAvailable).toBe(true)
    expect((await standaloneLibrary()).items).toHaveLength(dictionaryRulePresets.length - 1)
    const restored = await changeStandaloneRules({ kind: 'restore' })
    expect(restored.items).toHaveLength(dictionaryRulePresets.length)
    expect(restored.restoreAvailable).toBe(false)
  })

  it('manages and queries an external rule without any connected account or network', async () => {
    const { result } = mount()
    await waitFor(() => expect(result.current.library.data?.source).toBe('device'))
    const baseCount = result.current.library.data!.items.length
    await act(() => result.current.change.mutateAsync({ kind: 'import', files: [google] }))
    await waitFor(() => expect(result.current.library.data?.items).toHaveLength(baseCount + 1))
    const { id } = result.current.library.data!.items.at(-1)!
    await act(() => result.current.change.mutateAsync({ kind: 'update', id, patch: { enabled: true } }))
    await waitFor(() => expect(result.current.library.data?.items.find((i) => i.id === id)?.enabled).toBe(true))
    const response = await result.current.action.mutateAsync({ kind: 'lookup', id, word: 'a/b&水', signal: new AbortController().signal })
    expect(response).toMatchObject({ mode: 'external', externalUrl: 'https://www.google.com/search?q=a%2Fb%26%E6%B0%B4' })
    expect((await standaloneLibrary()).lastUsedId).toBe(id)
    expect(exportRuleFiles(await standaloneLibrary(), [id])).toEqual([google])
    expect(fetch).not.toHaveBeenCalled()
  })

  it('preserves concurrent imports and rejects invalid batches and stale consent', async () => {
    const baseCount = (await standaloneLibrary()).items.length
    await Promise.all([wiki, google].map((file) => changeStandaloneRules({ kind: 'import', files: [file] })))
    const library = await standaloneLibrary()
    expect(library.items).toHaveLength(baseCount + 2)
    const item = library.items.slice(baseCount).find((i) => i.kind === 'online')!
    const { id, revision } = item
    const enable = () => changeStandaloneRules({ kind: 'update', id, patch: { revision, enabled: true } })
    await enable()
    const edited = await changeStandaloneRules({ kind: 'update', id, patch: { revision, rule: preset('wikipedia-zh').rule } })
    expect(edited.items.find((i) => i.id === id)?.enabled).toBe(false)
    await expect(enable()).rejects.toMatchObject({ code: 'DICTIONARY_CHANGED' })
    await expect(changeStandaloneRules({ kind: 'import', files: [wiki, { ...google, name: '' }] })).rejects.toThrow()
    expect(await standaloneLibrary()).toEqual(edited)
  })

  it('keeps standalone rules separate and only restores personal rules for the same offline account', async () => {
    const local = await changeStandaloneRules({ kind: 'import', files: [google] })
    const detail = { ...wiki, revision: 'r' }
    const mine = { id: 'mine', name: wiki.name, kind: 'online', enabled: true, revision: 'r', mine: true, scope: 'user' }
    const server = { items: [mine, { ...mine, id: 'shared', mine: false, scope: 'instance' }], lastUsedId: null, rules: { mine: detail } }
    useAuthStore.getState().setAuth(user('a'))
    vi.mocked(fetch).mockResolvedValueOnce(Response.json({ data: server })).mockRejectedValue(new TypeError('offline'))
    const { result } = mount()
    await waitFor(() => expect(result.current.library.data?.items).toHaveLength(2))
    await act(async () => { await result.current.library.refetch() })
    await waitFor(() => expect(result.current.library.data?.source).toBe('snapshot'))
    expect(result.current.library.data?.items).toEqual([mine])
    await expect(result.current.change.mutateAsync({ kind: 'delete', id: 'mine' })).rejects.toMatchObject({ code: 'NETWORK_ERROR' })
    act(() => useAuthStore.getState().setAuth(user('b')))
    await waitFor(() => expect(result.current.library.isError).toBe(true))
    expect(result.current.library.data).toBeUndefined()
    vi.mocked(fetch).mockResolvedValueOnce(Response.json({ error: { code: 'FORBIDDEN' } }, { status: 403 }))
    act(() => useAuthStore.getState().setAuth(user('a')))
    await waitFor(() => expect(result.current.library.error).toMatchObject({ status: 403 }))
    expect(await readSnapshot('a')).toBeUndefined()
    act(() => useAuthStore.getState().clearAuth())
    await waitFor(() => expect(result.current.library.data?.items).toEqual(local.items))
  })

  it('does not replay a failed direct POST through the instance or send credentials', async () => {
    vi.mocked(fetch).mockRejectedValue(new TypeError('CORS'))
    await expect(directLookup({
      kind: 'online', request: { method: 'POST', url: 'https://example.org/', body: 'q={{word}}' },
      extract: { mode: 'json', sections: [{ path: 'text' }] },
    }, 'a & b', new AbortController().signal)).rejects.toMatchObject({ code: 'DICTIONARY_UPSTREAM' })
    expect(fetch).toHaveBeenCalledTimes(1)
    expect(fetch).toHaveBeenCalledWith('https://example.org/', expect.objectContaining({
      credentials: 'omit', referrerPolicy: 'no-referrer', redirect: 'error', body: 'q=a%20%26%20b',
    }))
  })

  it('does not disclose shared external search words to the instance', async () => {
    const result = await lookupEntry({
      items: [{
        id: 'shared', kind: 'external', enabled: true, name: 'Search', scope: 'instance', mine: false,
        domain: 'example.org', revision: 'r', linkTemplate: 'https://example.org/?q={{word}}',
        size: 0, fileNames: [], createdAt: 1,
      }],
      rules: {}, lastUsedId: null,
    }, 'shared', 'private word', new AbortController().signal)
    expect(result).toMatchObject({ externalUrl: 'https://example.org/?q=private%20word' })
    expect(fetch).not.toHaveBeenCalled()
  })

  it('checks consent again before dispatch and aborts in-flight requests on sign-in', async () => {
    const added = await changeStandaloneRules({ kind: 'import', files: [wiki] })
    const { id } = added.items.at(-1)!
    const revision = added.rules[id]!.revision
    const toggle = (enabled: boolean) => changeStandaloneRules({ kind: 'update', id, patch: { enabled, revision } })
    await toggle(true)
    const { result } = mount()
    await waitFor(() => expect(result.current.library.data?.source).toBe('device'))
    const lookup = () => result.current.action.mutateAsync({ kind: 'lookup', id, word: 'apple', signal: new AbortController().signal })
    await toggle(false)
    await expect(lookup()).rejects.toMatchObject({ code: 'DICTIONARY_CHANGED' })
    expect(fetch).not.toHaveBeenCalled()
    await toggle(true)
    vi.mocked(fetch).mockImplementationOnce(async (_url, init) => new Promise((_resolve, reject) => {
      init!.signal!.addEventListener('abort', () => reject(init!.signal!.reason))
    })).mockResolvedValue(Response.json({ data: { items: [], rules: {}, lastUsedId: null } }))
    const pending = expect(lookup()).rejects.toMatchObject({ name: 'AbortError' })
    await waitFor(() => expect(fetch).toHaveBeenCalledTimes(1))
    act(() => useAuthStore.getState().setAuth(user('next')))
    await pending
    expect((await standaloneLibrary()).lastUsedId).toBeNull()
  })

  it('opens known non-CORS pages only on demand and strips markup in definition API fields', async () => {
    expect(await directLookup(preset('zdic').rule, '水', new AbortController().signal)).toMatchObject({ mode: 'external' })
    expect(fetch).not.toHaveBeenCalled()
    const data = { en: [{ definitions: [{ definition: '<a href="/word">word</a><script>hidden</script> &lt;img&gt;' }] }] }
    expect(extractDictionary(JSON.stringify(data), {
      mode: 'json',
      sections: [{ path: 'en.*.definitions.*.definition', format: 'html', limit: 8 }],
    })).toBe('<p>word &lt;img&gt;</p>')
  })
})

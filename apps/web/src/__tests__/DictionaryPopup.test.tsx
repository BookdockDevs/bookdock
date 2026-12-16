import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { IDBFactory } from 'fake-indexeddb'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import type { DictionaryLibrary } from '@bookdock/shared'

vi.mock('@/hooks/useTranslation', () => ({ useTranslation: () => (key: string) => key }))
vi.mock('../api/client', async (original) => ({ ...await original<typeof import('../api/client')>(), apiGet: vi.fn(), apiPost: vi.fn() }))
vi.mock('../features/reader/components/DictionaryDefinition', () => ({ default: ({ html, onNavigate }: { html: string; onNavigate?: (word: string) => void }) => <div>{html}<button onClick={() => onNavigate?.('child')}>entry-link</button></div> }))

import { apiGet, ApiError, apiPost } from '../api/client'
import { dictionaryListKey } from '@/api/hooks/useDictionaries'
import { setServerProxyEnabled } from '@/features/dictionaries/library'
import { LocalReaderContext, type LocalReaderSession } from '@/features/reading-data/reader-source-context'
import DictionaryPopup from '../features/reader/components/DictionaryPopup'
import { useReaderState } from '../features/reader/state/reader-state'
import { useAuthStore } from '../stores/auth.store'

const list: DictionaryLibrary = {
  items: [
    { id: 'first', name: 'First dictionary', enabled: true, size: 1000, fileNames: ['first.mdx'], createdAt: 1, scope: 'user', mine: true },
    { id: 'second', name: 'Second dictionary', enabled: true, size: 1000, fileNames: ['second.mdx'], createdAt: 2, scope: 'user', mine: true },
  ],
  rules: {},
  lastUsedId: 'second',
}

function mount(local = false) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const view = render(
    <QueryClientProvider client={client}>
      <LocalReaderContext.Provider value={local ? { namespace: 'local:device:book', bookId: 'device-book', sourceAvailable: true } as LocalReaderSession : null}>
        <DictionaryPopup target={{ text: 'hello', cfiRange: 'cfi', rect: { left: 100, top: 300, width: 100, height: 30 } }} />
      </LocalReaderContext.Provider>
    </QueryClientProvider>,
  )
  return { ...view, client }
}

beforeEach(() => {
  vi.clearAllMocks()
  localStorage.clear()
  vi.stubGlobal('indexedDB', new IDBFactory())
  useAuthStore.setState({ user: { id: 'reader', username: 'Reader', role: 'member' } })
  useReaderState.setState({ dictionaryTarget: { text: 'hello', cfiRange: 'cfi' } })
  vi.mocked(apiGet).mockImplementation(async (path) => ({
    data: path === '/dictionaries/library'
      ? list
      : { query: 'hello', headword: 'hello', html: path.includes('first') ? 'First definition' : 'Second definition' },
  }) as never)
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('dictionary reader card', () => {
  it('uses the same connected word service for a local book without submitting its identity', async () => {
    mount(true)
    await screen.findByText('Second definition')
    expect(apiGet).toHaveBeenCalledWith('/dictionaries/second/lookup?word=hello', expect.any(AbortSignal))
    expect(vi.mocked(apiGet).mock.calls.every(([path]) => path.startsWith('/dictionaries'))).toBe(true)
    expect(JSON.stringify(vi.mocked(apiGet).mock.calls)).not.toContain('device-book')
  })

  it('uses the standalone device library without contacting the server when signed out', async () => {
    useAuthStore.setState({ user: null })
    mount(true)
    expect(await screen.findByText('dictionary.noneEnabled')).toBeInTheDocument()
    expect(apiGet).not.toHaveBeenCalled()
    expect(useReaderState.getState().dictionaryTarget).not.toBeNull()
  })

  it('closes the old account target and never forwards its word or late definition to the next account', async () => {
    let settle!: (value: unknown) => void
    vi.mocked(apiGet).mockImplementation(async (path) => path === '/dictionaries/library' ? { data: list } as never : await new Promise((resolve) => { settle = resolve }) as never)
    const { client } = mount(true)
    await waitFor(() => expect(apiGet).toHaveBeenCalledWith('/dictionaries/second/lookup?word=hello', expect.any(AbortSignal)))
    act(() => useAuthStore.getState().setAuth({ id: 'next-account', username: 'Next', role: 'member' }))
    await act(async () => { settle({ data: { query: 'hello', headword: 'hello', html: 'Old private definition' } }) })
    expect(useReaderState.getState().dictionaryTarget).toBeNull()
    expect(screen.queryByText('Old private definition')).not.toBeInTheDocument()
    expect(client.getQueryData(dictionaryListKey('next-account'))).toBeUndefined()
    expect(vi.mocked(apiGet).mock.calls.filter(([path]) => path === '/dictionaries/library')).toHaveLength(1)
  })

  it('reports service refusal and permits retry without losing the local selection target', async () => {
    vi.mocked(apiGet).mockImplementation(async (path) => {
      if (path === '/dictionaries/library') return { data: list } as never
      throw new ApiError('FORBIDDEN', 'Dictionary is not accessible', 403)
    })
    mount(true)
    expect(await screen.findByText('dictionary.accessRequired')).toBeInTheDocument()
    expect(useReaderState.getState().dictionaryTarget).not.toBeNull()
    vi.mocked(apiGet).mockResolvedValue({ data: { query: 'hello', headword: 'hello', html: 'Recovered definition' } } as never)
    fireEvent.click(screen.getByRole('button', { name: 'dictionary.retry' }))
    expect(await screen.findByText('Recovered definition')).toBeInTheDocument()
  })

  it('queries known non-CORS online rules via server by default and respects explicit direct mode', async () => {
    const zdicLibrary: DictionaryLibrary = {
      items: [{
        id: 'zdic-1', name: '汉典', kind: 'online', domain: 'zdic.net', revision: 'r1', extractMode: 'css',
        enabled: true, size: 0, fileNames: [], createdAt: 1, scope: 'user', mine: true,
      }],
      rules: {
        'zdic-1': {
          version: 1,
          name: '汉典',
          revision: 'r1',
          rule: {
            kind: 'online',
            request: { method: 'GET', url: 'https://zdic.net/hans/{{word}}' },
            extract: { mode: 'css', sections: [{ selector: '#jbjs' }] },
          },
        },
      },
      lastUsedId: 'zdic-1',
    }
    vi.mocked(apiGet).mockResolvedValue({ data: zdicLibrary } as never)
    vi.mocked(apiPost).mockResolvedValue({ data: { mode: 'inline', query: 'hello', status: 'matched', html: '<p>Server result</p>' } } as never)
    const first = mount(true)
    expect(await screen.findByText('<p>Server result</p>')).toBeInTheDocument()
    expect(apiPost).toHaveBeenCalledWith('/dictionaries/zdic-1/lookup', { word: 'hello', revision: 'r1' }, expect.any(AbortSignal))
    first.unmount()

    vi.mocked(apiPost).mockClear()
    setServerProxyEnabled('reader', 'zdic-1', false)
    mount(true)
    const link = await screen.findByRole('link', { name: 'dictionary.openExternal' })
    expect(link).toHaveAttribute('href', 'https://zdic.net/hans/hello')
    expect(apiPost).not.toHaveBeenCalled()
  })
})

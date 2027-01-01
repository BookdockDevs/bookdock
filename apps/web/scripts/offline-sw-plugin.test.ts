// @vitest-environment node
import { runInNewContext } from 'node:vm'

import { expect, it, vi } from 'vitest'

import { renderServiceWorker } from './offline-sw-plugin'

it('serves the latest online shell but keeps the installed shell for offline navigation', async () => {
  const origin = 'https://bookdock.test'
  const listeners = new Map<string, (event: unknown) => void>()
  const cache = new Map([['/index.html', new Response('installed')]])
  const fetch = vi.fn().mockResolvedValueOnce(new Response('latest')).mockRejectedValueOnce(new TypeError('offline'))
  runInNewContext(renderServiceWorker({ '/index.html': 'installed-hash' }), {
    URL, fetch,
    self: { location: { origin }, addEventListener: listeners.set.bind(listeners) },
    caches: { open: async () => ({ match: cache.get.bind(cache), put: cache.set.bind(cache) }) },
  })
  const navigate = () => new Promise<Response>(resolve => listeners.get('fetch')!({
    request: { method: 'GET', mode: 'navigate', url: origin + '/books/book' },
    respondWith: resolve,
  }))
  expect(await (await navigate()).text()).toBe('latest')
  expect(await (await navigate()).text()).toBe('installed')
})

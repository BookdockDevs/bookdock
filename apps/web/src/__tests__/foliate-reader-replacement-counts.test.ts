import { describe, expect, it, vi } from 'vitest'

import { FoliateReader } from '../features/reader/renderers/FoliateReader'
import type { TextReplacementRule } from '../features/reader/lib/text-replacements'

let bookNumber = 0
const markup = (text: string) => `<html xmlns="http://www.w3.org/1999/xhtml"><body><p>${text}</p></body></html>`

const rule: TextReplacementRule = {
  id: 'r1',
  matchType: 'pattern',
  pattern: '旧词',
  replacement: null,
  isRegex: false,
  applyTo: 'content',
  enabled: true,
  spineHref: null,
  textOffset: null,
  originalText: null,
}

function makeReader(load: (href: string) => Promise<string | null>, sections = ['a']) {
  const reader = new FoliateReader(`/api/v1/books/count-test-${++bookNumber}/file?v=1`)
  const view = { renderer: { getContents: () => [] } }
  Object.assign(reader, {
    view,
    book: { sections: sections.map((id) => ({ id })), loadSectionText: load },
  })
  return reader
}

function stubOnline(fetchMock: ReturnType<typeof vi.fn>) {
  vi.stubGlobal('fetch', fetchMock)
  vi.stubGlobal('navigator', { onLine: true })
}

describe('reader replacement count sourcing', () => {
  it('streams counts from the replacement-count endpoint without loading chapters', async () => {
    const load = vi.fn(async () => markup('local fallback must not run'))
    const reader = makeReader(load)
    Object.assign(reader, { url: '/api/v1/books/cb/file?reader=1&revisionId=rev-9' })
    const events = [
      { type: 'progress', revisionId: 'rev-9', scanned: 1, total: 1 },
      { type: 'terminal', revisionId: 'rev-9', scanned: 1, total: 1, status: 'complete', counts: { r1: 5 } },
    ]
    const fetchMock = vi.fn().mockResolvedValue(new Response(events.map((event) => JSON.stringify(event)).join('\n') + '\n'))
    stubOnline(fetchMock)
    try {
      const result = await reader.countReplacementMatches([rule])
      expect(result).toEqual({ counts: { r1: 5 }, status: 'complete', revisionId: 'rev-9' })
      expect(load).not.toHaveBeenCalled()
      const [url, init] = fetchMock.mock.calls[0]!
      expect(url).toBe('/api/v1/books/cb/reader/replacement-counts?reader=1&revisionId=rev-9')
      // Minimal counting contract: match-relevant fields only.
      expect(JSON.parse(init.body)).toEqual({ revisionId: 'rev-9', rules: [{ id: 'r1', pattern: '旧词', isRegex: false, applyTo: 'content' }] })
      expect(init.signal).toBeInstanceOf(AbortSignal)
      expect(reader.serverRevisionId()).toBe('rev-9')
    } finally {
      vi.unstubAllGlobals()
    }
  })

  it('hides counts on a partial scan instead of walking the book client-side', async () => {
    const load = vi.fn(async () => markup('旧词'))
    const reader = makeReader(load)
    Object.assign(reader, { url: '/api/v1/books/cb/file?revisionId=rev-1' })
    const events = [{ type: 'terminal', revisionId: 'rev-1', scanned: 1, total: 2, status: 'partial', counts: { r1: 1 } }]
    const fetchMock = vi.fn().mockResolvedValue(new Response(events.map((event) => JSON.stringify(event)).join('\n') + '\n'))
    stubOnline(fetchMock)
    try {
      const result = await reader.countReplacementMatches([rule])
      expect(result).toEqual({ counts: {}, status: 'partial', revisionId: 'rev-1' })
      expect(load).not.toHaveBeenCalled()
    } finally {
      vi.unstubAllGlobals()
    }
  })

  it('ends the count on busy or access failures without any client-side walk', async () => {
    for (const response of [
      new Response(JSON.stringify({ error: { code: 'READER_REPLACEMENT_COUNT_BUSY', message: 'busy' } }), { status: 429 }),
      new Response(JSON.stringify({ error: { code: 'BOOK_NOT_FOUND', message: 'gone' } }), { status: 404 }),
      new Response(JSON.stringify({ error: { code: 'READER_REVISION_CHANGED', message: 'stale' } }), { status: 409 }),
    ]) {
      const load = vi.fn(async () => markup('旧词'))
      const reader = makeReader(load)
      Object.assign(reader, { url: '/api/v1/books/cb/file?revisionId=rev-1' })
      stubOnline(vi.fn().mockResolvedValue(response))
      try {
        await expect(reader.countReplacementMatches([rule])).rejects.toThrow()
        expect(load).not.toHaveBeenCalled()
      } finally {
        vi.unstubAllGlobals()
      }
    }
  })

  it('falls back to the local walk only when the endpoint is missing (older server)', async () => {
    const load = vi.fn(async () => markup('旧词旧词旧词'))
    const reader = makeReader(load)
    Object.assign(reader, { url: '/api/v1/books/cb/file?revisionId=rev-1' })
    stubOnline(vi.fn().mockResolvedValue(new Response('404 Not Found', { status: 404 })))
    try {
      const result = await reader.countReplacementMatches([rule])
      expect(result).toEqual({ counts: { r1: 3 }, status: 'complete', revisionId: 'rev-1' })
      expect(load).toHaveBeenCalled()
    } finally {
      vi.unstubAllGlobals()
    }
  })

  it('walks device-local books locally and reports no revision', async () => {
    const load = vi.fn(async () => markup('旧词旧词'))
    const reader = makeReader(load)
    Object.assign(reader, { url: `blob:local-${bookNumber + 1}` })
    stubOnline(vi.fn())
    try {
      const result = await reader.countReplacementMatches([rule])
      expect(result).toEqual({ counts: { r1: 2 }, status: 'complete', revisionId: null })
      expect(load).toHaveBeenCalled()
      expect(fetchMockCalls()).toHaveLength(0)
    } finally {
      vi.unstubAllGlobals()
    }
  })

  it('walks cached chapters offline instead of hitting the endpoint', async () => {
    const load = vi.fn(async () => markup('旧词'))
    const reader = makeReader(load)
    Object.assign(reader, { url: '/api/v1/books/cb/file?revisionId=rev-1' })
    vi.stubGlobal('fetch', vi.fn())
    vi.stubGlobal('navigator', { onLine: false })
    try {
      const result = await reader.countReplacementMatches([rule])
      expect(result).toEqual({ counts: { r1: 1 }, status: 'complete', revisionId: 'rev-1' })
      expect(load).toHaveBeenCalled()
      expect(fetchMockCalls()).toHaveLength(0)
    } finally {
      vi.unstubAllGlobals()
    }
  })
})

function fetchMockCalls(): unknown[] {
  return (globalThis.fetch as ReturnType<typeof vi.fn>).mock.calls
}

import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { ReaderReplacementCountRule } from '@bookdock/shared'

import { getReaderManifest, readReaderSearchEntry } from './reader-content.service'
import { reserveReaderReplacementCount } from './reader-replacement-counts.service'
import { createReaderReplacementCountStream } from './reader-replacement-counts.service'
import { processReaderCountChapter } from './reader-search.worker'

vi.mock('./reader-content.service', () => ({
  getReaderManifest: vi.fn(),
  readReaderSearchEntry: vi.fn(),
}))

const book = { id: 'book-1', revisionId: 'revision-1', filePath: 'book.epub', format: 'epub' }

// Twin fixtures of apps/web/src/__tests__/replacement-counts-parity.test.ts:
// the browser counter (jsdom DOMParser) and the server counter (xmldom) must
// produce identical per-rule counts for every chapter. Change both sides
// together or the parity guarantee silently erodes.
const NORMAL_XHTML = '<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>第一章 标题甲</title></head><body><h1>第一章 标题甲</h1><p>正文一句话，旧词出现两次：旧词与旧词。</p><p>另一个段落没有命中。</p></body></html>'
const GENERATED_TXT = '<html xmlns="http://www.w3.org/1999/xhtml"><body><h1>第二章 生成标题</h1><p>生成式正文，包含旧词一次。</p></body></html>'
const MALFORMED_XHTML = '<html xmlns="http://www.w3.org/1999/xhtml"><body><p>未加引号的属性 <a href=foo>旧词</a>，浏览器解析失败必须计零</p></body></html>'
const NONSTANDARD_MIME = '<html><body><p>声明为 text/html 的章节，命中如下：旧词、旧词、旧词。</p></body></html>'

const rules: ReaderReplacementCountRule[] = [
  { id: 'literal-content', pattern: '旧词', isRegex: false, applyTo: 'content' },
  { id: 'literal-title', pattern: '标题', isRegex: false, applyTo: 'title' },
  { id: 'literal-both', pattern: '第一章', isRegex: false, applyTo: 'both' },
  { id: 'regex-content', pattern: '旧词', isRegex: true, applyTo: 'content' },
]

// Expected per-rule totals across the four countable chapters (malformed
// contributes zero on both sides because the browser rejects it):
// literal-content: 3 + 1 + 0 + 3; literal-title: 1 (H1 only — <head> is
// skipped) + 1 + 0 + 0; literal-both: 1 (normal H1 group); regex-content
// matches the literal rule (same non-overlapping semantics).
const expectedCounts = { 'literal-content': 7, 'literal-title': 2, 'literal-both': 1, 'regex-content': 7 }

function countStream(
  request: { rules: ReaderReplacementCountRule[] },
  signal = new AbortController().signal,
  opts: Parameters<typeof createReaderReplacementCountStream>[4] = {},
) {
  expect(reserveReaderReplacementCount()).toBe(true)
  const result = createReaderReplacementCountStream(
    book,
    { revisionId: book.revisionId, rules: request.rules },
    signal,
    'global',
    opts,
  )
  return new Response(result).text().then((text) => text.trim().split('\n').map((line) => JSON.parse(line) as Record<string, unknown>))
}

// Reserve assertions ("did the scan release its slot?") hold the slot
// themselves; an aborted stream under the same key releases it again.
async function releaseSlotAfterProbe(key: string) {
  const controller = new AbortController()
  controller.abort()
  await new Response(createReaderReplacementCountStream(book, { revisionId: book.revisionId, rules: [] }, controller.signal, key)).text()
}

describe('reader replacement count service', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.mocked(getReaderManifest).mockResolvedValue({
      revisionId: 'revision-1',
      spine: [
        { path: 'ch1.xhtml', mediaType: 'application/xhtml+xml', linear: true },
        { path: 'ch2.xhtml', mediaType: 'application/xhtml+xml', linear: true },
        { path: 'ch3.xhtml', mediaType: 'application/xhtml+xml', linear: true },
        { path: 'ch4.html', mediaType: 'text/html', linear: true },
        { path: 'cover.jpeg', mediaType: 'image/jpeg', linear: true },
        { path: 'ch5.xhtml', mediaType: 'application/xhtml+xml', linear: false },
      ],
    } as Awaited<ReturnType<typeof getReaderManifest>>)
    vi.mocked(readReaderSearchEntry).mockImplementation(async (_book, path) => {
      const markup = path === 'ch1.xhtml' ? NORMAL_XHTML
        : path === 'ch2.xhtml' ? GENERATED_TXT
        : path === 'ch3.xhtml' ? MALFORMED_XHTML
        : path === 'ch4.html' ? NONSTANDARD_MIME
        : null
      if (!markup) return null
      return { path, mediaType: 'application/xhtml+xml', data: Buffer.from(markup, 'utf8') }
    })
  })

  it('counts every rule per chapter in scope and matches the client-side totals', async () => {
    const events = await countStream({ rules })
    expect(events.at(-1)).toMatchObject({ type: 'terminal', revisionId: 'revision-1', status: 'complete', scanned: 4, total: 4, counts: expectedCounts })
    // Binary spine items and non-linear sections are outside the chapter scope.
    expect(readReaderSearchEntry).not.toHaveBeenCalledWith(book, 'cover.jpeg')
    expect(readReaderSearchEntry).not.toHaveBeenCalledWith(book, 'ch5.xhtml')
    // Counts travel as numbers only; no chapter text ever leaves the server.
    expect(JSON.stringify(events)).not.toContain('旧词出现两次')
  })

  it('distinguishes malformed XML from a DTD entity the parser cannot resolve', () => {
    const count = (markup: string) => processReaderCountChapter({ kind: 'count', markup, rules: [rules[0]!] })
    expect(count('<?test a&b?><p>旧词<![CDATA[&nbsp;]]></p>')).toEqual({ counts: { 'literal-content': 1 } })
    expect(count('<p>旧词&nbsp;</p>')).toEqual({ counts: { 'literal-content': 0 } })
    expect(() => count('<!DOCTYPE p [<!ENTITY example "text">]><p>旧词&example;</p>')).toThrow('unsupported DTD entities')
  })

  it('emits throttled progress events with scanned/total only', async () => {
    let clock = 0
    vi.mocked(readReaderSearchEntry).mockImplementation(async (_book, path) => {
      clock += 600
      const markup = path === 'ch1.xhtml' ? NORMAL_XHTML : NONSTANDARD_MIME
      return { path, mediaType: 'application/xhtml+xml', data: Buffer.from(markup, 'utf8') }
    })
    const events = await countStream({ rules }, new AbortController().signal, {
      now: () => clock,
      totalBudgetMs: 30_000,
      progressIntervalMs: 500,
    })
    const progress = events.filter((event) => event.type === 'progress')
    expect(progress.length).toBeGreaterThanOrEqual(3)
    expect(progress[0]).toMatchObject({ scanned: 1, total: 4 })
    expect(events.at(-1)).toMatchObject({ type: 'terminal', status: 'complete' })
    expect(progress.every((event) => typeof event.revisionId === 'string')).toBe(true)
  })

  it('marks the scan partial and stops at the end-to-end deadline', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
    let clock = 0
    vi.mocked(readReaderSearchEntry).mockImplementation(async (_book, path) => {
      clock += 600
      const markup = path === 'ch1.xhtml' ? NORMAL_XHTML : NONSTANDARD_MIME
      return { path, mediaType: 'application/xhtml+xml', data: Buffer.from(markup, 'utf8') }
    })
    try {
      const events = await countStream({ rules }, new AbortController().signal, {
        now: () => clock,
        totalBudgetMs: 1500,
        progressIntervalMs: 500,
      })
      expect(events.at(-1)).toMatchObject({ type: 'terminal', status: 'partial', scanned: 2, total: 4 })
      expect(reserveReaderReplacementCount()).toBe(true)
      await releaseSlotAfterProbe('global')
    } finally {
      vi.useRealTimers()
    }
  })

  it('ends the stream at the deadline during manifest IO and retains the slot until IO settles', async () => {
    vi.useFakeTimers()
    const manifest = await getReaderManifest(book)
    let finishRead: () => void = () => {}
    vi.mocked(getReaderManifest).mockReturnValueOnce(new Promise((resolve) => {
      finishRead = () => resolve(manifest)
    }))
    try {
      const pending = countStream({ rules }, new AbortController().signal, { totalBudgetMs: 100 })
      await vi.advanceTimersByTimeAsync(100)
      expect((await pending).at(-1)).toMatchObject({ status: 'partial', scanned: 0 })
      expect(readReaderSearchEntry).not.toHaveBeenCalled()
      expect(reserveReaderReplacementCount()).toBe(false)
      finishRead()
      await Promise.resolve()
      expect(reserveReaderReplacementCount()).toBe(true)
      await releaseSlotAfterProbe('global')
    } finally {
      finishRead()
      vi.useRealTimers()
    }
  })

  it('keeps counting after a failed chapter and reports partial', async () => {
    vi.mocked(readReaderSearchEntry).mockImplementation(async (_book, path) => {
      if (path === 'ch2.xhtml') throw new Error('chapter unavailable')
      const markup = path === 'ch1.xhtml' ? NORMAL_XHTML : NONSTANDARD_MIME
      return { path, mediaType: 'application/xhtml+xml', data: Buffer.from(markup, 'utf8') }
    })
    vi.mocked(getReaderManifest).mockResolvedValue({
      revisionId: 'revision-1',
      spine: [
        { path: 'ch1.xhtml', mediaType: 'application/xhtml+xml', linear: true },
        { path: 'ch2.xhtml', mediaType: 'application/xhtml+xml', linear: true },
        { path: 'ch4.html', mediaType: 'text/html', linear: true },
      ],
    } as Awaited<ReturnType<typeof getReaderManifest>>)
    const events = await countStream({ rules })
    expect(events.at(-1)).toMatchObject({ type: 'terminal', status: 'partial', scanned: 3, total: 3 })
  })

  it('reports partial when a regex chapter exceeds its worker deadline', async () => {
    // Fake timers keep this independent of suite load: the pathological regex
    // hangs the worker thread for real, but the per-chapter deadline is a
    // main-thread timer the test advances deterministically.
    vi.useFakeTimers()
    try {
      const slow = Array.from({ length: 2 }, (_, index) => ({ path: `ch${index}.xhtml`, mediaType: 'application/xhtml+xml', linear: true }))
      vi.mocked(getReaderManifest).mockResolvedValue({ revisionId: 'revision-1', spine: slow } as Awaited<ReturnType<typeof getReaderManifest>>)
      vi.mocked(readReaderSearchEntry).mockImplementation(async (_book, path) => ({
        path,
        mediaType: 'application/xhtml+xml',
        data: Buffer.from(`<html xmlns="http://www.w3.org/1999/xhtml"><body><p>${'a'.repeat(200_000)}!</p></body></html>`, 'utf8'),
      }))
      const controller = new AbortController()
      const result = createReaderReplacementCountStream(
        book,
        { revisionId: book.revisionId, rules: [{ id: 'r1', pattern: '(a+)+b', isRegex: true, applyTo: 'content' }] },
        controller.signal,
        'global',
        { totalBudgetMs: 120_000 },
      )
      const pending = new Response(result).text()
        .then((text) => text.trim().split('\n').map((line) => JSON.parse(line) as Record<string, unknown>))
      await vi.advanceTimersByTimeAsync(3000)
      await vi.waitFor(() => expect(readReaderSearchEntry).toHaveBeenCalledTimes(2))
      await vi.advanceTimersByTimeAsync(3000)
      const events = await pending
      expect(events.at(-1)).toMatchObject({ type: 'terminal', status: 'partial', scanned: 2, total: 2 })
    } finally {
      vi.useRealTimers()
      // Release any slot the timed-out scenario may still hold.
      const controller = new AbortController()
      controller.abort()
      await new Response(createReaderReplacementCountStream(book, { revisionId: book.revisionId, rules: [] }, controller.signal)).text()
    }
  }, 15_000)

  it('reports canceled and releases the slot without reading chapters when aborted', async () => {
    const controller = new AbortController()
    controller.abort()
    const events = await countStream({ rules }, controller.signal)
    expect(events.at(-1)).toMatchObject({ type: 'terminal', status: 'canceled', scanned: 0, total: 0 })
    expect(readReaderSearchEntry).not.toHaveBeenCalled()
    expect(reserveReaderReplacementCount()).toBe(true)
    await releaseSlotAfterProbe('global')
  })

  it('allows one scan per user and bounds the global pool at two', async () => {
    expect(reserveReaderReplacementCount('user-a')).toBe(true)
    expect(reserveReaderReplacementCount('user-a')).toBe(false)
    expect(reserveReaderReplacementCount('user-b')).toBe(true)
    expect(reserveReaderReplacementCount('user-c')).toBe(false)
    await releaseSlotAfterProbe('user-a')
    await releaseSlotAfterProbe('user-b')
  })
})

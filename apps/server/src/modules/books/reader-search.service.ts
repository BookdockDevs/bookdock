import { existsSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { Worker } from 'node:worker_threads'

import { READER_SEARCH_RESULT_LIMIT, type ReaderSearchError, type ReaderSearchEvent, type ReaderSearchRequest } from '@bookdock/shared'

import type { ReaderContentBook } from './reader-content.service'
import { getReaderManifest, readReaderSearchEntry } from './reader-content.service'

const BATCH_LIMIT = 50
// Regex keeps a tight cap so pathological patterns fail fast; plain contains
// matching may legitimately need to parse and convert multi-MB chapters, so
// it gets headroom for weak self-hosted hardware. Exported for the
// replacement-count scan, which shares the worker and its deadlines.
export const REGEX_CHAPTER_TIMEOUT_MS = 3000
export const CONTAINS_CHAPTER_TIMEOUT_MS = 10_000
// Repeated chapter timeouts must not hold the single search slot open
// indefinitely: a pathological pattern times out on every chapter. Once one
// search has burned this much time in scan timeouts, it gives up and reports
// the partial result set.
const SCAN_TIMEOUT_BUDGET_MS = 30_000
const MAX_SEARCH_TEXT_LENGTH = 16 * 1024 * 1024
const MAX_ACTIVE_SEARCHES_GLOBAL = 4
const activeSearchUsers = new Set<string>()

export function reserveReaderSearch(userKey = 'global'): boolean {
  if (activeSearchUsers.has(userKey) || activeSearchUsers.size >= MAX_ACTIVE_SEARCHES_GLOBAL) return false
  activeSearchUsers.add(userKey)
  return true
}

export function createReaderSearchStream(
  book: ReaderContentBook,
  request: ReaderSearchRequest,
  signal: AbortSignal,
  userKey = 'global',
): ReadableStream<Uint8Array> {
  const encoder = new TextEncoder()
  let released = false
  const release = () => {
    if (released) return
    released = true
    activeSearchUsers.delete(userKey)
  }
  return new ReadableStream<Uint8Array>({
    async start(controller) {
      const send = (event: ReaderSearchEvent) => controller.enqueue(encoder.encode(`${JSON.stringify(event)}\n`))
      let scanned = 0
      let total = 0
      let status: 'complete' | 'truncated' | 'partial' | 'canceled' = 'complete'
      let worker: Worker | null = null
      try {
        const manifest = await getReaderManifest(book)
        const spine = manifest.spine.map((entry, sectionIndex) => ({ entry, sectionIndex })).filter(({ entry }) => entry.linear && entry.mediaType === 'application/xhtml+xml')
        total = spine.length
        let hitCount = 0
        let chapterFailed = false
        let firstError: ReaderSearchError | null = null
        const timeoutBudget = createScanTimeoutBudget()
        for (const { entry, sectionIndex } of spine) {
          if (signal.aborted) { status = 'canceled'; break }
          try {
            const source = await readReaderSearchEntry(book, entry.path)
            if (!source) { chapterFailed = true; scanned++; continue }
            if (source.data.length > 8 * 1024 * 1024) { chapterFailed = true; scanned++; continue }
            worker ??= createSearchWorker()
            const result = await scanWithWorker(worker, source.data.toString('utf8'), entry.path, request, signal)
            if (result.error) {
              // One bad chapter must not sink the whole search. A timed-out
              // worker is still busy on the abandoned scan, so drop it and
              // recreate for the remaining chapters.
              chapterFailed = true
              void worker.terminate()
              worker = null
              firstError ??= toReaderSearchError(request.mode, result.error)
              if (result.error === 'regex-timeout') {
                timeoutBudget.consume(request.mode === 'regex' ? REGEX_CHAPTER_TIMEOUT_MS : CONTAINS_CHAPTER_TIMEOUT_MS)
                if (timeoutBudget.exhausted()) {
                  // Every other loop exit counts the chapter at the bottom;
                  // this early exit must count the timed-out chapter itself.
                  scanned++
                  break
                }
              }
            }
            const hits = result.matches ?? []
            const remaining = READER_SEARCH_RESULT_LIMIT - hitCount
            for (let offset = 0; offset < hits.length && hitCount < READER_SEARCH_RESULT_LIMIT; offset += BATCH_LIMIT) {
              const batch = hits.slice(offset, offset + Math.min(BATCH_LIMIT, READER_SEARCH_RESULT_LIMIT - hitCount))
              if (!batch.length) break
              hitCount += batch.length
              send({
                type: 'batch', revisionId: book.revisionId, scanned, total,
                hits: batch.map((hit) => ({ sectionIndex, start: hit.start, end: hit.end, excerpt: hit.excerpt })),
              })
            }
            if (hits.length > remaining) {
              status = 'truncated'
              scanned++
              break
            }
          } catch {
            if (signal.aborted) { status = 'canceled'; break }
            chapterFailed = true
          }
          scanned++
          if (signal.aborted) { status = 'canceled'; break }
          send({ type: 'batch', revisionId: book.revisionId, scanned, total, hits: [] })
        }
        if (status === 'complete' && chapterFailed) status = 'partial'
        send({ type: 'terminal', revisionId: book.revisionId, status, scanned, total, error: firstError ?? undefined })
      } catch {
        if (signal.aborted) status = 'canceled'
        else status = 'partial'
        send({ type: 'terminal', revisionId: book.revisionId, status, scanned, total })
      } finally {
        if (worker) await worker.terminate()
        release()
        try { controller.close() } catch { /* The consumer may have canceled the stream. */ }
      }
    },
    cancel() {
      release()
    },
  })
}

/** Worker-protocol scan error → user-facing terminal error. The worker labels
 * every scan timeout `regex-timeout`; a plain contains search must not be told
 * to "simplify the regex", so it gets the neutral code instead. A contains
 * worker crash is reported as a plain partial result (no regex advice). */
export function toReaderSearchError(mode: ReaderSearchRequest['mode'], error: 'regex-timeout' | 'regex-failed'): ReaderSearchError | null {
  if (error === 'regex-timeout') return mode === 'regex' ? 'regex-timeout' : 'chapter-timeout'
  return mode === 'regex' ? 'regex-failed' : null
}

/** Cumulative scan-timeout time one search may burn before the stream gives
 * up, so a pattern that times out on every chapter cannot hold the single
 * search slot open for minutes. Fresh budget per search. */
export function createScanTimeoutBudget(budgetMs = SCAN_TIMEOUT_BUDGET_MS) {
  let remaining = budgetMs
  return {
    consume(costMs: number) { remaining -= costMs },
    exhausted() { return remaining <= 0 },
  }
}

interface ChapterHit { start: number; end: number; excerpt: { pre: string; match: string; post: string } }

export function createSearchWorker(): Worker {
  const bundledWorker = new URL('./reader-search.worker.mjs', import.meta.url)
  const workerPath = existsSync(fileURLToPath(bundledWorker))
    ? bundledWorker
    : new URL('./reader-search.worker.bootstrap.mjs', import.meta.url)
  return new Worker(workerPath, {
    resourceLimits: { maxOldGenerationSizeMb: 256, maxYoungGenerationSizeMb: 16 },
  })
}

export function scanChapter(markup: string, spineHref: string, request: ReaderSearchRequest, signal: AbortSignal): Promise<{ matches?: ChapterHit[]; error?: 'regex-timeout' | 'regex-failed' }> {
  if (signal.aborted) return Promise.resolve({ matches: [] })
  const worker = createSearchWorker()
  return scanWithWorker(worker, markup, spineHref, request, signal).finally(() => worker.terminate())
}

function scanWithWorker(worker: Worker, markup: string, spineHref: string, request: ReaderSearchRequest, signal: AbortSignal): Promise<{ matches?: ChapterHit[]; error?: 'regex-timeout' | 'regex-failed' }> {
  if (signal.aborted) return Promise.resolve({ matches: [] })
  return new Promise((resolve) => {
    let settled = false
    const finish = (result: { matches?: ChapterHit[]; error?: 'regex-timeout' | 'regex-failed' }, terminate = false) => {
      if (settled) return
      settled = true
      clearTimeout(timer)
      signal.removeEventListener('abort', abort)
      worker.off('message', onMessage)
      worker.off('error', onError)
      worker.off('exit', onExit)
      if (terminate) void worker.terminate()
      resolve(result)
    }
    const abort = () => finish({ matches: [] }, true)
    const onMessage = (candidate: unknown) => {
      const result = candidate as { text?: string; matches?: ChapterHit[]; error?: string }
      if (typeof result.text !== 'string' || result.text.length > MAX_SEARCH_TEXT_LENGTH) {
        finish({ error: 'regex-failed' }, true)
        return
      }
      if (result.error) finish({ error: 'regex-failed' }, true)
      else finish({ matches: result.matches })
    }
    const onError = () => finish({ error: 'regex-failed' }, true)
    const onExit = (code: number) => { if (code !== 0 && !settled) finish({ error: 'regex-failed' }, true) }
    const timer = setTimeout(() => finish({ error: 'regex-timeout' }), request.mode === 'regex' ? REGEX_CHAPTER_TIMEOUT_MS : CONTAINS_CHAPTER_TIMEOUT_MS)
    signal.addEventListener('abort', abort, { once: true })
    worker.on('message', onMessage)
    worker.on('error', onError)
    worker.on('exit', onExit)
    try {
      worker.postMessage({
        markup,
        query: request.query,
        mode: request.mode,
        matchCase: request.matchCase,
        conversion: request.chineseConversion,
        replacements: request.replacements,
        spineHref,
      })
    } catch {
      finish({ error: 'regex-failed' }, true)
    }
  })
}

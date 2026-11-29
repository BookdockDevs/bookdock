import { Worker } from 'node:worker_threads'

import type { ReaderReplacementCountEvent, ReaderReplacementCountRequest } from '@bookdock/shared'

import type { ReaderContentBook } from './reader-content.service'
import { getReaderManifest, readReaderSearchEntry } from './reader-content.service'
import { CONTAINS_CHAPTER_TIMEOUT_MS, createSearchWorker, REGEX_CHAPTER_TIMEOUT_MS } from './reader-search.service'

const MAX_ACTIVE_COUNTS_GLOBAL = 2
// End-to-end wall-clock budget for one count scan: manifest listing, entry IO
// and worker scans all count against it. The search budget only accumulates
// chapter scan timeouts, so a book of continuously successful chapters could
// extend that scan indefinitely; counting promises a hard ceiling instead. A
// scan stops waiting for IO at the deadline, but retains its slot until the
// underlying read settles.
const COUNT_TOTAL_BUDGET_MS = 30_000
// Progress events are throttled so NDJSON traffic stays bounded on
// multi-thousand-chapter books; the terminal event always carries the final
// scanned/total, so a short book may legitimately emit no progress at all.
const PROGRESS_INTERVAL_MS = 500
// Chapter source bytes are already capped by readReaderSearchEntry; this only
// guards the UTF-8 decode before posting to the worker.
const MAX_COUNT_SOURCE_LENGTH = 8 * 1024 * 1024

const activeCountUsers = new Set<string>()

export function reserveReaderReplacementCount(userKey = 'global'): boolean {
  if (activeCountUsers.has(userKey) || activeCountUsers.size >= MAX_ACTIVE_COUNTS_GLOBAL) return false
  activeCountUsers.add(userKey)
  return true
}

// Chapter scope follows the renderer's linear-section walk, not the search
// corpus's xhtml-only filter: the client counts every linear section whose
// markup loads, so text/plain, text/html and other +xml declarations (SVG
// chapters etc.) must be scanned too. Binary families are skipped — the
// client's binary-as-text parse fails identically, contributing zero.
export function isCountableSpineMediaType(mediaType: string): boolean {
  const type = mediaType.split(';', 1)[0]?.trim().toLowerCase() ?? ''
  return type.startsWith('text/')
    || type === 'application/xhtml+xml'
    || type === 'application/xml'
    || type.endsWith('+xml')
}

export function createReaderReplacementCountStream(
  book: ReaderContentBook,
  request: ReaderReplacementCountRequest,
  signal: AbortSignal,
  userKey = 'global',
  opts: { totalBudgetMs?: number; progressIntervalMs?: number; now?: () => number } = {},
): ReadableStream<Uint8Array> {
  const encoder = new TextEncoder()
  const now = opts.now ?? (() => performance.now())
  const totalBudgetMs = opts.totalBudgetMs ?? COUNT_TOTAL_BUDGET_MS
  const progressIntervalMs = opts.progressIntervalMs ?? PROGRESS_INTERVAL_MS
  const cancellation = new AbortController()
  const deadlineAbort = new AbortController()
  const canceled = AbortSignal.any([signal, cancellation.signal])
  const scanSignal = AbortSignal.any([canceled, deadlineAbort.signal])
  let released = false
  const release = () => {
    if (released) return
    released = true
    activeCountUsers.delete(userKey)
  }
  return new ReadableStream<Uint8Array>({
    async start(controller) {
      const send = (event: ReaderReplacementCountEvent) => controller.enqueue(encoder.encode(`${JSON.stringify(event)}\n`))
      const counts = Object.fromEntries(request.rules.map(({ id }) => [id, 0]))
      const deadline = now() + totalBudgetMs
      const timer = setTimeout(() => deadlineAbort.abort(), totalBudgetMs)
      const stop = () => deadlineAbort.abort()
      let pendingIo: Promise<unknown> | undefined
      const waitForIo = async <T>(operation: Promise<T>): Promise<T> => {
        pendingIo = operation
        let abort: () => void = () => {}
        const interrupted = new Promise<never>((_, reject) => {
          abort = () => reject(scanSignal.reason)
          if (scanSignal.aborted) abort()
          else scanSignal.addEventListener('abort', abort, { once: true })
        })
        try {
          return await Promise.race([operation, interrupted])
        } finally {
          scanSignal.removeEventListener('abort', abort)
          if (!scanSignal.aborted) pendingIo = undefined
        }
      }
      let scanned = 0
      let total = 0
      let chapterFailed = false
      let worker: Worker | null = null
      let lastProgress = now() - progressIntervalMs
      const maybeSendProgress = () => {
        if (now() - lastProgress < progressIntervalMs) return
        lastProgress = now()
        send({ type: 'progress', revisionId: book.revisionId, scanned, total })
      }
      try {
        if (canceled.aborted) return
        const manifest = await waitForIo(getReaderManifest(book))
        const spine = manifest.spine.filter((item) => item.linear && isCountableSpineMediaType(item.mediaType))
        total = spine.length
        for (const item of spine) {
          if (now() >= deadline) stop()
          if (scanSignal.aborted) break
          try {
            const source = await waitForIo(readReaderSearchEntry(book, item.path))
            if (now() >= deadline) stop()
            if (scanSignal.aborted) break
            if (!source || source.data.length > MAX_COUNT_SOURCE_LENGTH) { chapterFailed = true; scanned++; maybeSendProgress(); continue }
            worker ??= createSearchWorker()
            const result = await scanCountWithWorker(worker, source.data.toString('utf8'), request.rules, scanSignal)
            if (scanSignal.aborted) break
            if (result.counts) {
              for (const [id, matched] of Object.entries(result.counts)) counts[id] = (counts[id] ?? 0) + matched
            } else {
              // A timed-out worker stays busy on the abandoned scan; drop it
              // and recreate for the remaining chapters.
              chapterFailed = true
              await worker.terminate()
              worker = null
            }
          } catch {
            if (scanSignal.aborted) break
            chapterFailed = true
          }
          scanned++
          maybeSendProgress()
        }
      } catch {
        if (!canceled.aborted) chapterFailed = true
      } finally {
        // The slot is released only after the worker has been terminated, so a
        // canceled scan cannot free the pool slot while its worker is busy.
        if (worker) await worker.terminate()
        clearTimeout(timer)
        const status: 'complete' | 'partial' | 'canceled' = canceled.aborted
          ? 'canceled'
          : chapterFailed || deadlineAbort.signal.aborted || now() >= deadline ? 'partial' : 'complete'
        try { send({ type: 'terminal', revisionId: book.revisionId, status, scanned, total, counts }) } catch { /* the consumer may have canceled the stream */ }
        if (pendingIo) void pendingIo.then(release, release)
        else release()
        try { controller.close() } catch { /* the consumer may have canceled the stream */ }
      }
    },
    cancel() {
      cancellation.abort()
    },
  })
}

type CountScanResult = { counts?: Record<string, number>; error?: 'count-failed' }

function scanCountWithWorker(
  worker: Worker,
  markup: string,
  rules: ReaderReplacementCountRequest['rules'],
  signal: AbortSignal,
): Promise<CountScanResult> {
  if (signal.aborted) return Promise.resolve({ counts: {} })
  const timeoutMs = rules.some((rule) => rule.isRegex) ? REGEX_CHAPTER_TIMEOUT_MS : CONTAINS_CHAPTER_TIMEOUT_MS
  return new Promise((resolve) => {
    let settled = false
    const finish = (result: CountScanResult) => {
      if (settled) return
      settled = true
      clearTimeout(timer)
      signal.removeEventListener('abort', abort)
      worker.off('message', onMessage)
      worker.off('error', onError)
      worker.off('exit', onExit)
      resolve(result)
    }
    const abort = () => finish({ counts: {} })
    const onMessage = (candidate: unknown) => {
      const result = candidate as { counts?: Record<string, number>; error?: string }
      if (result.counts && typeof result.counts === 'object') finish({ counts: result.counts })
      else finish({ error: 'count-failed' })
    }
    const onError = () => finish({ error: 'count-failed' })
    const onExit = () => finish({ error: 'count-failed' })
    const timer = setTimeout(() => finish({ error: 'count-failed' }), timeoutMs)
    signal.addEventListener('abort', abort, { once: true })
    worker.on('message', onMessage)
    worker.on('error', onError)
    worker.on('exit', onExit)
    try {
      worker.postMessage({ kind: 'count', markup, rules })
    } catch {
      finish({ error: 'count-failed' })
    }
  })
}

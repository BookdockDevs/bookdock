import {
  dictionaryLookupSchema,
  dictionaryRuleSchema,
  prepareDictionaryRequest,
  type DictionaryExtract,
  type DictionaryLibrary,
  type DictionaryLookupResult,
  type DictionaryRule,
  type DictionaryRulePreview,
  type DictionaryRuleResult,
} from '@bookdock/shared'

import { ApiError, apiGet, apiPost } from '@/api/client'

export type EntryResult = DictionaryRuleResult | (DictionaryLookupResult & { mode: 'mdx' })

function extractResponse(body: string, extract: DictionaryExtract, signal: AbortSignal) {
  signal.throwIfAborted()
  const worker = new Worker(new URL('./extract.worker.ts', import.meta.url), { type: 'module' })
  let abort: () => void
  return new Promise<string>((resolve, reject) => {
    const fail = () => reject(new ApiError('DICTIONARY_EXTRACTION_FAILED', 'Could not extract a definition'))
    abort = () => reject(signal.reason)
    signal.addEventListener('abort', abort, { once: true })
    worker.onmessage = ({ data }) => typeof data === 'string' ? resolve(data) : fail()
    worker.onerror = fail
    worker.onmessageerror = fail
    worker.postMessage({ body, extract })
  }).finally(() => {
    signal.removeEventListener('abort', abort)
    worker.terminate()
  })
}

async function readBody(response: Response) {
  const reader = response.body?.getReader()
  if (!reader) return ''
  let size = 0
  const parts: Uint8Array[] = []
  try {
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      size += value.length
      if (size > 2_000_000) throw new ApiError('DICTIONARY_UPSTREAM', 'Dictionary response too large')
      parts.push(value)
    }
  } finally { await reader.cancel().catch(() => {}) }
  const bytes = new Uint8Array(size)
  let offset = 0
  for (const part of parts) { bytes.set(part, offset); offset += part.length }
  const charset = /charset=["']?([\w-]+)/i.exec(response.headers.get('content-type') ?? '')?.[1]
    ?? /<meta[^>]+charset=["']?([\w-]+)/i.exec(new TextDecoder().decode(bytes.subarray(0, 2048)))?.[1]
  return new TextDecoder(charset).decode(bytes)
}

export const NON_CORS_DICTIONARY_HOSTS = new Set(['zdic.net', 'dict.youdao.com'])

export function isNonCorsDictionaryDomain(domain?: string): boolean {
  return Boolean(domain && NON_CORS_DICTIONARY_HOSTS.has(domain))
}

export async function directLookup(raw: DictionaryRule, word: string, signal: AbortSignal): Promise<DictionaryRuleResult> {
  signal.throwIfAborted()
  const plan = prepareDictionaryRequest(dictionaryRuleSchema.parse(raw), word)
  if (plan.mode === 'external') return plan
  const { query, url, request, externalUrl } = plan
  const target = new URL(url)
  // These HTML endpoints don't permit cross-origin reads. Never relay a word implicitly.
  if (request.method === 'GET' && externalUrl && NON_CORS_DICTIONARY_HOSTS.has(target.hostname)) {
    return { mode: 'external', query, externalUrl }
  }
  if (target.origin === location.origin) throw new ApiError('DICTIONARY_INVALID', 'Expected a third-party dictionary')
  const deadline = AbortSignal.timeout(10_000)
  const requestSignal = AbortSignal.any([signal, deadline])
  try {
    const response = await fetch(url, {
      method: request.method, body: plan.body,
      headers: { ...request.headers, ...(request.method === 'POST' ? { 'content-type': 'application/x-www-form-urlencoded' } : {}) },
      signal: requestSignal, credentials: 'omit', referrerPolicy: 'no-referrer', redirect: 'error', cache: 'no-store', mode: 'cors',
    })
    if (!response.ok) throw new ApiError('DICTIONARY_UPSTREAM', 'Dictionary request failed', { status: response.status, externalUrl })
    const body = await readBody(response)
    const html = await extractResponse(body, plan.extract, AbortSignal.any([signal, AbortSignal.timeout(3000)]))
    return { mode: 'inline', query, status: html ? 'matched' : 'unmatched', html, externalUrl }
  } catch (error) {
    signal.throwIfAborted()
    if (error instanceof ApiError) throw error
    if (deadline.aborted || (error instanceof DOMException && error.name === 'TimeoutError')) {
      throw new ApiError('DICTIONARY_TIMEOUT', 'Dictionary timed out', { externalUrl })
    }
    throw new ApiError('DICTIONARY_UPSTREAM', 'Direct dictionary request failed', { externalUrl })
  }
}

export async function previewRule(rule: DictionaryRule, word: string, signal: AbortSignal, throughServer = false): Promise<DictionaryRulePreview> {
  const start = performance.now()
  if (throughServer && rule.kind === 'online') {
    return (await apiPost<{ data: DictionaryRulePreview }>('/dictionaries/rules/test', { rule, word }, signal)).data
  }
  const result = await directLookup(rule, word, signal)
  return { ...result, elapsedMs: Math.round(performance.now() - start) }
}

export async function lookupEntry(library: DictionaryLibrary, id: string, input: string, signal: AbortSignal, throughServer = false): Promise<EntryResult> {
  const item = library.items.find((entry) => entry.id === id && entry.enabled)
  if (!item) throw new ApiError('DICTIONARY_NOT_FOUND', 'Dictionary unavailable')
  const { word } = dictionaryLookupSchema.parse({ word: input })
  const path = '/dictionaries/' + encodeURIComponent(id) + '/lookup'
  if (item.kind !== 'online' && item.kind !== 'external') {
    const response = await apiGet<{ data: DictionaryLookupResult }>(path + '?word=' + encodeURIComponent(word), signal)
    return { ...response.data, mode: 'mdx' }
  }
  if (!item.mine && item.kind === 'external') {
    if (!item.linkTemplate) throw new ApiError('DICTIONARY_CHANGED', 'External search template unavailable')
    return directLookup({ kind: 'external', url: item.linkTemplate }, word, signal)
  }
  if (item.mine) {
    const detail = library.rules[id]
    if (!detail || detail.revision !== item.revision || detail.rule.kind !== item.kind) {
      throw new ApiError('DICTIONARY_CHANGED', 'Review the current dictionary revision')
    }
    if (!throughServer || item.kind === 'external') return directLookup(detail.rule, word, signal)
    if (item.id.startsWith('device-')) throw new ApiError('UNAUTHORIZED', 'An account is required for server lookup')
  }
  return (await apiPost<{ data: DictionaryRuleResult }>(path, { word, revision: item.revision }, signal)).data
}

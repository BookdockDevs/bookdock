import { z } from 'zod'

import presets from './dictionary-presets.json'

export const DICTIONARY_MAX_FILES = 64
export const DICTIONARY_MAX_UPLOAD_BYTES = 256 * 1024 * 1024
export type DictionaryScope = 'user' | 'instance'

const name = z.string().trim().min(1).max(100)
const word = z.string().trim().min(1).max(500)
const revision = z.string().min(1).max(100)
const token = '{{word}}'
const template = z.string().min(1).max(2048).refine((value) =>
  !/[{}]/.test(value.replaceAll(token, '')) && value.split(token).length <= 5,
)
const url = template.refine((value) => {
  const match = /^https:\/\/([a-z\d.-]+)(?:[/?]|$)/i.exec(value)
  if (!match || /[\\#\s]/.test(value)) return false
  if (typeof URL !== 'function') {
    const host = match[1]!.toLowerCase()
    return /\.[a-z][a-z\d-]+$/i.test(host) && !host.endsWith('.localhost') && !host.startsWith('.') && !host.includes('..')
  }
  try {
    const target = new URL(value.replaceAll(token, 'sample'))
    return /\.[a-z][a-z\d-]+$/i.test(target.hostname) && !target.hostname.endsWith('.localhost')
  } catch { return false }
}, 'Use a fixed HTTPS domain and a path or query template')
const searchUrl = url.refine((value) => value.includes(token), 'Missing {{word}}')
const section = { title: name.optional(), limit: z.number().int().min(1).max(100).optional() }
const selector = z.string().trim().min(1).max(256)
const header = z.string().min(1).max(256).regex(/^[\x20-\x7e]+$/)
const headers = z.object({ accept: header.optional(), 'accept-language': header.optional() }).strict().optional()
const request = z.discriminatedUnion('method', [
  z.object({ method: z.literal('GET'), url: searchUrl, headers }).strict(),
  z.object({ method: z.literal('POST'), url, headers, body: template }).strict(),
]).refine((value) => value.method === 'GET' || value.url.includes(token) || value.body.includes(token), 'Missing {{word}}')

export const dictionaryExtractSchema = z.discriminatedUnion('mode', [
  z.object({
    mode: z.literal('css'),
    sections: z.array(z.object({ ...section, selector, remove: z.array(selector).max(8).optional() }).strict()).min(1).max(12),
  }).strict(),
  z.object({
    mode: z.literal('json'),
    // Dot segments select own properties, numeric indices or all array elements (*).
    sections: z.array(z.object({ ...section, format: z.literal('html').optional(), path: z.string().max(256).regex(/^(?:[^.\s]+\.){0,15}[^.\s]+$/) }).strict()).min(1).max(12),
  }).strict(),
])

export const dictionaryRuleSchema = z.discriminatedUnion('kind', [
  z.object({
    kind: z.literal('online'), request, extract: dictionaryExtractSchema, externalUrl: searchUrl.optional(),
  }).strict(),
  z.object({ kind: z.literal('external'), url: searchUrl }).strict(),
])
export type DictionaryRule = z.infer<typeof dictionaryRuleSchema>
export type DictionaryExtract = z.infer<typeof dictionaryExtractSchema>
export const dictionaryRuleFileSchema = z.object({ version: z.literal(1), name, rule: dictionaryRuleSchema }).strict()
export type DictionaryRuleFile = z.infer<typeof dictionaryRuleFileSchema>
export const dictionaryRulePresetSchema = z.object({
  id: z.string().regex(/^[a-z0-9]+(?:-[a-z0-9]+)*$/),
  nameEn: name,
  file: dictionaryRuleFileSchema,
}).strict()
export type DictionaryRulePreset = z.infer<typeof dictionaryRulePresetSchema>
export const dictionaryRulePresets = dictionaryRulePresetSchema.array().parse(presets)
export const dictionaryRuleImportSchema = z.union([dictionaryRuleFileSchema, z.array(dictionaryRuleFileSchema).min(1).max(50)])
export const dictionaryRuleTestSchema = z.object({ rule: dictionaryRuleSchema, word }).strict()
export const dictionaryLookupSchema = z.object({ word }).strict()
export const dictionaryRuleLookupSchema = z.object({ word, revision }).strict()
export const dictionaryUpdateSchema = z.object({
  enabled: z.boolean().optional(),
  name: name.optional(),
  scope: z.enum(['user', 'instance']).optional(),
  rule: dictionaryRuleSchema.optional(),
  revision: revision.optional(),
}).strict().refine((data) => data.enabled !== undefined || data.name !== undefined || data.scope !== undefined || data.rule !== undefined, {
  message: 'At least one field must be provided',
})
export type DictionaryUpdateReq = z.infer<typeof dictionaryUpdateSchema>

export const dictionaryOrderSchema = z.object({ ids: z.array(z.string().min(1).max(100)) }).strict()

interface DictionaryBase {
  id: string
  name: string
  // Rule summaries keep empty file metadata for existing clients.
  fileNames: string[]
  size: number
  enabled: boolean
  createdAt: number
  scope: DictionaryScope
  mine: boolean
}

export type DictionaryItem = DictionaryBase & (
  | { kind?: 'mdx' }
  | { kind: 'online'; domain: string; revision: string; extractMode: DictionaryExtract['mode']; presetId?: string }
  | { kind: 'external'; domain: string; revision: string; linkTemplate?: string; presetId?: string }
)

export interface DictionaryList { items: DictionaryItem[]; lastUsedId: string | null; restoreAvailable?: boolean }
export interface DictionaryLookupResult { query: string; headword: string | null; html: string }

export type DictionaryRuleResult =
  | { mode: 'inline'; query: string; status: 'matched' | 'unmatched'; html: string; externalUrl?: string }
  | { mode: 'external'; query: string; externalUrl: string }
export type DictionaryRuleDetail = DictionaryRuleFile & { revision: string }
export type DictionaryRulePreview = DictionaryRuleResult & { elapsedMs: number }

export interface DictionaryLibrary extends DictionaryList {
  rules: Record<string, DictionaryRuleDetail>
}

export function prepareDictionaryRequest(rule: DictionaryRule, word: string) {
  const { word: query } = dictionaryLookupSchema.parse({ word })
  const encoded = encodeURIComponent(query.replace(/[\uD800-\uDFFF]/gu, '\uFFFD'))
  const expand = (value: string) => value.replaceAll(token, encoded)
  if (rule.kind === 'external') return { mode: 'external' as const, query, externalUrl: expand(rule.url) }
  const { request, extract } = rule
  const target = new URL(expand(request.url))
  return {
    mode: 'inline' as const, query, request, extract, url: target.href,
    body: request.method === 'POST' ? expand(request.body) : undefined,
    externalUrl: rule.externalUrl ? expand(rule.externalUrl) : request.method === 'GET' ? target.href : undefined,
  }
}

export function dictionaryCandidates(value: string) {
  const word = value.trim().replace(/\s+/g, ' ').replace(/^[\s.,!?;:"“”‘’()[\]{}，。！？；：「」『』《》]+|[\s.,!?;:"“”‘’()[\]{}，。！？；：「」『』《》]+$/g, '')
  const candidates = [word, word.toLowerCase(), word.charAt(0).toUpperCase() + word.slice(1).toLowerCase(), word.toUpperCase()]
  if (/^[a-z]+(?:'s)?$/i.test(word)) {
    const lower = word.toLowerCase().replace(/'s$/, '')
    const irregular: Record<string, string> = { went: 'go', gone: 'go', was: 'be', were: 'be', been: 'be', children: 'child', men: 'man', women: 'woman', feet: 'foot', teeth: 'tooth', mice: 'mouse', better: 'good', best: 'good', worse: 'bad', worst: 'bad', did: 'do', done: 'do', had: 'have', saw: 'see', seen: 'see', took: 'take', taken: 'take', bought: 'buy', thought: 'think', brought: 'bring', wrote: 'write', written: 'write' }
    candidates.push(lower, irregular[lower] ?? '')
    if (lower.endsWith('ies')) candidates.push(lower.slice(0, -3) + 'y')
    if (lower.endsWith('s')) candidates.push(lower.slice(0, -1), lower.slice(0, -2))
    for (const suffix of ['ing', 'ed', 'er', 'est']) if (lower.endsWith(suffix) && lower.length > suffix.length + 2) {
      const base = lower.slice(0, -suffix.length)
      candidates.push(base, base + 'e')
      if (/(.)\1$/.test(base)) candidates.push(base.slice(0, -1))
      if (base.endsWith('i')) candidates.push(base.slice(0, -1) + 'y')
    }
  }
  return [...new Set(candidates.filter(Boolean))].slice(0, 24)
}

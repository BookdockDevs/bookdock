import { z } from 'zod'

import type { MetadataCandidate } from './metadata-lookup'

const packagePath = z.string().min(1).max(512).refine((value) => {
  return !value.startsWith('/') && !value.includes('\\') && !value.includes(':') && !value.includes('\0') && value.split('/').every((part) => part !== '' && part !== '.' && part !== '..')
}, 'Expected a relative package path')

// Declared configuration the user fills per installed source (API keys, base
// URLs...). Values are stored per user and injected into the sandbox context
// as `context.variables`; secret values are encrypted at rest and never
// returned after saving.
export const personalSourceVariableSchema = z.object({
  key: z.string().regex(/^[a-z][a-z0-9_]{0,63}$/),
  label: z.string().trim().min(1).max(100),
  description: z.string().trim().max(500).optional(),
  required: z.boolean().optional(),
  secret: z.boolean().optional(),
  default: z.string().max(500).optional(),
}).refine((variable) => !(variable.secret && variable.default !== undefined), 'Secret variables cannot declare a default value')

export const personalMetadataSourceManifestSchema = z.object({
  id: z.string().regex(/^[a-z0-9]+(?:-[a-z0-9]+)*$/).max(100),
  name: z.string().trim().min(1).max(200),
  version: z.string().regex(/^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?$/).max(100),
  apiVersion: z.literal(1),
  entry: packagePath,
  icon: packagePath.optional(),
  repository: z.string().url().max(2048).optional(),
  description: z.string().max(2000).optional(),
  author: z.string().max(200).optional(),
  variables: z.array(personalSourceVariableSchema).max(8)
    .refine((variables) => new Set(variables.map((variable) => variable.key)).size === variables.length, 'Variable keys must be unique')
    .optional(),
})

const optionalText = z.string().optional()

export const personalMetadataFieldsSchema = z.object({
  title: z.string().trim().min(1).optional(),
  authors: z.array(z.string()).optional(),
  description: optionalText,
  publisher: optionalText,
  published: optionalText,
  isbn: optionalText,
  language: optionalText,
  coverUrl: optionalText,
  sourceUrl: optionalText,
  series: optionalText,
  seriesIndex: optionalText,
  category: optionalText,
  tags: z.array(z.string().trim().min(1).max(100)).max(50).optional(),
})

export const personalMetadataCandidateSchema = personalMetadataFieldsSchema.extend({
  id: z.string().min(1),
  title: z.string().trim().min(1),
})

export type PersonalMetadataSourceManifest = z.infer<typeof personalMetadataSourceManifestSchema>
export type PersonalSourceVariable = z.infer<typeof personalSourceVariableSchema>
export type PersonalMetadataFields = z.infer<typeof personalMetadataFieldsSchema>
export type PersonalMetadataCandidate = z.infer<typeof personalMetadataCandidateSchema>

export const personalSourceGitHubInstallSchema = z.object({ url: z.string().trim().min(1).max(2048) })

// A null value clears the stored override; the source then falls back to its
// declared default. Unknown keys are rejected server-side.
export const personalSourceVariablesUpdateSchema = z.object({
  values: z.record(z.union([z.string().max(2000), z.null()])).refine(
    (values) => Object.keys(values).length <= 8, 'Too many variable values',
  ),
})

export interface PersonalSourceVariablesRes {
  sourceId: string
  variables: PersonalSourceVariable[]
  /** Filled values for non-secret variables. */
  values: Record<string, string>
  /** Which secret variables have a stored value; values themselves are never returned. */
  secrets: Record<string, boolean>
}

export interface PersonalMetadataSourceView {
  sourceId: string
  name: string
  version: string
  description?: string
  author?: string
  repository?: string
  originType: 'github' | 'zip'
  originRef?: string
  gitRef?: string
  gitCommit?: string
  hasIcon: boolean
  hasDetail: boolean
  variables?: PersonalSourceVariable[]
  /** All required variables have values; absent when the source declares none. */
  variablesReady?: boolean
  createdAt: number
}

function boundedText(value: string | undefined, max: number): string | undefined {
  const text = value?.trim()
  return text ? text.slice(0, max) : undefined
}

function normalizeTags(value: string[] | undefined): string[] | undefined {
  const tags = (value ?? [])
    .map((tag) => tag.trim().slice(0, 100))
    .filter((tag, index, all) => tag !== '' && all.indexOf(tag) === index)
    .slice(0, 50)
  return tags.length > 0 ? tags : undefined
}

// Sources frequently return protocol-relative ("//cdn/x.jpg") or http cover
// URLs. The browser would resolve a protocol-relative URL against the Bookdock
// origin and the cover proxy rejects it, so personal covers are normalized
// rather than dropped; anything that is still not a public https URL is.
function normalizeCoverUrl(value: string | undefined): string | undefined {
  const text = value?.trim()
  if (!text) return undefined
  const upgraded = text.startsWith('//') ? `https:${text}` : text.replace(/^http:\/\//i, 'https://')
  try {
    const url = new URL(upgraded)
    if (url.protocol !== 'https:' || url.username || url.password || url.port) return undefined
  } catch { return undefined }
  return upgraded
}

// Search and detail use the same field bounds on the server and the device.
export function personalSourceSearchResult(provider: MetadataCandidate['provider'], fallbackSourceUrl: string | null, candidate: PersonalMetadataCandidate): MetadataCandidate {
  return {
    ...personalSourceDetailResult(candidate),
    id: candidate.id.slice(0, 256),
    provider,
    title: candidate.title.slice(0, 500),
    authors: (candidate.authors ?? []).map((author) => author.trim()).filter(Boolean).slice(0, 10),
    sourceUrl: boundedText(candidate.sourceUrl, 2048) ?? fallbackSourceUrl ?? '',
  }
}

export function personalSourceDetailResult(fields: PersonalMetadataFields): PersonalMetadataFields {
  return {
    title: boundedText(fields.title, 500),
    authors: (fields.authors ?? []).map((author) => author.trim()).filter(Boolean).slice(0, 10),
    description: boundedText(fields.description, 20_000),
    publisher: boundedText(fields.publisher, 200),
    published: boundedText(fields.published, 50),
    isbn: boundedText(fields.isbn, 20),
    language: boundedText(fields.language, 20),
    coverUrl: normalizeCoverUrl(fields.coverUrl),
    sourceUrl: boundedText(fields.sourceUrl, 2048),
    series: boundedText(fields.series, 200),
    seriesIndex: boundedText(fields.seriesIndex, 50),
    category: boundedText(fields.category, 200),
    tags: normalizeTags(fields.tags),
  }
}

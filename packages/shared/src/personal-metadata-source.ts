import { z } from 'zod'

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

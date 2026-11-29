import type { BookMetadata } from './contract'
import { applyFilenameMetadataFallback, metadataSourceFieldSchema, type FileMetadataSourceRes } from './metadata-source'
import { bookMetadataSchema } from './schema'

function text(value: unknown): string | null {
  if (typeof value === 'string') return value.trim() || null
  if (!value || typeof value !== 'object' || Array.isArray(value)) return null
  const object = value as Record<string, unknown>
  if ('name' in object) return text(object.name)
  return Object.values(object).find((item): item is string => typeof item === 'string' && Boolean(item.trim()))?.trim() ?? null
}

function list(value: unknown): string[] | null {
  const values = (Array.isArray(value) ? value : [value]).map(text).filter((item): item is string => item !== null)
  return values.length ? [...new Set(values)] : null
}

export function publicationMetadata(metadata: Record<string, unknown>, fileName: string | null, normalizeTitle = false): FileMetadataSourceRes {
  const seriesValue = (metadata.belongsTo as { series?: unknown } | undefined)?.series
  const series = (Array.isArray(seriesValue) ? seriesValue[0] : seriesValue) as { name?: unknown; position?: unknown } | undefined
  const position = typeof series?.position === 'number' ? series.position : typeof series?.position === 'string' && series.position.trim() ? Number(series.position) : null
  const identifiers = [metadata.identifier, ...[metadata.altIdentifier].flat()]
  const isbn = identifiers.map((value) => {
    if (typeof value === 'string') return /^urn:isbn:/i.test(value) ? value.replace(/^urn:isbn:/i, '').trim() : null
    if (value && typeof value === 'object' && 'scheme' in value && String(value.scheme).toLowerCase() === 'isbn' && 'value' in value) return text(value.value)
    return null
  }).find(Boolean) ?? null
  const languages = list(metadata.language)
  const values: FileMetadataSourceRes['values'] = {
    title: text(metadata.title), authors: list(metadata.author ?? metadata.creator),
    description: text(metadata.description), publisher: text(metadata.publisher), published: text(metadata.published),
    language: languages?.[0] ?? null, isbn, subjects: list(metadata.subject),
    series: text(series?.name), seriesIndex: position !== null && Number.isFinite(position) ? position : null,
  }
  const provenance = Object.fromEntries(metadataSourceFieldSchema.options.map((field) => [field, values[field] === null ? 'missing' : 'file'])) as FileMetadataSourceRes['provenance']
  const normalizeTitleApplied = Boolean(normalizeTitle && fileName)
  applyFilenameMetadataFallback(values, provenance, fileName, normalizeTitleApplied)
  return { kind: 'file', format: 'epub', fileName, normalizeTitleApplied, values, provenance }
}

export function publicationBookMetadata(metadata: Record<string, unknown>, source: FileMetadataSourceRes): BookMetadata {
  const { title: _title, authors: _authors, ...values } = source.values
  const candidates = { ...values, identifier: text(metadata.identifier), subtitle: text(metadata.subtitle),
    modified: text(metadata.modified), rights: text(metadata.rights), sortAs: text(metadata.sortAs), languages: list(metadata.language) }
  const result: Record<string, unknown> = {}
  for (const [field, value] of Object.entries(candidates)) {
    if (value === null) continue
    const parsed = bookMetadataSchema.safeParse({ [field]: value })
    if (parsed.success) Object.assign(result, parsed.data)
  }
  return bookMetadataSchema.parse(result)
}

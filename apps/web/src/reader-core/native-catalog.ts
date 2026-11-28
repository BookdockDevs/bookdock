import { clientCatalogAttributesSchema } from '../../../../packages/shared/src/client-reading'
import { createDeviceShelf, deviceCatalogVisibility, matchesCatalogCategory, projectDeviceTaxonomy, validateDeviceOrganization } from '../../../../packages/shared/src/client-taxonomy'
import type { ClientCatalogAttributes, ClientOrganization } from '../../../../packages/shared/src/client-reading'
import { compareBookSortValues, type SortDir } from '../../../../packages/shared/src/library-sort'
import { replacementTransferFileSchema, tocTransferFileSchema } from '../../../../packages/shared/src/rule-transfer'
import { archiveExportExtension, buildArchiveExportFile, narrowArchiveExportFormat, type ArchiveExportFormat } from '../features/archive/lib/data-export-file'
export { mergeNativeArchiveStats, mergeNativeReadingSummary } from './native-reading-stats'
export { mergeDaily } from '../features/reading-data/reading-merge'
import {
  attributionLine, excerptParagraphs, excerptTypography, NOTE_MAX_CHARS, QUOTE_MAX_CHARS, truncateExcerpt,
} from '../features/reader/components/share/share-text'
import { readThemeLibrary, serializeThemeLibrary } from '../features/reading-theme/theme-library'
import type { ArchiveDataExport } from '@bookdock/shared'
import english from '../i18n/locales/en.json'
import chinese from '../i18n/locales/zh-CN.json'

export function normalizeRuleTransfer(kind: string, value: unknown) {
  return kind === 'toc-rules' ? tocTransferFileSchema.parse(value) : replacementTransferFileSchema.parse(value)
}

export function normalizeThemeLibrary(value: string) {
  const library = readThemeLibrary(value)
  if (!library) throw new Error('Invalid theme library')
  return serializeThemeLibrary(library)
}

export function formatShareCard(title: string, chapter: string | null, excerpt: string, note: string | null) {
  const idea = note?.trim()
  const main = idea ? truncateExcerpt(idea, NOTE_MAX_CHARS) : truncateExcerpt(excerpt)
  return {
    attribution: attributionLine(title, chapter),
    paragraphs: excerptParagraphs(main),
    quote: idea ? excerptParagraphs(truncateExcerpt(excerpt, QUOTE_MAX_CHARS)) : [],
    typography: excerptTypography(Array.from(main).length),
  }
}

export function formatArchive(data: ArchiveDataExport, requested: ArchiveExportFormat, language: string) {
  const format = narrowArchiveExportFormat(data.scope, requested)
  const dictionary = language.startsWith('en') ? english : chinese
  const groups: Record<string, unknown> = { annotation: dictionary.annotation, readingData: dictionary.readingData }
  const text = buildArchiveExportFile(format, data, (key, options) => {
    const [group, name] = key.split('.')
    const value = (groups[group!] as Record<string, unknown> | undefined)?.[name!]
    return (typeof value === 'string' ? value : key).replace(/{{(\w+)}}/g, (match, field) => String(options?.[field] ?? match))
  })
  return { text, suffix: archiveExportExtension(format) }
}

export function project(organization: ClientOrganization, rows: { id: string; membership: ClientCatalogAttributes }[], showHidden = false) {
  const visible = showHidden ? rows : rows.filter(({ membership }) => !deviceCatalogVisibility(membership, organization).hiddenReason)
  return { ...projectDeviceTaxonomy(visible.map(({ membership }) => membership), organization, showHidden),
    visibleIDs: visible.map(({ id }) => id) }
}

export function matchingIDs(rows: { id: string; membership: ClientCatalogAttributes }[], filter: {
  shelfId?: string; categoryPath?: string[]; tag?: string
}) {
  return rows.filter(({ membership }) => (!filter.shelfId || membership.shelfId === filter.shelfId)
    && matchesCatalogCategory(membership.categoryPath ?? null, filter.categoryPath ?? null)
    && (!filter.tag || membership.tags?.includes(filter.tag))).map(({ id }) => id)
}

export const validateMembership = (value: unknown) => clientCatalogAttributesSchema.parse(value)
export function sortBookIDs(rows: { id: string; text?: string; number?: number }[], direction: SortDir) {
  return rows.sort((a, b) => compareBookSortValues(a.text ?? a.number ?? null, b.text ?? b.number ?? null, a.id, b.id, direction))
    .map(({ id }) => id)
}
export { createDeviceShelf, validateDeviceOrganization }
export { sortSidebarItems } from '../../../../packages/shared/src/library-sort'

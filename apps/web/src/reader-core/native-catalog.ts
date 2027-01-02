import { clientCatalogAttributesSchema } from '../../../../packages/shared/src/client-reading'
import { categoryPathSchema, classificationValueKey, parseCategoryValueKey, tagNameListSchema, type ClassificationKind } from '../../../../packages/shared/src/classification'
import { createDeviceShelf, deviceCatalogVisibility, matchesCatalogCategory, matchesCatalogMembership, projectDeviceTaxonomy, validateDeviceOrganization } from '../../../../packages/shared/src/client-taxonomy'
import type { ClientCatalogAttributes, ClientOrganization } from '../../../../packages/shared/src/client-reading'
import { compareBookSortItems, compareBookSortValues, type BookSortItem, type BookSortKey, type SortDir } from '../../../../packages/shared/src/library-sort'
import { replacementTransferFileSchema, tocTransferFileSchema } from '../../../../packages/shared/src/rule-transfer'
import { highlightRuleSchema } from '../../../../packages/shared/src/schema'
import { SEED_TOC_RULES } from '../../../../packages/shared/src/toc-presets'
import { archiveExportExtension, buildArchiveExportFile, narrowArchiveExportFormat, type ArchiveExportFormat } from '../features/archive/lib/data-export-file'
export { generateSmartPalette } from '../lib/reading-theme'
export { mergeNativeArchiveStats, mergeNativeReadingSummary } from './native-reading-stats'
export { mergeDaily } from '../features/reading-data/reading-merge'
import { highlightRuleIssue } from '../features/reading-theme/draft'
import { INITIAL_THEME_LIBRARY, readThemeLibrary, serializeThemeLibrary } from '../features/reading-theme/theme-library'
import { collectThemeFontRefs, remapCssAssetRefs, rewriteThemeFontRefs, validateContentCss } from '../lib/theme-css-guard'
import type { ArchiveDataExport } from '@bookdock/shared'
import english from '../i18n/locales/en.json'
import chinese from '../i18n/locales/zh-CN.json'

export { ruleGroupCount } from '../lib/highlight-match'
export { resolveNativeReadingBackground } from './native-appearance'

export function initialThemeLibrary() {
  return serializeThemeLibrary(INITIAL_THEME_LIBRARY)
}

export function tocRulePresets() {
  return SEED_TOC_RULES
}

export function normalizeRuleTransfer(kind: string, value: unknown) {
  return kind === 'toc-rules' ? tocTransferFileSchema.parse(value) : replacementTransferFileSchema.parse(value)
}

export { collectThemeFontRefs }

export function remapThemeCss(css: string, assets: Record<string, string>, fonts: Record<string, string>) {
  const withImages = Object.keys(assets).length ? remapCssAssetRefs(css, new Map(Object.entries(assets))) : css
  return rewriteThemeFontRefs(withImages, new Map(Object.entries(fonts).map(([id, target]) => [id, JSON.stringify('bd-font:' + target)])))
}

export function themeCssIssues(css: string, ids: string[]) {
  return validateContentCss(css, { ids: new Set(ids) }).issues
}

export function themeHighlightIssue(value: unknown) {
  const result = highlightRuleSchema.safeParse(value)
  if (!result.success) return result.error.issues[0]?.message ?? 'invalid'
  return highlightRuleIssue(result.data) ?? ''
}

export function normalizeThemeLibrary(value: string) {
  const library = readThemeLibrary(value)
  if (!library) throw new Error('Invalid theme library')
  return serializeThemeLibrary(library)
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
  shelfId?: string; categoryPath?: string[]; tag?: string; directCategory?: boolean
}) {
  return rows.filter(({ membership }) => matchesCatalogMembership(membership, filter)).map(({ id }) => id)
}

export const validateMembership = (value: unknown) => clientCatalogAttributesSchema.parse(value)

interface DeviceCatalogSnapshot {
  organization: ClientOrganization
  membership: Record<string, ClientCatalogAttributes>
}

type ValueState = ClientOrganization['valueState'][number]
type ValuePreferences = Partial<Pick<ValueState, 'pinned' | 'hidden' | 'sortOrder'>>

function setValuePreferences(organization: ClientOrganization, kind: ClassificationKind, value: string, patch: ValuePreferences, now: number) {
  const state = organization.valueState.find((entry) => entry.kind === kind && entry.value === value)
  if (state) {
    Object.assign(state, patch, { updatedAt: now })
  } else {
    const lastRank = organization.valueState.reduce((rank, entry) => entry.kind === kind ? Math.max(rank, entry.sortOrder) : rank, -1)
    organization.valueState.push({
      kind, value, pinned: false, hidden: false, sortOrder: lastRank + 1,
      createdAt: now, updatedAt: now, ...patch,
    })
  }
}

export function updateDeviceValue(snapshot: DeviceCatalogSnapshot, kind: ClassificationKind, value: string | string[],
  change: { name?: string; parentPath?: string[] | null; clear?: boolean; pinned?: boolean; hidden?: boolean }, now: number,
): { snapshot?: DeviceCatalogSnapshot; conflict?: boolean } {
  const { organization, membership } = snapshot
  const books = Object.values(membership)
  const states = organization.valueState.filter((state) => state.kind === kind)
  const key = classificationValueKey(kind, value)
  let destination = key
  const rewrites = new Map<string, string>()
  if (kind === 'category') {
    const path = categoryPathSchema.parse(value)
    if (change.name !== undefined || change.parentPath !== undefined) {
      const parent = change.parentPath === undefined ? path.slice(0, -1) : change.parentPath ?? []
      const target = categoryPathSchema.parse([...parent, change.name ?? path.at(-1)])
      destination = classificationValueKey(kind, target)
      const paths = new Set(states.map((state) => state.value))
      for (const book of books) {
        const category = book.categoryPath
        if (!category?.length) continue
        paths.add(classificationValueKey(kind, category))
        paths.add(classificationValueKey(kind, category.slice(0, 1)))
      }
      if (destination !== key) {
        for (const current of paths) {
          const currentPath = parseCategoryValueKey(current)
          if (!currentPath || !matchesCatalogCategory(currentPath, path)) continue
          const next = categoryPathSchema.parse([...target, ...currentPath.slice(path.length)])
          rewrites.set(current, classificationValueKey(kind, next))
        }
        if ([...rewrites.values()].some((next) => paths.has(next) && !rewrites.has(next))) return { conflict: true }
      }
    }
    for (const book of books) {
      if (!book.categoryPath || !matchesCatalogCategory(book.categoryPath, path)) continue
      const next = rewrites.get(classificationValueKey(kind, book.categoryPath))
      if (change.clear) book.categoryPath = null
      else if (next) book.categoryPath = parseCategoryValueKey(next)
    }
  } else {
    const name = tagNameListSchema.parse([value])[0]!
    if (change.name !== undefined) {
      destination = tagNameListSchema.parse([change.name])[0]!
      if (destination !== key) {
        if (books.some((book) => book.tags?.includes(destination)) || states.some((state) => state.value === destination)) {
          return { conflict: true }
        }
        rewrites.set(key, destination)
      }
    }
    if (change.clear || rewrites.size > 0) {
      for (const book of books) {
        if (!book.tags?.includes(name)) continue
        book.tags = change.clear ? book.tags.filter((tag) => tag !== name) : book.tags.map((tag) => tag === name ? destination : tag)
      }
    }
  }
  for (const state of states) {
    const next = rewrites.get(state.value)
    if (next !== undefined) Object.assign(state, { value: next, updatedAt: now })
  }
  if (change.pinned !== undefined || change.hidden !== undefined) {
    setValuePreferences(organization, kind, destination, {
      ...(change.pinned === undefined ? {} : { pinned: change.pinned }),
      ...(change.hidden === undefined ? {} : { hidden: change.hidden }),
    }, now)
  }
  organization.version += 1
  validateDeviceOrganization(organization)
  return { snapshot }
}

export function reorderDeviceDirectory(organization: ClientOrganization, kind: 'shelf' | ClassificationKind, ids: string[], now: number) {
  if (new Set(ids).size !== ids.length) throw new Error('Duplicate directory values')
  if (kind === 'shelf') {
    const order = new Map(ids.map((id, rank) => [id, rank]))
    if (order.size !== organization.shelves.length || organization.shelves.some((shelf) => !order.has(shelf.id))) throw new Error('Unknown shelf')
    for (const shelf of organization.shelves) shelf.sortOrder = order.get(shelf.id)!
  } else {
    ids.forEach((value, sortOrder) => setValuePreferences(organization, kind, value, { sortOrder }, now))
  }
  return validateDeviceOrganization(organization)
}

export function sortBookIDs(rows: { id: string; text?: string; number?: number }[], direction: SortDir) {
  return rows.sort((a, b) => {
    if ((a.number != null) !== (b.number != null)) return a.number != null ? -1 : 1
    return compareBookSortValues(a.number ?? a.text ?? null, b.number ?? b.text ?? null, a.id, b.id, direction)
  })
    .map(({ id }) => id)
}

export function sortCatalogBookIDs(rows: BookSortItem[], sortBy: BookSortKey, direction: SortDir) {
  return [...rows]
    .sort((a, b) => compareBookSortItems(a, b, sortBy, direction))
    .map(({ id }) => id)
}
export { createDeviceShelf, validateDeviceOrganization }
export { sortSidebarItems } from '../../../../packages/shared/src/library-sort'

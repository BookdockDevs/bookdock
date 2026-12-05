import type { ClientBook, ClientCatalogEntry, ClientLibraryBookView, ClientLibraryDetailView, ClientOrganization, ClientReadingState } from '@bookdock/shared'
import { classificationValueKey, clientPresetBindingSchema, deviceCatalogVisibility, migrateLegacyReaderBookSettings, projectDeviceTaxonomy, readerBookSettingsSchema } from '@bookdock/shared'

export function localCatalogBookView(book: ClientCatalogEntry['book'], state: ClientReadingState | null, organization: ClientOrganization): ClientLibraryBookView {
  const catalog = book.catalog
  const { shelf, hiddenTags, hiddenCategory, hiddenReason } = deviceCatalogVisibility(catalog, organization)
  const path = catalog?.categoryPath ?? null
  const tagNames = catalog?.tags ?? []
  return {
    ref: book.ref, id: book.ref.bookId, title: book.title, author: book.authors[0] ?? '', authors: book.authors,
    format: book.format, coverKey: null, size: book.size,
    readStatus: state?.readStatus ?? 'reading', progress: state?.fraction === null || !state ? null : state.fraction * 100,
    pinnedAt: catalog?.pinnedAt, lastReadAt: state?.lastReadAt ?? null,
    deletedAt: book.deletedAt ?? null, createdAt: book.createdAt, updatedAt: book.updatedAt, clientVersion: book.version ?? undefined,
    shelfId: catalog?.shelfId ?? null, shelfName: shelf?.name,
    categoryPath: path, categoryName: path ? path.join(' / ') : null,
    tags: tagNames, coverPaletteId: catalog?.coverPaletteId,
    coverPaletteKey: JSON.stringify([book.ref.scope, book.ref.bookId]),
    hidden: catalog?.hidden ?? false, effectiveHidden: hiddenReason !== null, hiddenReason,
    hiddenVia: {
      ...(shelf?.hidden ? { shelfName: shelf.name } : {}),
      ...(hiddenCategory && path ? { categoryName: path.join(' / ') } : {}),
      ...(hiddenTags.length > 0 ? { tagNames: hiddenTags } : {}),
    },
    sourceUnavailable: book.availability !== 'available',
  }
}

export function localCatalogDetailView(book: ClientCatalogEntry['book'], state: ClientReadingState | null, organization: ClientOrganization, settings: Record<string, unknown>): ClientLibraryDetailView {
  const wordCount = book.textSource
    ? book.textSource.chapters.reduce((sum, chapter) => sum + chapter.wordCount, 0)
    : book.epubWordCounts?.find(count => count.contentId === book.content?.contentId)?.wordCount
  return {
    ...localCatalogBookView(book, state, organization),
    revisionId: book.content?.contentId,
    meta: { ...(book.catalog?.metadata ? { bookmeta: book.catalog.metadata } : {}), ...(book.textSource?.ruleSelection ? { customTocPatterns: book.textSource.ruleSelection.patterns ?? undefined, tocRuleId: book.textSource.ruleSelection.patterns ? 'custom' : undefined, tocRuleLabel: book.textSource.ruleSelection.label ?? undefined, tocRuleAuto: book.textSource.ruleSelection.auto } : {}), ...(wordCount !== undefined ? { wordCount } : {}) },
    tags: book.catalog?.tags ?? [],
    readerSettings: migrateLegacyReaderBookSettings(readerBookSettingsSchema.catch({}).parse(settings)),
    clientPresetBinding: clientPresetBindingSchema.nullable().parse(settings.presetBinding ?? null),
  }
}

export function localTaxonomyViews(snapshot: { books: Array<{ book: ClientBook; state: ClientReadingState | null }>; organization: ClientOrganization }, showHidden: boolean) {
  const { organization } = snapshot
  const rows = snapshot.books
    .filter(({ book }) => book.deletedAt == null && !book.catalogRemoved)
    .filter(({ book }) => showHidden || !deviceCatalogVisibility(book.catalog, organization).hiddenReason)
    .map(({ book }) => book.catalog ?? {})
  return projectDeviceTaxonomy(rows, organization, showHidden)
}

export interface DeviceMembershipCounts {
  shelves: Map<string, number>
  categories: Map<string, number>
  tags: Map<string, number>
  /** Books the trash is not holding. */
  active: number
  /** Books the trash is holding. */
  trash: number
  /** Active books with no shelf and no category. */
  unshelved: number
  uncategorized: number
}

/**
 * Membership counts for the device half, read straight from the books.
 *
 * Categories are counted by their canonical value key and tags by their name,
 * which is exactly how the sidebar addresses them, so the numbers line up with
 * the server's aggregates without either side enumerating the other's tree.
 * Hidden books are counted: the number answers "how many books are filed here",
 * and hiding is a filter the reader turns on separately.
 */
export function deviceMembershipCounts(snapshot: { books: Array<{ book: ClientBook }> }): DeviceMembershipCounts {
  const shelves = new Map<string, number>()
  const categories = new Map<string, number>()
  const tags = new Map<string, number>()
  const bump = (map: Map<string, number>, id: string | null | undefined) => {
    if (id) map.set(id, (map.get(id) ?? 0) + 1)
  }
  let active = 0
  let trash = 0
  let unshelved = 0
  let uncategorized = 0
  for (const { book } of snapshot.books) {
    if (book.catalogRemoved) continue
    if (book.deletedAt != null) {
      trash++
      continue
    }
    active++
    const path = book.catalog?.categoryPath ?? null
    if (!book.catalog?.shelfId) unshelved++
    if (!path) uncategorized++
    bump(shelves, book.catalog?.shelfId)
    if (path) {
      bump(categories, classificationValueKey('category', path))
      if (path.length > 1) bump(categories, classificationValueKey('category', [path[0]!]))
    }
    for (const name of book.catalog?.tags ?? []) bump(tags, name)
  }
  return { shelves, categories, tags, active, trash, unshelved, uncategorized }
}

/** Add device book counts onto a server-owned flat taxonomy (shelves or tags). */
export function overlayTaxonomyDeviceCounts<T extends { id: string; bookCount: number }>(
  items: readonly T[],
  counts: ReadonlyMap<string, number> | undefined,
): T[] {
  if (!counts || counts.size === 0) return items as T[]
  return items.map((item) => {
    const extra = counts.get(item.id)
    return extra ? { ...item, bookCount: item.bookCount + extra } : item
  })
}

/**
 * Add device book counts onto a server-owned category tree, rolling leaf
 * additions up through parent `subtreeBookCount` values.
 */
export function overlayCategoryDeviceCounts<T extends { id: string; parentId: string | null; bookCount: number; subtreeBookCount: number }>(
  categories: readonly T[],
  counts: ReadonlyMap<string, number> | undefined,
): T[] {
  if (!counts || counts.size === 0) return categories as T[]
  const byId = new Map(categories.map((item) => [item.id, item]))
  const subtree = new Map<string, number>()
  for (const [id, count] of counts) {
    if (!count) continue
    const seen = new Set<string>()
    let current: string | null = id
    while (current && !seen.has(current)) {
      seen.add(current)
      subtree.set(current, (subtree.get(current) ?? 0) + count)
      current = byId.get(current)?.parentId ?? null
    }
  }
  return categories.map((item) => {
    const direct = counts.get(item.id) ?? 0
    const rolled = subtree.get(item.id) ?? 0
    return direct || rolled
      ? { ...item, bookCount: item.bookCount + direct, subtreeBookCount: item.subtreeBookCount + rolled }
      : item
  })
}

import type { ClientCategoryView, ClientTaxonomyView } from './client-catalog'
import type { ClientCatalogAttributes, ClientOrganization } from './client-reading'
import { clientOrganizationSchema, clientShelfItemSchema } from './client-reading'
import { classificationValueKey } from './classification'

/** The stored preference row for one value, if the sidebar has ever touched it. */
export function valueState(organization: ClientOrganization, kind: 'category' | 'tag', value: string) {
  return organization.valueState.find((state) => state.kind === kind && state.value === value)
}

/**
 * The path a book's category names, or null. A two-level path hides through
 * either end: hiding the root hides its whole branch, which is why a leaf is
 * checked against its own key and its root's.
 */
export function categoryHidden(organization: ClientOrganization, path: string[] | null): boolean {
  if (!path) return false
  if (valueState(organization, 'category', classificationValueKey('category', path))?.hidden) return true
  return path.length > 1 && Boolean(valueState(organization, 'category', classificationValueKey('category', [path[0]!]))?.hidden)
}

export function deviceCatalogVisibility(catalog: ClientCatalogAttributes | undefined, organization: ClientOrganization) {
  const shelf = organization.shelves.find((entry) => entry.id === catalog?.shelfId)
  const hiddenTags = (catalog?.tags ?? []).filter((name) => valueState(organization, 'tag', name)?.hidden)
  const hiddenCategory = categoryHidden(organization, catalog?.categoryPath ?? null)
  const hiddenReason = catalog?.hidden ? 'direct' : shelf?.hidden ? 'shelf' : hiddenCategory ? 'category' : hiddenTags.length ? 'tag' : null
  return { shelf, hiddenTags, hiddenCategory, hiddenReason } as const
}

export function matchesCatalogCategory(path: readonly string[] | null, selected: readonly string[] | 'none' | null): boolean {
  if (!selected) return true
  if (selected === 'none') return path === null
  return path !== null && selected.every((name, index) => path[index] === name)
}

export interface CatalogMembershipFilter {
  shelfId?: string | null
  categoryPath?: readonly string[] | 'none' | null
  tag?: string | null
  directCategory?: boolean
}

export function matchesCatalogMembership(
  catalog: Pick<ClientCatalogAttributes, 'shelfId' | 'categoryPath' | 'tags'> | undefined,
  { shelfId, categoryPath, tag, directCategory }: CatalogMembershipFilter,
): boolean {
  const selected = categoryPath?.length === 0 ? 'none' : categoryPath ?? null
  const path = catalog?.categoryPath?.length ? catalog.categoryPath : null
  return (!shelfId || (shelfId === 'none' ? !catalog?.shelfId : catalog?.shelfId === shelfId))
    && matchesCatalogCategory(path, selected)
    && (!directCategory || !Array.isArray(selected) || path?.length === selected.length)
    && (!tag || catalog?.tags?.includes(tag) === true)
}

export function createDeviceShelf(organization: ClientOrganization, id: string, name: string, now: number) {
  return clientShelfItemSchema.parse({ id, name, pinned: false, hidden: false,
    sortOrder: Math.max(-1, ...organization.shelves.map((shelf) => shelf.sortOrder)) + 1, createdAt: now, updatedAt: now })
}

export function validateDeviceOrganization(input: unknown): ClientOrganization {
  const organization = clientOrganizationSchema.parse(input)
  if (new Set(organization.shelves.map((shelf) => shelf.id)).size !== organization.shelves.length) {
    throw new Error('Shelf identities must be unique')
  }
  const values = new Set(organization.valueState.map((state) => JSON.stringify([state.kind, state.value])))
  if (values.size !== organization.valueState.length) throw new Error('Value state must be unique per value')
  return organization
}

/**
 * Sidebar taxonomy for the device half, aggregated from what the books carry.
 *
 * Nothing here is a stored row. A category exists because some book names its
 * path, a tag because some book carries the name, and a shelf because the vault
 * still has the shelf row. What the vault does store is the sidebar's opinion of
 * each value — hidden, pinned, manual order — which is why an unused value
 * leaves the tree while its preferences stay behind.
 */
export function projectDeviceTaxonomy(rows: readonly ClientCatalogAttributes[], organization: ClientOrganization, showHidden: boolean): {
  shelves: ClientTaxonomyView[]
  tags: ClientTaxonomyView[]
  categories: ClientCategoryView[]
} {
  const shelves = organization.shelves
    .filter((shelf) => showHidden || !shelf.hidden)
    .map((shelf) => ({ ...shelf, bookCount: rows.filter((row) => row.shelfId === shelf.id).length }))
    .sort((a, b) => a.sortOrder - b.sortOrder || a.name.localeCompare(b.name))

  const tagCounts = new Map<string, number>()
  for (const row of rows) for (const name of row.tags ?? []) tagCounts.set(name, (tagCounts.get(name) ?? 0) + 1)
  const tags = [...tagCounts].flatMap(([name, bookCount]) => {
    const state = valueState(organization, 'tag', name)
    if (!showHidden && state?.hidden) return []
    return [{
      id: name, name, bookCount,
      sortOrder: state?.sortOrder ?? Number.MAX_SAFE_INTEGER,
      pinned: state?.pinned ?? false,
      hidden: state?.hidden ?? false,
      createdAt: state?.createdAt ?? 0,
      updatedAt: state?.updatedAt ?? 0,
    }]
  }).sort((a, b) => a.sortOrder - b.sortOrder || a.name.localeCompare(b.name))

  const direct = new Map<string, number>()
  const children = new Map<string, Map<string, number>>()
  for (const row of rows) {
    const path = row.categoryPath
    if (!path || path.length === 0) continue
    if (path.length === 1) {
      direct.set(path[0]!, (direct.get(path[0]!) ?? 0) + 1)
      if (!children.has(path[0]!)) children.set(path[0]!, new Map())
      continue
    }
    const bucket = children.get(path[0]!) ?? new Map<string, number>()
    bucket.set(path[1]!, (bucket.get(path[1]!) ?? 0) + 1)
    children.set(path[0]!, bucket)
  }
  const categories: ClientCategoryView[] = []
  const node = (path: string[], bookCount: number, subtreeBookCount: number): ClientCategoryView => {
    const id = classificationValueKey('category', path)
    const state = valueState(organization, 'category', id)
    return {
      id, path, name: path[path.length - 1]!,
      parentId: path.length === 1 ? null : classificationValueKey('category', path.slice(0, -1)),
      sortOrder: state?.sortOrder ?? Number.MAX_SAFE_INTEGER,
      pinned: state?.pinned ?? false,
      hidden: state?.hidden ?? false,
      createdAt: state?.createdAt ?? 0,
      updatedAt: state?.updatedAt ?? 0,
      bookCount, subtreeBookCount,
    }
  }
  for (const [root, leafCounts] of children) {
    const rootState = valueState(organization, 'category', classificationValueKey('category', [root]))
    if (!showHidden && rootState?.hidden) continue
    const rootDirect = direct.get(root) ?? 0
    let subtree = rootDirect
    const leafNodes: ClientCategoryView[] = []
    for (const [leaf, count] of leafCounts) {
      const path = [root, leaf]
      if (!showHidden && valueState(organization, 'category', classificationValueKey('category', path))?.hidden) continue
      subtree += count
      leafNodes.push(node(path, count, count))
    }
    categories.push(node([root], rootDirect, subtree), ...leafNodes)
  }
  categories.sort((a, b) => a.sortOrder - b.sortOrder || a.name.localeCompare(b.name))
  return { shelves, tags, categories }
}

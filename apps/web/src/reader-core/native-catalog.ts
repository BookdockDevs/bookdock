import { clientCatalogAttributesSchema } from '../../../../packages/shared/src/client-reading'
import { createDeviceShelf, deviceCatalogVisibility, matchesCatalogCategory, projectDeviceTaxonomy, validateDeviceOrganization } from '../../../../packages/shared/src/client-taxonomy'
import type { ClientCatalogAttributes, ClientOrganization } from '../../../../packages/shared/src/client-reading'
import { compareBookSortValues, type SortDir } from '../../../../packages/shared/src/library-sort'

export function project(organization: ClientOrganization, rows: { id: string; membership: ClientCatalogAttributes }[]) {
  const visible = rows.filter(({ membership }) => !deviceCatalogVisibility(membership, organization).hiddenReason)
  return { ...projectDeviceTaxonomy(visible.map(({ membership }) => membership), organization, false),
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
export { mergeBasicReadingSummary, projectBasicDeviceReadingSummary } from '../../../../packages/shared/src/basic-reading-summary'

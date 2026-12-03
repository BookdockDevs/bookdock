import type { AuthenticatedMeRes, BookListRes, InstanceInfoRes, SettingsRes, ShelfListItem } from './contract'
import type { Category, LibraryListItem, LibraryTag } from './library'

export interface CatalogSidebarCounts {
  all: number
  unshelved: number
  uncategorized: number
}

export interface CatalogHomeRes {
  instance: InstanceInfoRes
  session: AuthenticatedMeRes
  settings: SettingsRes
  libraries: LibraryListItem[]
  shelves: ShelfListItem[]
  categories: Category[]
  tags: LibraryTag[]
  visibleCategories: Category[]
  visibleTags: LibraryTag[]
  books: BookListRes
  sidebarCounts?: CatalogSidebarCounts
  recent: BookListRes['data']
  sort: { field: string; dir: 'asc' | 'desc' }
  showHidden: boolean
}

import { useMemo, useRef, useState, type ReactNode } from 'react'

import { useMutation, useQueryClient } from '@tanstack/react-query'
import { DndContext, PointerSensor, closestCenter, useSensor, useSensors, type DragEndEvent } from '@dnd-kit/core'
import { SortableContext, arrayMove, rectSortingStrategy, useSortable } from '@dnd-kit/sortable'
import { CSS } from '@dnd-kit/utilities'
import type { InstanceThemeItemKind, SettingsRes } from '@bookdock/shared'

import { ApiError } from '@/api/client'
import { INSTANCE_THEMES_KEY, publishInstanceThemeItemsApi, removeInstanceThemeItemApi, uploadThemeAssetToServer } from '@/api/hooks/useReadingThemes'
import ConfirmDialog from '@/components/ui/ConfirmDialog'
import Spinner from '@/components/ui/Spinner'
import { localRecordId } from '@/features/local-library/id'
import { useThemeAssetUrls } from '@/features/reading-theme/asset-urls'
import { ThemeAssetStore } from '@/features/reading-theme/assets'
import PaletteChip from '@/features/reading-theme/PaletteChip'
import SelectChip from '@/features/reading-theme/SelectChip'
import ThemeCombinationDialog from '@/features/reading-theme/ThemeCombinationDialog'
import ThemeEditorDialog, { type ThemeCardEdit } from '@/features/reading-theme/ThemeEditorDialog'
import { copyReadingThemeItem } from '@/features/reading-theme/theme-copy'
import { publishThemeDeleteUndo } from '@/features/reading-theme/theme-delete-undo'
import {
  buildThemeLibraryPackage,
  importThemePackage,
  themeLibraryPackageFileName,
  ThemePackageError,
  type ThemePackageSelection,
} from '@/features/reading-theme/theme-package'
import {
  INITIAL_THEME_LIBRARY,
  mergeThemeBundle,
  personalLibraryAfterPublish,
  readThemeLibrary,
  normalizeThemeCards,
  removeThemeCard,
  serializeThemeLibrary,
  upsertThemeCard,
  type ReadingThemeLibrary,
  type SavedReadingTheme,
  type ThemeBundleCounts,
} from '@/features/reading-theme/theme-library'
import { useTranslation } from '@/hooks/useTranslation'
import { downloadBlob } from '@/lib/download'
import { getUserErrorMessage, getUserErrorNotification } from '@/lib/error-message'
import { notify } from '@/lib/notifications'
import { fetchSettings, writeStoredSettings } from '@/lib/settings-cache'
import { getAuthSessionRevision, useAuthStore } from '@/stores/auth.store'
import { getThemeLibrarySnapshot, useUiStore } from '@/stores/ui.store'

import EditModeButton from './EditModeButton'
import ExportConfirmDialog from './ExportConfirmDialog'
import RuleSelectAllBar from './RuleSelectAllBar'
import RuleSelectionActions from './RuleSelectionActions'
import SettingsCard from './SettingsCard'
import { ExportIcon, ImportIcon, PlusIcon } from './row-icons'

type Group = 'theme' | 'palette' | 'css' | 'highlight'

const GROUPS: Group[] = ['theme', 'palette', 'css', 'highlight']
/** The four seeded pairs; they are the starting point, never bulk-selectable. */
const BUILTIN_IDS = new Set(['paper', 'cream', 'sepia', 'night'])

const iconButton =
  'flex h-8 w-8 items-center justify-center rounded-lg text-stone-400 transition-colors hover:bg-stone-100 hover:text-stone-700 disabled:cursor-not-allowed disabled:opacity-40 dark:hover:bg-stone-800 dark:hover:text-stone-200'

const LIST_KEY: Record<Group, 'themes' | 'palettes' | 'css' | 'highlights'> = {
  theme: 'themes', palette: 'palettes', css: 'css', highlight: 'highlights',
}

function PaletteIcon({ className = 'h-5 w-5' }: { className?: string }) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round" className={className} aria-hidden="true">
      <path d="M12 3a9 9 0 1 0 0 18h1.4a2 2 0 0 0 1.5-3.3 2 2 0 0 1 1.5-3.2H18c2 0 3-1.4 3-3.1A9 9 0 0 0 12 3Z" />
      <path d="M7 12h.01M9 8h.01M14 7h.01M17 10h.01" strokeWidth="2.5" />
    </svg>
  )
}

function Region({ label, count, addLabel, onAdd, editing, emptyLabel, children }: {
  label: string
  count: number
  addLabel: string
  onAdd: () => void
  editing: boolean
  emptyLabel?: string
  children: ReactNode
}) {
  return (
    <section aria-label={label} className="grid gap-1 border-b border-stone-200/60 pb-2.5 last:border-b-0 last:pb-0 dark:border-stone-800/60">
      <div className="flex items-center justify-between gap-2">
        <span className="min-w-0 truncate text-xs font-medium text-stone-600 dark:text-stone-300">
          {label}
          {count > 0 && <span className="ml-1.5 font-normal tabular-nums text-stone-400 dark:text-stone-500">· {count}</span>}
        </span>
        {!editing && (
          <button type="button" aria-label={addLabel} title={addLabel} className={iconButton} onClick={onAdd}>
            <PlusIcon size={15} />
          </button>
        )}
      </div>
      {count === 0 && emptyLabel
        ? <p className="rounded-lg border border-dashed border-stone-200 px-3 py-3 text-center text-xs text-stone-400 dark:border-stone-700 dark:text-stone-500">{emptyLabel}</p>
        : children}
    </section>
  )
}

/**
 * One draggable slot in a region. In edit mode the whole chip is the drag
 * handle — pointer movement under 5px still reads as the click that toggles
 * the selection, so a second grip control would only cost width.
 */
function SortableItem({ id, editing, children }: { id: string; editing: boolean; children: ReactNode }) {
  const { listeners, setNodeRef, transform, transition, isDragging } = useSortable({ id, animateLayoutChanges: () => false })
  return (
    <div
      ref={setNodeRef}
      style={{ transform: CSS.Transform.toString(transform), transition }}
      className={`min-w-0 ${editing ? 'cursor-grab touch-none active:cursor-grabbing' : ''} ${isDragging ? 'relative z-10 opacity-60' : ''}`}
      {...(editing ? listeners : {})}
    >
      {children}
    </div>
  )
}

export default function ReadingThemesSettingsSection() {
  const _ = useTranslation()
  const library = useUiStore((state) => state.themeLibrary)
  const instanceThemeLibrary = useUiStore((state) => state.instanceThemeLibrary)
  const setLibrary = useUiStore((state) => state.setThemeLibrary)
  const setInstanceThemeLibrary = useUiStore((state) => state.setInstanceThemeLibrary)
  const scope = useAuthStore((state) => state.user?.id ?? 'device')
  const isOwner = useAuthStore((state) => state.user?.role === 'owner')

  const [editing, setEditing] = useState(false)
  const [selection, setSelection] = useState<Record<Group, string[]>>({ theme: [], palette: [], css: [], highlight: [] })
  const [themeEditor, setThemeEditor] = useState<{ theme: SavedReadingTheme; existing: boolean } | null>(null)
  const [cardEditor, setCardEditor] = useState<{ edit: ThemeCardEdit; onCreated?: (id: string) => void } | null>(null)
  const [pendingDelete, setPendingDelete] = useState<Array<{ group: Group; id: string; name: string }> | null>(null)
  const [pendingExport, setPendingExport] = useState<ThemePackageSelection | null>(null)
  const [importing, setImporting] = useState(false)
  const [exporting, setExporting] = useState(false)
  const input = useRef<HTMLInputElement>(null)
  const sensors = useSensors(useSensor(PointerSensor, { activationConstraint: { distance: 5 } }))
  const paletteAssetIds = useMemo(
    () => library.palettes.flatMap((item) => item.wallpaperAssetId ? [item.wallpaperAssetId] : []),
    [library.palettes],
  )
  const { urls: wallpapers, missing: missingWallpapers } = useThemeAssetUrls(scope, paletteAssetIds)

  const isInstanceItem = (kind: Group, id: string): boolean => {
    if (!instanceThemeLibrary) return false
    const list = kind === 'theme'
      ? instanceThemeLibrary.themes
      : kind === 'palette'
        ? instanceThemeLibrary.palettes
        : kind === 'css'
          ? instanceThemeLibrary.css
          : instanceThemeLibrary.highlights
    return list.some((item) => (item as { id?: unknown }).id === id)
  }

  const queryClient = useQueryClient()
  const { mutateAsync: publishInstanceItems } = useMutation({
    scope: { id: 'account-settings' },
    networkMode: 'always',
    retry: false,
    mutationFn: async ({ body, sessionRevision, original }: {
      body: Parameters<typeof publishInstanceThemeItemsApi>[0]
      sessionRevision: number
      original: ReadingThemeLibrary
    }) => {
      const userId = useAuthStore.getState().user?.id
      const active = () => userId && getAuthSessionRevision() === sessionRevision
      if (!active()) return false
      const cached = queryClient.getQueryData<{ data: SettingsRes }>(['settings'])
      const parse = (raw?: string | null) => raw == null ? INITIAL_THEME_LIBRARY : readThemeLibrary(raw)
      const base = cached ? parse(cached.data.customThemes) : original
      const conflict = () => new ApiError('READING_CONFIG_CONFLICT', 'Theme library changed during publication')
      for (let attempt = 0; ; attempt++) {
        if (!active()) return false
        const latest = (await fetchSettings()).data
        if (!active()) return false
        const remote = parse(latest.customThemes)
        if (!base || !remote || useUiStore.getState().personalThemeLibrary !== original) throw conflict()
        const personal = personalLibraryAfterPublish(base, original, remote, body.items)
        if (!personal) throw conflict()
        const customThemes = serializeThemeLibrary(personal)
        try {
          const instance = await publishInstanceThemeItemsApi({
            ...body, personalLibrary: { expectedCustomThemes: latest.customThemes ?? null, customThemes },
          })
          if (!active()) return false
          await Promise.all([
            queryClient.cancelQueries({ queryKey: ['settings'], exact: true }),
            queryClient.cancelQueries({ queryKey: INSTANCE_THEMES_KEY }),
          ])
          if (!active()) return false
          const current = useUiStore.getState().personalThemeLibrary
          const updated = current === original ? personal : personalLibraryAfterPublish(original, current, personal, [])
          setInstanceThemeLibrary(instance, personal)
          const data = { ...latest, customThemes }
          writeStoredSettings(data, userId)
          queryClient.setQueryData(['settings'], { data })
          queryClient.setQueryData(INSTANCE_THEMES_KEY, { data: instance })
          if (current !== original) useUiStore.getState().setThemeLibrary(updated ?? current)
          return true
        } catch (error) {
          if (error instanceof ApiError && error.code === 'READING_CONFIG_CONFLICT' && attempt < 2) continue
          throw error
        }
      }
    },
  })

  async function toggleInstanceBuiltIn(
    kind: InstanceThemeItemKind,
    itemId: string,
    next: boolean,
    sourceLibrary: ReadingThemeLibrary = library,
  ) {
    const sessionRevision = getAuthSessionRevision()
    try {
      if (!next) {
        const nextInstance = await removeInstanceThemeItemApi(kind, itemId)
        if (getAuthSessionRevision() !== sessionRevision) return false
        setInstanceThemeLibrary(nextInstance)
        return true
      }
      const original = useUiStore.getState().personalThemeLibrary
      const items: { kind: InstanceThemeItemKind; itemId: string; payload: Record<string, unknown> }[] = []
      const assetIds = new Set<string>()
      const addCard = (cardKind: Exclude<InstanceThemeItemKind, 'theme'>, id: string) => {
        if (cardKind === 'palette') {
          const card = sourceLibrary.palettes.find((item) => item.id === id)
          if (!card || BUILTIN_IDS.has(card.id)) return
          if (card.wallpaperAssetId) assetIds.add(card.wallpaperAssetId)
          items.push({ kind: 'palette', itemId: card.id, payload: card as unknown as Record<string, unknown> })
        } else if (cardKind === 'css') {
          const card = sourceLibrary.css.find((item) => item.id === id)
          if (!card) return
          for (const asset of card.assets) assetIds.add(asset.id)
          items.push({ kind: 'css', itemId: card.id, payload: card as unknown as Record<string, unknown> })
        } else {
          const card = sourceLibrary.highlights.find((item) => item.id === id)
          if (!card) return
          items.push({ kind: 'highlight', itemId: card.id, payload: card as unknown as Record<string, unknown> })
        }
      }
      if (kind === 'theme') {
        const theme = sourceLibrary.themes.find((item) => item.id === itemId)
        if (!theme || BUILTIN_IDS.has(theme.id)) return
        items.push({ kind: 'theme', itemId: theme.id, payload: theme as unknown as Record<string, unknown> })
        if (theme.cards.paletteId) addCard('palette', theme.cards.paletteId)
        if (theme.cards.cssId) addCard('css', theme.cards.cssId)
        for (const hid of theme.cards.highlightIds) addCard('highlight', hid)
      } else {
        addCard(kind, itemId)
      }
      if (!items.length) return
      if (assetIds.size > 0) {
        const assetStore = new ThemeAssetStore()
        const metas = await assetStore.list(scope).catch(() => [])
        await Promise.all(Array.from(assetIds).map(async (assetId) => {
          const blob = await assetStore.getBlob(scope, assetId).catch(() => null)
          if (!blob || getAuthSessionRevision() !== sessionRevision) return
          const meta = metas.find((item) => item.id === assetId)
          await uploadThemeAssetToServer({
            assetId,
            blob,
            fileName: meta?.fileName ?? `${assetId}.png`,
            width: meta?.width,
            height: meta?.height,
          })
        }))
      }
      if (getAuthSessionRevision() !== sessionRevision) return false
      return await publishInstanceItems({ body: { items, assetIds: Array.from(assetIds) }, sessionRevision, original })
    } catch (error) {
      if (getAuthSessionRevision() === sessionRevision) {
        notify.error(error instanceof ApiError && error.code === 'READING_CONFIG_CONFLICT'
          ? { key: 'reader.themePublishConflict' }
          : getUserErrorNotification(error, 'library.operationFailed'))
      }
      return false
    }
  }

  const selectable: Record<Group, string[]> = {
    theme: library.themes.filter((theme) => !BUILTIN_IDS.has(theme.id) && (isOwner || !isInstanceItem('theme', theme.id))).map((theme) => theme.id),
    palette: library.palettes.filter((palette) => !BUILTIN_IDS.has(palette.id) && (isOwner || !isInstanceItem('palette', palette.id))).map((palette) => palette.id),
    css: library.css.filter((card) => isOwner || !isInstanceItem('css', card.id)).map((card) => card.id),
    highlight: library.highlights.filter((rule) => isOwner || !isInstanceItem('highlight', rule.id)).map((rule) => rule.id),
  }
  const selectablePairs = GROUPS.flatMap((group) => selectable[group].map((id) => [group, id] as const))
  const selectedTotal = GROUPS.reduce((total, group) => total + selection[group].length, 0)
  const allSelected = selectablePairs.length > 0 && selectablePairs.every(([group, id]) => selection[group].includes(id))
  const isChecked = (group: Group, id: string) => editing && selection[group].includes(id)

  const toggleSelected = (group: Group, id: string) => {
    setSelection((current) => ({
      ...current,
      [group]: current[group].includes(id) ? current[group].filter((entry) => entry !== id) : [...current[group], id],
    }))
  }
  const clearSelection = () => setSelection({ theme: [], palette: [], css: [], highlight: [] })

  const selectionOf = (groups: Group[] = GROUPS): ThemePackageSelection => {
    const pick = <T extends { id: string }>(items: T[], group: Group) => items.filter((item) => selection[group].includes(item.id))
    return {
      themes: groups.includes('theme') ? pick(library.themes, 'theme') : [],
      palettes: groups.includes('palette') ? pick(library.palettes, 'palette') : [],
      css: groups.includes('css') ? pick(library.css, 'css') : [],
      highlights: groups.includes('highlight') ? pick(library.highlights, 'highlight') : [],
    }
  }
  const everything = (): ThemePackageSelection => ({
    themes: library.themes.filter((theme) => !BUILTIN_IDS.has(theme.id)),
    palettes: library.palettes.filter((palette) => !BUILTIN_IDS.has(palette.id)),
    css: library.css,
    highlights: library.highlights,
  })
  const countOf = (selection: ThemePackageSelection) =>
    selection.themes.length + selection.palettes.length + selection.css.length + selection.highlights.length
  const totalOf = (counts: ThemeBundleCounts) => counts.themes + counts.palettes + counts.css + counts.highlights

  const requestExportItems = (targets: ThemePackageSelection) => {
    const count = countOf(targets)
    if (!count || exporting) return
    setPendingExport(targets)
  }

  const executeExportItems = async (targets: ThemePackageSelection) => {
    const count = countOf(targets)
    if (!count || exporting) return
    setExporting(true)
    try {
      const { blob, missing } = await buildThemeLibraryPackage(targets, useUiStore.getState().themeLibrary, new ThemeAssetStore(), scope)
      if (!blob) {
        notify.error({ key: 'reader.themeExportMissing', params: { count: missing.length } })
        return
      }
      if (scope !== (useAuthStore.getState().user?.id ?? 'device')) return
      downloadBlob(themeLibraryPackageFileName(targets), blob)
      notify.success({ key: 'reader.themeExportDone', params: { count } })
    } catch {
      notify.error({ key: 'reader.themeExportFailed' })
    } finally {
      setExporting(false)
    }
  }

  const importFile = async (file?: File) => {
    if (!file || importing) return
    setImporting(true)
    try {
      const bundle = await importThemePackage(file, new ThemeAssetStore(), scope)
      if (scope !== (useAuthStore.getState().user?.id ?? 'device')) return
      const state = useUiStore.getState()
      const result = mergeThemeBundle(state.themeLibrary, bundle)
      state.setThemeLibrary(result.library)
      const added = totalOf(result.added)
      const merged = totalOf(result.merged)
      if (added > 0 && merged > 0) notify.success({ key: 'reader.themeImportMerged', params: { added, merged } })
      else if (added > 0) notify.success({ key: 'reader.themeImportDone', params: { count: added } })
      else notify.info({ key: 'reader.themeImportNothing' })
    } catch (error) {
      const category = error instanceof ThemePackageError ? error.category : undefined
      const reason = category === 'version' ? 'reader.themeImportBadVersion'
        : category === 'too-large' ? 'reader.themeImportTooLarge'
        : category === 'too-many-entries' ? 'reader.themeImportTooManyEntries'
        : category === 'asset-missing' || category === 'unresolved-reference' ? 'reader.themeImportMissingAsset'
        : category === 'asset-invalid' ? 'reader.themeImportBadAsset' : 'reader.themeImportInvalid'
      notify.error({ key: 'reader.themeImportFailed', params: { reason: _(reason) } })
    } finally {
      setImporting(false)
    }
  }

  const toggleEditing = () => {
    clearSelection()
    setEditing((current) => !current)
  }

  const saveCard = async (edit: ThemeCardEdit, nextScope?: 'user' | 'instance') => {
    if (!edit.card) return
    if (nextScope === 'user' && isInstanceItem(edit.kind, edit.card.id)) {
      const removed = await toggleInstanceBuiltIn(edit.kind, edit.card.id, false)
      if (!removed) return
    }
    const current = useUiStore.getState().themeLibrary
    let next: ReadingThemeLibrary
    if (edit.kind === 'palette') next = { ...current, palettes: upsertThemeCard(current.palettes, edit.card) }
    else if (edit.kind === 'css') next = { ...current, css: upsertThemeCard(current.css, edit.card) }
    else next = { ...current, highlights: upsertThemeCard(current.highlights, edit.card) }
    if (nextScope === 'instance') {
      const published = await toggleInstanceBuiltIn(edit.kind, edit.card.id, true, next)
      if (!published) return
    } else setLibrary(next)
    notify.success({ key: nextScope === 'instance' ? 'reader.themeItemPublished' : 'reader.themeItemSaved', params: { name: edit.card.name } })
    cardEditor?.onCreated?.(edit.card.id)
    setCardEditor(null)
  }

  const deleteCard = async (edit: ThemeCardEdit) => {
    const card = edit.card
    if (!card) return
    const shared = isOwner && isInstanceItem(edit.kind, card.id)
    if (shared) {
      const removed = await toggleInstanceBuiltIn(edit.kind, card.id, false)
      if (!removed) return
    }
    const before = getThemeLibrarySnapshot()
    const { library: next, affected } = removeThemeCard(before.library, edit.kind, card.id)
    setLibrary(next)
    if (shared) notify.success({ key: 'reader.themeInstanceItemDeleted', params: { name: card.name } })
    else publishThemeDeleteUndo(before, affected > 0
        ? { key: 'reader.themeCardDeletedAffected', params: { name: card.name, count: affected } }
        : { key: 'reader.themeCardDeleted', params: { name: card.name } },
    )
    setCardEditor(null)
  }

  const deleteTheme = async (theme: SavedReadingTheme) => {
    const shared = isOwner && isInstanceItem('theme', theme.id)
    if (shared) {
      const removed = await toggleInstanceBuiltIn('theme', theme.id, false)
      if (!removed) return
    }
    const state = useUiStore.getState()
    const before = getThemeLibrarySnapshot()
    const inUse = theme.id === state.readingThemeId || theme.id === state.lightReadingThemeId || theme.id === state.darkReadingThemeId
    state.deleteCustomTheme(theme.id)
    if (shared) notify.success({ key: 'reader.themeInstanceItemDeleted', params: { name: theme.name } })
    else publishThemeDeleteUndo(before, { key: inUse ? 'reader.themeDeletedInUse' : 'reader.themeDeleted', params: { name: theme.name } })
    setThemeEditor(null)
  }

  const requestDelete = () => {
    const items: Array<{ group: Group; id: string; name: string }> = []
    for (const group of GROUPS) {
      const source = group === 'theme' ? library.themes : group === 'palette' ? library.palettes : group === 'css' ? library.css : library.highlights
      for (const item of source) if (selection[group].includes(item.id)) items.push({ group, id: item.id, name: item.name })
    }
    if (items.length) setPendingDelete(items)
  }

  const confirmDelete = async () => {
    if (!pendingDelete) return
    const sessionRevision = getAuthSessionRevision()
    const shared = pendingDelete.filter((item) => isOwner && isInstanceItem(item.group, item.id))
    const personal = pendingDelete.filter((item) => !shared.includes(item))
    const deleted = new Set<(typeof pendingDelete)[number]>()
    try {
      for (const item of shared) {
        const nextInstance = await removeInstanceThemeItemApi(item.group, item.id)
        if (getAuthSessionRevision() !== sessionRevision) return
        setInstanceThemeLibrary(nextInstance)
        const state = useUiStore.getState()
        if (item.group === 'theme') state.deleteCustomTheme(item.id)
        else state.setThemeLibrary(removeThemeCard(state.themeLibrary, item.group, item.id).library)
        deleted.add(item)
      }
    } catch (error) {
      if (getAuthSessionRevision() !== sessionRevision) return
      setPendingDelete(pendingDelete.filter((item) => !deleted.has(item)))
      setSelection((current) => {
        const next = { ...current }
        for (const item of deleted) next[item.group] = next[item.group].filter((id) => id !== item.id)
        return next
      })
      const report = deleted.size > 0 ? notify.warning : notify.error
      report({
        key: 'toast.batchDeletionInterrupted',
        params: {
          count: deleted.size, remaining: pendingDelete.length - deleted.size - 1,
          reason: getUserErrorMessage(error, _, 'library.operationFailed'),
        },
      })
      return
    }
    const before = getThemeLibrarySnapshot()
    // Card deletes first: every theme that referenced one gets re-pointed, and
    // a theme delete afterwards works on the already-settled library.
    let next = before.library
    for (const item of personal) {
      if (item.group === 'theme') continue
      next = removeThemeCard(next, item.group, item.id).library
    }
    if (personal.length) {
      setLibrary(next)
      for (const item of personal) if (item.group === 'theme') useUiStore.getState().deleteCustomTheme(item.id)
      publishThemeDeleteUndo(before, { key: 'reader.themeBulkDeleted', params: { count: personal.length } })
    }
    if (shared.length) notify.success({ key: 'reader.themeInstanceItemsDeleted', params: { count: shared.length } })
    setPendingDelete(null)
    clearSelection()
  }

  const reorder = (group: Group, activeId: string, overId: string) => {
    const current = useUiStore.getState().themeLibrary
    const items = current[LIST_KEY[group]] as Array<{ id: string }>
    const from = items.findIndex((item) => item.id === activeId)
    const to = items.findIndex((item) => item.id === overId)
    if (from < 0 || to < 0) return
    const moved = arrayMove(items, from, to)
    setLibrary({ ...current, [LIST_KEY[group]]: moved } as ReadingThemeLibrary)
  }

  const onDragEnd = ({ active, over }: DragEndEvent) => {
    if (!editing || !over || active.id === over.id) return
    const [activeGroup, activeId] = String(active.id).split(':')
    const [overGroup, overId] = String(over.id).split(':')
    if (activeGroup !== overGroup || !activeGroup || !activeId || !overId) return
    reorder(activeGroup as Group, activeId, overId)
  }

  const saveTheme = async (theme: SavedReadingTheme, nextScope?: 'user' | 'instance') => {
    if (nextScope === 'user' && isInstanceItem('theme', theme.id)) {
      const removed = await toggleInstanceBuiltIn('theme', theme.id, false)
      if (!removed) return
    }
    const current = useUiStore.getState().themeLibrary
    const next = { ...current, themes: upsertThemeCard(current.themes, { ...theme, cards: normalizeThemeCards(current, theme.cards) }) }
    if (nextScope === 'instance') {
      const published = await toggleInstanceBuiltIn('theme', theme.id, true, next)
      if (!published) return
    } else setLibrary(next)
    notify.success({ key: nextScope === 'instance' ? 'reader.themeItemPublished' : 'reader.themeItemSaved', params: { name: theme.name } })
    setThemeEditor(null)
  }

  const groupAction = (group: Group) => {
    if (group === 'theme') setThemeEditor({ existing: false, theme: { id: localRecordId(), name: '', cards: { paletteId: library.palettes[0]?.id ?? 'paper', cssId: null, highlightIds: [] } } })
    else setCardEditor({ edit: { kind: group } })
  }

  const chips = (group: Group, items: Array<{ id: string; name: string }>, onEdit: (id: string) => void, options?: { selectable?: (id: string) => boolean }) => items.map((item) => {
    const selectableItem = options?.selectable ? options.selectable(item.id) : true
    return (
      <SortableItem key={item.id} id={`${group}:${item.id}`} editing={editing}>
        <SelectChip
          title={item.name}
          selected={isChecked(group, item.id) ? true : undefined}
          onClick={() => {
            if (!editing) { onEdit(item.id); return }
            if (selectableItem) toggleSelected(group, item.id)
          }}
        >
          {item.name}
        </SelectChip>
      </SortableItem>
    )
  })

  return (
    <>
      <SettingsCard
        icon={<PaletteIcon />}
        iconBgClass="bg-fuchsia-500/10 text-fuchsia-600 dark:bg-fuchsia-500/20 dark:text-fuchsia-400"
        title={
          <span className="flex items-baseline gap-1.5">
            <span>{_('reader.sectionTheme')}</span>
            {library.themes.length > 0 && (
              <span className="text-xs font-normal tabular-nums text-stone-400 dark:text-stone-500">· {library.themes.length}</span>
            )}
          </span>
        }
        action={
          <div className="flex shrink-0 items-center gap-1">
            {editing && (
              <RuleSelectionActions
                disabled={exporting || importing}
                exporting={exporting}
                selectedCount={selectedTotal}
                onExport={() => requestExportItems(selectionOf())}
                onDelete={requestDelete}
              />
            )}
            {!editing && (
              <>
                <button
                  type="button"
                  disabled={importing}
                  aria-busy={importing}
                  onClick={() => input.current?.click()}
                  className={iconButton}
                  aria-label={_('reader.themeImport')}
                  title={_('reader.themeImport')}
                >
                  {importing ? <Spinner size="xs" /> : <ImportIcon />}
                </button>
                <button
                  type="button"
                  disabled={exporting || importing || countOf(everything()) === 0}
                  aria-busy={exporting}
                  onClick={() => requestExportItems(everything())}
                  className={iconButton}
                  aria-label={_('reader.themeExportAll')}
                  title={_('reader.themeExportAll')}
                >
                  {exporting ? <Spinner size="xs" /> : <ExportIcon />}
                </button>
              </>
            )}
            <EditModeButton active={editing} disabled={exporting || importing} onClick={toggleEditing} />
          </div>
        }
        bodyClassName={editing ? undefined : 'pt-1.5'}
      >
        <input ref={input} type="file" accept=".zip,application/zip" hidden onChange={(event) => {
          const file = event.target.files?.[0]
          event.target.value = ''
          void importFile(file)
        }} />

        {editing && (
          <RuleSelectAllBar
            disabled={selectablePairs.length === 0}
            allSelected={allSelected}
            indeterminate={selectedTotal > 0 && !allSelected}
            selectedCount={selectedTotal}
            label={_('reader.themeSelectAll')}
            countLabel={_('reader.themeSelectedCount', { count: selectedTotal })}
            onToggleAll={(checked) => setSelection(checked
              ? { theme: selectable.theme, palette: selectable.palette, css: selectable.css, highlight: selectable.highlight }
              : { theme: [], palette: [], css: [], highlight: [] })}
          />
        )}

        <DndContext sensors={sensors} collisionDetection={closestCenter} onDragEnd={onDragEnd}>
          <div className={editing ? 'grid gap-2 pt-1.5' : 'grid gap-2'}>
            <Region
              label={_('reader.themeSavedLabel')}
              count={library.themes.length}
              addLabel={_('reader.newTheme')}
              onAdd={() => groupAction('theme')}
              editing={editing}
              emptyLabel={_('reader.readingThemesEmpty')}
            >
              <SortableContext items={library.themes.map((theme) => `theme:${theme.id}`)} strategy={rectSortingStrategy}>
                <div className="flex flex-wrap gap-1.5">
                  {chips('theme', library.themes, (id) => {
                    const theme = library.themes.find((item) => item.id === id)
                    if (theme) setThemeEditor({ theme, existing: true })
                  }, { selectable: (id) => !BUILTIN_IDS.has(id) })}
                </div>
              </SortableContext>
            </Region>

            <Region
              label={_('reader.themePaletteLabel')}
              count={library.palettes.length}
              addLabel={_('reader.themeNewPalette')}
              onAdd={() => groupAction('palette')}
              editing={editing}
            >
              <SortableContext items={library.palettes.map((palette) => `palette:${palette.id}`)} strategy={rectSortingStrategy}>
                <div className="grid grid-cols-2 gap-1.5">
                  {library.palettes.map((palette) => {
                    const selectableItem = !BUILTIN_IDS.has(palette.id)
                    return (
                      <SortableItem key={palette.id} id={`palette:${palette.id}`} editing={editing}>
                        <PaletteChip
                          name={palette.name}
                          colors={palette.colors}
                          hasWallpaper={Boolean(palette.wallpaperAssetId)}
                          wallpaperUrl={palette.wallpaperAssetId ? wallpapers[palette.wallpaperAssetId] : undefined}
                          wallpaperPending={Boolean(palette.wallpaperAssetId) && !wallpapers[palette.wallpaperAssetId!] && !missingWallpapers.includes(palette.wallpaperAssetId!)}
                          wallpaperLabel={_('reader.themeWallpaper')}
                          selected={isChecked('palette', palette.id) ? true : undefined}
                          onClick={() => {
                            if (!editing) { setCardEditor({ edit: { kind: 'palette', card: palette } }); return }
                            if (selectableItem) toggleSelected('palette', palette.id)
                          }}
                        />
                      </SortableItem>
                    )
                  })}
                </div>
              </SortableContext>
            </Region>

            <Region
              label={_('reader.themeCssLabel')}
              count={library.css.length}
              addLabel={_('reader.themeNewCss')}
              onAdd={() => groupAction('css')}
              editing={editing}
              emptyLabel={_('reader.themeCssEmpty')}
            >
              <SortableContext items={library.css.map((card) => `css:${card.id}`)} strategy={rectSortingStrategy}>
                <div className="flex flex-wrap gap-1.5">
                  {chips('css', library.css, (id) => {
                    const card = library.css.find((item) => item.id === id)
                    if (card) setCardEditor({ edit: { kind: 'css', card } })
                  })}
                </div>
              </SortableContext>
            </Region>

            <Region
              label={_('reader.themeHighlightRulesTitle')}
              count={library.highlights.length}
              addLabel={_('reader.themeNewHighlight')}
              onAdd={() => groupAction('highlight')}
              editing={editing}
              emptyLabel={_('reader.themeHighlightEmpty')}
            >
              <SortableContext items={library.highlights.map((rule) => `highlight:${rule.id}`)} strategy={rectSortingStrategy}>
                <div className="flex flex-wrap gap-1.5">
                  {chips('highlight', library.highlights, (id) => {
                    const card = library.highlights.find((item) => item.id === id)
                    if (card) setCardEditor({ edit: { kind: 'highlight', card } })
                  })}
                </div>
              </SortableContext>
            </Region>
          </div>
        </DndContext>
      </SettingsCard>

      {pendingDelete && (
        <ConfirmDialog
          title={_('settings.confirmDeleteTitle')}
          message={<>
            <p>{_('reader.themeBulkDeleteConfirm', { count: pendingDelete.length })}</p>
            <ul className="mt-2 max-h-40 list-disc overflow-y-auto break-words pl-4">
              {pendingDelete.map((item) => <li key={`${item.group}:${item.id}`}>{item.name}</li>)}
            </ul>
          </>}
          confirmLabel={_('settings.confirmDeleteAction')}
          onConfirm={confirmDelete}
          onClose={() => setPendingDelete(null)}
        />
      )}

      {pendingExport && (
        <ExportConfirmDialog
          items={[
            ...pendingExport.themes.map((t) => t.name),
            ...pendingExport.palettes.map((p) => p.name),
            ...pendingExport.css.map((c) => c.name),
            ...pendingExport.highlights.map((h) => h.name),
          ]}
          zipHint
          confirmDisabled={exporting}
          onConfirm={async () => {
            await executeExportItems(pendingExport)
            setPendingExport(null)
          }}
          onClose={() => { if (!exporting) setPendingExport(null) }}
        />
      )}

      {themeEditor && (
        <ThemeCombinationDialog
          key={themeEditor.theme.id}
          initial={themeEditor.theme}
          existing={themeEditor.existing}
          library={library}
          variant="default"
          scope={isInstanceItem('theme', themeEditor.theme.id) ? 'instance' : 'user'}
          canChangeScope={isOwner && !BUILTIN_IDS.has(themeEditor.theme.id)}
          readOnly={isInstanceItem('theme', themeEditor.theme.id) && !isOwner}
          onClose={() => setThemeEditor(null)}
          onSave={saveTheme}
          onCreateCard={(kind, onCreated) => setCardEditor({ edit: { kind }, onCreated })}
          onEditCard={(edit) => setCardEditor({ edit })}
          onCopyCard={(kind, card) => { if (card) void copyReadingThemeItem(kind, card.id, scope) }}
          onCopy={themeEditor.existing ? (draft) => {
            void copyReadingThemeItem('theme', draft.id, scope).then((copied) => {
              if (copied && !isOwner && isInstanceItem('theme', draft.id)) {
                setThemeEditor((current) => current?.theme.id === draft.id ? null : current)
              }
            })
          } : undefined}
          onDelete={themeEditor.existing ? () => deleteTheme(themeEditor.theme) : undefined}
          onExport={themeEditor.existing ? () => requestExportItems({ themes: [themeEditor.theme], palettes: [], css: [], highlights: [] }) : undefined}
        />
      )}

      {cardEditor && (
        <ThemeEditorDialog
          key={`${cardEditor.edit.kind}:${cardEditor.edit.card?.id ?? 'new'}`}
          editor={cardEditor.edit}
          variant="default"
          resourceScope={cardEditor.edit.card && isInstanceItem(cardEditor.edit.kind, cardEditor.edit.card.id) ? 'instance' : 'user'}
          canChangeScope={isOwner && (!cardEditor.edit.card || !BUILTIN_IDS.has(cardEditor.edit.card.id))}
          readOnly={cardEditor.edit.card ? isInstanceItem(cardEditor.edit.kind, cardEditor.edit.card.id) && !isOwner : false}
          onCopy={cardEditor.edit.card ? (edit) => {
            if (!edit.card) return
            const id = edit.card.id
            void copyReadingThemeItem(edit.kind, id, scope).then((copied) => {
              if (copied && !isOwner && isInstanceItem(edit.kind, id)) {
                setCardEditor((current) => current?.edit.card?.id === id ? null : current)
              }
            })
          } : undefined}
          onClose={() => setCardEditor(null)}
          onSave={saveCard}
          onDelete={cardEditor.edit.card ? () => deleteCard(cardEditor!.edit) : undefined}
        />
      )}
    </>
  )
}

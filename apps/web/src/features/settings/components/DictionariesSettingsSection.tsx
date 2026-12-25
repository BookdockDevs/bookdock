import { useEffect, useRef, useState } from 'react'
import { DndContext, KeyboardSensor, PointerSensor, closestCenter, useSensor, useSensors } from '@dnd-kit/core'
import { SortableContext, arrayMove, sortableKeyboardCoordinates, verticalListSortingStrategy } from '@dnd-kit/sortable'

import {
  DICTIONARY_MAX_FILES,
  DICTIONARY_MAX_UPLOAD_BYTES,
  dictionaryRuleImportSchema,
  type DictionaryItem,
} from '@bookdock/shared'

import { exportDictionariesZip, triggerDictionaryExport, useDictionaryMutation } from '@/api/hooks/useDictionaries'
import { useDictionaryAction, useDictionaryLibrary, useRuleMutation } from '@/api/hooks/useDictionaryLibrary'
import { Button } from '@/components/ui/Button'
import ConfirmDialog from '@/components/ui/ConfirmDialog'
import QueryErrorState from '@/components/ui/QueryErrorState'
import SettingsEmptyState from '@/components/ui/SettingsEmptyState'
import SmartMenu, { menuItemClass } from '@/components/ui/SmartMenu'
import Spinner from '@/components/ui/Spinner'
import { clearServerProxyPreference, exportRuleFiles, isServerProxyEnabled, setServerProxyEnabled } from '@/features/dictionaries/library'
import { isNonCorsDictionaryDomain } from '@/features/dictionaries/lookup'
import { DictionaryIcon } from '@/features/reader/components/annotation-icons'
import { useMenuAnchor } from '@/hooks/useMenuAnchor'
import { useTranslation } from '@/hooks/useTranslation'
import { downloadBlob, timestampSuffix } from '@/lib/download'
import { getUserErrorMessage, getUserErrorNotification } from '@/lib/error-message'
import { notify } from '@/lib/notifications'
import { getAuthSessionRevision, useAuthStore } from '@/stores/auth.store'

import DictionaryEditor, { type DictionaryEditorSavePayload } from './DictionaryEditor'
import DictionaryRow from './DictionaryRow'
import EditModeButton from './EditModeButton'
import ExportConfirmDialog from './ExportConfirmDialog'
import ResourceUploadProgress from './ResourceUploadProgress'
import RuleSelectAllBar from './RuleSelectAllBar'
import RuleSelectionActions from './RuleSelectionActions'
import SettingsCard from './SettingsCard'
import { ExportIcon, ImportIcon, PlusIcon } from './row-icons'

interface DictionariesSettingsSectionProps {
  /** False hides MDX upload while the instance keeps member resource uploads off. */
  canImportDictionaries?: boolean
}

function SpinnerIcon() {
  return (
    <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" aria-hidden="true" className="animate-spin">
      <path d="M12 3a9 9 0 1 0 9 9" />
    </svg>
  )
}

function RestoreIcon() {
  return (
    <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="m9 14-5-5 5-5" />
      <path d="M4 9h10.5A5.5 5.5 0 1 1 9 19H8" />
    </svg>
  )
}

function isExportable(item: DictionaryItem, hasPrivateRule: boolean) {
  if (item.kind === 'online' || item.kind === 'external') return item.mine && hasPrivateRule
  return true
}

export default function DictionariesSettingsSection({ canImportDictionaries = true }: DictionariesSettingsSectionProps) {
  const _ = useTranslation()
  const user = useAuthStore((state) => state.user)
  const isOwner = user?.role === 'owner'
  const query = useDictionaryLibrary()
  const library = query.data
  const readOnly = library?.source === 'snapshot'
  const ruleMutation = useRuleMutation(library)
  const toggleMutation = useRuleMutation(library)
  const action = useDictionaryAction(library)
  const mdxMutation = useDictionaryMutation()

  const mdxInput = useRef<HTMLInputElement>(null)
  const jsonInput = useRef<HTMLInputElement>(null)
  const addMenu = useMenuAnchor()

  const [deleting, setDeleting] = useState<DictionaryItem | null>(null)
  const [bulkDeleting, setBulkDeleting] = useState<DictionaryItem[] | null>(null)
  const [pendingExport, setPendingExport] = useState<DictionaryItem[] | null>(null)
  const [editorState, setEditorState] = useState<{ open: boolean; item: DictionaryItem | null }>({ open: false, item: null })
  const [editRequested, setEditing] = useState(false)
  const editing = editRequested && !readOnly
  const [selectedIds, setSelectedIds] = useState<string[]>([])
  const [pendingToggleIds, setPendingToggleIds] = useState<string[]>([])
  const [exporting, setExporting] = useState(false)
  const [uploadState, setUploadState] = useState<{
    fileName: string
    progress: number
    phase: 'uploading' | 'processing'
  } | null>(null)
  const [stateAccountId, setStateAccountId] = useState(user?.id ?? null)
  const ownsState = stateAccountId === (user?.id ?? null)

  useEffect(() => {
    if (stateAccountId === (user?.id ?? null)) return
    setDeleting(null)
    setBulkDeleting(null)
    setPendingExport(null)
    setEditorState({ open: false, item: null })
    setEditing(false)
    setSelectedIds([])
    setPendingToggleIds([])
    setUploadState(null)
    addMenu.close()
    setStateAccountId(user?.id ?? null)
  }, [stateAccountId, user?.id, addMenu])

  const sensors = useSensors(
    useSensor(PointerSensor, { activationConstraint: { distance: 5 } }),
    useSensor(KeyboardSensor, { coordinateGetter: sortableKeyboardCoordinates }),
  )

  const items = ownsState ? (library?.items ?? []) : []
  const rulesMap = library?.rules ?? {}
  const restoreAvailable = Boolean(library?.restoreAvailable)
  const canUploadMdx = library?.source === 'account' && canImportDictionaries
  const busy = ruleMutation.isPending || mdxMutation.isPending || exporting
  const listReady = Boolean(library) || (!query.isError && !query.isPending)
  const exportableAll = items.filter((item) => isExportable(item, Boolean(rulesMap[item.id])))
  const selectedItems = items.filter((item) => selectedIds.includes(item.id))
  const selectedExportableItems = selectedItems.filter((item) => isExportable(item, Boolean(rulesMap[item.id])))
  const selectedDeletableItems = selectedItems.filter((item) => item.mine || isOwner)
  const failed = (error: unknown) => {
    if ((useAuthStore.getState().user?.id ?? null) === (user?.id ?? null)) {
      notify.error(getUserErrorNotification(error, 'library.operationFailed'))
    }
  }
  const isImporting = (mdxMutation.isPending && mdxMutation.variables?.kind === 'import') || Boolean(uploadState)

  function requestExportDictionaryIds(ids: string[]) {
    const targets = ids
      .map((id) => items.find((item) => item.id === id))
      .filter((item): item is DictionaryItem => item !== undefined && isExportable(item, Boolean(rulesMap[item.id])))
    if (!targets.length || exporting) return
    setPendingExport(targets)
  }

  async function executeExportDictionaries(targets: DictionaryItem[]) {
    if (!targets.length || exporting || !library) return
    setExporting(true)
    try {
      const hasMdx = targets.some((item) => item.kind !== 'online' && item.kind !== 'external')
      if (!hasMdx) {
        const files = exportRuleFiles(library, targets.map((item) => item.id))
        const payload = files.length === 1 ? files[0]! : files
        const baseName = targets.length === 1
          ? targets[0]!.name.replace(/[\r\n/\\:*?"<>|]/g, '_').trim() || 'dictionary-rule'
          : `bookdock-dictionary-rules-${timestampSuffix()}`
        downloadBlob(
          `${baseName}.json`,
          new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json;charset=utf-8' }),
        )
      } else if (targets.length === 1) {
        const target = targets[0]!
        triggerDictionaryExport(target.id, target.name, target.fileNames)
      } else {
        await exportDictionariesZip(targets.map((item) => item.id))
      }
    } catch (error) {
      failed(error)
    } finally {
      setExporting(false)
    }
  }

  async function handleJsonImport(file: File) {
    if (!ownsState || readOnly || busy) return
    if (file.size > 512 * 1024) {
      notify.error({ key: 'dictionary.invalidRuleFile' })
      return
    }
    try {
      const raw = JSON.parse(await file.text())
      const parsed = dictionaryRuleImportSchema.safeParse(raw)
      if (!parsed.success) {
        notify.error({ key: 'dictionary.invalidRuleFile' })
        return
      }
      const files = Array.isArray(parsed.data) ? parsed.data : [parsed.data]
      await ruleMutation.mutateAsync({ kind: 'import', files })
      notify.success({ key: 'dictionary.rulesImported', params: { count: files.length } })
    } catch (error) {
      if (error instanceof SyntaxError) notify.error({ key: 'dictionary.invalidRuleFile' })
      else failed(error)
    }
  }

  function handleMdxFiles(files: File[]) {
    if (!user || !ownsState || !canUploadMdx || !files.length || mdxMutation.isPending) return
    const size = files.reduce((sum, file) => sum + file.size, 0)
    if (
      files.filter((file) => /\.mdx$/i.test(file.name)).length !== 1 ||
      files.length > DICTIONARY_MAX_FILES ||
      files.some((file) => !/\.(mdx|mdd|css)$/i.test(file.name)) ||
      size > DICTIONARY_MAX_UPLOAD_BYTES
    ) {
      notify.error({ key: 'dictionary.invalidFiles' })
      return
    }
    const mainMdx = files.find((file) => /\.mdx$/i.test(file.name))
    setUploadState({ fileName: mainMdx?.name ?? files[0]!.name, progress: 0, phase: 'uploading' })
    mdxMutation.mutate(
      {
        kind: 'import',
        files,
        onProgress: (percent) => {
          if (useAuthStore.getState().user?.id !== user.id) return
          setUploadState((prev) =>
            prev
              ? { ...prev, progress: percent, phase: percent >= 100 ? 'processing' : 'uploading' }
              : null,
          )
        },
      },
      {
        onSuccess: () => {
          if (useAuthStore.getState().user?.id !== user.id) return
          setUploadState(null)
          notify.success({ key: 'dictionary.imported' })
        },
        onError: (error) => {
          if (useAuthStore.getState().user?.id !== user.id) return
          setUploadState(null)
          failed(error)
        },
      },
    )
  }

  function handleToggle(item: DictionaryItem, enabled: boolean) {
    if (readOnly || busy || pendingToggleIds.includes(item.id)) return
    const patch = item.kind === 'online' ? { enabled, revision: item.revision } : { enabled }
    setPendingToggleIds((prev) => (prev.includes(item.id) ? prev : [...prev, item.id]))
    toggleMutation.mutate(
      { kind: 'update', id: item.id, patch },
      {
        onError: failed,
        onSettled: () => setPendingToggleIds((prev) => prev.filter((id) => id !== item.id)),
      },
    )
  }

  function handleRestore() {
    if (readOnly || busy) return
    ruleMutation.mutate(
      { kind: 'restore' },
      {
        onSuccess: () => notify.success({ key: 'dictionary.presetsRestored' }),
        onError: failed,
      },
    )
  }

  async function handleEditorSave(payload: DictionaryEditorSavePayload) {
    const expectedAccountId = user?.id ?? null
    try {
      if (editorState.item === null) {
        if (!payload.rule) return
        const createdIds = await ruleMutation.mutateAsync({
          kind: 'import',
          files: [{ version: 1, name: payload.name, rule: payload.rule }],
          scope: payload.scope,
        })
        const createdId = createdIds?.[0]
        if (payload.throughServer !== undefined && createdId) {
          setServerProxyEnabled(expectedAccountId, createdId, payload.throughServer)
        }
      } else {
        const target = editorState.item
        const needsPatch =
          payload.name !== target.name ||
          (payload.scope !== undefined && payload.scope !== target.scope) ||
          Boolean(payload.rule)
        if (needsPatch) {
          await ruleMutation.mutateAsync({
            kind: 'update',
            id: target.id,
            patch: {
              name: payload.name,
              ...(payload.scope ? { scope: payload.scope } : {}),
              ...(payload.rule ? { rule: payload.rule, revision: payload.revision } : {}),
            },
          })
        }
        if (payload.throughServer !== undefined) {
          setServerProxyEnabled(expectedAccountId, target.id, payload.throughServer)
        }
      }
      if ((useAuthStore.getState().user?.id ?? null) !== expectedAccountId) return
      setEditorState({ open: false, item: null })
      notify.success({ key: 'dictionary.saved' })
    } catch (error) {
      failed(error)
    }
  }

  const editingDetail = editorState.item ? rulesMap[editorState.item.id] : undefined

  return (
    <>
      <SettingsCard
        id="dictionary-settings"
        icon={<DictionaryIcon className="h-5 w-5" />}
        iconBgClass="bg-indigo-500/10 text-indigo-600 dark:bg-indigo-500/20 dark:text-indigo-400"
        title={
          <span className="flex items-baseline gap-1.5">
            <span>{_('dictionary.title')}</span>
            {items.length > 0 && (
              <span className="text-xs font-normal tabular-nums text-stone-400 dark:text-stone-500">
                · {items.length}
              </span>
            )}
          </span>
        }
        action={
          <div className="flex shrink-0 items-center gap-1">
            {editing && items.length > 0 && (
              <RuleSelectionActions
                disabled={busy}
                exporting={exporting}
                deleteDisabled={selectedDeletableItems.length === 0}
                selectedCount={selectedIds.length}
                onExport={() => requestExportDictionaryIds(selectedExportableItems.map((item) => item.id))}
                onDelete={() => setBulkDeleting(selectedDeletableItems)}
              />
            )}
            {editing && restoreAvailable && (
              <button
                type="button"
                disabled={busy || !listReady}
                onClick={handleRestore}
                aria-label={_('dictionary.restorePresets')}
                title={_('dictionary.restorePresets')}
                className="flex h-8 w-8 items-center justify-center rounded-lg text-stone-400 transition-colors hover:bg-stone-100 hover:text-stone-700 disabled:cursor-not-allowed disabled:opacity-40 dark:hover:bg-stone-800 dark:hover:text-stone-200"
              >
                <RestoreIcon />
              </button>
            )}
            {!editing && (
              <>
                <input
                  ref={jsonInput}
                  type="file"
                  accept=".json,application/json"
                  className="hidden"
                  disabled={readOnly || busy}
                  onChange={(event) => {
                    const file = event.target.files?.[0]
                    event.target.value = ''
                    if (file) void handleJsonImport(file)
                  }}
                />
                <button
                  type="button"
                  disabled={readOnly || busy || !listReady}
                  onClick={() => jsonInput.current?.click()}
                  aria-label={_('dictionary.importRules')}
                  title={_('dictionary.importRules')}
                  className="flex h-8 w-8 items-center justify-center rounded-lg text-stone-400 transition-colors hover:bg-stone-100 hover:text-stone-700 disabled:cursor-not-allowed disabled:opacity-40 dark:hover:bg-stone-800 dark:hover:text-stone-200"
                >
                  <ImportIcon />
                </button>
                <button
                  type="button"
                  disabled={(!readOnly && busy) || !listReady || exportableAll.length === 0}
                  aria-busy={exporting}
                  onClick={() => requestExportDictionaryIds(exportableAll.map((item) => item.id))}
                  aria-label={_('dictionary.exportAll')}
                  title={_('dictionary.exportAll')}
                  className="flex h-8 w-8 items-center justify-center rounded-lg text-stone-400 transition-colors hover:bg-stone-100 hover:text-stone-700 disabled:cursor-not-allowed disabled:opacity-40 dark:hover:bg-stone-800 dark:hover:text-stone-200"
                >
                  {exporting ? <Spinner size="xs" /> : <ExportIcon />}
                </button>
              </>
            )}
            {(items.length > 0 || restoreAvailable) && !readOnly && (
              <EditModeButton
                active={editing}
                disabled={busy || !listReady}
                onClick={() => {
                  setEditing((value) => {
                    if (value) setSelectedIds([])
                    return !value
                  })
                }}
              />
            )}
            {!editing && !readOnly && (
              <>
                {canUploadMdx && (
                  <input
                    ref={mdxInput}
                    type="file"
                    multiple
                    accept=".mdx,.mdd,.css"
                    className="hidden"
                    disabled={mdxMutation.isPending}
                    onChange={(event) => {
                      const files = Array.from(event.target.files ?? [])
                      event.target.value = ''
                      handleMdxFiles(files)
                    }}
                  />
                )}
                <button
                  ref={addMenu.btnRef}
                  type="button"
                  disabled={!ownsState || busy || !listReady}
                  onClick={(event) => {
                    if (!canUploadMdx) {
                      setEditorState({ open: true, item: null })
                      return
                    }
                    addMenu.toggleFromButton(event, 'below')
                  }}
                  aria-haspopup={canUploadMdx ? 'menu' : undefined}
                  aria-expanded={canUploadMdx ? addMenu.open : undefined}
                  aria-label={_(isImporting ? 'dictionary.importing' : 'dictionary.add')}
                  title={_(isImporting ? 'dictionary.importing' : 'dictionary.add')}
                  className={`flex h-8 w-8 items-center justify-center rounded-lg text-stone-400 transition-colors hover:bg-stone-100 hover:text-stone-700 disabled:cursor-not-allowed disabled:opacity-40 dark:hover:bg-stone-800 dark:hover:text-stone-200 ${addMenu.open ? 'bg-stone-100 text-stone-800 dark:bg-stone-800 dark:text-stone-200' : ''}`}
                >
                  {isImporting ? <SpinnerIcon /> : <PlusIcon />}
                </button>
                {canUploadMdx && addMenu.open && (
                  <SmartMenu
                    triggerRef={addMenu.btnRef}
                    innerRef={addMenu.menuRef}
                    anchor={addMenu.anchor}
                    size={{ width: 'auto', height: 80 }}
                    minWidth={180}
                    onClose={addMenu.close}
                  >
                    <div className="flex flex-col gap-0.5">
                      <button
                        type="button"
                        role="menuitem"
                        onClick={() => {
                          addMenu.close()
                          mdxInput.current?.click()
                        }}
                        className={menuItemClass}
                      >
                        {_('dictionary.uploadMdx')}
                      </button>
                      <button
                        type="button"
                        role="menuitem"
                        onClick={() => {
                          addMenu.close()
                          setEditorState({ open: true, item: null })
                        }}
                        className={menuItemClass}
                      >
                        {_('dictionary.newRule')}
                      </button>
                    </div>
                  </SmartMenu>
                )}
              </>
            )}
          </div>
        }
        bodyClassName={editing && items.length > 0 ? undefined : 'pt-3'}
      >
        {readOnly && (
          <p role="status" className="mb-3 rounded-xl bg-stone-100/80 px-3 py-2 text-xs text-stone-500 dark:bg-stone-800/80 dark:text-stone-400">
            {_('settings.rulesOffline')}
          </p>
        )}
        {uploadState && (
          <ResourceUploadProgress fileName={uploadState.fileName} progress={uploadState.progress} phase={uploadState.phase} />
        )}
        {query.isError && !library ? (
          <QueryErrorState isRetrying={query.isFetching} onRetry={query.refetch} />
        ) : query.isPending && !library ? (
          <div className="space-y-3 py-1">
            {[1, 2, 3].map((i) => (
              <div key={i} className="flex animate-pulse items-center justify-between py-2.5">
                <div className="space-y-1.5">
                  <div className="h-4 w-32 rounded bg-stone-200/80 dark:bg-stone-800" />
                  <div className="h-3 w-48 rounded bg-stone-100 dark:bg-stone-800/60" />
                </div>
                <div className="h-5 w-9 rounded-full bg-stone-200/80 dark:bg-stone-800" />
              </div>
            ))}
          </div>
        ) : !items.length ? (
          <SettingsEmptyState>
            <div className="flex flex-col items-center gap-3">
              <span>{_('dictionary.empty')}</span>
              {restoreAvailable && !readOnly && (
                <Button type="button" variant="secondary" size="sm" disabled={busy} onClick={handleRestore}>
                  {_('dictionary.restorePresets')}
                </Button>
              )}
            </div>
          </SettingsEmptyState>
        ) : (
          <>
            {editing && items.length > 0 && (
              <div className="mb-2">
                <RuleSelectAllBar
                  disabled={busy}
                  allSelected={selectedIds.length === items.length}
                  indeterminate={selectedIds.length > 0 && selectedIds.length < items.length}
                  selectedCount={selectedIds.length}
                  onToggleAll={(checked) => setSelectedIds(checked ? items.map((item) => item.id) : [])}
                />
              </div>
            )}
            <DndContext
              sensors={sensors}
              collisionDetection={closestCenter}
              onDragEnd={({ active, over }) => {
                if (!over || active.id === over.id || busy || readOnly) return
                const from = items.findIndex((item) => item.id === active.id)
                const to = items.findIndex((item) => item.id === over.id)
                if (from >= 0 && to >= 0) {
                  ruleMutation.mutate(
                    { kind: 'order', ids: arrayMove(items, from, to).map((item) => item.id) },
                    { onError: failed },
                  )
                }
              }}
            >
              <SortableContext items={items.map((item) => item.id)} strategy={verticalListSortingStrategy}>
                <ul className="space-y-2">
                  {items.map((item) => (
                    <DictionaryRow
                      key={item.id}
                      item={item}
                      isOwner={isOwner}
                      editing={editing}
                      disabled={busy || readOnly}
                      toggling={pendingToggleIds.includes(item.id)}
                      selected={selectedIds.includes(item.id)}
                      onSelectChange={(checked) => {
                        setSelectedIds((prev) => checked ? (prev.includes(item.id) ? prev : [...prev, item.id]) : prev.filter((id) => id !== item.id))
                      }}
                      onToggle={(enabled) => handleToggle(item, enabled)}
                      onEdit={() => setEditorState({ open: true, item })}
                      onDelete={() => setDeleting(item)}
                    />
                  ))}
                </ul>
              </SortableContext>
            </DndContext>
          </>
        )}
      </SettingsCard>

      {ownsState && editorState.open && !readOnly && (
        <DictionaryEditor
          item={editorState.item}
          detail={editingDetail}
          accountId={library?.account ?? null}
          initialThroughServer={
            editorState.item
              ? isServerProxyEnabled(
                library?.account ?? null,
                editorState.item.id,
                editorState.item.kind === 'online' && isNonCorsDictionaryDomain(editorState.item.domain),
              )
              : false
          }
          canUseServerPreview={library?.source === 'account'}
          canEditScope={isOwner && library?.source === 'account'}
          saving={ruleMutation.isPending}
          onClose={() => setEditorState({ open: false, item: null })}
          onSave={handleEditorSave}
          onPreview={(rule, word, throughServer, signal) =>
            action.mutateAsync({ kind: 'preview', rule, word, throughServer, signal }) as Promise<import('@bookdock/shared').DictionaryRulePreview>
          }
        />
      )}

      {ownsState && deleting && !readOnly && (
        <ConfirmDialog
          title={_('settings.confirmDeleteTitle')}
          message={_('dictionary.deleteConfirm', { name: deleting.name })}
          confirmLabel={_('settings.confirmDeleteAction')}
          confirmVariant="danger"
          confirmDisabled={ruleMutation.isPending}
          onClose={() => { if (!ruleMutation.isPending) setDeleting(null) }}
          onConfirm={async () => {
            try {
              await ruleMutation.mutateAsync({ kind: 'delete', id: deleting.id })
              clearServerProxyPreference(library?.account ?? null, deleting.id)
              setDeleting(null)
              notify.success({ key: 'dictionary.deleted' })
            } catch (error) {
              failed(error)
            }
          }}
        />
      )}

      {ownsState && bulkDeleting && !readOnly && (
        <ConfirmDialog
          title={_('settings.confirmDeleteTitle')}
          message={<>
            <p>{_('dictionary.bulkDeleteConfirm', { count: bulkDeleting.length })}</p>
            <ul className="mt-2 max-h-40 list-disc overflow-y-auto break-words pl-4">
              {bulkDeleting.map((item) => <li key={item.id}>{item.name}</li>)}
            </ul>
          </>}
          confirmLabel={_('settings.confirmDeleteAction')}
          confirmVariant="danger"
          confirmDisabled={ruleMutation.isPending}
          onClose={() => { if (!ruleMutation.isPending) setBulkDeleting(null) }}
          onConfirm={async () => {
            const sessionRevision = getAuthSessionRevision()
            const deleted = new Set<string>()
            try {
              for (const item of bulkDeleting) {
                await ruleMutation.mutateAsync({ kind: 'delete', id: item.id })
                clearServerProxyPreference(library?.account ?? null, item.id)
                if (getAuthSessionRevision() !== sessionRevision) return
                deleted.add(item.id)
              }
            } catch (error) {
              if (getAuthSessionRevision() !== sessionRevision) return
              const report = deleted.size > 0 ? notify.warning : notify.error
              report({
                key: 'toast.batchDeletionInterrupted',
                params: {
                  count: deleted.size, remaining: bulkDeleting.length - deleted.size - 1,
                  reason: getUserErrorMessage(error, _, 'library.operationFailed'),
                },
              })
            }
            setSelectedIds((prev) => prev.filter((id) => !deleted.has(id)))
            const remaining = bulkDeleting.filter((item) => !deleted.has(item.id))
            setBulkDeleting(remaining.length ? remaining : null)
            if (!remaining.length) notify.success({ key: 'toast.batchItemsDeleted', params: { count: deleted.size } })
          }}
        />
      )}

      {ownsState && pendingExport && (
        <ExportConfirmDialog
          items={pendingExport.map((item) => item.name)}
          estimatedBytes={pendingExport.reduce((sum, item) => sum + item.size, 0)}
          zipHint={
            pendingExport.some((item) => item.kind !== 'online' && item.kind !== 'external') &&
            (pendingExport.length > 1 || pendingExport[0]!.fileNames.length > 1)
          }
          confirmDisabled={exporting}
          onConfirm={async () => {
            await executeExportDictionaries(pendingExport)
            setPendingExport(null)
          }}
          onClose={() => { if (!exporting) setPendingExport(null) }}
        />
      )}
    </>
  )
}

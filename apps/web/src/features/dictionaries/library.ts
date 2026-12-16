import {
  dictionaryOrderSchema,
  dictionaryRuleImportSchema,
  dictionaryRulePresets,
  dictionaryUpdateSchema,
  type DictionaryItem,
  type DictionaryLibrary,
  type DictionaryRuleDetail,
  type DictionaryRuleFile,
  type DictionaryScope,
  type DictionaryUpdateReq,
} from '@bookdock/shared'

import { ApiError } from '@/api/client'
import { localRecordId } from '@/features/local-library/id'

export type RuleCommand =
  | { kind: 'import'; files: DictionaryRuleFile[]; scope?: DictionaryScope }
  | { kind: 'update'; id: string; patch: DictionaryUpdateReq }
  | { kind: 'delete'; id: string }
  | { kind: 'order'; ids: string[] }
  | { kind: 'restore' }

interface StoredDeviceLibrary extends DictionaryLibrary {
  presetsSeeded?: boolean
}

function emptyLibrary(): StoredDeviceLibrary {
  return { items: [], rules: {}, lastUsedId: null }
}

function hasMissingPresets(items: DictionaryItem[]): boolean {
  const present = new Set(items.flatMap((item) => ('presetId' in item && item.presetId ? [item.presetId] : [])))
  return dictionaryRulePresets.some((preset) => !present.has(preset.id))
}

function toPublicLibrary(library: StoredDeviceLibrary): DictionaryLibrary {
  return {
    items: library.items,
    rules: library.rules,
    lastUsedId: library.lastUsedId,
    restoreAvailable: hasMissingPresets(library.items),
  }
}

// One read/write transaction per change prevents concurrent tabs losing each other's imports.
async function transaction<T>(key: string, write: boolean, operation: (value: StoredDeviceLibrary | undefined, store: IDBObjectStore) => T) {
  const db = await new Promise<IDBDatabase>((resolve, reject) => {
    const open = indexedDB.open('bookdock-dictionaries', 1)
    open.onupgradeneeded = () => open.result.createObjectStore('libraries')
    open.onerror = () => reject(open.error)
    open.onsuccess = () => resolve(open.result)
  })
  try {
    return await new Promise<T>((resolve, reject) => {
      const tx = db.transaction('libraries', write ? 'readwrite' : 'readonly')
      const store = tx.objectStore('libraries')
      const request = store.get(key)
      let result: T
      tx.oncomplete = () => resolve(result)
      tx.onabort = () => reject(tx.error ?? new Error('Dictionary transaction aborted'))
      request.onsuccess = () => {
        try { result = operation(request.result, store) }
        catch (error) { tx.abort(); reject(error) }
      }
    })
  } finally { db.close() }
}

function summary(id: string, detail: DictionaryRuleDetail, createdAt: number, enabled: boolean, presetId?: string): DictionaryItem {
  const { name, rule, revision } = detail
  const base = { id, name, revision, createdAt, enabled, scope: 'user' as const, mine: true, fileNames: [], size: 0, ...(presetId ? { presetId } : {}) }
  return rule.kind === 'online'
    ? { ...base, kind: 'online', domain: new URL(rule.request.url).hostname, extractMode: rule.extract.mode }
    : { ...base, kind: 'external', domain: new URL(rule.url).hostname }
}

function appendMissingPresets(library: StoredDeviceLibrary) {
  const present = new Set(library.items.flatMap((item) => ('presetId' in item && item.presetId ? [item.presetId] : [])))
  const now = Date.now()
  let index = 0
  for (const preset of dictionaryRulePresets) {
    if (present.has(preset.id)) continue
    const id = 'device-' + localRecordId()
    const detail: DictionaryRuleDetail = { ...preset.file, revision: localRecordId() }
    library.rules[id] = detail
    library.items.push(summary(id, detail, now + index, false, preset.id))
    index += 1
  }
  library.presetsSeeded = true
}

export async function standaloneLibrary(): Promise<DictionaryLibrary> {
  const existing = await transaction('device', false, (current) => current)
  if (existing?.presetsSeeded) return toPublicLibrary(existing)
  return transaction('device', true, (current, store) => {
    const library = current ?? emptyLibrary()
    if (!library.presetsSeeded) {
      appendMissingPresets(library)
      store.put(library, 'device')
    }
    return toPublicLibrary(library)
  })
}

export function changeStandaloneRules(command: RuleCommand): Promise<DictionaryLibrary> {
  return transaction('device', true, (current, store) => {
    const library = current ?? emptyLibrary()
    if (!library.presetsSeeded) appendMissingPresets(library)
    const { items, rules } = library
    if (command.kind === 'restore') {
      appendMissingPresets(library)
    } else if (command.kind === 'import') {
      const files = dictionaryRuleImportSchema.parse(command.files)
      for (const file of Array.isArray(files) ? files : [files]) {
        const id = 'device-' + localRecordId()
        const detail = { ...file, revision: localRecordId() }
        rules[id] = detail
        items.push(summary(id, detail, Date.now(), false))
      }
    } else if (command.kind === 'order') {
      const { ids } = dictionaryOrderSchema.parse({ ids: command.ids })
      const order = new Map(ids.map((id, i) => [id, i]))
      if (ids.length !== items.length || order.size !== ids.length || items.some((item) => !order.has(item.id))) {
        throw new ApiError('VALIDATION_ERROR', 'Invalid dictionary order')
      }
      items.sort((a, b) => order.get(a.id)! - order.get(b.id)!)
    } else {
      const { id } = command
      const index = items.findIndex((item) => item.id === id)
      const item = items[index]
      const detail = rules[id]
      if (!item || !detail) throw new ApiError('DICTIONARY_NOT_FOUND', 'Missing dictionary')
      if (command.kind === 'delete') {
        items.splice(index, 1)
        delete rules[id]
        if (library.lastUsedId === id) library.lastUsedId = null
      } else {
        const patch = dictionaryUpdateSchema.parse(command.patch)
        if (patch.scope === 'instance' || (patch.rule && (patch.enabled || patch.rule.kind !== detail.rule.kind))) {
          throw new ApiError('VALIDATION_ERROR', 'Invalid device dictionary update')
        }
        if ((patch.rule || (patch.enabled && item.kind === 'online')) && patch.revision !== detail.revision) {
          throw new ApiError('DICTIONARY_CHANGED', 'Review the current dictionary revision')
        }
        if (patch.name) detail.name = patch.name
        if (patch.rule) {
          detail.rule = patch.rule
          detail.revision = localRecordId()
        }
        const presetId = 'presetId' in item ? item.presetId : undefined
        items[index] = summary(id, detail, item.createdAt, patch.rule ? false : patch.enabled ?? item.enabled, presetId)
      }
    }
    store.put(library, 'device')
    return toPublicLibrary(library)
  })
}

function accountKey(id: string) {
  return JSON.stringify([location.origin, id])
}

export function readSnapshot(id: string) {
  return transaction(accountKey(id), false, (current) => current)
}

export function saveSnapshot(id: string, library: DictionaryLibrary | null) {
  const key = accountKey(id)
  return transaction(key, true, (previous, store) => {
    if (!library) { store.delete(key); return }
    // Never cache permission to use another user's shared resource or a server file.
    const items = library.items.filter((item) => item.mine && item.scope === 'user' && !!library.rules[item.id])
    const rules = Object.fromEntries(items.map((item) => [item.id, library.rules[item.id]!]))
    const lastUsedId = previous?.lastUsedId ?? library.lastUsedId
    store.put({ items, rules, lastUsedId }, key)
    return lastUsedId
  })
}

export function rememberDictionary(account: string | null, id: string, revision?: string) {
  const key = account ? accountKey(account) : 'device'
  return transaction(key, true, (current, store) => {
    if (!current) return
    if (!account && (!current.items.some((item) => item.id === id && item.enabled) || current.rules[id]?.revision !== revision)) {
      throw new ApiError('DICTIONARY_CHANGED', 'Dictionary is no longer available')
    }
    store.put({ ...current, lastUsedId: id }, key)
  })
}

export function exportRuleFiles(library: DictionaryLibrary, ids: string[]) {
  return ids.map((id): DictionaryRuleFile => {
    const detail = library.rules[id]
    if (!Object.hasOwn(library.rules, id) || !detail) throw new ApiError('DICTIONARY_NOT_FOUND', 'Private rule required')
    const { name, rule, version } = detail
    return { name, rule, version }
  })
}

function proxyStorageKey(account: string) {
  return `bookdock:dict-server-proxy:${location.origin}:${account}`
}

function readProxyMap(account: string): Record<string, boolean> {
  try {
    const raw = localStorage.getItem(proxyStorageKey(account))
    if (!raw) return {}
    const parsed = JSON.parse(raw)
    return parsed && typeof parsed === 'object' ? parsed as Record<string, boolean> : {}
  } catch {
    return {}
  }
}

export function isServerProxyEnabled(account: string | null, id: string, defaultViaServer = false): boolean {
  if (!account || !id) return false
  const map = readProxyMap(account)
  return Object.hasOwn(map, id) ? map[id] === true : defaultViaServer
}

export function setServerProxyEnabled(account: string | null, id: string, enabled: boolean): void {
  if (!account || !id) return
  try {
    const map = readProxyMap(account)
    map[id] = enabled
    localStorage.setItem(proxyStorageKey(account), JSON.stringify(map))
  } catch {
    // Ignore storage quota / private mode failures.
  }
}

export function clearServerProxyPreference(account: string | null, id: string): void {
  if (!account || !id) return
  try {
    const map = readProxyMap(account)
    delete map[id]
    if (Object.keys(map).length === 0) localStorage.removeItem(proxyStorageKey(account))
    else localStorage.setItem(proxyStorageKey(account), JSON.stringify(map))
  } catch {
    // Ignore storage quota / private mode failures.
  }
}

const presetById = new Map(dictionaryRulePresets.map((preset) => [preset.id, preset]))

export function displayDictionaryName(item: DictionaryItem, language?: string): string {
  if (!('presetId' in item) || !item.presetId) return item.name
  const preset = presetById.get(item.presetId)
  if (!preset) return item.name
  if (item.name !== preset.file.name && item.name !== preset.nameEn) return item.name
  return language?.toLowerCase().startsWith('zh') ? preset.file.name : preset.nameEn
}

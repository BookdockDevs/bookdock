import { and, asc, eq } from 'drizzle-orm'

import { personalSourceDetailResult, personalSourceSearchResult } from '@bookdock/shared'
import type { MetadataCandidate, PersonalMetadataCandidate, PersonalMetadataFields, PersonalMetadataSourceView, PersonalSourceVariable, PersonalSourceVariablesRes } from '@bookdock/shared'

import { getDb } from '../../db/client'
import { personalMetadataSources, settings } from '../../db/schema'
import { createId } from '../../lib/id'
import { decryptPassword, encryptPassword } from '../../lib/secrets'
import { AppError } from '../../middleware/error'
import { getStorage } from '../../storage'
import { fetchThroughHost } from './personal-source-fetch'
import { sourceStoragePrefix, sourceVariablesSettingsKey, toPersonalSourceView, withPersonalSourceLock } from './personal-source-install'
import { runPersonalSource } from './personal-source-runtime'

function loadRow(userId: string, sourceId: string) {
  const row = getDb()
    .select()
    .from(personalMetadataSources)
    .where(and(eq(personalMetadataSources.userId, userId), eq(personalMetadataSources.sourceId, sourceId)))
    .get()
  if (!row) throw new AppError('PERSONAL_SOURCE_NOT_FOUND', 'Personal metadata source not found')
  return row
}

// Secret values are stored encrypted, plain values as-is; declarations decide
// which treatment a key gets, so a stale value for a removed variable is
// ignored and an undecryptable secret (rotated JWT secret) falls back to the
// declared default.
function loadStoredValues(userId: string, sourceId: string): Record<string, string> {
  const row = getDb()
    .select()
    .from(settings)
    .where(and(eq(settings.userId, userId), eq(settings.key, sourceVariablesSettingsKey(sourceId))))
    .get()
  const value = row?.value as Record<string, unknown> | undefined
  const values: Record<string, string> = Object.create(null)
  if (!value || typeof value !== 'object' || Array.isArray(value)) return values
  for (const [key, item] of Object.entries(value)) {
    if (typeof item === 'string') values[key] = item
  }
  return values
}

function resolveVariables(declarations: PersonalSourceVariable[], stored: Record<string, string>): Record<string, string> {
  const resolved: Record<string, string> = Object.create(null)
  for (const variable of declarations) {
    const raw = stored[variable.key]
    const value = raw !== undefined
      ? (variable.secret ? decryptPassword(raw) ?? variable.default : raw)
      : variable.default
    if (value !== undefined) resolved[variable.key] = value
  }
  return resolved
}

function variablesReady(declarations: PersonalSourceVariable[], stored: Record<string, string>): boolean {
  const resolved = resolveVariables(declarations, stored)
  return declarations.every((variable) => !variable.required || Boolean(resolved[variable.key]?.trim()))
}

export function listPersonalSources(userId: string): PersonalMetadataSourceView[] {
  // Without an explicit order the unique (user_id, source_id) index drives the
  // scan, which lists sources alphabetically instead of by install time.
  return getDb()
    .select()
    .from(personalMetadataSources)
    .where(eq(personalMetadataSources.userId, userId))
    .orderBy(asc(personalMetadataSources.createdAt), asc(personalMetadataSources.sourceId))
    .all()
    .map((row) => {
      const view = toPersonalSourceView(row)
      if (view.variables?.length) {
        view.variablesReady = variablesReady(view.variables, loadStoredValues(userId, view.sourceId))
      }
      return view
    })
}

export function getPersonalSourceVariables(userId: string, sourceId: string): PersonalSourceVariablesRes {
  const row = loadRow(userId, sourceId)
  const declarations = row.variables ?? []
  const stored = loadStoredValues(userId, sourceId)
  const values: Record<string, string> = {}
  const secrets: Record<string, boolean> = {}
  for (const variable of declarations) {
    if (variable.secret) {
      secrets[variable.key] = stored[variable.key] !== undefined && decryptPassword(stored[variable.key]) !== null
    } else if (stored[variable.key] !== undefined) {
      values[variable.key] = stored[variable.key]!
    }
  }
  return { sourceId, variables: declarations, values, secrets }
}

export function updatePersonalSourceVariables(userId: string, sourceId: string, values: Record<string, string | null>): PersonalSourceVariablesRes {
  const row = loadRow(userId, sourceId)
  const declarations = row.variables ?? []
  if (declarations.length === 0) throw new AppError('VALIDATION_ERROR', 'Source declares no variables')
  const declared = new Map(declarations.map((variable) => [variable.key, variable]))
  for (const key of Object.keys(values)) {
    if (!declared.has(key)) throw new AppError('VALIDATION_ERROR', 'Unknown variable for this source')
  }
  const stored = loadStoredValues(userId, sourceId)
  for (const [key, value] of Object.entries(values)) {
    if (value === null) delete stored[key]
    else stored[key] = declared.get(key)!.secret ? encryptPassword(value) : value
  }
  const db = getDb()
  const settingsKey = sourceVariablesSettingsKey(sourceId)
  const existing = db.select({ id: settings.id }).from(settings).where(and(eq(settings.userId, userId), eq(settings.key, settingsKey))).get()
  const value = { ...stored }
  if (existing) db.update(settings).set({ value }).where(eq(settings.id, existing.id)).run()
  else db.insert(settings).values({ id: createId('setting'), userId, key: settingsKey, value }).run()
  return getPersonalSourceVariables(userId, sourceId)
}

export function removePersonalSource(userId: string, sourceId: string): Promise<void> {
  return withPersonalSourceLock(userId, async () => {
    const row = loadRow(userId, sourceId)
    const db = getDb()
    db.transaction((tx) => {
      tx.delete(personalMetadataSources).where(eq(personalMetadataSources.id, row.id)).run()
      tx.delete(settings).where(and(eq(settings.userId, userId), eq(settings.key, sourceVariablesSettingsKey(sourceId)))).run()
    })
    const storage = getStorage()
    const prefix = sourceStoragePrefix(userId, sourceId)
    await storage.delete(`${prefix}/entry.js`).catch(() => {})
    await storage.delete(`${prefix}/icon`).catch(() => {})
  })
}

export async function getPersonalSourceIcon(userId: string, sourceId: string): Promise<{ data: Buffer; contentType: string }> {
  const row = loadRow(userId, sourceId)
  if (!row.iconType) throw new AppError('PERSONAL_SOURCE_NOT_FOUND', 'Source has no icon')
  const storage = getStorage()
  const key = `${sourceStoragePrefix(userId, sourceId)}/icon`
  if (!(await storage.exists(key))) throw new AppError('PERSONAL_SOURCE_NOT_FOUND', 'Source icon is missing')
  const parts: Buffer[] = []
  for await (const chunk of await storage.get(key)) parts.push(Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk as Uint8Array))
  return { data: Buffer.concat(parts), contentType: row.iconType }
}

async function loadEntryText(userId: string, sourceId: string): Promise<string> {
  const storage = getStorage()
  const key = `${sourceStoragePrefix(userId, sourceId)}/entry.js`
  if (!(await storage.exists(key))) throw new AppError('PERSONAL_SOURCE_INVALID_PACKAGE', 'Source entry file is missing')
  const parts: Buffer[] = []
  for await (const chunk of await storage.get(key)) parts.push(Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk as Uint8Array))
  return Buffer.concat(parts).toString('utf8')
}

export async function searchPersonalSource(userId: string, sourceId: string, query: string): Promise<MetadataCandidate[]> {
  const { entry, variables, repository } = (await loadPersonalSourceExecution(userId, sourceId, 'search'))!
  const result = await runPersonalSource(entry, 'search', query, { fetch: fetchThroughHost, variables })
  const candidates = result as PersonalMetadataCandidate[]
  return candidates.map((candidate) => personalSourceSearchResult(`personal:${sourceId}`, repository, candidate))
}

export async function getPersonalSourceDetail(userId: string, sourceId: string, id: string): Promise<PersonalMetadataFields | null> {
  const source = await loadPersonalSourceExecution(userId, sourceId, 'getDetail')
  if (!source) return null
  const result = await runPersonalSource(source.entry, 'getDetail', id, { fetch: fetchThroughHost, variables: source.variables })
  return result ? personalSourceDetailResult(result as PersonalMetadataFields) : null
}

export async function getPersonalSourceDevicePackage(userId: string, sourceId: string) {
  const source = (await loadPersonalSourceExecution(userId, sourceId, 'search'))!
  return { ...source, repository: source.repository ?? undefined }
}

function loadPersonalSourceExecution(userId: string, sourceId: string, operation: 'search' | 'getDetail') {
  return withPersonalSourceLock(userId, async () => {
    const row = loadRow(userId, sourceId)
    if (operation === 'getDetail' && !row.hasDetail) return null
    const entry = await loadEntryText(userId, sourceId)
    const variables = resolveVariables(row.variables ?? [], loadStoredValues(userId, sourceId))
    return { entry, variables, repository: row.repository }
  })
}

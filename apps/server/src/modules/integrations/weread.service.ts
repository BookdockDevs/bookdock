import { and, eq } from 'drizzle-orm'

import type { MetadataCandidate, MetadataSourceContext, WeReadSearchScope } from '@bookdock/shared'
import { builtInMetadataSources, wereadGateway as sharedWeReadGateway } from '@bookdock/shared'

import { getDb } from '../../db/client'
import { settings } from '../../db/schema'
import { createId } from '../../lib/id'
import { decryptPassword, encryptPassword } from '../../lib/secrets'
import { AppError } from '../../middleware/error'
import { fetchBuiltInMetadata, runBuiltInMetadata } from './metadata-http'

export { isWeReadCover } from '@bookdock/shared'

const SETTINGS_KEY = 'weread-integration'

export function getWeReadKey(userId: string): string | null {
  const row = getDb().select().from(settings).where(and(eq(settings.userId, userId), eq(settings.key, SETTINGS_KEY))).get()
  return decryptPassword((row?.value as { key?: string } | undefined)?.key)
}

export function updateWeReadKey(userId: string, key: string | null): void {
  const db = getDb()
  const row = db.select({ id: settings.id }).from(settings).where(and(eq(settings.userId, userId), eq(settings.key, SETTINGS_KEY))).get()
  if (!key) {
    if (row) db.delete(settings).where(eq(settings.id, row.id)).run()
  } else if (row) db.update(settings).set({ value: { key: encryptPassword(key) } }).where(eq(settings.id, row.id)).run()
  else db.insert(settings).values({ id: createId('setting'), userId, key: SETTINGS_KEY, value: { key: encryptPassword(key) } }).run()
}

function wereadContext(key: string, scope?: WeReadSearchScope): MetadataSourceContext {
  return { fetch: fetchBuiltInMetadata, variables: scope ? { key, scope } : { key } }
}

export function wereadGateway(key: string, payload: Record<string, unknown>): Promise<Record<string, unknown>> {
  return runBuiltInMetadata(() => sharedWeReadGateway(wereadContext(key), payload))
}

export async function searchWeRead(key: string, query: string, scope: WeReadSearchScope = 'all'): Promise<MetadataCandidate[]> {
  const candidates = await runBuiltInMetadata(() => builtInMetadataSources.weread.search(query, wereadContext(key, scope)))
  return candidates.map((candidate) => ({ ...candidate, provider: 'weread' }))
}

export async function getWeReadMetadata(key: string, id: string): Promise<MetadataCandidate> {
  const detail = await runBuiltInMetadata(() => builtInMetadataSources.weread.getDetail(id, wereadContext(key)))
  if (!detail) throw new AppError('VALIDATION_ERROR', 'Invalid WeRead detail response')
  return { ...detail, provider: 'weread' }
}

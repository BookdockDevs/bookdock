import { and, eq } from 'drizzle-orm'

import type { MetadataCandidate, MetadataConfiguration, MetadataProvider, MetadataProviderId } from '@bookdock/shared'
import { builtInMetadataSources, isWeReadCover, parsePersonalProvider } from '@bookdock/shared'

import { getDb } from '../../db/client'
import { settings } from '../../db/schema'
import { createId } from '../../lib/id'
import { detectImageExtension } from '../../lib/cover'
import { decryptPassword, encryptPassword } from '../../lib/secrets'
import { AppError } from '../../middleware/error'
import { fetchBuiltInMetadata, runBuiltInMetadata } from './metadata-http'
import { assertPublicHttpsUrl } from './personal-source-fetch'
import { getWeReadKey, updateWeReadKey } from './weread.service'

const SETTINGS_KEY = 'metadata-lookup'
type KeyProvider = 'googlebooks'
type Secrets = Partial<Record<KeyProvider, string>>

function storedSecrets(userId: string): Secrets {
  const row = getDb().select().from(settings).where(and(eq(settings.userId, userId), eq(settings.key, SETTINGS_KEY))).get()
  return (row?.value ?? {}) as Secrets
}

function maskKey(key: string | null): string | null {
  if (!key) return null
  if (key.length <= 10) return '••••••••'
  return `${key.slice(0, 4)}••••••••${key.slice(-4)}`
}

export function metadataConfiguration(userId: string): MetadataConfiguration {
  const secrets = storedSecrets(userId)
  const gbKey = decryptPassword(secrets.googlebooks)
  const wrKey = getWeReadKey(userId)
  return {
    googlebooks: Boolean(gbKey),
    weread: Boolean(wrKey),
    keys: {
      googlebooks: maskKey(gbKey),
      weread: maskKey(wrKey),
    },
  }
}

export function updateMetadataSecret(provider: KeyProvider | 'weread', key: string | null, actorId: string) {
  if (provider === 'weread') {
    updateWeReadKey(actorId, key)
    return metadataConfiguration(actorId)
  }
  const db = getDb()
  const userId = actorId
  const old = storedSecrets(userId)
  const value = { ...old, [provider]: key ? encryptPassword(key) : undefined }
  const row = db.select({ id: settings.id }).from(settings).where(and(eq(settings.userId, userId), eq(settings.key, SETTINGS_KEY))).get()
  if (row) db.update(settings).set({ value }).where(eq(settings.id, row.id)).run()
  else db.insert(settings).values({ id: createId('setting'), userId, key: SETTINGS_KEY, value }).run()
  return metadataConfiguration(actorId)
}

function sourceVariables(provider: MetadataProvider, testKey?: string, userId?: string): Record<string, string> {
  if (provider === 'weread') {
    const key = testKey ?? (userId ? getWeReadKey(userId) : null)
    return key ? { key } : {}
  }
  if (provider === 'googlebooks') {
    const key = testKey ?? (userId ? decryptPassword(storedSecrets(userId).googlebooks) : null)
    return key ? { key } : {}
  }
  return {}
}

export function getMetadataDeviceVariables(userId: string, provider: MetadataProvider): Record<string, string> {
  const variables = sourceVariables(provider, undefined, userId)
  if (!variables.key) throw new AppError('VALIDATION_ERROR', 'Metadata source has no configured key')
  return variables
}

export async function searchMetadata(provider: MetadataProvider, query: string, testKey?: string, userId?: string): Promise<MetadataCandidate[]> {
  const candidates = await runBuiltInMetadata(() => builtInMetadataSources[provider].search(query, {
    fetch: fetchBuiltInMetadata,
    variables: sourceVariables(provider, testKey, userId),
  }))
  return candidates.map((candidate) => ({ ...candidate, provider }))
}

export async function getDoubanMetadata(id: string): Promise<MetadataCandidate> {
  const detail = await runBuiltInMetadata(() => builtInMetadataSources.douban.getDetail(id, { fetch: fetchBuiltInMetadata, variables: {} }))
  if (!detail) throw new AppError('VALIDATION_ERROR', 'Metadata source failed')
  return { ...detail, provider: 'douban' }
}

export async function getQidianMetadata(id: string): Promise<MetadataCandidate> {
  const detail = await runBuiltInMetadata(() => builtInMetadataSources.qidian.getDetail(id, { fetch: fetchBuiltInMetadata, variables: {} }))
  if (!detail) throw new AppError('VALIDATION_ERROR', 'Metadata source failed')
  return { ...detail, provider: 'qidian' }
}

export async function fetchMetadataCover(provider: MetadataProviderId, source: string): Promise<{ bytes: Buffer; contentType: string }> {
  const personal = Boolean(parsePersonalProvider(provider))
  let url: URL
  try { url = new URL(source) } catch { throw new AppError('VALIDATION_ERROR', 'Invalid cover URL') }
  // Personal sources have no fixed cover hosts; any public https address is
  // accepted after resolving it and rejecting private network targets.
  if (personal) {
    url = await assertPublicHttpsUrl(source)
  } else {
    const allowed = url.protocol === 'https:' && !url.username && !url.password && !url.port && (
      (provider === 'openlibrary' && url.hostname === 'covers.openlibrary.org' && /^\/b\/id\/\d+-[SML]\.jpg$/.test(url.pathname)) ||
      (provider === 'googlebooks' && url.hostname === 'books.google.com' && url.pathname === '/books/content') ||
      (provider === 'weread' && isWeReadCover(url)) ||
      (provider === 'douban' && /^img\d+\.doubanio\.com$/.test(url.hostname) && /^\/view\/subject\/[a-z]+\/public\/[\w-]+\.(jpg|jpeg|png|webp)$/.test(url.pathname) && !url.search && !url.hash) ||
      (provider === 'qidian' && url.hostname === 'bookcover.yuewen.com' && /^\/qdbimg\/349573\/\d+\/(300|600)$/.test(url.pathname)) ||
      (provider === 'bangumi' && url.hostname === 'lain.bgm.tv' && /^\/r\/800\/pic\/cover\/[a-zA-Z0-9_./-]+\.(jpg|jpeg|png|webp)$/.test(url.pathname))
    )
    if (!allowed) throw new AppError('VALIDATION_ERROR', 'Unsupported cover URL')
  }
  let response: Response
  try {
    response = await fetch(url, {
      redirect: 'error',
      signal: AbortSignal.timeout(12_000),
      ...(provider === 'douban' ? { headers: { 'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36', Referer: 'https://book.douban.com/' } } : {}),
    })
  } catch { throw new AppError('VALIDATION_ERROR', 'Cover source unavailable') }
  if (!response.ok || !response.body) throw new AppError('VALIDATION_ERROR', 'Cover source unavailable')
  // For personal sources the format check happens on the downloaded bytes
  // below; fixed providers keep the header precheck before reading.
  const contentType = personal ? 'image/jpeg' : response.headers.get('content-type')?.split(';')[0] ?? ''
  if (!personal && !['image/jpeg', 'image/png', 'image/webp'].includes(contentType)) throw new AppError('VALIDATION_ERROR', 'Unsupported cover format')
  const reader = response.body.getReader()
  const chunks: Uint8Array[] = []
  let size = 0
  try {
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      size += value.length
      if (size > 8_000_000) throw new AppError('VALIDATION_ERROR', 'Cover is too large')
      chunks.push(value)
    }
  } finally { await reader.cancel().catch(() => {}) }
  const bytes = Buffer.concat(chunks)
  // Personal-source CDNs often mislabel content types (observed
  // application/octet-stream), so trust the magic bytes for those.
  const detectedType = personal
    ? { png: 'image/png', jpg: 'image/jpeg', webp: 'image/webp' }[detectImageExtension(bytes) ?? ''] ?? ''
    : contentType
  if (!['image/jpeg', 'image/png', 'image/webp'].includes(detectedType)) throw new AppError('VALIDATION_ERROR', 'Unsupported cover format')
  return { bytes, contentType: detectedType }
}

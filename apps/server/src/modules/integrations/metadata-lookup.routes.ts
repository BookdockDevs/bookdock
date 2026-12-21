import { Hono } from 'hono'
import { metadataConfigUpdateSchema, metadataConnectionTestSchema, metadataCoverSchema, metadataDetailSchema, metadataProviderIdSchema, metadataSearchSchema, parsePersonalProvider } from '@bookdock/shared'
import type { MetadataDeviceGrant, MetadataProvider, MetadataProviderId } from '@bookdock/shared'

import { AppError } from '../../middleware/error'
import { fetchMetadataCover, getDoubanMetadata, getMetadataDeviceVariables, getQidianMetadata, metadataConfiguration, searchMetadata, updateMetadataSecret } from './metadata-lookup.service'
import { getPersonalSourceDetail, getPersonalSourceDevicePackage, searchPersonalSource } from './personal-source.service'
import { getWeReadKey, getWeReadMetadata, searchWeRead } from './weread.service'

const routes = new Hono()
const recentSearches = new Map<string, number[]>()

function limitRequests(userId: string) {
  const now = Date.now()
  for (const [id, times] of recentSearches) if (!times.some((time) => now - time < 60_000)) recentSearches.delete(id)
  const recent = (recentSearches.get(userId) ?? []).filter((time) => now - time < 60_000)
  if (recent.length >= 30) throw new AppError('VALIDATION_ERROR', 'Too many metadata requests; try again later')
  recentSearches.set(userId, [...recent, now])
}

routes.use('*', async (c, next) => {
  if (!c.get('user') || c.get('guest')) throw new AppError('UNAUTHORIZED', 'Login required')
  await next()
})

routes.get('/config', (c) => {
  c.header('Cache-Control', 'no-store')
  return c.json({ data: metadataConfiguration(c.get('user')!.id) })
})

routes.get('/device-grant/:provider', async (c) => {
  c.header('Cache-Control', 'no-store')
  const provider = metadataProviderIdSchema.safeParse(c.req.param('provider'))
  if (!provider.success) throw new AppError('VALIDATION_ERROR', 'Invalid metadata source')
  const userId = c.get('user')!.id
  const sourceId = parsePersonalProvider(provider.data)
  const expiresAt = Date.now() + 60 * 60_000
  const data: MetadataDeviceGrant = sourceId
    ? { expiresAt, ...await getPersonalSourceDevicePackage(userId, sourceId) }
    : { expiresAt, variables: getMetadataDeviceVariables(userId, provider.data as MetadataProvider) }
  return c.json({ data })
})

routes.put('/config', async (c) => {
  c.header('Cache-Control', 'no-store')
  const parsed = metadataConfigUpdateSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid metadata configuration')
  return c.json({ data: updateMetadataSecret(parsed.data.provider, parsed.data.key, c.get('user')!.id) })
})

routes.post('/test', async (c) => {
  const parsed = metadataConnectionTestSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid connection test')
  limitRequests(c.get('user')!.id)
  await searchMetadata(parsed.data.provider, 'The Hobbit', parsed.data.key, c.get('user')!.id)
  return c.json({ data: { success: true } })
})

routes.post('/search', async (c) => {
  const parsed = metadataSearchSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid metadata search')
  limitRequests(c.get('user')!.id)
  const personalSourceId = parsePersonalProvider(parsed.data.provider)
  if (personalSourceId) {
    return c.json({ data: await searchPersonalSource(c.get('user')!.id, personalSourceId, parsed.data.query) })
  }
  if (parsed.data.provider === 'weread') {
    const key = getWeReadKey(c.get('user')!.id)
    if (!key) throw new AppError('VALIDATION_ERROR', 'WeRead API key is not configured')
    return c.json({ data: await searchWeRead(key, parsed.data.query, parsed.data.weReadScope) })
  }
  return c.json({ data: await searchMetadata(parsed.data.provider as MetadataProvider, parsed.data.query, undefined, c.get('user')!.id) })
})

routes.post('/detail', async (c) => {
  const parsed = metadataDetailSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid metadata detail request')
  limitRequests(c.get('user')!.id)
  const personalSourceId = parsePersonalProvider(parsed.data.provider)
  if (personalSourceId) {
    return c.json({ data: await getPersonalSourceDetail(c.get('user')!.id, personalSourceId, parsed.data.id) })
  }
  if (parsed.data.provider === 'douban') return c.json({ data: await getDoubanMetadata(parsed.data.id) })
  if (parsed.data.provider === 'qidian') return c.json({ data: await getQidianMetadata(parsed.data.id) })
  const key = getWeReadKey(c.get('user')!.id)
  if (!key) throw new AppError('VALIDATION_ERROR', 'WeRead API key is not configured')
  return c.json({ data: await getWeReadMetadata(key, parsed.data.id) })
})

routes.get('/cover', async (c) => {
  const parsed = metadataCoverSchema.safeParse(c.req.query())
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid cover request')
  const cover = await fetchMetadataCover(parsed.data.provider as MetadataProviderId, parsed.data.url)
  return c.body(Uint8Array.from(cover.bytes), 200, {
    'Content-Type': cover.contentType,
    'Cache-Control': 'public, max-age=86400, stale-while-revalidate=604800',
  })
})

routes.post('/cover', async (c) => {
  const parsed = metadataCoverSchema.safeParse(await c.req.json().catch(() => null))
  if (!parsed.success) throw new AppError('VALIDATION_ERROR', 'Invalid cover request')
  limitRequests(c.get('user')!.id)
  const cover = await fetchMetadataCover(parsed.data.provider as MetadataProviderId, parsed.data.url)
  return c.body(Uint8Array.from(cover.bytes), 200, { 'Content-Type': cover.contentType, 'Cache-Control': 'no-store' })
})

export default routes

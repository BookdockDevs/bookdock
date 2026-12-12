import type { MetadataSourceContext, MetadataSourceModule } from './source-contract'
import { sourceText } from './source-contract'

const SKILL_VERSION = '1.0.6'

/** Gateway call shared with the server's reading-history importer. */
export async function wereadGateway(context: MetadataSourceContext, payload: Record<string, unknown>): Promise<Record<string, unknown>> {
  const key = context.variables.key
  if (!key) throw new Error('WeRead API key is not configured')
  const response = await context.fetch('https://i.weread.qq.com/api/agent/gateway', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${key}` },
    body: JSON.stringify({ ...payload, skill_version: SKILL_VERSION }),
  })
  if (response.status !== 200) throw new Error(`Metadata source returned HTTP ${response.status}`)
  try {
    const value: unknown = JSON.parse(response.body)
    if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error('Invalid response')
    const data = value as Record<string, unknown>
    // WeRead attaches a soft upgrade_info notice to normal responses when a newer
    // skill_version exists; only treat it as fatal when no payload accompanies it.
    const hasPayload = Object.keys(data).some((k) => k !== 'upgrade_info' && k !== 'sid')
    if (data.errcode || data.error || (data.upgrade_info && !hasPayload)) throw new Error('Gateway error')
    return data
  } catch { throw new Error('WeRead source returned an error or requires an upgrade') }
}

function image(value: unknown): string | undefined {
  const raw = sourceText(value, 2048)
  if (!raw) return undefined
  try {
    const url = new URL(raw)
    if (
      url.protocol === 'https:' &&
      !url.port &&
      !url.username &&
      !url.password &&
      !url.search &&
      !url.hash
    ) {
      const isCdn = url.hostname === 'cdn.weread.qq.com' && (/^\/weread\/cover\/[\w/-]+\.(jpg|jpeg|png|webp)$/.test(url.pathname) || /^\/outpic\/[\w/-]+\.(jpg|jpeg|png|webp)$/.test(url.pathname))
      const isQcloud = url.hostname === 'wfqqreader-1252317822.image.myqcloud.com' && /^\/cover\/[\w/-]+\.(jpg|jpeg|png|webp)$/.test(url.pathname)
      if (isCdn || isQcloud) {
        url.pathname = url.pathname.replace(/\/s_([a-zA-Z0-9_-]+\.(jpg|jpeg|png|webp))$/, '/t6_$1')
        return url.href
      }
    }
  } catch { /* Invalid source images are ignored. */ }
  return undefined
}

/** Cover-host allowlist, shared with the server's cover proxy. */
export function isWeReadCover(url: URL): boolean { return image(url.href) !== undefined }

function candidate(book: Record<string, unknown>) {
  const id = sourceText(book.bookId, 128)
  const title = sourceText(book.title)
  if (!id || !/^[a-zA-Z0-9_-]{1,128}$/.test(id) || !title) return null
  const author = sourceText(book.author)
  const description = typeof book.intro === 'string' ? book.intro : ''
  const published = sourceText(book.publishTime, 50)?.replace(/ 00:00:00$/, '')
  let sourceUrl = 'https://weread.qq.com/'
  try {
    const url = new URL(sourceText(book.deepLink, 2048) ?? '')
    if (url.protocol === 'https:' && url.hostname === 'weread.qq.com' && !url.port && !url.username && !url.password && url.pathname === '/book-detail') sourceUrl = url.href
  } catch { /* The source link is optional. */ }
  return { id, title, authors: author ? [author] : [], description: description.trim() ? description : undefined, publisher: sourceText(book.publisher, 200), published: published === '1970-01-01' ? undefined : published, isbn: sourceText(book.isbn, 20), category: sourceText(book.category, 100), coverUrl: image(book.cover), sourceUrl }
}

export const wereadSource = {
  async search(query, context) {
    const scope = context.variables.scope
    const data = await wereadGateway(context, { api_name: '/store/search', keyword: query, scope: scope === 'ebooks' ? 10 : 0, count: 20 })
    if (!Array.isArray(data.results)) throw new Error('Invalid WeRead search response')
    const found = new Map<string, NonNullable<ReturnType<typeof candidate>>>()
    for (const group of data.results) {
      if (!group || typeof group !== 'object' || !Array.isArray(group.books)) continue
      for (const entry of group.books) {
        if (!entry || typeof entry !== 'object' || !entry.bookInfo || typeof entry.bookInfo !== 'object') continue
        const item = candidate(entry.bookInfo as Record<string, unknown>)
        if (item && !found.has(item.id)) found.set(item.id, item)
      }
    }
    return [...found.values()].slice(0, 20)
  },

  async getDetail(id, context) {
    if (!/^[a-zA-Z0-9_-]{1,128}$/.test(id)) throw new Error('Invalid WeRead book ID')
    const book = candidate(await wereadGateway(context, { api_name: '/book/info', bookId: id }))
    if (!book || book.id !== id) throw new Error('Invalid WeRead detail response')
    return book
  },
} satisfies MetadataSourceModule

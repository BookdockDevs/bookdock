import type { MetadataSourceModule } from './source-contract'
import { parseSourceJson, sourceText } from './source-contract'

export const bangumiSource: MetadataSourceModule = {
  async search(query, context) {
    const response = await context.fetch('https://api.bgm.tv/v0/search/subjects?limit=20', {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ keyword: query, filter: { type: [1] } }),
    })
    if (response.status !== 200) throw new Error(`Metadata source returned HTTP ${response.status}`)
    const data = parseSourceJson<{ data?: Array<Record<string, unknown>> }>(response.body)
    if (!Array.isArray(data.data)) throw new Error('Invalid Bangumi search response')
    return data.data.flatMap((book) => {
      if (!book || typeof book !== 'object') return []
      const id = typeof book.id === 'number' ? String(book.id) : ''
      const title = sourceText(book.name_cn) ?? sourceText(book.name)
      if (!/^\d+$/.test(id) || !title) return []
      const infobox = Array.isArray(book.infobox) ? book.infobox as Array<Record<string, unknown>> : []
      const field = (name: string, max = 500) => sourceText(infobox.find((entry) => entry.key === name)?.value, max)
      const author = field('作者')
      const series = field('系列')
      const description = typeof book.summary === 'string' ? book.summary : ''
      const rawTags = Array.isArray(book.tags) ? (book.tags as Array<Record<string, unknown>>).map((t) => sourceText(t.name)).filter((t): t is string => Boolean(t)) : []
      const tags = rawTags.length > 0 ? rawTags : undefined
      const images = book.images as Record<string, unknown> | undefined
      const rawCover = sourceText(images?.medium, 2048)
      const coverUrl = rawCover && /^https:\/\/lain\.bgm\.tv\/r\/800\/pic\/cover\/[a-zA-Z0-9_./-]+\.(jpg|jpeg|png|webp)$/.test(rawCover) ? rawCover : undefined
      return [{ id, title, authors: author ? [author] : [], description: description.trim() ? description : undefined, publisher: field('出版社', 200), published: field('发售日', 50) ?? sourceText(book.date, 50), isbn: field('ISBN', 20), series, tags, coverUrl, sourceUrl: `https://bgm.tv/subject/${id}` }]
    })
  },
}

import type { MetadataSourceModule } from './source-contract'
import { parseSourceJson, sourceText } from './source-contract'

const QIDIAN_HEADERS = { 'User-Agent': 'Mozilla/5.0 (Linux; Android 10; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/114.0.0.0 Mobile Safari/537.36', Referer: 'https://m.qidian.com/' }

async function fetchPageContext(context: Parameters<MetadataSourceModule['search']>[1], url: string, message: string): Promise<Record<string, unknown>> {
  const response = await context.fetch(url, { headers: QIDIAN_HEADERS })
  if (response.status !== 200) throw new Error(`Metadata source returned HTTP ${response.status}`)
  const match = response.body.match(/<script\b[^>]*\bid=["']vite-plugin-ssr_pageContext["'][^>]*>([\s\S]*?)<\/script>/i)
  if (!match?.[1]) throw new Error(message)
  return parseSourceJson<{ pageContext?: { pageProps?: { pageData?: Record<string, unknown> } } }>(match[1]).pageContext?.pageProps?.pageData ?? {}
}

// Qidian's UGC tags live under bookExtra.ugcTagInfos; bookLabels and bookTag
// are separate editorial/operational tag sets with a different vocabulary.
function readUgcTags(pageData: Record<string, unknown>): string[] | undefined {
  const extra = pageData.bookExtra
  if (!extra || typeof extra !== 'object') return undefined
  const infos = (extra as Record<string, unknown>).ugcTagInfos
  if (!Array.isArray(infos)) return undefined
  const tags: string[] = []
  for (const item of infos) {
    if (!item || typeof item !== 'object') continue
    const record = item as Record<string, unknown>
    const tag = sourceText(record.TagName) ?? sourceText(record.tagName)
    if (tag && !tags.includes(tag)) tags.push(tag)
  }
  return tags.length > 0 ? tags : undefined
}

function readEditorialTags(entry: Record<string, unknown>): string[] {
  const tags: string[] = []
  if (Array.isArray(entry.bookLabels)) {
    for (const item of entry.bookLabels) {
      if (item && typeof item === 'object' && typeof (item as { tag?: unknown }).tag === 'string') {
        const tag = (item as { tag: string }).tag.trim()
        if (tag && !tags.includes(tag)) tags.push(tag)
      }
    }
  }
  const singleTag = sourceText(entry.tagName) ?? sourceText(entry.tag)
  if (singleTag && !tags.includes(singleTag)) tags.push(singleTag)
  return tags
}

export const qidianSource = {
  async search(query, context) {
    const pageData = await fetchPageContext(context, `https://m.qidian.com/so/${encodeURIComponent(query)}.html?pageNum=1`, 'Qidian search response could not be read')
    const records = (pageData.bookInfo as { records?: unknown } | undefined)?.records
    if (!Array.isArray(records)) throw new Error('Invalid Qidian search response')
    return records.slice(0, 20).flatMap((book) => {
      if (!book || typeof book !== 'object') return []
      const id = String((book as Record<string, unknown>).bid ?? '')
      const title = sourceText((book as Record<string, unknown>).bName)
      if (!/^\d+$/.test(id) || !title) return []
      const entry = book as Record<string, unknown>
      const author = sourceText(entry.bAuth)
      const description = typeof entry.desc === 'string' ? entry.desc : ''
      const category = sourceText(entry.catName) ?? sourceText(entry.cat)
      const tagName = sourceText(entry.tagName) ?? sourceText(entry.tag)
      const tags = tagName ? [tagName] : undefined
      return [{ id, title, authors: author ? [author] : [], description: description.trim() ? description : undefined, category, tags, coverUrl: `https://bookcover.yuewen.com/qdbimg/349573/${id}/600`, sourceUrl: `https://www.qidian.com/book/${id}/` }]
    })
  },

  async getDetail(id, context) {
    if (!/^\d{1,20}$/.test(id)) throw new Error('Invalid Qidian book ID')
    const pageData = await fetchPageContext(context, `https://m.qidian.com/book/${id}/`, 'Qidian detail response could not be read')
    const book = pageData.bookInfo
    if (!book || typeof book !== 'object') throw new Error('Invalid Qidian detail response')
    const entry = book as Record<string, unknown>
    const title = sourceText(entry.bookName) ?? sourceText(entry.bName)
    if (!title) throw new Error('Invalid Qidian book record')
    const author = sourceText(entry.authorName) ?? sourceText(entry.bAuth)
    const rawDesc = typeof entry.desc === 'string' ? entry.desc : ''
    const description = rawDesc
      .split(/<br\s*\/?>|\r?\n/gi)
      .map((line) => line.trim())
      .filter(Boolean)
      .join('\n')
    const category = sourceText(entry.chanName) ?? sourceText(entry.catName) ?? sourceText(entry.subCateName) ?? sourceText(entry.cat)
    const tags = readUgcTags(pageData) ?? readEditorialTags(entry)
    return {
      id,
      title,
      authors: author ? [author] : [],
      description: description || undefined,
      category,
      tags: tags.length > 0 ? tags : undefined,
      coverUrl: `https://bookcover.yuewen.com/qdbimg/349573/${id}/600`,
      sourceUrl: `https://www.qidian.com/book/${id}/`,
    }
  },
} satisfies MetadataSourceModule

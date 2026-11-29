import type { MetadataSourceModule } from './source-contract'
import { parseSourceJson, sourceText } from './source-contract'

export const openlibrarySource: MetadataSourceModule = {
  async search(query, context) {
    const params = new URLSearchParams({ title: query, limit: '20', fields: 'key,title,author_name,first_publish_year,cover_i' })
    const response = await context.fetch(`https://openlibrary.org/search.json?${params}`)
    if (response.status !== 200) throw new Error(`Metadata source returned HTTP ${response.status}`)
    const data = parseSourceJson<{ docs?: Array<Record<string, unknown>> }>(response.body)
    if (!Array.isArray(data.docs)) throw new Error('Invalid Open Library search response')
    return data.docs.flatMap((book) => {
      if (!book || typeof book !== 'object') return []
      const id = sourceText(book.key)
      const title = sourceText(book.title)
      if (!id || !/^\/works\/OL\d+W$/.test(id) || !title) return []
      const cover = typeof book.cover_i === 'number' ? book.cover_i : null
      return [{ id, title, authors: Array.isArray(book.author_name) ? book.author_name.map((v) => sourceText(v)).filter((v): v is string => Boolean(v)).slice(0, 10) : [], coverUrl: cover ? `https://covers.openlibrary.org/b/id/${cover}-M.jpg` : undefined, sourceUrl: `https://openlibrary.org${id}` }]
    })
  },
}

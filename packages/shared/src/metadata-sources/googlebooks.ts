import type { MetadataSourceModule } from './source-contract'
import { parseSourceJson, sourceText } from './source-contract'

export const googlebooksSource: MetadataSourceModule = {
  async search(query, context) {
    const key = context.variables.key
    if (!key) throw new Error('Google Books API key is not configured')
    // Full-text search matches words anywhere in the book (e.g. 温床 hits
    // Japanese gardening books); restrict to titles like readest does.
    const params = new URLSearchParams({ q: `intitle:${query}`, maxResults: '20', key })
    const response = await context.fetch(`https://www.googleapis.com/books/v1/volumes?${params}`)
    if (response.status !== 200) throw new Error(`Metadata source returned HTTP ${response.status}`)
    const data = parseSourceJson<{ items?: Array<Record<string, unknown>> }>(response.body)
    if (data.items !== undefined && !Array.isArray(data.items)) throw new Error('Invalid Google Books search response')
    return (data.items ?? []).flatMap((item) => {
      if (!item || typeof item !== 'object') return []
      const id = sourceText(item.id)
      const book = item.volumeInfo as Record<string, unknown> | undefined
      const title = sourceText(book?.title)
      if (!id || !title) return []
      const images = book?.imageLinks as Record<string, unknown> | undefined
      const description = typeof book?.description === 'string' && book.description.trim() ? book.description.trim().replace(/<br\s*\/?\s*>/gi, '\n').replace(/<[^>]*>/g, '') : undefined
      const identifiers = Array.isArray(book?.industryIdentifiers) ? book.industryIdentifiers as Array<Record<string, unknown>> : []
      const isbn = identifiers.find((identifier) => identifier.type === 'ISBN_13') ?? identifiers.find((identifier) => identifier.type === 'ISBN_10')
      const thumbnail = sourceText(images?.thumbnail, 2048)?.replace(/^http:/, 'https:')
      let coverUrl: string | undefined
      try {
        const url = thumbnail && new URL(thumbnail)
        if (url && url.protocol === 'https:' && url.hostname === 'books.google.com' && url.pathname === '/books/content' && !url.port && !url.username && !url.password) coverUrl = url.href
      } catch { /* An invalid image URL is treated as missing. */ }
      const rawCategories = Array.isArray(book?.categories) ? (book.categories as unknown[]).map((v) => sourceText(v)).filter((v): v is string => Boolean(v)) : []
      const category = rawCategories[0]
      return [{ id, title, authors: Array.isArray(book?.authors) ? book.authors.map((v) => sourceText(v)).filter((v): v is string => Boolean(v)).slice(0, 10) : [], description, publisher: sourceText(book?.publisher, 200), published: sourceText(book?.publishedDate, 50), language: sourceText(book?.language, 20), isbn: sourceText(isbn?.identifier, 20), category, coverUrl, sourceUrl: `https://books.google.com/books?id=${encodeURIComponent(id)}` }]
    })
  },
}

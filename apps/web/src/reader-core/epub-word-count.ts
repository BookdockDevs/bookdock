import { countWords } from '@bookdock/shared'

interface EpubWordCountBook {
  sections: { id?: string; linear?: string; createDocument?: () => Promise<Document> }[]
}

export async function countEpubWords(book: EpubWordCountBook, signal?: AbortSignal): Promise<number> {
  const seen = new Set<string>()
  let total = 0
  for (const section of book.sections) {
    signal?.throwIfAborted()
    if (!section.id || section.linear === 'no' || seen.has(section.id)) continue
    seen.add(section.id)
    const doc = await section.createDocument?.()
    signal?.throwIfAborted()
    if (doc?.documentElement.localName === 'svg' || doc?.documentElement.localName === 'img') continue
    if (!doc?.body) throw new Error('Unreadable EPUB section')
    doc.body.querySelectorAll('script, style').forEach(element => element.remove())
    total += countWords(doc.body.textContent ?? '')
    await new Promise(resolve => setTimeout(resolve, 0))
  }
  signal?.throwIfAborted()
  return total
}

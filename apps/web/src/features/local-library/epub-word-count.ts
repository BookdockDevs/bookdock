import { clientBookKey, type ClientBook, type ClientReadingBookSnapshot } from '@bookdock/shared'

import { countEpubWords } from '@/reader-core/epub-word-count'

import { loadFoliateEngine } from '../reader/content/load-engine'
import { localEpubProvider } from '../reader/content/local-epub-provider'
import type { LocalLibraryRepository } from './repository'

const pendingByRepository = new WeakMap<LocalLibraryRepository, Map<string, Promise<boolean>>>()

export async function fillLocalEpubWordCount(repository: LocalLibraryRepository, book: ClientBook): Promise<boolean> {
  const contentId = book.content?.contentId
  if (book.format !== 'epub' || !contentId || book.availability !== 'available' || book.deletedAt != null
      || book.epubWordCounts?.some(count => count.contentId === contentId)) return false
  let pending = pendingByRepository.get(repository)
  if (!pending) {
    pending = new Map()
    pendingByRepository.set(repository, pending)
  }
  const key = JSON.stringify([...clientBookKey(book.ref), contentId])
  const existing = pending.get(key)
  if (existing) return existing
  const scan = (async () => {
    const file = await repository.getPublicationFile(book.ref, contentId)
    const signal = AbortSignal.timeout(180_000)
    const lease = await localEpubProvider(key, file).open(await loadFoliateEngine(), signal)
    try {
      return await repository.saveEpubWordCount(book.ref, contentId, await countEpubWords(lease.book, signal))
    } finally { lease.release() }
  })().catch(() => false)
  pending.set(key, scan)
  try {
    return await scan
  } finally { pending.delete(key) }
}

export function needsLocalEpubWordCount(snapshot: ClientReadingBookSnapshot): boolean {
  const { book, ledger } = snapshot
  const revision = book.content?.contentId
  return book.format === 'epub' && revision !== undefined && !book.epubWordCounts?.some(count => count.contentId === revision)
    && ledger.sessions.some(({ capture }) => capture.revisionId === revision && capture.wordCount === undefined
      && (capture.coverage?.length || (capture.source === 'retroactive' && capture.startFraction !== undefined && capture.endFraction !== undefined)))
}

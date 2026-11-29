import type { ClientBookRef, FileMetadataSourceRes } from '@bookdock/shared'
import { buildTxtFileMetadataSource, publicationMetadata } from '@bookdock/shared'

import { readStoredSettings } from '@/lib/settings-cache'
import { loadFoliateEngine } from '../reader/content/load-engine'
import { localEpubProvider } from '../reader/content/local-epub-provider'
import { LocalLibraryError, type LocalLibraryRepository } from './repository'

export { publicationBookMetadata, publicationMetadata } from '@bookdock/shared'

export async function readPublicationMetadata(
  repository: LocalLibraryRepository,
  ref: ClientBookRef,
  signal: AbortSignal,
  normalizeTitle = readStoredSettings()?.library?.normalizeTitle !== false,
): Promise<FileMetadataSourceRes> {
  signal.throwIfAborted()
  const book = await repository.getBook(ref)
  if (!book.content) throw new LocalLibraryError('unavailable-content', 'Publication metadata requires available content')
  const file = await repository.getFile(ref)
  if (book.format === 'txt') {
    signal.throwIfAborted()
    const fileName = book.textSource?.fileName ?? book.fileName ?? null
    return buildTxtFileMetadataSource(fileName, Boolean(normalizeTitle && fileName), true)
  }
  const fileName = book.fileName ?? ('name' in file && typeof file.name === 'string' ? file.name : null)
  const lease = await localEpubProvider(`metadata:${JSON.stringify([ref.scope, ref.bookId, book.content.contentId])}`, file).open(await loadFoliateEngine(), signal)
  try {
    signal.throwIfAborted()
    const source = publicationMetadata(lease.book.metadata ?? {}, fileName, normalizeTitle)
    const current = await repository.getBook(ref)
    if (current.availability !== 'available' || current.content?.contentId !== book.content.contentId) throw new LocalLibraryError('unavailable-content', 'Publication content changed during extraction')
    signal.throwIfAborted()
    return source
  } finally { lease.release() }
}

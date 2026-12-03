import type { ReaderManifest, ReaderOpenRes, ReadingProgressRes, TextReplacementRes } from '@bookdock/shared'

import { idbChapterTextStore, READER_CONTENT_BUDGET_BYTES } from '../features/reader/lib/idb-chapter-store'

type Request = (path: string, options?: RequestInit) => Promise<Response>

export function saveEinkText(key: string, text: string, canWrite: () => boolean) {
  if (text.length > 2 * 1024 * 1024) return
  void idbChapterTextStore.put(key, text, canWrite)
    .then(() => idbChapterTextStore.enforceBudget(key, READER_CONTENT_BUDGET_BYTES)).catch(() => {})
}

function validManifest(manifest: ReaderManifest | null, id: string): manifest is ReaderManifest {
  return manifest?.formatVersion === 1 && manifest.bookId === id && typeof manifest.revisionId === 'string'
    && Array.isArray(manifest.entries) && manifest.entries.every((entry) => entry && typeof entry.path === 'string' && typeof entry.mediaType === 'string')
    && Array.isArray(manifest.startupFiles) && manifest.startupFiles.every((entry) => entry && typeof entry.path === 'string' && typeof entry.text === 'string')
    && Array.isArray(manifest.spine) && typeof manifest.opfPath === 'string'
}

export async function openEinkReader(request: Request, id: string, userId: string, signal: AbortSignal, canWrite: () => boolean) {
  const bookPath = `/books/${encodeURIComponent(id)}`
  const expected = `expectedUserId=${encodeURIComponent(userId)}`
  const key = `u:${userId}|eink-manifest-v1|${id}`
  let cached: ReaderManifest | null = null
  const stored = await idbChapterTextStore.get(key)
  if (stored) {
    try {
      const parsed = JSON.parse(stored.text) as ReaderManifest | null
      if (validManifest(parsed, id)) cached = parsed
    } catch {}
  }
  const options = { signal, cache: 'no-store' as const }
  const match = cached ? `&cachedRevisionId=${encodeURIComponent(cached.revisionId)}` : ''
  const opening = await request(`${bookPath}/reader/open?view=eink&${expected}${match}`, options)
    .then(async (response) => (await response.json()).data as ReaderOpenRes)
    .catch((error: { status?: number; code?: string; details?: { fieldErrors?: Record<string, unknown> } }) => {
      const fields = error.details?.fieldErrors
      if (error.status === 404 && (!error.code || error.code === 'UNKNOWN')) return null
      if (error.status === 400 && error.code === 'VALIDATION_ERROR' && fields?.view && Object.keys(fields).length === 1) return null
      throw error
    })
  if (opening) {
    const { book, progress, publication, replacements } = opening
    const manifest = publication.mode === 'cached' ? cached : publication.mode === 'manifest' ? publication.manifest : null
    if (book.id !== id || !validManifest(manifest, id) || manifest.revisionId !== book.revisionId || !Array.isArray(replacements)) {
      throw new Error('Invalid E Ink reader opening')
    }
    saveEinkText(key, JSON.stringify(manifest), canWrite)
    const entry = publication.mode === 'manifest' ? publication.initialEntry : undefined
    return { manifest, progress, replacements, title: book.title, entry }
  }

  const [manifest, progress, replacements] = await Promise.all([
    request(`${bookPath}/reader/manifest`, options).then(async (response) => (await response.json()).data as ReaderManifest),
    request(`/progress/${encodeURIComponent(id)}?${expected}`, options).then(async (response) => (await response.json()).data as ReadingProgressRes | null),
    request(`/replacements?bookId=${encodeURIComponent(id)}`, options)
      .then(async (response) => (await response.json()).data as TextReplacementRes[]).catch(() => []),
  ])
  return { manifest, progress, replacements, title: undefined, entry: undefined }
}

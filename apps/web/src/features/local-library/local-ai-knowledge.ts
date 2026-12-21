import type { AiKnowledgeBoundary, AiKnowledgeChapter, AiKnowledgeSource, AiReadingScope, ClientBookRef, ClientContentRef } from '@bookdock/shared'

import { createPublicationKnowledge } from '@/reader-core/publication-knowledge'

import { loadFoliateEngine } from '../reader/content/load-engine'
import { localEpubProvider } from '../reader/content/local-epub-provider'
import type { LocalLibraryRepository } from './repository'
import { readPublicationStructure } from './publication-structure'

interface LocalAiKnowledgeSourceOptions {
  ref: ClientBookRef
  content: ClientContentRef
  repository: LocalLibraryRepository
  getProgress: () => Promise<{ data: { chapter: string | null; fraction?: number | null } | null }>
}

function plainText(markup: string): string {
  if (typeof DOMParser === 'undefined') return markup.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim()
  const document = new DOMParser().parseFromString(markup, 'text/html')
  return (document.body?.textContent ?? markup).replace(/\s+/g, ' ').trim()
}

export function createLocalAiKnowledgeSource(options: LocalAiKnowledgeSourceOptions): AiKnowledgeSource {
  let structurePromise: ReturnType<typeof readPublicationStructure> | undefined
  const getStructure = (signal?: AbortSignal): ReturnType<typeof readPublicationStructure> => {
    signal?.throwIfAborted()
    if (!structurePromise) {
      const pending = readPublicationStructure(options.repository, options.ref, signal ?? new AbortController().signal)
      const tracked = pending.catch((error) => {
        structurePromise = undefined
        throw error
      })
      structurePromise = tracked
    }
    return structurePromise
  }
  const getChapters = async (signal?: AbortSignal): Promise<AiKnowledgeChapter[]> => {
    signal?.throwIfAborted()
    const structure = await getStructure(signal)
    signal?.throwIfAborted()
    return structure.sections.map((section) => ({
      index: section.index,
      id: section.href ?? `chapter-${section.index}`,
      title: section.title ?? `Chapter ${section.index + 1}`,
      ...(section.href ? { href: section.href } : {}),
    }))
  }

  async function readChapter(chapterIndex: number, signal?: AbortSignal): Promise<{ chapter: AiKnowledgeChapter; text: string }> {
    signal?.throwIfAborted()
    const book = await options.repository.getBook(options.ref)
    signal?.throwIfAborted()
    if (book.content?.contentId !== options.content.contentId) throw new Error('Local publication revision changed')
    const chapter = (await getChapters(signal))[chapterIndex]
    if (!chapter) throw new Error('Local chapter is not available')
    const file = await options.repository.getPublicationFile(options.ref, options.content.contentId)
    signal?.throwIfAborted()
    const lease = await localEpubProvider(options.content.contentId, file, { cache: true }).open(await loadFoliateEngine(), signal ?? new AbortController().signal)
    try {
      signal?.throwIfAborted()
      const section = lease.book.sections[chapterIndex]
      const markup = await lease.book.loadSectionText?.(section?.id, signal)
      signal?.throwIfAborted()
      const text = typeof markup === 'string' ? plainText(markup) : ''
      if (!text) throw new Error('Local chapter content is unavailable')
      return { chapter, text }
    } finally {
      lease.release()
    }
  }

  async function getBoundary(readingScope: AiReadingScope = 'to_here', signal?: AbortSignal): Promise<AiKnowledgeBoundary> {
    const chapterList = await getChapters(signal)
    const progress = (await options.getProgress()).data
    signal?.throwIfAborted()
    const byTitle = progress?.chapter ? chapterList.findIndex((chapter) => chapter.title === progress.chapter) : -1
    const currentChapterIndex = byTitle >= 0
      ? byTitle
      : Math.max(0, Math.min(chapterList.length - 1, Math.floor((progress?.fraction ?? 0) * chapterList.length)))
    return {
      readingScope,
      minChapterIndex: 0,
      maxChapterIndex: readingScope === 'full_book' ? Math.max(0, chapterList.length - 1) : currentChapterIndex,
      currentChapterIndex,
    }
  }

  return createPublicationKnowledge(options.content.contentId, getChapters, readChapter, getBoundary)
}

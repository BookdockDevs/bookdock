import type { AiBookSearchInput, AiBookSearchResult, AiChapterContentInput, AiChapterContentResult, AiCitation, AiKnowledgeBoundary, AiKnowledgeChapter, AiKnowledgeContext, AiKnowledgeSource, AiReadingScope, AiToolName, ClientBookRef, ClientContentRef } from '@bookdock/shared'

import { loadFoliateEngine } from '../reader/content/load-engine'
import { localEpubProvider } from '../reader/content/local-epub-provider'
import type { LocalLibraryRepository } from './repository'
import { readPublicationStructure } from './publication-structure'

const MAX_CHAPTER_CHARS = 12_000
const MAX_SEARCH_RESULTS = 5

interface LocalAiKnowledgeSourceOptions {
  ref: ClientBookRef
  content: ClientContentRef
  repository: LocalLibraryRepository
  getProgress: () => Promise<{ data: { chapter: string | null; fraction?: number | null } | null }>
}

function normalizedTerms(input: AiBookSearchInput): { required: string[]; any: string[] } {
  const normalize = (terms: string[] | undefined) => [...new Set((terms ?? []).map((term) => term.trim().toLocaleLowerCase()).filter(Boolean))]
  const queryTerms = input.query?.trim() ? input.query.trim().split(/\s+/) : []
  return {
    required: normalize(input.requiredTerms ?? queryTerms),
    any: normalize(input.anyTerms),
  }
}

function citation(content: ClientContentRef, chapter: AiKnowledgeChapter, startOffset: number, endOffset: number, quote: string): AiCitation {
  return {
    id: `local:${content.contentId}:${chapter.index}:${startOffset}`,
    sourceType: 'book',
    chapterIndex: chapter.index,
    chapterId: chapter.id,
    chapterTitle: chapter.title,
    chapterHref: chapter.href,
    startOffset,
    endOffset,
    excerpt: quote,
    quote,
    textBasis: 'reader',
    revisionId: content.contentId,
  }
}

function excerptAt(text: string, start: number, end: number) {
  const from = Math.max(0, start - 240)
  const to = Math.min(text.length, Math.max(end, start + 1) + 240)
  return { startOffset: from, endOffset: to, excerpt: text.slice(from, to) }
}

function plainText(markup: string): string {
  if (typeof DOMParser === 'undefined') return markup.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim()
  const document = new DOMParser().parseFromString(markup, 'text/html')
  return (document.body?.textContent ?? markup).replace(/\s+/g, ' ').trim()
}

export function createLocalAiKnowledgeSource(options: LocalAiKnowledgeSourceOptions): AiKnowledgeSource {
  let structurePromise: ReturnType<typeof readPublicationStructure> | undefined
  let activeBoundary: AiKnowledgeBoundary | undefined
  const getStructure = () => structurePromise ??= readPublicationStructure(options.repository, options.ref, new AbortController().signal)
  const getChapters = async (): Promise<AiKnowledgeChapter[]> => (await getStructure()).sections.map((section) => ({
    index: section.index,
    id: section.href ?? `chapter-${section.index}`,
    title: section.title ?? `Chapter ${section.index + 1}`,
    ...(section.href ? { href: section.href } : {}),
  }))

  async function readChapter(chapterIndex: number): Promise<{ chapter: AiKnowledgeChapter; text: string }> {
    const book = await options.repository.getBook(options.ref)
    if (book.content?.contentId !== options.content.contentId) throw new Error('Local publication revision changed')
    const chapter = (await getChapters())[chapterIndex]
    if (!chapter) throw new Error('Local chapter is not available')
    const file = await options.repository.getPublicationFile(options.ref, options.content.contentId)
    const lease = await localEpubProvider(options.content.contentId, file, { cache: true }).open(await loadFoliateEngine(), new AbortController().signal)
    try {
      const section = lease.book.sections[chapterIndex]
      const markup = await lease.book.loadSectionText?.(section?.id)
      const text = typeof markup === 'string' ? plainText(markup) : ''
      if (!text) throw new Error('Local chapter content is unavailable')
      return { chapter, text }
    } finally {
      lease.release()
    }
  }

  async function getBoundary(readingScope: AiReadingScope = 'to_here'): Promise<AiKnowledgeBoundary> {
    const chapterList = await getChapters()
    const progress = (await options.getProgress()).data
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

  return {
    kind: 'local',
    async getContext(readingScope: AiReadingScope = 'to_here'): Promise<AiKnowledgeContext> {
      const enabledTools: AiToolName[] = ['get_book_toc', 'get_chapter_content', 'search_book']
      activeBoundary = await getBoundary(readingScope)
      return { boundary: activeBoundary, enabledTools }
    },
    async getToc(startChapterIndex = 0) {
      const chapterList = await getChapters()
      const start = Math.max(0, startChapterIndex)
      const boundary = activeBoundary ?? await getBoundary()
      const maxChapterIndex = boundary.maxChapterIndex
      const visibleChapters = chapterList.slice(0, maxChapterIndex + 1)
      const page = visibleChapters.slice(start, start + 100)
      return { chapters: page, ...(start + page.length < visibleChapters.length ? { nextChapterIndex: start + page.length } : {}) }
    },
    async getChapterContent(input: AiChapterContentInput): Promise<AiChapterContentResult> {
      const boundary = activeBoundary ?? await getBoundary()
      const maxChapterIndex = boundary.maxChapterIndex
      if (input.chapterIndex < 0 || input.chapterIndex > maxChapterIndex) throw new Error('Chapter is outside the current reading scope')
      const { chapter, text } = await readChapter(input.chapterIndex)
      const startOffset = Math.max(0, Math.min(input.startOffset ?? 0, text.length))
      const endOffset = Math.min(text.length, startOffset + Math.max(1, input.maxChars ?? MAX_CHAPTER_CHARS))
      const selected = text.slice(startOffset, endOffset)
      return { chapterIndex: chapter.index, chapterTitle: chapter.title, text: selected, startOffset, endOffset, citations: [citation(options.content, chapter, startOffset, endOffset, selected)] }
    },
    async searchBook(input: AiBookSearchInput): Promise<AiBookSearchResult> {
      const chapterList = await getChapters()
      const terms = normalizedTerms(input)
      const minChapterIndex = Math.max(0, input.minChapterIndex ?? 0)
      const boundary = activeBoundary ?? await getBoundary()
      const scopeMaxChapterIndex = boundary.maxChapterIndex
      const maxChapterIndex = Math.min(scopeMaxChapterIndex, chapterList.length - 1, input.maxChapterIndex ?? chapterList.length - 1)
      const results: AiBookSearchResult['results'] = []
      for (let index = minChapterIndex; index <= maxChapterIndex && results.length < Math.min(input.limit ?? MAX_SEARCH_RESULTS, MAX_SEARCH_RESULTS); index += 1) {
        const { chapter, text } = await readChapter(index)
        const lower = text.toLocaleLowerCase()
        if (terms.required.some((term) => !lower.includes(term)) || (terms.any.length > 0 && !terms.any.some((term) => lower.includes(term)))) continue
        const firstTerm = terms.required[0] ?? terms.any[0] ?? ''
        const position = firstTerm ? lower.indexOf(firstTerm) : 0
        const excerpt = excerptAt(text, position, position + firstTerm.length)
        results.push({ chapterIndex: chapter.index, chapterTitle: chapter.title, ...excerpt, citations: [citation(options.content, chapter, excerpt.startOffset, excerpt.endOffset, excerpt.excerpt)] })
      }
      return { query: input.query?.trim() ?? [...terms.required, ...terms.any].join(' '), results }
    },
  }
}

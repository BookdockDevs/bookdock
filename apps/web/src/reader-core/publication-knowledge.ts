import { AI_TOOL_MAX_CHAPTER_CHARS, AI_TOOL_MAX_SEARCH_RESULTS, type AiBookSearchInput, type AiBookSearchResult, type AiChapterContentInput, type AiChapterContentResult, type AiCitation, type AiKnowledgeBoundary, type AiKnowledgeChapter, type AiKnowledgeContext, type AiKnowledgeSource, type AiReadingScope, type AiToolName } from '@bookdock/shared'

const MAX_CHAPTER_CHARS = AI_TOOL_MAX_CHAPTER_CHARS
const MAX_SEARCH_RESULTS = AI_TOOL_MAX_SEARCH_RESULTS

function normalizedTerms(input: AiBookSearchInput): { required: string[]; any: string[] } {
  const normalize = (terms: string[] | undefined) => [...new Set((terms ?? []).map((term) => term.trim().toLocaleLowerCase()).filter(Boolean))]
  const queryTerms = input.query?.trim() ? input.query.trim().split(/\s+/) : []
  return {
    required: normalize(input.requiredTerms ?? queryTerms),
    any: normalize(input.anyTerms),
  }
}

function citation(contentId: string, chapter: AiKnowledgeChapter, startOffset: number, endOffset: number, quote: string): AiCitation {
  return {
    id: `local:${contentId}:${chapter.index}:${startOffset}:${endOffset}`,
    sourceType: 'book',
    chapterIndex: chapter.index,
    chapterId: chapter.id,
    chapterTitle: chapter.title,
    chapterHref: chapter.href,
    startOffset,
    endOffset,
    excerpt: quote.slice(0, 240),
    quote: quote.slice(0, 600),
    textBasis: 'reader',
    revisionId: contentId,
  }
}

function matchingPassage(text: string, terms: ReturnType<typeof normalizedTerms>) {
  const lower = text.toLocaleLowerCase()
  const anchors = terms.required.length ? [terms.required[0]!] : terms.any
  for (const anchor of anchors) {
    for (let pos = lower.indexOf(anchor); pos >= 0; pos = lower.indexOf(anchor, pos + 1)) {
      const startOffset = Math.max(0, pos - Math.floor((600 - anchor.length) / 2))
      const excerpt = text.slice(startOffset, startOffset + 600)
      const passage = excerpt.toLocaleLowerCase()
      if (terms.required.every((term) => passage.includes(term)) && (!terms.any.length || terms.any.some((term) => passage.includes(term)))) {
        return { startOffset, endOffset: startOffset + excerpt.length, excerpt }
      }
    }
  }
}

export function createPublicationKnowledge(
  contentId: string,
  getChapters: (signal?: AbortSignal) => Promise<AiKnowledgeChapter[]>,
  readChapter: (index: number, signal?: AbortSignal) => Promise<{ chapter: AiKnowledgeChapter; text: string }>,
  getBoundary: (scope?: AiReadingScope, signal?: AbortSignal) => Promise<AiKnowledgeBoundary>,
): AiKnowledgeSource {
  let activeBoundary: AiKnowledgeBoundary | undefined
  return {
    kind: 'local',
    async getContext(readingScope: AiReadingScope = 'to_here', signal?: AbortSignal): Promise<AiKnowledgeContext> {
      const enabledTools: AiToolName[] = ['get_book_toc', 'get_chapter_content', 'search_book']
      activeBoundary = await getBoundary(readingScope, signal)
      return { boundary: activeBoundary, enabledTools }
    },
    async getToc(startChapterIndex = 0, signal?: AbortSignal) {
      signal?.throwIfAborted()
      const chapterList = await getChapters(signal)
      const start = Math.max(0, startChapterIndex)
      const boundary = activeBoundary ?? await getBoundary(undefined, signal)
      const maxChapterIndex = boundary.maxChapterIndex
      const visibleChapters = chapterList.filter((chapter) => chapter.index <= maxChapterIndex)
      const page = visibleChapters.slice(start, start + 100)
      return { chapters: page, ...(start + page.length < visibleChapters.length ? { nextChapterIndex: start + page.length } : {}) }
    },
    async getChapterContent(input: AiChapterContentInput, signal?: AbortSignal): Promise<AiChapterContentResult> {
      signal?.throwIfAborted()
      const boundary = activeBoundary ?? await getBoundary(undefined, signal)
      const maxChapterIndex = boundary.maxChapterIndex
      if (input.chapterIndex < 0 || input.chapterIndex > maxChapterIndex) throw new Error('Chapter is outside the current reading scope')
      const { chapter, text } = await readChapter(input.chapterIndex, signal)
      const requestedStart = input.startOffset !== undefined && Number.isFinite(input.startOffset) ? Math.trunc(input.startOffset) : 0
      const startOffset = Math.max(0, Math.min(requestedStart, text.length))
      const requestedMaxChars = input.maxChars !== undefined && Number.isFinite(input.maxChars)
        ? Math.min(MAX_CHAPTER_CHARS, Math.max(1, Math.trunc(input.maxChars)))
        : MAX_CHAPTER_CHARS
      const endOffset = Math.min(text.length, startOffset + requestedMaxChars)
      const selected = text.slice(startOffset, endOffset)
      return { chapterIndex: chapter.index, chapterTitle: chapter.title, text: selected, startOffset, endOffset, citations: [citation(contentId, chapter, startOffset, endOffset, selected)] }
    },
    async searchBook(input: AiBookSearchInput, signal?: AbortSignal): Promise<AiBookSearchResult> {
      signal?.throwIfAborted()
      const chapterList = await getChapters(signal)
      const terms = normalizedTerms(input)
      const minChapterIndex = Math.max(0, input.minChapterIndex ?? 0)
      const boundary = activeBoundary ?? await getBoundary(undefined, signal)
      const scopeMaxChapterIndex = boundary.maxChapterIndex
      const maxChapterIndex = Math.min(scopeMaxChapterIndex, input.maxChapterIndex ?? scopeMaxChapterIndex)
      const requestedLimit = input.limit !== undefined && Number.isFinite(input.limit) ? Math.trunc(input.limit) : MAX_SEARCH_RESULTS
      const limit = Math.min(Math.max(1, requestedLimit), MAX_SEARCH_RESULTS)
      const results: AiBookSearchResult['results'] = []
      for (const { index } of chapterList) {
        if (index < minChapterIndex) continue
        if (index > maxChapterIndex || results.length >= limit) break
        signal?.throwIfAborted()
        const { chapter, text } = await readChapter(index, signal)
        const excerpt = matchingPassage(text, terms)
        if (!excerpt) continue
        results.push({ chapterIndex: chapter.index, chapterTitle: chapter.title, ...excerpt, citations: [citation(contentId, chapter, excerpt.startOffset, excerpt.endOffset, excerpt.excerpt)] })
      }
      return { query: input.query?.trim() ?? [...terms.required, ...terms.any].join(' '), results }
    },
  }
}

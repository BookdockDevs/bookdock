import { AI_TOOL_MAX_CHAPTER_CHARS, AI_TOOL_MAX_RESULT_CHARS, type AiBookSearchInput, type AiBookSearchResult, type AiChapterContentResult, type AiKnowledgeChapter, type AiKnowledgeSource, type AiToolCallRequest, type AiToolExecutionResult } from '@bookdock/shared'

function parseArguments(raw: string): Record<string, unknown> {
  try {
    const value: unknown = JSON.parse(raw)
    return value && typeof value === 'object' && !Array.isArray(value) ? value as Record<string, unknown> : {}
  } catch {
    return {}
  }
}

function integerInRange(value: unknown, min: number, max: number): number | undefined {
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= min && value <= max ? value : undefined
}

function stringTerms(value: unknown): string[] | null | undefined {
  if (value === undefined) return undefined
  if (!Array.isArray(value) || value.length > 8) return null
  const terms: string[] = []
  for (const item of value) {
    if (typeof item !== 'string') return null
    const term = item.trim()
    if (!term || term.length > 100) return null
    terms.push(term)
  }
  return terms
}

function errorResult(message: string): AiToolExecutionResult {
  return { content: JSON.stringify({ error: message }) }
}

function shrinkChapterResult(result: AiChapterContentResult, text: string): AiChapterContentResult & { truncated?: boolean } {
  const truncated = text.length < result.text.length
  const endOffset = result.startOffset + text.length
  const citations = text.length > 0
    ? result.citations.map((citation) => ({
        ...citation,
        endOffset,
        quote: text.slice(0, 600),
        excerpt: text.slice(0, 240),
      }))
    : []
  return {
    ...result,
    text,
    endOffset,
    citations,
    ...(truncated ? { truncated: true } : {}),
  }
}

// Leave room for the numbered manifest appended by the conversation loop.
const PASSAGE_BUDGET = AI_TOOL_MAX_RESULT_CHARS - 768

function boundChapterResult(result: AiChapterContentResult): AiToolExecutionResult {
  if (JSON.stringify(result).length <= PASSAGE_BUDGET) {
    return { content: JSON.stringify(result), citations: result.citations }
  }
  let low = 0
  let high = result.text.length
  while (low < high) {
    const middle = Math.ceil((low + high) / 2)
    if (JSON.stringify(shrinkChapterResult(result, result.text.slice(0, middle))).length <= PASSAGE_BUDGET) {
      low = middle
    } else {
      high = middle - 1
    }
  }
  const bounded = shrinkChapterResult(result, result.text.slice(0, low))
  return { content: JSON.stringify(bounded), citations: bounded.citations }
}

function boundSearchResult(result: AiBookSearchResult): AiToolExecutionResult {
  if (JSON.stringify(result).length <= PASSAGE_BUDGET) {
    return { content: JSON.stringify(result), citations: result.results.flatMap((item) => item.citations) }
  }
  let results = result.results
  const truncated = true
  const payload = () => ({ ...result, results, ...(truncated ? { truncated: true } : {}) })
  while (results.length > 0 && JSON.stringify(payload()).length > PASSAGE_BUDGET) {
    results = results.slice(0, -1)
  }
  if (results.length === 0 && JSON.stringify(payload()).length > PASSAGE_BUDGET) {
    return { content: JSON.stringify({ query: result.query, results: [], truncated: true }) }
  }
  return { content: JSON.stringify(payload()), citations: results.flatMap((item) => item.citations) }
}

function boundTocResult(result: { chapters: AiKnowledgeChapter[]; nextChapterIndex?: number }, start: number): AiToolExecutionResult {
  let chapters = result.chapters
  let nextChapterIndex = result.nextChapterIndex
  while (chapters.length > 0 && JSON.stringify({ chapters, ...(nextChapterIndex === undefined ? {} : { nextChapterIndex }) }).length > AI_TOOL_MAX_RESULT_CHARS) {
    chapters = chapters.slice(0, -1)
    nextChapterIndex = start + chapters.length
  }
  return { content: JSON.stringify({ chapters, ...(nextChapterIndex === undefined ? {} : { nextChapterIndex }) }) }
}

export async function executeLocalAiTool(source: AiKnowledgeSource, call: AiToolCallRequest, signal?: AbortSignal): Promise<AiToolExecutionResult> {
  signal?.throwIfAborted()
  const args = parseArguments(call.arguments)
  if (call.name === 'get_book_toc') {
    const start = args.startChapterIndex === undefined ? 0 : integerInRange(args.startChapterIndex, 0, Number.MAX_SAFE_INTEGER)
    if (start === undefined) return errorResult('Invalid TOC start: expected a non-negative integer.')
    return boundTocResult(await source.getToc(start, signal), start)
  }
  if (call.name === 'get_chapter_content') {
    const chapterIndex = integerInRange(args.chapterIndex, 0, Number.MAX_SAFE_INTEGER)
    if (chapterIndex === undefined) return errorResult('Invalid chapterIndex: expected a non-negative integer.')
    const startOffset = args.startOffset === undefined ? undefined : integerInRange(args.startOffset, 0, Number.MAX_SAFE_INTEGER)
    const maxChars = args.maxChars === undefined ? undefined : integerInRange(args.maxChars, 1, AI_TOOL_MAX_CHAPTER_CHARS)
    if ((args.startOffset !== undefined && startOffset === undefined) || (args.maxChars !== undefined && maxChars === undefined)) {
      return errorResult(`Invalid chapter range: expected a non-negative startOffset and maxChars between 1 and ${AI_TOOL_MAX_CHAPTER_CHARS}.`)
    }
    const result = await source.getChapterContent({
      chapterIndex,
      ...(startOffset !== undefined ? { startOffset } : {}),
      ...(maxChars !== undefined ? { maxChars } : {}),
    }, signal)
    signal?.throwIfAborted()
    return boundChapterResult(result)
  }
  if (call.name === 'search_book') {
    const query = args.query
    if (query !== undefined && (typeof query !== 'string' || !query.trim() || query.trim().length > 500)) {
      return errorResult('Invalid query: provide a non-empty phrase or bounded keyword lists.')
    }
    const requiredTerms = stringTerms(args.requiredTerms)
    const anyTerms = stringTerms(args.anyTerms)
    if (requiredTerms === null || anyTerms === null) {
      return errorResult('Invalid query: provide a non-empty phrase or bounded keyword lists.')
    }
    const normalizedQuery = typeof query === 'string' ? query.trim() : undefined
    if (!normalizedQuery && !requiredTerms?.length && !anyTerms?.length) {
      return errorResult('Invalid query: provide a non-empty phrase or bounded keyword lists.')
    }
    const minChapterIndex = args.minChapterIndex === undefined ? undefined : integerInRange(args.minChapterIndex, 0, 1_000_000)
    const maxChapterIndex = args.maxChapterIndex === undefined ? undefined : integerInRange(args.maxChapterIndex, 0, 1_000_000)
    if ((args.minChapterIndex !== undefined && minChapterIndex === undefined) || (args.maxChapterIndex !== undefined && maxChapterIndex === undefined)) {
      return errorResult('Invalid chapter range: use non-negative integer TOC indices, at most 1000000.')
    }
    if (minChapterIndex !== undefined && maxChapterIndex !== undefined && minChapterIndex > maxChapterIndex) {
      return errorResult('Invalid chapter range: minChapterIndex must not exceed maxChapterIndex.')
    }
    const input: AiBookSearchInput = {
      ...(normalizedQuery ? { query: normalizedQuery } : {}),
      ...(requiredTerms?.length ? { requiredTerms } : {}),
      ...(anyTerms?.length ? { anyTerms } : {}),
      ...(minChapterIndex !== undefined ? { minChapterIndex } : {}),
      ...(maxChapterIndex !== undefined ? { maxChapterIndex } : {}),
    }
    const result = await source.searchBook(input, signal)
    signal?.throwIfAborted()
    return boundSearchResult(result)
  }
  return { content: JSON.stringify({ error: `Unsupported local AI tool: ${call.name}` }) }
}

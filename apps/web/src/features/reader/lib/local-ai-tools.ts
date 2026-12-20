import type { AiKnowledgeSource, AiToolCallRequest, AiToolExecutionResult } from '@bookdock/shared'

function parseArguments(raw: string): Record<string, unknown> {
  try {
    const value: unknown = JSON.parse(raw)
    return value && typeof value === 'object' && !Array.isArray(value) ? value as Record<string, unknown> : {}
  } catch {
    return {}
  }
}

function integer(value: unknown, fallback?: number): number | undefined {
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= 0 ? value : fallback
}

export async function executeLocalAiTool(source: AiKnowledgeSource, call: AiToolCallRequest): Promise<AiToolExecutionResult> {
  const args = parseArguments(call.arguments)
  if (call.name === 'get_book_toc') {
    return { content: JSON.stringify(await source.getToc(integer(args.startChapterIndex, 0))) }
  }
  if (call.name === 'get_chapter_content') {
    const result = await source.getChapterContent({
      chapterIndex: integer(args.chapterIndex, 0)!,
      ...(integer(args.startOffset) !== undefined ? { startOffset: integer(args.startOffset) } : {}),
      ...(integer(args.maxChars) !== undefined ? { maxChars: integer(args.maxChars) } : {}),
    })
    return { content: JSON.stringify(result), citations: result.citations }
  }
  if (call.name === 'search_book') {
    const result = await source.searchBook({
      ...(typeof args.query === 'string' ? { query: args.query } : {}),
      ...(Array.isArray(args.requiredTerms) ? { requiredTerms: args.requiredTerms.filter((term): term is string => typeof term === 'string') } : {}),
      ...(Array.isArray(args.anyTerms) ? { anyTerms: args.anyTerms.filter((term): term is string => typeof term === 'string') } : {}),
      ...(integer(args.minChapterIndex) !== undefined ? { minChapterIndex: integer(args.minChapterIndex) } : {}),
      ...(integer(args.maxChapterIndex) !== undefined ? { maxChapterIndex: integer(args.maxChapterIndex) } : {}),
      ...(integer(args.limit) !== undefined ? { limit: integer(args.limit) } : {}),
    })
    return { content: JSON.stringify(result), citations: result.results.flatMap((item) => item.citations) }
  }
  return { content: JSON.stringify({ error: `Unsupported local AI tool: ${call.name}` }) }
}

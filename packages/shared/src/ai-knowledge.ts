import type { AiReadingScope, AiToolName } from './constants'
import type { AiCitation } from './contract'

export interface AiKnowledgeChapter {
  index: number
  id: string
  title: string
  href?: string
}

export interface AiKnowledgeBoundary {
  readingScope: AiReadingScope
  minChapterIndex: number
  maxChapterIndex: number
  currentChapterIndex: number
}

export interface AiKnowledgeContext {
  boundary: AiKnowledgeBoundary
  enabledTools: AiToolName[]
}

export interface AiChapterContentInput {
  chapterIndex: number
  startOffset?: number
  maxChars?: number
}

export interface AiChapterContentResult {
  chapterIndex: number
  chapterTitle: string
  text: string
  startOffset: number
  endOffset: number
  citations: AiCitation[]
}

export interface AiBookSearchInput {
  query?: string
  requiredTerms?: string[]
  anyTerms?: string[]
  minChapterIndex?: number
  maxChapterIndex?: number
  limit?: number
}

export interface AiBookSearchResult {
  query: string
  results: Array<{
    chapterIndex: number
    chapterTitle: string
    startOffset: number
    endOffset: number
    excerpt: string
    citations: AiCitation[]
  }>
}

export interface AiKnowledgeSource {
  readonly kind: 'local' | 'server'
  getContext(readingScope?: AiReadingScope): Promise<AiKnowledgeContext>
  getToc(startChapterIndex?: number): Promise<{ chapters: AiKnowledgeChapter[]; nextChapterIndex?: number }>
  getChapterContent(input: AiChapterContentInput): Promise<AiChapterContentResult>
  searchBook(input: AiBookSearchInput): Promise<AiBookSearchResult>
}

export interface AiToolCallRequest {
  id: string
  name: AiToolName
  arguments: string
}

export interface AiToolLoopMessage {
  role: 'system' | 'user' | 'assistant' | 'tool'
  content: string
  toolCalls?: AiToolCallRequest[]
  toolCallId?: string
  name?: AiToolName
}

export interface AiModelTurnRequest {
  messages: AiToolLoopMessage[]
  tools: AiToolName[]
}

export interface AiModelTurnResponse {
  text: string
  toolCalls: AiToolCallRequest[]
  completed: boolean
}

export interface AiToolExecutionResult {
  content: string
  citations?: AiCitation[]
}

export interface AiToolLoopOptions {
  messages: AiToolLoopMessage[]
  tools: AiToolName[]
  modelTurn: (request: AiModelTurnRequest) => Promise<AiModelTurnResponse>
  executeTool: (call: AiToolCallRequest) => Promise<AiToolExecutionResult>
  maxSteps?: number
  maxCalls?: number
}

export interface AiToolLoopResult {
  content: string
  messages: AiToolLoopMessage[]
  citations: AiCitation[]
  steps: number
  calls: number
}

export async function runAiToolLoop(options: AiToolLoopOptions): Promise<AiToolLoopResult> {
  const maxSteps = options.maxSteps ?? 12
  const maxCalls = options.maxCalls ?? 24
  const messages = options.messages.slice()
  const citations: AiCitation[] = []
  let content = ''
  let calls = 0
  let steps = 0
  while (steps < maxSteps && calls < maxCalls) {
    steps += 1
    const response = await options.modelTurn({ messages: messages.slice(), tools: options.tools.slice() })
    content += response.text
    if (response.toolCalls.length === 0 || response.completed) break
    const accepted = response.toolCalls.slice(0, maxCalls - calls)
    messages.push({ role: 'assistant', content: response.text, toolCalls: accepted })
    for (const call of accepted) {
      calls += 1
      const result = await options.executeTool(call)
      messages.push({ role: 'tool', content: result.content, toolCallId: call.id, name: call.name })
      for (const citation of result.citations ?? []) {
        if (!citations.some((existing) => existing.id === citation.id)) citations.push(citation)
      }
    }
  }
  return { content, messages, citations, steps, calls }
}

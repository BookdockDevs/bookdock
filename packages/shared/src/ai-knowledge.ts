import { boundAiHistory, buildAiContextContent, consumedPromptVariables, promptValues, withAiToolCitationManifest } from './ai-citations'
import { expandAiPrompt } from './ai-prompts'
import { AI_CORE_SYSTEM_PROMPT, AI_CORE_TOOL_SYSTEM_PROMPT, AI_MAX_CONTEXT_CHARS, AI_TOOL_MAX_CALLS, AI_TOOL_MAX_RESULT_CHARS, AI_TOOL_MAX_STEPS, AI_TOOL_MAX_TOTAL_RESULT_CHARS, type AiReadingScope, type AiToolName } from './constants'
import type { AiCitation, AiLocalChatReq } from './contract'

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
  getContext(readingScope?: AiReadingScope, signal?: AbortSignal): Promise<AiKnowledgeContext>
  getToc(startChapterIndex?: number, signal?: AbortSignal): Promise<{ chapters: AiKnowledgeChapter[]; nextChapterIndex?: number }>
  getChapterContent(input: AiChapterContentInput, signal?: AbortSignal): Promise<AiChapterContentResult>
  searchBook(input: AiBookSearchInput, signal?: AbortSignal): Promise<AiBookSearchResult>
}

export interface AiToolCallRequest {
  id: string
  name: AiToolName
  arguments: string
  thoughtSignature?: string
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
  initialCitations?: AiCitation[]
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

export function prepareLocalAiMessages(input: AiLocalChatReq, tools: AiToolName[]) {
  const built = buildAiContextContent(input.context, consumedPromptVariables(input.prompt, input.context))
  const system = [input.assistantModePrompt?.trim(), AI_CORE_SYSTEM_PROMPT, tools.length ? AI_CORE_TOOL_SYSTEM_PROMPT : ''].filter(Boolean).join('\n\n')
  const prompt = expandAiPrompt(input.prompt.trim(), promptValues(input.context, true))
  const content = [built.content, prompt].filter(Boolean).join('\n\n')
  // Reject an oversized attachment before sending a partial passage or manifest.
  if (content.length > AI_MAX_CONTEXT_CHARS) throw new RangeError('AI context exceeds the safe request envelope')
  const messages: AiToolLoopMessage[] = [
    { role: 'system', content: system },
    ...boundAiHistory(input.history ?? []).map(({ role, content }) => ({ role, content })),
    { role: 'user', content },
  ]
  return { messages, receipt: built.receipt, initialCitations: built.citations }
}

type Action = { model: AiModelTurnRequest } | { tool: AiToolCallRequest }

// Native and Web hosts supply transport and publication I/O between identical steps.
export function* aiToolSteps(options: Omit<AiToolLoopOptions, 'modelTurn' | 'executeTool'>):
  Generator<Action, AiToolLoopResult, AiModelTurnResponse | AiToolExecutionResult> {
  const maxSteps = options.maxSteps ?? AI_TOOL_MAX_STEPS
  const maxCalls = options.maxCalls ?? AI_TOOL_MAX_CALLS
  const messages = options.messages.slice()
  const citations = [...(options.initialCitations ?? [])]
  let content = ''
  let calls = 0
  let steps = 0
  let remaining = AI_TOOL_MAX_TOTAL_RESULT_CHARS
  let closed = !options.tools.length || maxSteps <= 0 || maxCalls <= 0
  while (true) {
    const response = yield { model: { messages: messages.slice(), tools: closed ? [] : options.tools.slice() } }
    if (!('toolCalls' in response)) throw new Error('Missing AI turn')
    steps++
    content += response.text
    if (!response.toolCalls.length) {
      if (!response.completed || !response.text.trim()) throw new Error('AI turn was interrupted')
      return { content, messages, citations, steps, calls }
    }
    if (closed) throw new Error('AI requested tools after closure')
    const accepted = response.toolCalls.slice(0, maxCalls - calls)
    if (accepted.some((call) => !options.tools.includes(call.name))) throw new Error('AI requested a disabled tool')
    messages.push({ role: 'assistant', content: response.text, toolCalls: accepted })
    for (const call of accepted) {
      let value = ''
      if (!closed) {
        calls++
        const result = yield { tool: call }
        if (!('content' in result)) throw new Error('Missing tool result')
        const next = citations.slice()
        for (const citation of result.citations ?? []) {
          if (!next.some((existing) => existing.id === citation.id)) next.push(citation)
        }
        const rendered = withAiToolCitationManifest(result.content, result.citations, next)
        if (rendered.length <= Math.min(remaining, AI_TOOL_MAX_RESULT_CHARS)) {
          value = rendered
          citations.push(...next.slice(citations.length))
        } else closed = true
      }
      if (closed) value = 'Tool result budget exhausted.'.slice(0, remaining)
      remaining -= value.length
      messages.push({ role: 'tool', content: value, toolCallId: call.id, name: call.name })
      if (!remaining) closed = true
    }
    closed ||= steps >= maxSteps || calls >= maxCalls
    if (closed) messages.push({ role: 'user', content: 'Tool use is closed. Answer the original question from the supplied evidence and cite only its manifest. State any missing evidence.' })
  }
}

export async function runAiToolLoop(options: AiToolLoopOptions): Promise<AiToolLoopResult> {
  const loop = aiToolSteps(options)
  let next = loop.next()
  while (!next.done) {
    const action = next.value
    next = loop.next('model' in action ? await options.modelTurn(action.model) : await options.executeTool(action.tool))
  }
  return next.value
}

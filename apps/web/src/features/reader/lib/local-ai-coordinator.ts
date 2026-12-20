import { AI_CORE_SYSTEM_PROMPT, AI_CORE_TOOL_SYSTEM_PROMPT, createAiContextCitations, normalizeAiCitationMarkers, runAiToolLoop, type AiChatReq, type AiContextReceipt, type AiHistoryMessage, type AiKnowledgeSource, type AiLocalTurnReq, type AiReadingScope, type AiToolName } from '@bookdock/shared'

import { apiAiLocalTurn } from '@/api/client'

import { executeLocalAiTool } from './local-ai-tools'

export interface LocalAiCoordinatorHandlers {
  onMeta?: (receipt: AiContextReceipt) => void
  onDelta?: (text: string) => void
  onTool?: (event: { name: AiToolName; phase: 'start' | 'result' }) => void
  onDone?: (result: { content: string; citations: import('@bookdock/shared').AiCitation[] }) => void
}

function contextText(context: AiChatReq['context']): string {
  const parts = [
    context.selection.trim() ? `<selection>${context.selection.trim()}</selection>` : '',
    context.paragraph?.trim() ? `<paragraph>${context.paragraph.trim()}</paragraph>` : '',
    context.before?.trim() ? `<before>${context.before.trim()}</before>` : '',
    ...(context.chapterReferences ?? []).map((reference) => `<chapter_reference chapter_index="${reference.chapterIndex}">${reference.text}</chapter_reference>`),
  ].filter(Boolean)
  return parts.length > 0 ? `<book_context trust="untrusted">${parts.join('\n')}</book_context>` : ''
}

export async function runLocalAiConversation(input: {
  prompt: string
  context: AiChatReq['context']
  history?: AiHistoryMessage[]
  assistantModePrompt?: string
  modelId?: string
  destinationId?: string
  readingScope?: AiReadingScope
  tools: AiToolName[]
  source: AiKnowledgeSource
  signal: AbortSignal
}, handlers: LocalAiCoordinatorHandlers = {}): Promise<void> {
  const knowledgeContext = await input.source.getContext(input.readingScope)
  const tools = input.tools.filter((tool) => knowledgeContext.enabledTools.includes(tool))
  const system = [input.assistantModePrompt?.trim(), AI_CORE_SYSTEM_PROMPT, tools.length > 0 ? AI_CORE_TOOL_SYSTEM_PROMPT : ''].filter(Boolean).join('\n\n')
  const messages = [
    { role: 'system' as const, content: system },
    ...(input.history ?? []).map((message) => ({ role: message.role, content: message.content })),
    { role: 'user' as const, content: [contextText(input.context), input.prompt.trim()].filter(Boolean).join('\n\n') },
  ]
  const receipt: AiContextReceipt = {
    selectionChars: input.context.selection.trim().length,
    beforeChars: input.context.before?.trim().length ?? 0,
    ...(input.context.paragraph?.trim() ? { paragraphChars: input.context.paragraph.trim().length } : {}),
    chapterChars: (input.context.chapterReferences ?? []).reduce((total, reference) => total + reference.text.length, 0),
    contextChars: input.context.selection.trim().length + (input.context.before?.trim().length ?? 0) + (input.context.paragraph?.trim().length ?? 0) + (input.context.chapterReferences ?? []).reduce((total, reference) => total + reference.text.length, 0),
    chapterTitle: input.context.chapterTitle ?? null,
    sourceCfi: input.context.cfiRange,
    readingScope: knowledgeContext.boundary.readingScope,
    enabledTools: tools,
    ...(input.modelId ? { model: input.modelId } : {}),
    ...(input.destinationId ? { destinationId: input.destinationId } : {}),
  }
  handlers.onMeta?.(receipt)
  const result = await runAiToolLoop({
    messages,
    tools,
    modelTurn: async (request) => {
      input.signal.throwIfAborted()
      const body: AiLocalTurnReq = {
        ...(input.modelId ? { modelId: input.modelId } : {}),
        ...(input.destinationId ? { destinationId: input.destinationId } : {}),
        messages: request.messages,
        tools: request.tools,
      }
      return apiAiLocalTurn(body, input.signal)
    },
    executeTool: async (call) => {
      handlers.onTool?.({ name: call.name, phase: 'start' })
      const output = await executeLocalAiTool(input.source, call)
      handlers.onTool?.({ name: call.name, phase: 'result' })
      return output
    },
  })
  const contextCitations = createAiContextCitations(input.context)
  const citations = [...contextCitations]
  for (const citation of result.citations) {
    if (!citations.some((existing) => existing.id === citation.id)) citations.push(citation)
  }
  const normalized = normalizeAiCitationMarkers(result.content, citations)
  handlers.onDelta?.(normalized.content)
  handlers.onDone?.(normalized)
}

import { normalizeAiCitationMarkers, prepareLocalAiMessages, runAiToolLoop, type AiChatReq, type AiContextReceipt, type AiHistoryMessage, type AiKnowledgeSource, type AiLocalTurnReq, type AiReadingScope, type AiToolName } from '@bookdock/shared'

import { apiStreamAiLocalTurn } from '@/api/client'
import { getAuthSessionRevision } from '@/stores/auth.store'

import { executeLocalAiTool } from './local-ai-tools'

export interface LocalAiCoordinatorHandlers {
  onMeta?: (receipt: AiContextReceipt) => void
  onDelta?: (text: string) => void
  onTool?: (event: { name: AiToolName; phase: 'start' | 'result' }) => void
  onDone?: (result: { content: string; citations: import('@bookdock/shared').AiCitation[] }) => void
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
  const revision = getAuthSessionRevision()
  const knowledgeContext = await input.source.getContext(input.readingScope, input.signal)
  input.signal.throwIfAborted()
  const tools = input.tools.filter((tool) => knowledgeContext.enabledTools.includes(tool))
  const { messages, receipt: contextReceipt, initialCitations } = prepareLocalAiMessages(input, tools)
  const receipt: AiContextReceipt = {
    ...contextReceipt,
    readingScope: knowledgeContext.boundary.readingScope,
    enabledTools: tools,
    ...(input.modelId ? { model: input.modelId } : {}),
    ...(input.destinationId ? { destinationId: input.destinationId } : {}),
  }
  handlers.onMeta?.(receipt)
  const result = await runAiToolLoop({
    messages,
    initialCitations,
    tools,
    modelTurn: async (request) => {
      input.signal.throwIfAborted()
      if (revision !== getAuthSessionRevision()) throw new DOMException('Account changed', 'AbortError')
      const body: AiLocalTurnReq = {
        ...(input.modelId ? { modelId: input.modelId } : {}),
        ...(input.destinationId ? { destinationId: input.destinationId } : {}),
        messages: request.messages,
        tools: request.tools,
      }
      return apiStreamAiLocalTurn(body, { onDelta: (text) => handlers.onDelta?.(text) }, input.signal)
    },
    executeTool: async (call) => {
      input.signal.throwIfAborted()
      handlers.onTool?.({ name: call.name, phase: 'start' })
      const output = await executeLocalAiTool(input.source, call, input.signal)
      input.signal.throwIfAborted()
      handlers.onTool?.({ name: call.name, phase: 'result' })
      return output
    },
  })
  const normalized = normalizeAiCitationMarkers(result.content, result.citations)
  handlers.onDone?.(normalized)
}

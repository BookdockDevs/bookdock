import { normalizeAiCitationMarkers } from './ai-citations'
import { aiToolSteps, prepareLocalAiMessages, type AiModelTurnResponse, type AiToolExecutionResult } from './ai-knowledge'
import { AI_TOOLS, mergeToolCall, parseUpstreamEvent, providerCompleted, providerRequestBody, type AiToolCall, type ProviderStatus } from './ai-provider'
import { normalizeAiToolName, type AiReadingScope, type AiToolName } from './constants'
import type { AiLocalChatReq, AiProtocol } from './contract'

interface NativeInput extends AiLocalChatReq {
  enabledTools: AiToolName[]
  readingScope: AiReadingScope
  revisionId: string
  protocol?: AiProtocol
}

// Only JSON crosses JavaScriptCore. Swift owns credentials, accounts, HTTP and cancellation.
export function start(raw: string) {
  const input: NativeInput = JSON.parse(raw)
  const tools = (['get_book_toc', 'get_chapter_content', 'search_book'] as const)
    .filter((name) => input.enabledTools.includes(name))
  const prepared = prepareLocalAiMessages(input, tools)
  const loop = aiToolSteps({ ...prepared, tools })
  const receipt = { ...prepared.receipt, enabledTools: tools, readingScope: input.readingScope, model: input.modelId }
  const calls = new Map<number, AiToolCall>()
  let text = ''
  let completed = false
  let serial = 0
  let signature: string | undefined
  function advance(result?: AiModelTurnResponse | AiToolExecutionResult) {
    const next = result ? loop.next(result) : loop.next()
    if (next.done) {
      const answer = normalizeAiCitationMarkers(next.value.content, next.value.citations)
      return JSON.stringify({ answer: { ...answer, receipt, citations: answer.citations.map((c) => ({ ...c, revisionId: input.revisionId })) } })
    }
    if ('tool' in next.value) return JSON.stringify(next.value)
    const { messages, tools: allowed } = next.value.model
    text = ''
    completed = false
    calls.clear()
    signature = undefined
    const model = input.modelId!
    const body = input.protocol
      ? providerRequestBody({ protocol: input.protocol, model }, messages,
        AI_TOOLS.filter((tool) => allowed.includes(tool.name)), 4096)
      : { messages, tools: allowed, modelId: model, destinationId: input.destinationId }
    return JSON.stringify({ body })
  }
  return {
    next: (json: string) => advance(json ? JSON.parse(json) : undefined),
    event(json: string) {
      const status: ProviderStatus = JSON.parse(json)
      if (!input.protocol || status.error || status.type === 'error') throw new Error('AI stream failed')
      completed ||= providerCompleted(status)
      const parsed = parseUpstreamEvent(json, input.protocol)
      text += parsed?.text ?? ''
      for (const delta of parsed?.toolCalls ?? []) mergeToolCall(calls, delta, () => 'call-' + ++serial)
      signature = parsed?.detachedThoughtSignature ?? signature
      const last = [...calls.values()].at(-1)
      if (signature && last) {
        last.thoughtSignature ??= signature
        signature = undefined
      }
      return parsed?.text ?? ''
    },
    finish() {
      const toolCalls = [...calls.values()].map((call) => {
        const name = normalizeAiToolName(call.name)
        if (!name) throw new Error('Unknown book tool')
        return { ...call, name }
      })
      return JSON.stringify({ text, completed, toolCalls })
    },
  }
}

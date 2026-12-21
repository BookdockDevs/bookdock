import { AI_TOOL_MAX_CHAPTER_CHARS, AI_TOOL_MAX_RESULT_CHARS, type AiToolName } from './constants'
import type { AiToolLoopMessage } from './ai-knowledge'
import type { AiProtocol } from './contract'

export const AI_TOOL_DEFAULT_TIMEOUT_MS = 120_000

export interface AiToolDefinition {
  name: AiToolName
  description: string
  parameters: Record<string, unknown>
  readOnly: true
  parallelSafe: boolean
  timeoutMs: number
  maxResultChars: number
}

export interface AiToolCall {
  id: string
  name: string
  arguments: string
  thoughtSignature?: string
}

export const AI_TOOLS: readonly AiToolDefinition[] = [
  {
    name: 'get_book_toc',
    description: 'Read the visible table of contents of the current book. The server hides chapters beyond the current reading boundary and returns metadata only, not chapter text. TOC metadata has no citation sources; do not add citation markers to directory counts or titles.',
    readOnly: true,
    parallelSafe: true,
    timeoutMs: AI_TOOL_DEFAULT_TIMEOUT_MS,
    maxResultChars: AI_TOOL_MAX_RESULT_CHARS,
    parameters: {
      type: 'object',
      properties: { startChapterIndex: { type: 'integer', minimum: 0, description: 'Continue from nextChapterIndex only when the previous TOC exceeded the output budget.' } },
      additionalProperties: false,
    },
  },
  {
    name: 'get_chapter_content',
    description: 'Read one chapter from the current book by its zero-based chapter index. The server rejects chapters beyond the current reading boundary. Use get_book_toc first when the index is unknown. Supply startOffset and maxChars to read around a search hit or continue a truncated chapter.',
    readOnly: true,
    parallelSafe: true,
    timeoutMs: AI_TOOL_DEFAULT_TIMEOUT_MS,
    maxResultChars: AI_TOOL_MAX_RESULT_CHARS,
    parameters: {
      type: 'object',
      properties: {
        chapterIndex: { type: 'integer', minimum: 0, description: 'Zero-based chapter index from the table of contents.' },
        startOffset: { type: 'integer', minimum: 0, description: 'Start character offset in server chapter text; use the search hit offset, minus some context if needed.' },
        maxChars: { type: 'integer', minimum: 1, maximum: AI_TOOL_MAX_CHAPTER_CHARS, description: 'Maximum characters to return. Prefer 2000 for inspecting a hit.' },
      },
      required: ['chapterIndex'],
      additionalProperties: false,
    },
  },
  {
    name: 'search_book',
    description: 'Search the current book using a focused phrase or keyword conditions. All requiredTerms and at least one anyTerms must occur within a 600-character passage. Avoid whole natural-language questions. If evidence is insufficient, change terms or read around a returned offset. Results include chapter and position metadata; the server applies the current reading-position spoiler boundary.',
    readOnly: true,
    parallelSafe: true,
    timeoutMs: AI_TOOL_DEFAULT_TIMEOUT_MS,
    maxResultChars: AI_TOOL_MAX_RESULT_CHARS,
    parameters: {
      type: 'object',
      properties: {
        query: { type: 'string', minLength: 1, maxLength: 500, description: 'Optional focused phrase; exact matches rank first. Provide query or at least one term.' },
        requiredTerms: { type: 'array', maxItems: 8, items: { type: 'string', minLength: 1, maxLength: 100 }, description: 'Every term must occur near the others, e.g. character names. Relax these if no passages match.' },
        anyTerms: { type: 'array', maxItems: 8, items: { type: 'string', minLength: 1, maxLength: 100 }, description: 'At least one term must occur, e.g. alternative clues or synonyms.' },
        minChapterIndex: { type: 'integer', minimum: 0, maximum: 1_000_000, description: 'Inclusive zero-based TOC index to start searching. Omit to start at the allowed reading boundary. Use ranges to inspect middle or later chapters rather than repeatedly retrieving opening passages.' },
        maxChapterIndex: { type: 'integer', minimum: 0, maximum: 1_000_000, description: 'Inclusive zero-based TOC index to end searching. Omit to search through the allowed reading boundary. Set minChapterIndex and maxChapterIndex to the same index to search a single chapter. The server always enforces reading permissions.' },
      },
      additionalProperties: false,
    },
  },
  {
    name: 'list_annotations',
    description: 'List the current user\'s highlights, notes, and bookmarks in the current book. By default, list the current chapter within the reading boundary; optionally filter by chapter index or annotation type.',
    readOnly: true,
    parallelSafe: true,
    timeoutMs: AI_TOOL_DEFAULT_TIMEOUT_MS,
    maxResultChars: AI_TOOL_MAX_RESULT_CHARS,
    parameters: {
      type: 'object',
      properties: {
        chapterIndex: { type: 'integer', minimum: 0, description: 'Optional zero-based chapter index. Defaults to the current chapter.' },
        type: { type: 'string', enum: ['highlight', 'note', 'bookmark'], description: 'Optional annotation type filter.' },
      },
      additionalProperties: false,
    },
  },
  {
    name: 'search_annotations',
    description: 'Search the current user\'s highlights, notes, and bookmarks in the current book by keyword or phrase. Results are bounded and may be limited by the current reading position; optionally filter by chapter index or annotation type.',
    readOnly: true,
    parallelSafe: true,
    timeoutMs: AI_TOOL_DEFAULT_TIMEOUT_MS,
    maxResultChars: AI_TOOL_MAX_RESULT_CHARS,
    parameters: {
      type: 'object',
      properties: {
        query: { type: 'string', minLength: 1, maxLength: 200, description: 'A focused keyword or phrase to find in notes or highlighted text.' },
        chapterIndex: { type: 'integer', minimum: 0, description: 'Optional zero-based chapter index filter.' },
        type: { type: 'string', enum: ['highlight', 'note', 'bookmark'], description: 'Optional annotation type filter.' },
      },
      required: ['query'],
      additionalProperties: false,
    },
  },
]

export function parseToolArguments(argumentsText: string) {
  try {
    const value: unknown = JSON.parse(argumentsText || '{}')
    return value && typeof value === 'object' && !Array.isArray(value) ? value : {}
  } catch {
    return {}
  }
}

type ConversationMessage = { role: 'system' | 'user' | 'assistant'; content: string }
  | { role: 'assistant'; content: string; toolCalls: AiToolCall[] }
  | { role: 'tool'; content: string; name: string; toolCallId: string }

export function providerRequestBody(ai: { protocol: AiProtocol; model: string }, messages: (ConversationMessage | AiToolLoopMessage)[], tools: readonly AiToolDefinition[] | undefined, maxOutputTokens: number) {
  const openAiTools = tools && tools.length > 0 ? tools.map((tool) => ({
    type: 'function',
    function: {
      name: tool.name,
      description: tool.description,
      parameters: tool.parameters,
    },
  })) : undefined
  const openAiMessages = messages.map((message) => {
    if (message.role === 'tool') {
      return { role: 'tool', content: message.content, tool_call_id: message.toolCallId, name: message.name, ...(ai.protocol === 'ollama' ? { tool_name: message.name } : {}) }
    }
    if (message.role === 'assistant' && 'toolCalls' in message && message.toolCalls && message.toolCalls.length > 0) {
      return {
        role: 'assistant',
        content: message.content || null,
        tool_calls: message.toolCalls.map((call) => ({
          id: call.id,
          type: 'function',
          function: { name: call.name, arguments: ai.protocol === 'ollama' ? parseToolArguments(call.arguments) : call.arguments },
          ...(ai.protocol === 'openai-compatible' && call.thoughtSignature ? { extra_content: { google: { thought_signature: call.thoughtSignature } } } : {}),
        })),
      }
    }
    return message
  })
  if (ai.protocol === 'anthropic') {
    const system = messages.find((message) => message.role === 'system')?.content
    const anthropicMessages: Array<{ role: string; content: unknown }> = []
    for (const message of messages) {
      if (message.role === 'system') continue
      if (message.role === 'tool') {
        const toolResult = { type: 'tool_result', tool_use_id: message.toolCallId, content: message.content }
        const previous = anthropicMessages.at(-1)
        if (previous?.role === 'user' && Array.isArray(previous.content)) {
          previous.content.push(toolResult)
        } else {
          anthropicMessages.push({ role: 'user', content: [toolResult] })
        }
        continue
      }
      if (message.role === 'assistant' && 'toolCalls' in message && message.toolCalls && message.toolCalls.length > 0) {
        anthropicMessages.push({
          role: 'assistant',
          content: [
            ...(message.content ? [{ type: 'text', text: message.content }] : []),
            ...message.toolCalls.map((call) => ({
              type: 'tool_use',
              id: call.id,
              name: call.name,
              input: parseToolArguments(call.arguments),
            })),
          ],
        })
        continue
      }
      anthropicMessages.push({ role: message.role, content: message.content })
    }
    return {
        model: ai.model,
        max_tokens: maxOutputTokens,
        stream: true,
        ...(system ? { system } : {}),
        messages: anthropicMessages,
        ...(openAiTools ? { tools: tools?.map((tool) => ({ name: tool.name, description: tool.description, input_schema: tool.parameters })) } : {}),
      }
  }
  if (ai.protocol === 'gemini') {
    const contents = messages
      .filter((message) => message.role !== 'system')
      .map((message) => {
        if (message.role === 'tool') {
          return {
            role: 'user',
            parts: [{ functionResponse: { name: message.name, response: { content: message.content }, id: message.toolCallId } }],
          }
        }
        if (message.role === 'assistant' && 'toolCalls' in message && message.toolCalls && message.toolCalls.length > 0) {
          return {
            role: 'model',
            parts: [
              ...(message.content ? [{ text: message.content }] : []),
              ...message.toolCalls.map((call) => ({
                functionCall: { name: call.name, args: parseToolArguments(call.arguments), id: call.id },
                ...(call.thoughtSignature ? { thoughtSignature: call.thoughtSignature } : {}),
              })),
            ],
          }
        }
        return {
          role: message.role === 'assistant' ? 'model' : 'user',
          parts: [{ text: message.content }],
        }
      })
    return {
        systemInstruction: { parts: [{ text: messages.find((message) => message.role === 'system')?.content ?? '' }] },
        contents,
        generationConfig: { maxOutputTokens },
        ...(tools && tools.length > 0 ? { tools: [{ functionDeclarations: tools.map((tool) => ({ name: tool.name, description: tool.description, parameters: tool.parameters })) }] } : {}),
      }
  }
  if (ai.protocol === 'ollama') {
    return { model: ai.model, messages: openAiMessages, stream: true, ...(openAiTools ? { tools: openAiTools } : {}), options: { num_predict: maxOutputTokens } }
  }
  return { model: ai.model, messages: openAiMessages, stream: true, ...(openAiTools ? { tools: openAiTools } : {}), ...(tools?.length === 0 ? { tool_choice: 'none' } : {}), max_tokens: maxOutputTokens }
}

function readContent(value: unknown): string | null {
  if (typeof value === 'string') return value
  if (!Array.isArray(value)) return null
  const text = value
    .map((part) => typeof part === 'object' && part !== null && 'text' in part ? (part as { text?: unknown }).text : null)
    .filter((part): part is string => typeof part === 'string')
    .join('')
  return text || null
}

interface ToolCallDelta {
  index: number
  id?: string
  name?: string
  arguments?: string
  thoughtSignature?: string
  replaceArguments?: boolean
}

interface ParsedUpstreamEvent {
  text?: string
  usage?: { inputTokens?: number; outputTokens?: number }
  toolCalls?: ToolCallDelta[]
  detachedThoughtSignature?: string
}

export function parseUpstreamEvent(raw: string, protocol: AiProtocol): ParsedUpstreamEvent | null {
  let value: unknown
  try {
    value = JSON.parse(raw)
  } catch {
    return null
  }
  if (!value || typeof value !== 'object') return null
  const body = value as {
    type?: string
    block?: { type?: string; id?: unknown; name?: unknown; input?: unknown }
    content_block?: { type?: string; id?: unknown; name?: unknown; input?: unknown }
    index?: unknown
    message?: { content?: unknown; usage?: { input_tokens?: unknown }; tool_calls?: unknown }
    delta?: { type?: string; text?: unknown; partial_json?: unknown; usage?: { output_tokens?: unknown } }
    choices?: Array<{ delta?: { content?: unknown; tool_calls?: unknown }; message?: { content?: unknown; tool_calls?: unknown } }>
    usage?: { prompt_tokens?: unknown; completion_tokens?: unknown; input_tokens?: unknown; output_tokens?: unknown }
    candidates?: Array<{ content?: { parts?: Array<{ text?: unknown }> } }>
    usageMetadata?: { promptTokenCount?: unknown; candidatesTokenCount?: unknown }
    response?: { candidates?: Array<{ content?: { parts?: Array<{ text?: unknown }> } }>; usageMetadata?: { promptTokenCount?: unknown; candidatesTokenCount?: unknown } }
    done?: boolean
    prompt_eval_count?: unknown
    eval_count?: unknown
  }

  const toolCallsFromOpenAi = (rawCalls: unknown, replaceArguments = false): ToolCallDelta[] => {
    if (!Array.isArray(rawCalls)) return []
    return rawCalls.flatMap((rawCall, fallbackIndex) => {
      if (!rawCall || typeof rawCall !== 'object') return []
    const call = rawCall as {
      index?: unknown
      id?: unknown
      function?: { name?: unknown; arguments?: unknown }
      name?: unknown
      arguments?: unknown
      thoughtSignature?: unknown
      thought_signature?: unknown
      extra_content?: { google?: { thought_signature?: unknown } }
      provider_specific_fields?: { thought_signature?: unknown }
    }
    const fn = call.function
    const name = typeof fn?.name === 'string' ? fn.name : typeof call.name === 'string' ? call.name : undefined
    const argumentsValue = fn?.arguments ?? call.arguments
    const argumentsText = typeof argumentsValue === 'string'
      ? argumentsValue
      : argumentsValue && typeof argumentsValue === 'object' ? JSON.stringify(argumentsValue) : undefined
    const thoughtSignature = [
      call.thoughtSignature,
      call.thought_signature,
      call.extra_content?.google?.thought_signature,
      call.provider_specific_fields?.thought_signature,
    ].find((value): value is string => typeof value === 'string' && value.length > 0)
    return [{
      index: typeof call.index === 'number' ? call.index : fallbackIndex,
      ...(typeof call.id === 'string' ? { id: call.id } : {}),
      ...(name ? { name } : {}),
      ...(argumentsText ? { arguments: argumentsText } : {}),
      ...(thoughtSignature ? { thoughtSignature } : {}),
      ...(replaceArguments ? { replaceArguments: true } : {}),
    }]
    })
  }

  if (protocol === 'anthropic') {
    const block = body.content_block ?? body.block
    const index = typeof body.index === 'number' ? body.index : 0
    const startTool = body.type === 'content_block_start' && block?.type === 'tool_use'
      ? [{
        index,
        ...(typeof block.id === 'string' ? { id: block.id } : {}),
        ...(typeof block.name === 'string' ? { name: block.name } : {}),
        arguments: block.input && typeof block.input === 'object' && Object.keys(block.input).length > 0 ? JSON.stringify(block.input) : '',
        replaceArguments: true,
      }]
      : []
    const deltaTool = body.type === 'content_block_delta' && body.delta?.type === 'input_json_delta' && typeof body.delta.partial_json === 'string'
      ? [{ index, arguments: body.delta.partial_json }]
      : []
    const messageTools = body.type === undefined && Array.isArray(body.message?.content)
      ? body.message.content.flatMap((part, partIndex) => {
        if (!part || typeof part !== 'object' || (part as { type?: unknown }).type !== 'tool_use') return []
        const value = part as { id?: unknown; name?: unknown; input?: unknown }
        return [{
          index: partIndex,
          ...(typeof value.id === 'string' ? { id: value.id } : {}),
          ...(typeof value.name === 'string' ? { name: value.name } : {}),
          arguments: value.input && typeof value.input === 'object' ? JSON.stringify(value.input) : '{}',
          replaceArguments: true,
        }]
      })
      : []
    const text = body.type === 'content_block_delta' && typeof body.delta?.text === 'string'
      ? body.delta.text
      : body.type === undefined ? readContent(body.message?.content) ?? undefined : undefined
    const inputTokens = typeof body.message?.usage?.input_tokens === 'number' ? body.message.usage.input_tokens : undefined
    const outputTokens = typeof body.delta?.usage?.output_tokens === 'number'
      ? body.delta.usage.output_tokens
      : typeof body.usage?.output_tokens === 'number' ? body.usage.output_tokens : undefined
    const toolCalls = [...startTool, ...deltaTool, ...messageTools]
    if (!text && inputTokens === undefined && outputTokens === undefined && toolCalls.length === 0) return null
    return {
      ...(text ? { text } : {}),
      ...(inputTokens !== undefined || outputTokens !== undefined ? { usage: { inputTokens, outputTokens } } : {}),
      ...(toolCalls.length > 0 ? { toolCalls } : {}),
    }
  }
  if (protocol === 'gemini') {
    const candidate = (body.candidates ?? body.response?.candidates)?.[0]
    const parts = candidate?.content?.parts ?? []
    const text = parts.map((part) => typeof part.text === 'string' ? part.text : '').join('') || undefined
    const toolCalls: ToolCallDelta[] = []
    let detachedThoughtSignature: string | undefined
    for (const [index, part] of parts.entries()) {
      const typedPart = part as {
        functionCall?: { name?: unknown; args?: unknown; id?: unknown }
        thoughtSignature?: unknown
        thought_signature?: unknown
      }
      const fn = typedPart.functionCall
      const thoughtSignature = [typedPart.thoughtSignature, typedPart.thought_signature]
        .find((value): value is string => typeof value === 'string' && value.length > 0)
      if (fn && typeof fn.name === 'string') {
        toolCalls.push({
          index,
          ...(typeof fn.id === 'string' ? { id: fn.id } : {}),
          name: fn.name,
          arguments: fn.args && typeof fn.args === 'object' ? JSON.stringify(fn.args) : '{}',
          ...(thoughtSignature ? { thoughtSignature } : {}),
          replaceArguments: true,
        })
      } else if (thoughtSignature) {
        detachedThoughtSignature = thoughtSignature
      }
    }
    if (detachedThoughtSignature && toolCalls.length > 0) {
      const lastToolCall = toolCalls.at(-1)
      if (lastToolCall && !lastToolCall.thoughtSignature) lastToolCall.thoughtSignature = detachedThoughtSignature
      detachedThoughtSignature = undefined
    }
    const usageMetadata = body.usageMetadata ?? body.response?.usageMetadata
    const inputTokens = typeof usageMetadata?.promptTokenCount === 'number' ? usageMetadata.promptTokenCount : undefined
    const outputTokens = typeof usageMetadata?.candidatesTokenCount === 'number' ? usageMetadata.candidatesTokenCount : undefined
    if (!text && inputTokens === undefined && outputTokens === undefined && toolCalls.length === 0 && !detachedThoughtSignature) return null
    return {
      ...(text ? { text } : {}),
      ...(inputTokens !== undefined || outputTokens !== undefined ? { usage: { inputTokens, outputTokens } } : {}),
      ...(toolCalls.length > 0 ? { toolCalls } : {}),
      ...(detachedThoughtSignature ? { detachedThoughtSignature } : {}),
    }
  }
  if (protocol === 'ollama') {
    const text = typeof body.message?.content === 'string' ? body.message.content : undefined
    const toolCalls = toolCallsFromOpenAi(body.message?.tool_calls, true)
    const inputTokens = typeof body.prompt_eval_count === 'number' ? body.prompt_eval_count : undefined
    const outputTokens = typeof body.eval_count === 'number' ? body.eval_count : undefined
    if (!text && inputTokens === undefined && outputTokens === undefined && toolCalls.length === 0) return null
    return {
      ...(text ? { text } : {}),
      ...(inputTokens !== undefined || outputTokens !== undefined ? { usage: { inputTokens, outputTokens } } : {}),
      ...(toolCalls.length > 0 ? { toolCalls } : {}),
    }
  }
  const choice = body.choices?.[0]
  const text = readContent(choice?.delta?.content ?? choice?.message?.content)
  const toolCalls = [
    ...toolCallsFromOpenAi(choice?.delta?.tool_calls),
    ...toolCallsFromOpenAi(choice?.message?.tool_calls, true),
  ]
  const inputTokens = typeof body.usage?.prompt_tokens === 'number' ? body.usage.prompt_tokens : undefined
  const outputTokens = typeof body.usage?.completion_tokens === 'number' ? body.usage.completion_tokens : undefined
  if (!text && inputTokens === undefined && outputTokens === undefined && toolCalls.length === 0) return null
  return {
    ...(text ? { text } : {}),
    ...(inputTokens !== undefined || outputTokens !== undefined ? { usage: { inputTokens, outputTokens } } : {}),
    ...(toolCalls.length > 0 ? { toolCalls } : {}),
  }
}

export function mergeToolCall(calls: Map<number, AiToolCall>, delta: ToolCallDelta, newId: () => string) {
  const current = calls.get(delta.index) ?? { id: delta.id || newId(), name: delta.name ?? '', arguments: '' }
  if (delta.id) current.id = delta.id
  if (delta.name) current.name = delta.name
  if (delta.thoughtSignature) current.thoughtSignature = delta.thoughtSignature
  if (delta.replaceArguments) current.arguments = delta.arguments ?? ''
  else if (delta.arguments) current.arguments += delta.arguments
  calls.set(delta.index, current)
}

export type ProviderStatus = { error?: unknown; type?: string; choices?: Array<{ finish_reason?: string }>; stop_reason?: string; delta?: { stop_reason?: string }; message?: { stop_reason?: string }; done?: boolean; done_reason?: string; candidates?: Array<{ finishReason?: string }>; response?: { candidates?: Array<{ finishReason?: string }> } }

export function providerCompleted(status: ProviderStatus) {
  return Boolean(status.choices?.some((choice) => choice.finish_reason === 'stop')
    || status.stop_reason === 'end_turn' || status.delta?.stop_reason === 'end_turn' || status.message?.stop_reason === 'end_turn'
    || (status.done === true && status.done_reason !== 'length')
    || (status.candidates ?? status.response?.candidates)?.some((candidate) => candidate.finishReason === 'STOP'))
}

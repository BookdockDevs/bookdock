import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { AiKnowledgeSource, AiLocalTurnReq } from '@bookdock/shared'

const mocks = vi.hoisted(() => ({
  apiStreamAiLocalTurn: vi.fn(),
}))

vi.mock('@/api/client', () => ({
  apiStreamAiLocalTurn: mocks.apiStreamAiLocalTurn,
}))

import { runLocalAiConversation } from './local-ai-coordinator'

describe('local AI coordinator', () => {
  beforeEach(() => {
    mocks.apiStreamAiLocalTurn.mockReset()
  })

  it('bounds history, adds context and tool citation manifests, and normalizes tool citations', async () => {
    const toolCitation = { id: 'local:content:0:0', sourceType: 'book' as const, chapterIndex: 0, chapterId: 'chapter-0', chapterTitle: '第一章', startOffset: 0, endOffset: 4, excerpt: '正文', quote: '正文', textBasis: 'reader' as const, revisionId: 'content' }
    const source = {
      kind: 'local' as const,
      getContext: vi.fn().mockResolvedValue({ boundary: { readingScope: 'to_here', minChapterIndex: 0, maxChapterIndex: 2, currentChapterIndex: 2 }, enabledTools: ['get_book_toc', 'get_chapter_content', 'search_book'] }),
      getToc: vi.fn(),
      getChapterContent: vi.fn().mockResolvedValue({ chapterIndex: 0, chapterTitle: '第一章', text: '正文', startOffset: 0, endOffset: 2, citations: [toolCitation] }),
      searchBook: vi.fn(),
    } as unknown as AiKnowledgeSource
    mocks.apiStreamAiLocalTurn
      .mockResolvedValueOnce({ text: '', completed: false, toolCalls: [{ id: 'call-1', name: 'get_chapter_content', arguments: '{"chapterIndex":0}' }] })
      .mockImplementationOnce(async (_body: AiLocalTurnReq, handlers: { onDelta?: (text: string) => void }) => {
        handlers.onDelta?.('解释[[cite:2]]')
        return { text: '解释[[cite:2]]', completed: true, toolCalls: [] }
      })
    const history = Array.from({ length: 30 }, (_, index) => ({
      role: index % 2 === 0 ? 'user' as const : 'assistant' as const,
      content: `history-${index}`,
    }))
    const onDone = vi.fn()
    const onDelta = vi.fn()
    await runLocalAiConversation({
      prompt: '问题',
      context: { chapterIndex: 2, chapterTitle: '第三章', cfiRange: 'epubcfi(/6/4!/2)', selection: '原文' },
      history,
      readingScope: 'to_here',
      tools: ['get_chapter_content'],
      source,
      signal: new AbortController().signal,
    }, { onDone, onDelta })

    const first = mocks.apiStreamAiLocalTurn.mock.calls[0]![0] as AiLocalTurnReq
    expect(first.messages).toHaveLength(14)
    expect(first.messages[1]?.content).toBe('history-18')
    const userMessage = first.messages.at(-1)!
    expect(userMessage.content).toContain('Citation manifest (use [[cite:n]] only for these sources): 1=direct:selection')
    expect(userMessage.content).toContain('<passage source_id="direct:selection" citation="1">原文</passage>')
    expect(source.getChapterContent).toHaveBeenCalledWith({ chapterIndex: 0 }, expect.any(AbortSignal))

    const second = mocks.apiStreamAiLocalTurn.mock.calls[1]![0] as AiLocalTurnReq
    const toolMessage = second.messages.find((message) => message.role === 'tool')
    expect(toolMessage?.content).toContain('Citation manifest (only these numbers may be used as [[cite:n]] markers): 2=local:content:0:0')
    expect(toolMessage?.content).toContain('"text":"正文"')
    expect((source.getChapterContent as ReturnType<typeof vi.fn>).mock.calls[0]?.[1]).toBeInstanceOf(AbortSignal)

    expect(onDelta.mock.calls).toEqual([['解释[[cite:2]]']])
    expect(onDone).toHaveBeenCalledWith({ content: '解释【1】', citations: [expect.objectContaining({ id: toolCitation.id })] })
  })

  it('passes the request signal to tool execution', async () => {
    const source = {
      kind: 'local' as const,
      getContext: vi.fn().mockResolvedValue({ boundary: { readingScope: 'to_here', minChapterIndex: 0, maxChapterIndex: 0, currentChapterIndex: 0 }, enabledTools: ['get_chapter_content'] }),
      getChapterContent: vi.fn((_input: unknown, signal: AbortSignal) => new Promise((_resolve, reject) => {
        signal.addEventListener('abort', () => reject(new DOMException('The AI request was aborted', 'AbortError')))
      })),
      getToc: vi.fn(),
      searchBook: vi.fn(),
    } as unknown as AiKnowledgeSource
    mocks.apiStreamAiLocalTurn.mockResolvedValueOnce({ text: '', completed: false, toolCalls: [{ id: 'call-1', name: 'get_chapter_content', arguments: '{"chapterIndex":0}' }] })
    const controller = new AbortController()
    const pending = runLocalAiConversation({
      prompt: '问题',
      context: { chapterIndex: 0, cfiRange: 'epubcfi(/6/4!/2)', selection: '' },
      tools: ['get_chapter_content'],
      source,
      signal: controller.signal,
    })
    await vi.waitFor(() => expect(source.getChapterContent).toHaveBeenCalled())
    controller.abort()
    await expect(pending).rejects.toThrow()
  })
})

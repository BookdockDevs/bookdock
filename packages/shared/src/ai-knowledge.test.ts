import { describe, expect, it, vi } from 'vitest'

import { runAiToolLoop } from './ai-knowledge'

describe('AI knowledge tool loop', () => {
  it('keeps provider turns and tool results in order', async () => {
    const modelTurn = vi.fn()
      .mockResolvedValueOnce({ text: '', completed: false, toolCalls: [{ id: 'call-1', name: 'search_book', arguments: '{"query":"线索"}' }] })
      .mockResolvedValueOnce({ text: '找到线索。', completed: true, toolCalls: [] })
    const executeTool = vi.fn().mockResolvedValue({
      content: '{"results":[{"excerpt":"目标段落"}]}',
      citations: [{ id: 'local:quote', chapterIndex: 0, chapterId: 'chapter-0', chapterTitle: '第一章', startOffset: 1, endOffset: 5, excerpt: '目标段落' }],
    })

    const result = await runAiToolLoop({
      messages: [{ role: 'user', content: '找线索' }],
      tools: ['search_book'],
      modelTurn,
      executeTool,
    })

    expect(result.content).toBe('找到线索。')
    expect(result.steps).toBe(2)
    expect(result.calls).toBe(1)
    expect(executeTool).toHaveBeenCalledWith(expect.objectContaining({ id: 'call-1', name: 'search_book' }))
    expect(modelTurn.mock.calls[1]?.[0].messages).toEqual([
      { role: 'user', content: '找线索' },
      { role: 'assistant', content: '', toolCalls: [{ id: 'call-1', name: 'search_book', arguments: '{"query":"线索"}' }] },
      { role: 'tool', content: '{"results":[{"excerpt":"目标段落"}]}', toolCallId: 'call-1', name: 'search_book' },
    ])
  })

  it('bounds calls when a provider returns too many tools', async () => {
    const modelTurn = vi.fn().mockResolvedValue({
      text: '', completed: false, toolCalls: [
        { id: 'a', name: 'search_book', arguments: '{}' },
        { id: 'b', name: 'search_book', arguments: '{}' },
      ],
    })
    const executeTool = vi.fn().mockResolvedValue({ content: 'result' })
    const result = await runAiToolLoop({ messages: [], tools: ['search_book'], modelTurn, executeTool, maxSteps: 4, maxCalls: 1 })
    expect(result.calls).toBe(1)
    expect(executeTool).toHaveBeenCalledTimes(1)
  })
})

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
      { role: 'tool', content: expect.stringContaining('1=local:quote'), toolCallId: 'call-1', name: 'search_book' },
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
    await expect(runAiToolLoop({ messages: [], tools: ['search_book'], modelTurn, executeTool, maxSteps: 4, maxCalls: 1 })).rejects.toThrow('after closure')
    expect(executeTool).toHaveBeenCalledTimes(1)
  })

  it('blocks a disabled tool before reading any publication data', async () => {
    const executeTool = vi.fn()
    const modelTurn = vi.fn().mockResolvedValue({ text: '', completed: false, toolCalls: [
      { id: 'read', name: 'get_chapter_content', arguments: '{"chapterIndex":0}' },
    ] })
    await expect(runAiToolLoop({ messages: [], tools: ['get_book_toc'], modelTurn, executeTool })).rejects.toThrow('disabled')
    expect(executeTool).not.toHaveBeenCalled()
  })

  it('closes after the last step even when the provider sets done with a tool call', async () => {
    const modelTurn = vi.fn()
      .mockResolvedValueOnce({ text: '', completed: true, toolCalls: [{ id: 'a', name: 'search_book', arguments: '{}' }] })
      .mockResolvedValueOnce({ text: 'answer', completed: true, toolCalls: [] })
    const executeTool = vi.fn().mockResolvedValue({ content: 'result' })
    const result = await runAiToolLoop({ messages: [], tools: ['search_book'], modelTurn, executeTool, maxSteps: 1 })
    expect(result.content).toBe('answer')
    expect(executeTool).toHaveBeenCalledOnce()
    expect(modelTurn.mock.calls[1]?.[0].tools).toEqual([])
  })

  it('does not register omitted evidence or accept an incomplete answer', async () => {
    const modelTurn = vi.fn()
      .mockResolvedValueOnce({ text: '', completed: false, toolCalls: [{ id: 'a', name: 'search_book', arguments: '{}' }] })
      .mockResolvedValueOnce({ text: 'answer', completed: true, toolCalls: [] })
      .mockResolvedValueOnce({ text: 'partial', completed: false, toolCalls: [] })
    const executeTool = vi.fn().mockResolvedValue({ content: 'x'.repeat(12000), citations: [{ id: 'hidden' }] })
    const options = { messages: [], tools: ['search_book' as const], modelTurn, executeTool }
    expect((await runAiToolLoop(options)).citations).toEqual([])
    expect(modelTurn.mock.calls[1]?.[0].tools).toEqual([])
    await expect(runAiToolLoop(options)).rejects.toThrow('interrupted')
  })
})

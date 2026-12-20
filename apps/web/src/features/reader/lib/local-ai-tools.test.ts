import { describe, expect, it, vi } from 'vitest'

import type { AiKnowledgeSource } from '@bookdock/shared'

import { executeLocalAiTool } from './local-ai-tools'

describe('local AI tool adapter', () => {
  it('dispatches chapter reads to the local knowledge source', async () => {
    const source = {
      getChapterContent: vi.fn().mockResolvedValue({ chapterIndex: 2, chapterTitle: '第三章', text: '内容', startOffset: 4, endOffset: 6, citations: [] }),
    } as unknown as AiKnowledgeSource
    const result = await executeLocalAiTool(source, { id: 'call-1', name: 'get_chapter_content', arguments: '{"chapterIndex":2,"startOffset":4,"maxChars":100}' })
    expect(source.getChapterContent).toHaveBeenCalledWith({ chapterIndex: 2, startOffset: 4, maxChars: 100 })
    expect(JSON.parse(result.content)).toMatchObject({ chapterIndex: 2, text: '内容' })
  })

  it('returns search citations alongside the bounded tool result', async () => {
    const citation = { id: 'local:hit', chapterIndex: 0, chapterId: 'chapter-0', chapterTitle: '第一章', startOffset: 0, endOffset: 4, excerpt: '线索' }
    const source = { searchBook: vi.fn().mockResolvedValue({ query: '线索', results: [{ chapterIndex: 0, chapterTitle: '第一章', startOffset: 0, endOffset: 4, excerpt: '线索', citations: [citation] }] }) } as unknown as AiKnowledgeSource
    const result = await executeLocalAiTool(source, { id: 'call-2', name: 'search_book', arguments: '{"query":"线索"}' })
    expect(result.citations).toEqual([citation])
    expect(source.searchBook).toHaveBeenCalledWith({ query: '线索' })
  })
})

import { describe, expect, it, vi } from 'vitest'

import { AI_TOOL_MAX_CHAPTER_CHARS, AI_TOOL_MAX_RESULT_CHARS, type AiKnowledgeSource } from '@bookdock/shared'

import { createPublicationKnowledge } from '@/reader-core/publication-knowledge'

import { executeLocalAiTool } from './local-ai-tools'

describe('local AI tool adapter', () => {
  it('dispatches chapter reads to the local knowledge source', async () => {
    const signal = new AbortController().signal
    const source = {
      getChapterContent: vi.fn().mockResolvedValue({ chapterIndex: 2, chapterTitle: '第三章', text: '内容', startOffset: 4, endOffset: 6, citations: [] }),
    } as unknown as AiKnowledgeSource
    const result = await executeLocalAiTool(source, { id: 'call-1', name: 'get_chapter_content', arguments: '{"chapterIndex":2,"startOffset":4,"maxChars":100}' }, signal)
    expect(source.getChapterContent).toHaveBeenCalledWith({ chapterIndex: 2, startOffset: 4, maxChars: 100 }, signal)
    expect(JSON.parse(result.content)).toMatchObject({ chapterIndex: 2, text: '内容' })
  })

  it('returns search citations alongside the bounded tool result', async () => {
    const citation = { id: 'local:hit', chapterIndex: 0, chapterId: 'chapter-0', chapterTitle: '第一章', startOffset: 0, endOffset: 4, excerpt: '线索' }
    const source = { searchBook: vi.fn().mockResolvedValue({ query: '线索', results: [{ chapterIndex: 0, chapterTitle: '第一章', startOffset: 0, endOffset: 4, excerpt: '线索', citations: [citation] }] }) } as unknown as AiKnowledgeSource
    const result = await executeLocalAiTool(source, { id: 'call-2', name: 'search_book', arguments: '{"query":"线索"}' })
    expect(result.citations).toEqual([citation])
    expect(source.searchBook).toHaveBeenCalledWith({ query: '线索' }, undefined)
  })

  it('rejects out-of-range chapter tool arguments before reading', async () => {
    const source = { getChapterContent: vi.fn() } as unknown as AiKnowledgeSource
    const tooLarge = await executeLocalAiTool(source, { id: 'call-3', name: 'get_chapter_content', arguments: JSON.stringify({ chapterIndex: 0, maxChars: AI_TOOL_MAX_CHAPTER_CHARS + 1 }) })
    expect(JSON.parse(tooLarge.content).error).toContain('maxChars')
    const negative = await executeLocalAiTool(source, { id: 'call-4', name: 'get_chapter_content', arguments: '{"chapterIndex":-1}' })
    expect(JSON.parse(negative.content).error).toContain('chapterIndex')
    expect(source.getChapterContent).not.toHaveBeenCalled()
  })

  it('bounds oversized chapter results and their citations', async () => {
    const text = '字'.repeat(AI_TOOL_MAX_RESULT_CHARS + 2_000)
    const citation = { id: 'local:long', chapterIndex: 0, chapterId: 'chapter-0', chapterTitle: '第一章', startOffset: 0, endOffset: text.length, excerpt: text, quote: text }
    const source = { getChapterContent: vi.fn().mockResolvedValue({ chapterIndex: 0, chapterTitle: '第一章', text, startOffset: 0, endOffset: text.length, citations: [citation] }) } as unknown as AiKnowledgeSource
    const result = await executeLocalAiTool(source, { id: 'call-5', name: 'get_chapter_content', arguments: '{"chapterIndex":0}' })
    expect(result.content.length).toBeLessThanOrEqual(AI_TOOL_MAX_RESULT_CHARS)
    const parsed = JSON.parse(result.content)
    expect(parsed.truncated).toBe(true)
    expect(parsed.endOffset).toBe(parsed.text.length)
    expect(result.citations?.[0]?.endOffset).toBe(parsed.endOffset)
  })

  it('stops before executing when the request signal is already aborted', async () => {
    const source = { getToc: vi.fn() } as unknown as AiKnowledgeSource
    const controller = new AbortController()
    controller.abort()
    await expect(executeLocalAiTool(source, { id: 'call-6', name: 'get_book_toc', arguments: '{}' }, controller.signal)).rejects.toThrow()
    expect(source.getToc).not.toHaveBeenCalled()
  })

  it('anchors the alternative that actually matched and requires terms in one passage', async () => {
    const chapter = { index: 0, id: 'intro', title: 'Intro' }
    const text = 'apple' + 'x'.repeat(1500) + 'banana'
    const source = createPublicationKnowledge('test', async () => [chapter], async () => ({ chapter, text }),
      async () => ({ readingScope: 'full_book', minChapterIndex: 0, maxChapterIndex: 0, currentChapterIndex: 0 }))
    const result = await source.searchBook({ anyTerms: ['pear', 'banana'] })
    expect(result.results[0]?.excerpt).toContain('banana')
    expect((await source.searchBook({ requiredTerms: ['apple', 'banana'] })).results).toHaveLength(0)
  })
})

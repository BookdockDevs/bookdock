import { describe, expect, it, vi } from 'vitest'

import {
  createExcerptBuilder,
  extractChapterText,
  findMatches,
  getChapterText,
  mapMatchTextsToOffsets,
  makeExcerpt,
  offsetsToRange,
  prepareSearchDocument,
} from '../features/reader/lib/book-search'
import type { TextReplacementRule } from '../features/reader/lib/text-replacements'

const parseXhtml = (markup: string) =>
  new DOMParser().parseFromString(markup, 'application/xhtml+xml')

const XHTML_HEAD = '<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><body>'
const XHTML_EPUB_HEAD = '<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body>'
const XHTML_TAIL = '</body></html>'

describe('extractChapterText', () => {
  it('concatenates text nodes in document order and records their lengths', () => {
    const doc = parseXhtml(`${XHTML_HEAD}<p>春宵</p>\n  <p>一刻<b>值</b>千金</p>${XHTML_TAIL}`)
    const { text, nodeLengths } = extractChapterText(doc)
    expect(text).toBe('春宵 一刻值千金')
    expect(nodeLengths).toEqual([2, 2, 1, 2])
  })

  it('keeps inline text contiguous while separating block-level paragraphs', () => {
    const doc = parseXhtml(`${XHTML_HEAD}<p>上一段<b>加粗</b></p><p>下一段</p>${XHTML_TAIL}`)
    expect(extractChapterText(doc).text).toBe('上一段加粗 下一段')
  })

  it('inserts a single virtual space across <br/> line breaks inside a block', () => {
    const doc = parseXhtml(`${XHTML_HEAD}<h2><span>第一章</span><br/><span>享受母穴</span></h2><p><br/>正文<br/><br/>第二行<br/></p>${XHTML_TAIL}`)
    expect(extractChapterText(doc).text).toBe('第一章 享受母穴 正文 第二行')
  })

  it('excludes script and style subtrees', () => {
    const doc = parseXhtml(
      `${XHTML_HEAD}<style>.a{color:red}</style><p>正文</p><script>var x = 1;</script>${XHTML_TAIL}`,
    )
    expect(extractChapterText(doc).text).toBe('正文')
  })

  it('returns empty text for a document without body', () => {
    const doc = parseXhtml('<html xmlns="http://www.w3.org/1999/xhtml"></html>')
    expect(extractChapterText(doc)).toEqual({ text: '', nodeLengths: [] })
  })

  it('leaves out note bodies the reader never shows in the flow', () => {
    const doc = parseXhtml(`${XHTML_EPUB_HEAD}
      <p>正文</p>
      <ol class="duokan-footnote-content"><li class="duokan-footnote-item"><p>多看注释</p></li></ol>
      <aside epub:type="footnote"><p>尾注正文</p></aside>
      <div class="epubtype-footnote"><p>标准脚注</p></div>
      <p>可见<span style="display: none">内联隐藏</span><span aria-hidden="true">装饰</span></p>
      ${XHTML_TAIL}`)
    const { text } = extractChapterText(doc)

    expect(text).toContain('正文')
    expect(text).toContain('可见')
    for (const hidden of ['多看注释', '尾注正文', '标准脚注', '内联隐藏', '装饰']) {
      expect(text).not.toContain(hidden)
    }
  })
})

describe('findMatches', () => {
  it('bounds overlapping contains and regex matches during matching', () => {
    expect(findMatches('aaaa', 'aa', { limit: 2 })).toEqual([{ start: 0, end: 2 }, { start: 1, end: 3 }])
    expect(findMatches('aaaa', 'a', { mode: 'regex', limit: 2 })).toHaveLength(2)
    expect(findMatches('aaaa', 'a', { limit: 0 })).toEqual([])
  })
  it('finds case-insensitive contains matches by default', () => {
    const matches = findMatches('Hello hELLo world HELLO', 'hello')
    expect(matches).toEqual([
      { start: 0, end: 5 },
      { start: 6, end: 11 },
      { start: 18, end: 23 },
    ])
  })

  it('respects matchCase', () => {
    expect(findMatches('Hello hello HELLO', 'hello', { matchCase: true })).toEqual([{ start: 6, end: 11 }])
  })

  it('matches CJK text verbatim regardless of case mode', () => {
    const text = '他是一个高中生，高中生活很精彩'
    expect(findMatches(text, '高中')).toEqual([
      { start: 4, end: 6 },
      { start: 8, end: 10 },
    ])
  })

  it('matches a query containing the virtual space between paragraphs', () => {
    const text = extractChapterText(
      parseXhtml(`${XHTML_HEAD}<p>上一段</p><p>下一段</p>${XHTML_TAIL}`),
    ).text
    expect(findMatches(text, '上一段 下一段')).toEqual([{ start: 0, end: text.length }])
  })

  it('matches cross-paragraph text when query contains newlines from annotation quotes', () => {
    const text = extractChapterText(
      parseXhtml(`${XHTML_HEAD}<p>上一段</p><p>下一段</p>${XHTML_TAIL}`),
    ).text
    expect(findMatches(text, '上一段\n\n下一段')).toEqual([{ start: 0, end: text.length }])
  })

  it('matches regex patterns and honors matchCase', () => {
    const text = 'abc123 DEF456 def789'
    expect(findMatches(text, '[a-z]+\\d+', { mode: 'regex', matchCase: true })).toEqual([
      { start: 0, end: 6 },
      { start: 14, end: 20 },
    ])
    expect(findMatches(text, '[a-z]+\\d+', { mode: 'regex' })).toHaveLength(3)
  })

  it('skips empty regex matches', () => {
    const matches = findMatches('ab', 'a*', { mode: 'regex', matchCase: true })
    expect(matches).toEqual([{ start: 0, end: 1 }])
  })

  it('returns no results for an invalid regex instead of throwing', () => {
    expect(findMatches('anything', '([', { mode: 'regex' })).toEqual([])
  })

  it('returns no results when there is no match', () => {
    expect(findMatches('春宵一刻值千金', '不存在')).toEqual([])
  })

  it('returns no results for empty text or query', () => {
    expect(findMatches('', 'q')).toEqual([])
    expect(findMatches('text', '')).toEqual([])
  })
})

describe('mapMatchTextsToOffsets', () => {
  it('maps matches against the live text in result order', () => {
    expect(mapMatchTextsToOffsets('前缀命中一命中二', ['命中一', '命中二'])).toEqual([
      { start: 2, end: 5 },
      { start: 5, end: 8 },
    ])
  })

  it('keeps duplicate and overlapping matches aligned', () => {
    expect(mapMatchTextsToOffsets('aaaa', ['aa', 'aa', 'aa'])).toEqual([
      { start: 0, end: 2 },
      { start: 1, end: 3 },
      { start: 2, end: 4 },
    ])
  })

  it('marks a match as unresolved when the live text no longer contains it', () => {
    expect(mapMatchTextsToOffsets('正文', ['不存在'])).toEqual([null])
  })
})

describe('makeExcerpt', () => {
  it('preserves normalized context and ellipses across long whitespace runs', () => {
    const contexts = ['', ' '.repeat(500), '前'.repeat(50), '前'.repeat(51), '\n\t  前\u00a0文\r\n', `前${' '.repeat(1000)}文`]
    for (const before of contexts) {
      for (const after of contexts) {
        const text = `${before}命中${after}`
        const pre = before.replace(/\s+/g, ' ').trimStart()
        const post = after.replace(/\s+/g, ' ').trimEnd()
        expect(makeExcerpt(text, before.length, before.length + 2)).toEqual({
          pre: `${pre.length > 50 ? '…' : ''}${pre.slice(-50)}`,
          match: '命中',
          post: `${post.slice(0, 50)}${post.length > 50 ? '…' : ''}`,
        })
        expect(createExcerptBuilder(text)(before.length, before.length + 2)).toEqual(makeExcerpt(text, before.length, before.length + 2))
      }
    }
  })

  it('handles chapter-start and chapter-end hits', () => {
    expect(makeExcerpt('命中正文', 0, 2)).toEqual({ pre: '', match: '命中', post: '正文' })
    expect(makeExcerpt('正文命中', 2, 4)).toEqual({ pre: '正文', match: '命中', post: '' })
  })

  it('preserves context for repeated regex hits within one long whitespace run', () => {
    const text = `前文${' \n\t'.repeat(10000)}后文`
    const excerptFor = createExcerptBuilder(text)
    for (const offset of [2, 3, 50, 500, 15000, text.length - 3]) {
      expect(excerptFor(offset, offset + 1)).toEqual(makeExcerpt(text, offset, offset + 1))
    }
  })
  it('slices pre, match and post around the hit', () => {
    const excerpt = makeExcerpt('他是一个高中生', 4, 6)
    expect(excerpt).toEqual({ pre: '他是一个', match: '高中', post: '生' })
  })

  it('caps context at 50 chars with an ellipsis', () => {
    const text = `${'前'.repeat(60)}命中${'后'.repeat(60)}`
    const excerpt = makeExcerpt(text, 60, 62)
    expect(excerpt.pre.startsWith('…')).toBe(true)
    expect(excerpt.pre).toHaveLength(51)
    expect(excerpt.post.endsWith('…')).toBe(true)
    expect(excerpt.post).toHaveLength(51)
    expect(excerpt.match).toBe('命中')
  })

  it('normalizes whitespace in the context but keeps the match verbatim', () => {
    const excerpt = makeExcerpt('一\n\n  二命中三\n四', 6, 8)
    expect(excerpt.pre).toBe('一 二')
    expect(excerpt.match).toBe('命中')
    expect(excerpt.post).toBe('三 四')
  })

  it('omits ellipses when the context fits', () => {
    const excerpt = makeExcerpt('短上下文匹配短', 4, 6)
    expect(excerpt.pre).toBe('短上下文')
    expect(excerpt.post).toBe('短')
  })
})

describe('offsetsToRange', () => {
  it('reuses one live text map for inline, overlapping, and cross-paragraph ranges', () => {
    const doc = parseXhtml(`${XHTML_HEAD}<p>aa<b>aa</b></p><p>bb</p>${XHTML_TAIL}`)
    const walk = vi.spyOn(doc, 'createTreeWalker')
    const prepared = prepareSearchDocument(doc)
    expect(prepared.text).toBe('aaaa bb')
    expect(prepared.toRange(0, 2)?.toString()).toBe('aa')
    expect(prepared.toRange(1, 3)?.toString()).toBe('aa')
    expect(prepared.toRange(2, 7)?.toString()).toBe('aabb')
    expect(prepared.toRange(4, 7)?.toString()).toBe('bb')
    expect(prepared.toRange(0, 8)).toBeNull()
    expect(walk).toHaveBeenCalledTimes(1)
  })
  it('maps a plain-text span back to a DOM range', () => {
    const doc = parseXhtml(`${XHTML_HEAD}<p>春宵</p><p>一刻<b>值</b>千金</p>${XHTML_TAIL}`)
    const range = offsetsToRange(doc, 3, 7)
    expect(range).not.toBeNull()
    expect(range!.toString()).toBe('一刻值千')
  })

  it('maps a span across paragraphs while skipping the virtual separator', () => {
    const doc = parseXhtml(`${XHTML_HEAD}<p>上一段</p><p>下一段</p>${XHTML_TAIL}`)
    const text = extractChapterText(doc).text
    const range = offsetsToRange(doc, 0, text.length)

    expect(text).toBe('上一段 下一段')
    expect(range).not.toBeNull()
    expect(range!.toString()).toBe('上一段下一段')
  })

  it('returns null when the span is out of range', () => {
    const doc = parseXhtml(`${XHTML_HEAD}<p>短</p>${XHTML_TAIL}`)
    expect(offsetsToRange(doc, 0, 10)).toBeNull()
    expect(offsetsToRange(doc, -1, 1)).toBeNull()
  })

  it('ignores script text like extraction does', () => {
    const doc = parseXhtml(`${XHTML_HEAD}<script>var x = 1;</script><p>正文</p>${XHTML_TAIL}`)
    const range = offsetsToRange(doc, 0, 2)
    expect(range!.toString()).toBe('正文')
  })
})

describe('getChapterText', () => {
  const makeRule = (overrides: Partial<TextReplacementRule> = {}): TextReplacementRule => ({
    id: 'rule-1',
    matchType: 'pattern',
    pattern: '广告',
    replacement: null,
    isRegex: false,
    applyTo: 'content',
    enabled: true,
    effectiveEnabled: true,
    spineHref: null,
    textOffset: null,
    originalText: null,
    ...overrides,
  })

  const makeBook = (loadSectionText: (href: string) => Promise<string | null>) => ({
    sections: [{ id: 'a.xhtml' }, { id: 'b.xhtml', linear: 'no' }],
    loadSectionText,
  })

  it('loads raw markup through book.loadSectionText and caches per (book, chapter)', async () => {
    const loadSectionText = vi.fn(async () => `${XHTML_HEAD}<p>正文</p>${XHTML_TAIL}`)
    const book = makeBook(loadSectionText)
    const first = await getChapterText(book, 0)
    const second = await getChapterText(book, 0)
    expect(first?.text).toBe('正文')
    expect(second).toBe(first)
    expect(loadSectionText).toHaveBeenCalledTimes(1)
    expect(loadSectionText).toHaveBeenCalledWith('a.xhtml', expect.any(AbortSignal))
  })

  it('cancels a search waiter without aborting a second consumer of the same chapter', async () => {
    let requestSignal: AbortSignal | undefined
    let resolveMarkup!: (markup: string) => void
    const book = {
      sections: [{ id: 'a.xhtml' }],
      loadSectionText: vi.fn((_href: string, signal?: AbortSignal) => {
        requestSignal = signal
        return new Promise<string>((resolve) => { resolveMarkup = resolve })
      }),
    }
    const firstController = new AbortController()
    const secondController = new AbortController()
    const first = getChapterText(book, 0, undefined, undefined, firstController.signal)
    const second = getChapterText(book, 0, undefined, undefined, secondController.signal)
    firstController.abort()

    await expect(first).rejects.toMatchObject({ name: 'AbortError' })
    expect(requestSignal?.aborted).toBe(false)
    resolveMarkup(`${XHTML_HEAD}<p>共享章节</p>${XHTML_TAIL}`)
    await expect(second).resolves.toMatchObject({ text: '共享章节' })
  })

  it('aborts the chapter request when its final search consumer cancels', async () => {
    let requestSignal: AbortSignal | undefined
    const book = {
      sections: [{ id: 'a.xhtml' }],
      loadSectionText: vi.fn((_href: string, signal?: AbortSignal) => {
        requestSignal = signal
        return new Promise<string>((_resolve, reject) => signal?.addEventListener('abort', () => reject(signal.reason), { once: true }))
      }),
    }
    const controller = new AbortController()
    const pending = getChapterText(book, 0, undefined, undefined, controller.signal)
    controller.abort()
    await expect(pending).rejects.toMatchObject({ name: 'AbortError' })
    expect(requestSignal?.aborted).toBe(true)
  })

  it('falls back to lenient HTML parsing for malformed XHTML', async () => {
    const book = makeBook(async () => '<html><body><p>容错正文')
    expect((await getChapterText(book, 0))?.text).toBe('容错正文')
  })

  it('resolves null and retries after a failed load', async () => {
    let calls = 0
    const book = makeBook(async () => {
      calls++
      if (calls === 1) throw new Error('network')
      return `${XHTML_HEAD}<p>重试成功</p>${XHTML_TAIL}`
    })
    expect(await getChapterText(book, 0)).toBeNull()
    expect((await getChapterText(book, 0))?.text).toBe('重试成功')
    expect(calls).toBe(2)
  })

  it('resolves null when loadSectionText is unavailable', async () => {
    expect(await getChapterText({ sections: [{ id: 'a.xhtml' }] }, 0)).toBeNull()
  })

  it('matches the rendered text after replacements and Chinese conversion', async () => {
    const loadSectionText = vi.fn(async () => `${XHTML_HEAD}<p>我喜欢读书。广告内容</p>${XHTML_TAIL}`)
    const book = makeBook(loadSectionText)
    const text = await getChapterText(book, 0, {
      chineseConversion: 'traditional',
      replacements: [makeRule()],
    })

    expect(text?.text).toBe('我喜歡讀書。內容')
    expect(findMatches(text?.text ?? '', '喜歡')).toEqual([{ start: 1, end: 3 }])
    expect(findMatches(text?.text ?? '', '广告')).toEqual([])
  })

  it('keeps transformed chapter caches separate from raw and other conversion modes', async () => {
    const loadSectionText = vi.fn(async () => `${XHTML_HEAD}<p>我喜欢读书</p>${XHTML_TAIL}`)
    const book = makeBook(loadSectionText)

    const raw = await getChapterText(book, 0)
    const traditional = await getChapterText(book, 0, { chineseConversion: 'traditional' })
    const simplified = await getChapterText(book, 0, { chineseConversion: 'simplified' })

    expect(raw?.text).toBe('我喜欢读书')
    expect(traditional?.text).toBe('我喜歡讀書')
    expect(simplified?.text).toBe('我喜欢读书')
    expect(loadSectionText).toHaveBeenCalledTimes(3)
  })
})

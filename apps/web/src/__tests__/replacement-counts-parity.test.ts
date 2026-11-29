import { describe, expect, it } from 'vitest'

import { countPatternMatches, type TextReplacementRule } from '../features/reader/lib/text-replacements'

// Twin fixtures of apps/server/src/modules/books/reader-replacement-counts.service.test.ts:
// the browser counter (DOMParser here) and the server counter (xmldom) must
// produce identical per-rule counts for every chapter. Change both sides
// together or the parity guarantee silently erodes.
const NORMAL_XHTML = '<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>第一章 标题甲</title></head><body><h1>第一章 标题甲</h1><p>正文一句话，旧词出现两次：旧词与旧词。</p><p>另一个段落没有命中。</p></body></html>'
const GENERATED_TXT = '<html xmlns="http://www.w3.org/1999/xhtml"><body><h1>第二章 生成标题</h1><p>生成式正文，包含旧词一次。</p></body></html>'
const MALFORMED_XHTML = '<html xmlns="http://www.w3.org/1999/xhtml"><body><p>未加引号的属性 <a href=foo>旧词</a>，浏览器解析失败必须计零</p></body></html>'
const NONSTANDARD_MIME = '<html><body><p>声明为 text/html 的章节，命中如下：旧词、旧词、旧词。</p></body></html>'

const rule = (overrides: Partial<TextReplacementRule>): TextReplacementRule => ({
  id: 'r1',
  matchType: 'pattern',
  pattern: '旧词',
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

const rules: TextReplacementRule[] = [
  rule({ id: 'literal-content', isRegex: false, applyTo: 'content' }),
  rule({ id: 'literal-title', pattern: '标题', isRegex: false, applyTo: 'title' }),
  rule({ id: 'literal-both', pattern: '第一章', isRegex: false, applyTo: 'both' }),
  rule({ id: 'regex-content', isRegex: true, applyTo: 'content' }),
]

// The per-chapter numbers the server test asserts in aggregate (3 + 1 + 0 + 3
// for content rules, 1 + 1 + 0 + 0 for titles, 1 for the both-scope rule).
const expectedPerChapter = [
  { 'literal-content': 3, 'literal-title': 1, 'literal-both': 1, 'regex-content': 3 },
  { 'literal-content': 1, 'literal-title': 1, 'literal-both': 0, 'regex-content': 1 },
  { 'literal-content': 0, 'literal-title': 0, 'literal-both': 0, 'regex-content': 0 },
  { 'literal-content': 3, 'literal-title': 0, 'literal-both': 0, 'regex-content': 3 },
]
const chapterNames = ['normal EPUB chapter', 'generated TXT chapter', 'malformed XHTML', 'text/html declared chapter']

describe('client-side replacement count parity fixtures', () => {
  for (const [index, markup] of [NORMAL_XHTML, GENERATED_TXT, MALFORMED_XHTML, NONSTANDARD_MIME].entries()) {
    it(`counts ${chapterNames[index]} exactly as the server counter does`, () => {
      expect(countPatternMatches(markup, rules, 'application/xhtml+xml')).toEqual(expectedPerChapter[index])
    })
  }
})

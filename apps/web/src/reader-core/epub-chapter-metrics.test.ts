import { describe, expect, it, vi } from 'vitest'

import { createEpubChapterMetrics } from './epub-chapter-metrics'

function fixture(markup: string[], hrefs: string[], nonlinear: number[] = []) {
  const documentAt = (index: number) => new DOMParser().parseFromString(
    '<html xmlns="http://www.w3.org/1999/xhtml"><body>' + markup[index] + '</body></html>',
    'application/xhtml+xml',
  )
  const sections = markup.map((_, index) => ({
    linear: nonlinear.includes(index) ? 'no' : 'yes',
    createDocument: vi.fn(async () => documentAt(index)),
  }))
  const metrics = createEpubChapterMetrics({
    sections,
    toc: hrefs.map(href => ({ href })),
    resolveHref(href) {
      const [file, fragment] = href.split('#')
      return {
        index: Number(file),
        anchor: doc => fragment ? doc.getElementById(fragment) : 0,
      }
    },
  })
  const at = (index: number, selector: string, offset = 0) => {
    const doc = documentAt(index)
    const range = doc.createRange()
    range.setStart(doc.querySelector(selector)!.firstChild!, offset)
    range.collapse(true)
    return { section: { current: index }, range }
  }
  return { metrics, sections, at }
}

describe('EPUB chapter metrics', () => {
  it('counts shared-file chapters separately and ignores duplicate and missing links', async () => {
    const { metrics, sections, at } = fixture(
      ['<p id="one">甲乙丙</p><p id="二">丁戊己庚</p>', '<p>辛壬</p>'],
      ['0#one', '0#missing', '0#one', '0#%E4%BA%8C', '1'],
    )
    expect(await metrics(at(0, '#one', 1))).toEqual({ wordCount: 3, remainingWords: 2 })
    expect(await metrics(at(0, '#二', 2))).toEqual({ wordCount: 4, remainingWords: 2 })
    expect(sections[0]!.createDocument).toHaveBeenCalledOnce()
    expect(sections[1]!.createDocument).not.toHaveBeenCalled()
  })

  it('uses the same chapter total in a continuation file and stops at the next heading', async () => {
    const { metrics, at, sections } = fixture(
      ['<p id="start">甲乙</p>', '<p>注釋</p>', '<p>丙丁戊</p><p id="next">己庚</p>'],
      ['0#start', '2#next'], [1],
    )
    expect(await metrics(at(0, '#start', 1))).toEqual({ wordCount: 5, remainingWords: 4 })
    expect(await metrics(at(2, 'p:first-child', 1))).toEqual({ wordCount: 5, remainingWords: 2 })
    expect(await metrics(at(2, '#next'))).toEqual({ wordCount: 2, remainingWords: 2 })
    expect(sections[1]!.createDocument).not.toHaveBeenCalled()
  })

  it('counts only the current section for a book without a TOC', async () => {
    const { metrics, sections, at } = fixture(['<p>甲乙</p>', '<p>丙丁戊</p>'], [])
    expect(await metrics(at(1, 'p', 1))).toEqual({ wordCount: 3, remainingWords: 2 })
    expect(sections[0]!.createDocument).not.toHaveBeenCalled()
  })

  it('uses the original document after the host installs display replacements', async () => {
    const { metrics, sections, at } = fixture(['<p>甲乙</p>'], ['0'])
    sections[0]!.createDocument = vi.fn(async () => new DOMParser().parseFromString('<p>顯示替換</p>', 'text/html'))
    expect(await metrics(at(0, 'p'))).toEqual({ wordCount: 2, remainingWords: 2 })
  })
})

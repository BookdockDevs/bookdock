import { expect, it } from 'vitest'

import { getChineseConverter } from '../lib/chinese'
import { convertPublicationText } from './native-chinese'

it('converts publication text without changing element identity, reader anchors, or resource URLs', async () => {
  const doc = new DOMParser().parseFromString(
    '<p id="章節"><a href="附錄.xhtml">繁體閱讀</a><span>附錄</span></p><style>.繁體閱讀 { color: black }</style>',
    'text/html',
  )
  const paragraph = doc.getElementById('章節')!
  const originalText = paragraph.textContent!
  const convert = await getChineseConverter('simplified')
  convertPublicationText(doc, convert)

  expect(doc.getElementById('章節')).toBe(paragraph)
  expect(paragraph.textContent).toBe('繁体阅读附录')
  expect(paragraph.textContent).toHaveLength(originalText.length)
  expect(paragraph.querySelector('a')!.getAttribute('href')).toBe('附錄.xhtml')
  expect(doc.querySelector('style')!.textContent).toContain('繁體閱讀')
})

it('keeps text offsets valid when a phrase expansion cannot fit the original CFI range', () => {
  const doc = new DOMParser().parseFromString('<p>甲乙丙</p>', 'text/html')
  const convert = (text: string) => ({ 甲乙丙: '甲乙丙丁', 甲: '一', 乙: '二二', 丙: '三' })[text] ?? text
  convertPublicationText(doc, convert)
  expect(doc.querySelector('p')!.firstChild!.nodeValue).toBe('一乙三')
})

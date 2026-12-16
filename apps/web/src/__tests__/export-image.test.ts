import { describe, expect, it } from 'vitest'

import { buildCardSvgDataUrl } from '../features/reader/components/share/export-image'

function decodeSvg(dataUrl: string): Document {
  const prefix = 'data:image/svg+xml;charset=utf-8,'
  expect(dataUrl.startsWith(prefix)).toBe(true)
  const xml = decodeURIComponent(dataUrl.slice(prefix.length))
  return new DOMParser().parseFromString(xml, 'image/svg+xml')
}

describe('buildCardSvgDataUrl', () => {
  it('preserves exact fractional font-size and omits frozen paragraph height', async () => {
    const card = document.createElement('div')
    card.style.width = '500px'
    card.style.fontSize = '15.5px'

    const paragraph = document.createElement('p')
    paragraph.style.fontSize = '15.5px'
    paragraph.style.height = '143.375px'
    paragraph.style.setProperty('block-size', '143.375px')
    paragraph.style.marginTop = '13.175px'
    paragraph.textContent = '示例段落'

    const divider = document.createElement('div')
    divider.dataset.role = 'divider'
    divider.style.height = '1px'

    const avatarFallback = document.createElement('span')
    avatarFallback.dataset.role = 'avatar'
    avatarFallback.style.display = 'flex'
    avatarFallback.style.height = '48px'
    avatarFallback.style.width = '48px'

    const kerningSpan = document.createElement('span')
    kerningSpan.dataset.role = 'kern'
    kerningSpan.style.display = 'inline'
    kerningSpan.style.height = '28px'
    kerningSpan.style.letterSpacing = '-0.38em'
    kerningSpan.textContent = '。'
    paragraph.appendChild(kerningSpan)

    card.append(paragraph, divider, avatarFallback)
    document.body.appendChild(card)

    try {
      const css = '@font-face { font-family: "TestFont"; src: url("data:font/woff2;base64,AA=="); }'
      const { dataUrl } = await buildCardSvgDataUrl(card, css)
      const doc = decodeSvg(dataUrl)

      const clonedParagraph = doc.querySelector('p')!
      expect(clonedParagraph.getAttribute('style')).toContain('font-size: 15.5px')
      expect(clonedParagraph.getAttribute('style')).not.toContain('height: 143.375px')
      expect(clonedParagraph.getAttribute('style')).not.toContain('block-size: 143.375px')

      const clonedKern = doc.querySelector('[data-role="kern"]')!
      expect(clonedKern.getAttribute('style')).not.toContain('height: 28px')
      expect(clonedKern.getAttribute('style')).toContain('letter-spacing: -0.38em')

      const clonedDivider = doc.querySelector('[data-role="divider"]')!
      expect(clonedDivider.getAttribute('style')).toContain('height: 1px')

      const clonedAvatar = doc.querySelector('[data-role="avatar"]')!
      expect(clonedAvatar.getAttribute('style')).toContain('height: 48px')

      expect(doc.querySelector('style')?.textContent).toBe(css)
    } finally {
      card.remove()
    }
  })
})

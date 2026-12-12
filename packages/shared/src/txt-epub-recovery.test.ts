import JSZip from 'jszip'
import { describe, expect, it } from 'vitest'

import { recoverTxtNormalizedFromEpub, TxtEpubRecoveryError } from './txt-epub-recovery'

async function buildTxtEpub(chapters: Array<{ id: string; href: string; xhtml: string }>): Promise<Uint8Array> {
  const zip = new JSZip()
  const manifest = chapters.map(({ id, href }) => `<item id="${id}" href="${href}" media-type="application/xhtml+xml"/>`).join('\n')
  const spine = chapters.map(({ id }) => `<itemref idref="${id}"/>`).join('\n')
  zip.file(
    'OEBPS/content.opf',
    `<?xml version="1.0" encoding="utf-8"?><package><manifest>${manifest}</manifest><spine>${spine}</spine></package>`,
  )
  for (const chapter of chapters) {
    zip.file(`OEBPS/${chapter.href}`, chapter.xhtml)
  }
  return zip.generateAsync({ type: 'uint8array' })
}

describe('recoverTxtNormalizedFromEpub', () => {
  it('reconstructs normalized paragraphs in spine order and unescapes XML entities', async () => {
    const epub = await buildTxtEpub([
      {
        id: 'ch1',
        href: 'text/ch1.xhtml',
        xhtml: '<html><body><h1>第一章 &amp; 序</h1><p>A &lt; B &gt; C</p><p>&quot;Hi&quot; &apos;ok&apos;</p></body></html>',
      },
      {
        id: 'ch2',
        href: 'text/ch2.xhtml',
        xhtml: '<html><body><h1>第二章</h1><p>结尾段落</p></body></html>',
      },
    ])

    await expect(recoverTxtNormalizedFromEpub(epub)).resolves.toBe(
      '第一章 & 序\n\nA < B > C\n\n"Hi" \'ok\'\n\n第二章\n\n结尾段落',
    )
  })

  it('strips generated first chapter title prefix and restores excluded leading text from metadata', async () => {
    const epub = await buildTxtEpub([
      {
        id: 'ch1',
        href: 'text/ch1.xhtml',
        xhtml: '<html><body><h1>全书正文</h1><p>第一段</p></body></html>',
      },
    ])
    await expect(
      recoverTxtNormalizedFromEpub(epub, {
        chapters: [{ title: '全书正文', startOffset: 0, contentStartOffset: 0 }],
      }),
    ).resolves.toBe('第一段')

    const epubWithLeading = await buildTxtEpub([
      {
        id: 'ch1',
        href: 'text/ch1.xhtml',
        xhtml: '<html><body><h1>第一章</h1><p>书前楔子</p><p>正文内容</p></body></html>',
      },
    ])
    await expect(
      recoverTxtNormalizedFromEpub(epubWithLeading, {
        chapters: [{ title: '第一章', startOffset: 6, contentStartOffset: 11 }],
        tocExcludedLeadingText: '书前楔子',
      }),
    ).resolves.toBe('书前楔子\n\n第一章\n\n正文内容')
  })

  it('throws TxtEpubRecoveryError when OEBPS/content.opf is missing', async () => {
    const zip = new JSZip()
    zip.file('mimetype', 'application/epub+zip')
    const empty = await zip.generateAsync({ type: 'uint8array' })
    await expect(recoverTxtNormalizedFromEpub(empty)).rejects.toThrow(TxtEpubRecoveryError)
  })
})

import JSZip from 'jszip'

export interface TxtRecoveryChapterMeta {
  title?: string
  startOffset?: number
  contentStartOffset?: number
}

export interface TxtRecoveryMeta {
  chapters?: readonly TxtRecoveryChapterMeta[]
  tocExcludedLeadingText?: string
}

export class TxtEpubRecoveryError extends Error {
  constructor(message: string) {
    super(message)
    this.name = 'TxtEpubRecoveryError'
  }
}

function unescapeXml(text: string): string {
  return text.replace(/&(amp|lt|gt|quot|apos);/g, (match, name: string) =>
    ({ amp: '&', lt: '<', gt: '>', quot: '"', apos: "'" })[name] ?? match)
}

/** Extract the chapter's h1 title + <p> paragraphs from server-generated XHTML. */
function extractChapterRuns(xhtml: string): { title: string; paragraphs: string[] } {
  const titles: string[] = []
  const paragraphs: string[] = []
  const re = /<(h1|p)>([^<]*)<\/\1>/g
  let match: RegExpExecArray | null
  while ((match = re.exec(xhtml))) {
    const text = unescapeXml(match[2]!)
    if (match[1] === 'h1') titles.push(text)
    else paragraphs.push(text)
  }
  return { title: titles.join(''), paragraphs }
}

export function applyTxtRecoveryMeta(normalized: string, meta?: TxtRecoveryMeta): string {
  let result = normalized
  const firstChapter = meta?.chapters?.[0]
  if (firstChapter?.startOffset === 0 && firstChapter.contentStartOffset === 0 && firstChapter.title) {
    const generatedTitlePrefix = `${firstChapter.title.trim()}\n\n`
    if (result.startsWith(generatedTitlePrefix)) result = result.slice(generatedTitlePrefix.length)
  }
  const leadingText = meta?.tocExcludedLeadingText?.trim()
  const firstTitle = meta?.chapters?.[0]?.title?.trim()
  if (leadingText && firstTitle) {
    const titlePrefix = `${firstTitle}\n\n`
    if (result.startsWith(titlePrefix)) {
      const afterTitle = result.slice(titlePrefix.length)
      if (afterTitle.startsWith(leadingText)) {
        const body = afterTitle.slice(leadingText.length).replace(/^\n+/, '')
        result = `${leadingText}\n\n${firstTitle}${body ? `\n\n${body}` : ''}`
      }
    }
  }
  return result
}

/**
 * Recover the normalized text of a TXT book from its server-generated EPUB archive.
 */
export async function recoverTxtNormalizedFromEpub(
  source: Uint8Array | ArrayBuffer,
  meta?: TxtRecoveryMeta,
): Promise<string> {
  const zip = await JSZip.loadAsync(source)
  const opfEntry = zip.file('OEBPS/content.opf')
  if (!opfEntry) throw new TxtEpubRecoveryError('Book file is missing its package document')
  const opf = await opfEntry.async('string')
  const manifest = new Map<string, string>()
  for (const match of opf.matchAll(/<item\s+id="([^"]+)"\s+href="([^"]+)"[^>]*>/g)) {
    manifest.set(match[1]!, match[2]!)
  }
  const hrefs: string[] = []
  for (const match of opf.matchAll(/<itemref\s+idref="([^"]+)"[^>]*\/?>/g)) {
    const href = manifest.get(match[1]!)
    if (href) hrefs.push(href)
  }

  const parts: string[] = []
  for (const href of hrefs) {
    const entry = zip.file(`OEBPS/${href}`)
    if (!entry) continue
    const xhtml = await entry.async('string')
    const { title, paragraphs } = extractChapterRuns(xhtml)
    parts.push([title, ...paragraphs].filter((part) => part.length > 0).join('\n\n'))
  }
  const normalized = parts.join('\n\n')
  return meta ? applyTxtRecoveryMeta(normalized, meta) : normalized
}

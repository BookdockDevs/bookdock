import { countWords } from '@bookdock/shared'

interface ChapterTarget {
  anchor: (doc: Document) => Node | 0 | null | undefined
}

interface ChapterBoundary extends ChapterTarget {
  href: string
}

interface EpubChapterBook {
  sections: { linear?: string; createDocument?: () => Promise<Document> }[]
  toc?: { href?: string; subitems?: EpubChapterBook['toc'] }[]
  resolveHref: (href: string) => (ChapterTarget & { index: number }) | null
}

interface ChapterPart {
  start?: ChapterBoundary
  end?: ChapterBoundary
  words: number
}
type ChapterParts = [ChapterPart, ...ChapterPart[]]

export interface EpubChapterMetrics {
  wordCount: number
  remainingWords: number | undefined
}

function findTarget(doc: Document, target: ChapterBoundary): Node | null {
  let node = target.anchor(doc)
  if (!node && node !== 0 && target.href.includes('#')) {
    try { node = doc.getElementById(decodeURIComponent(target.href.split('#')[1]!)) }
    catch { /* Invalid percent escape. */ }
  }
  if (node === 0 || node === doc.body) return doc.body
  return node && doc.body.contains(node) ? node : null
}

export function createEpubChapterMetrics(book: EpubChapterBook) {
  const targets = new Map<number, ChapterBoundary[]>()
  const partsBySection = new Map<number, Promise<ChapterParts>>()
  // The reader can wrap document loaders to apply display-only replacements.
  const loadDocuments = book.sections.map(section => section.createDocument?.bind(section))
  const addTargets = (items: NonNullable<EpubChapterBook['toc']>) => {
    for (const { href, subitems } of items) {
      if (href && typeof book.resolveHref === 'function') {
        try {
          const target = book.resolveHref(href)
          const section = target && book.sections[target.index]
          if (target && section && section.linear !== 'no') {
            const siblings = targets.get(target.index) ?? []
            siblings.push({ href, anchor: target.anchor })
            targets.set(target.index, siblings)
          }
        } catch {
          // A malformed TOC link supplies no chapter boundary.
        }
      }
      if (subitems) addTargets(subitems)
    }
  }
  addTargets(book.toc ?? [])

  const readParts = async (index: number): Promise<ChapterParts> => {
    const doc = await loadDocuments[index]?.()
    if (!doc?.body) throw new Error('EPUB section body is unavailable')
    const text = doc.body.textContent ?? ''
    const range = doc.createRange()
    const boundaries = new Map<number, ChapterBoundary>()
    for (const target of targets.get(index) ?? []) {
      const node = findTarget(doc, target)
      if (!node) continue
      range.selectNodeContents(doc.body)
      if (node === doc.body) range.collapse(true)
      else range.setEndBefore(node)
      const offset = range.toString().length
      if (!boundaries.has(offset)) boundaries.set(offset, target)
    }
    const parts: ChapterPart[] = []
    let start: ChapterBoundary | undefined
    let position = 0
    for (const [offset, target] of [...boundaries].sort(([a], [b]) => a - b)) {
      if (offset > position) parts.push({ start, end: target, words: countWords(text.slice(position, offset)) })
      start = target
      position = offset
    }
    const tail = { start, words: countWords(text.slice(position)) }
    return parts.length ? [parts[0]!, ...parts.slice(1), tail] : [tail]
  }

  const getParts = (index: number) => {
    let pending = partsBySection.get(index)
    if (!pending) {
      pending = readParts(index).catch((error: unknown) => {
        partsBySection.delete(index)
        throw error
      })
      partsBySection.set(index, pending)
    }
    return pending
  }

  const firstTargetSection = [...targets.keys()].reduce((first, index) => Math.min(first, index), Infinity)
  return async (location: { section?: { current: number }; tocItem?: { href?: string }; range?: Range; sectionFraction?: number } | undefined,
    signal?: AbortSignal): Promise<EpubChapterMetrics | undefined> => {
    const index = location?.section?.current
    if (index === undefined || !book.sections[index] || signal?.aborted) return
    const parts = await getParts(index)
    if (signal?.aborted) return
    const visible = location?.range
    const doc = visible?.startContainer.ownerDocument
    const position = visible?.cloneRange()
    position?.collapse(true)
    let part = parts[0]
    if (doc?.body && position) {
      const current = parts.find(candidate => candidate.start?.href === location?.tocItem?.href && candidate.start)
      const currentNode = current?.start && findTarget(doc, current.start)
      for (const candidate of parts.slice(1)) {
        const node = candidate.start && findTarget(doc, candidate.start)
        if (!node) return
        if (position.comparePoint(node, 0) > 0) break
        part = candidate
      }
      if (current && currentNode && visible?.comparePoint(currentNode, 0) === 0) part = current
    } else if (parts.length > 1) {
      return
    }

    let wordsBefore = 0
    let hasStart = Boolean(part.start)
    const linear = book.sections[index]?.linear !== 'no'
    if (!hasStart && linear) {
      for (let previous = index - 1; previous >= firstTargetSection; previous--) {
        if (book.sections[previous]?.linear === 'no') continue
        const last = (await getParts(previous)).at(-1)!
        if (signal?.aborted) return
        wordsBefore += last.words
        if (last.start) {
          hasStart = true
          break
        }
      }
    }

    let wordsAfter = 0
    if (hasStart && !part.end && linear) {
      for (let next = index + 1; next < book.sections.length; next++) {
        if (book.sections[next]?.linear === 'no') continue
        if (targets.get(next)?.some(target => !target.href.split('#')[1])) break
        const [first] = await getParts(next)
        if (signal?.aborted) return
        if (first.start) break
        wordsAfter += first.words
        if (first.end) break
      }
    }

    let read: number | undefined
    if (doc?.body && position && visible) {
      const prefix = doc.createRange()
      prefix.selectNodeContents(doc.body)
      const start = part.start && findTarget(doc, part.start)
      if (part.start && !start) return
      if (start && start !== doc.body) prefix.setStartBefore(start)
      prefix.setEnd(visible.startContainer, visible.startOffset)
      read = Math.min(part.words, countWords(prefix.toString()))
    } else if (!part.start && !part.end && typeof location?.sectionFraction === 'number' && Number.isFinite(location.sectionFraction)) {
      read = Math.round(part.words * Math.min(1, Math.max(0, location.sectionFraction)))
    }
    return {
      wordCount: (hasStart ? wordsBefore : 0) + part.words + wordsAfter,
      remainingWords: read === undefined ? undefined : part.words - read + wordsAfter,
    }
  }
}

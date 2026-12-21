import { applyPointMatch, applyRuleToRuns, findPointMatch, type ReplacementApplyTo, type ReplacementRuleLike, type TextRun } from '../../../../packages/shared/src/text-replacement-engine'
import { buildTxtEpubMetadata, type TxtToEpubMetadata } from '../../../../packages/shared/src/txt-publication'

interface ExportReplacementRule {
  id?: string
  matchType: 'pattern' | 'point'
  pattern?: string | null
  replacement?: string | null
  isRegex?: boolean
  applyTo?: ReplacementApplyTo
  enabled?: boolean
  effectiveEnabled?: boolean
  locationAvailable?: boolean
  spineHref?: string | null
  textOffset?: number | null
  originalText?: string | null
}

const SKIPPED_TAGS = new Set(['script', 'style', 'noscript', 'template', 'head'])
const TITLE_TAGS = new Set(['h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'title'])
const BLOCK_TAGS = new Set(['p', 'div', 'section', 'article', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'li', 'blockquote', 'tr'])

const NAMED_ENTITIES: Record<string, string> = {
  amp: '&',
  lt: '<',
  gt: '>',
  quot: '"',
  apos: "'",
  nbsp: '\u00a0',
  emsp: '\u2003',
  ensp: '\u2002',
  mdash: '\u2014',
  ndash: '\u2013',
  hellip: '\u2026',
  ldquo: '\u201c',
  rdquo: '\u201d',
  lsquo: '\u2018',
  rsquo: '\u2019',
}

function decodeEntities(text: string): string {
  if (!text.includes('&')) return text
  return text.replace(/&(#x[0-9a-fA-F]+|#\d+|[a-zA-Z]+);/g, (full, body: string) => {
    if (body.startsWith('#x') || body.startsWith('#X')) {
      const code = Number.parseInt(body.slice(2), 16)
      return Number.isFinite(code) && code > 0 && code <= 0x10ffff ? String.fromCodePoint(code) : full
    }
    if (body.startsWith('#')) {
      const code = Number.parseInt(body.slice(1), 10)
      return Number.isFinite(code) && code > 0 && code <= 0x10ffff ? String.fromCodePoint(code) : full
    }
    return NAMED_ENTITIES[body.toLowerCase()] ?? full
  })
}

function escapeXmlText(text: string): string {
  return text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
}

interface MarkupSegment {
  kind: 'raw' | 'text'
  value: string
  heading?: number
  skipped: boolean
}

const TOKEN_RE = /<!--[\s\S]*?-->|<!\[CDATA\[[\s\S]*?\]\]>|<\?[\s\S]*?\?>|<!DOCTYPE[\s\S]*?>|<\/?([a-zA-Z][a-zA-Z0-9:_-]*)(?:\s+(?:"[^"]*"|'[^']*'|[^>"'])*)?\s*\/?>/gi

function parseMarkupSegments(markup: string): MarkupSegment[] {
  const segments: MarkupSegment[] = []
  const stack: Array<{ tag: string; heading?: number }> = []
  let lastIndex = 0

  const isSkipped = () => stack.some(({ tag }) => SKIPPED_TAGS.has(tag))
  const currentHeading = () => {
    for (let index = stack.length - 1; index >= 0; index--) {
      const heading = stack[index]!.heading
      if (heading !== undefined) return heading
    }
    return undefined
  }

  TOKEN_RE.lastIndex = 0
  let match: RegExpExecArray | null
  while ((match = TOKEN_RE.exec(markup)) !== null) {
    if (match.index > lastIndex) {
      segments.push({
        kind: 'text',
        value: markup.slice(lastIndex, match.index),
        heading: currentHeading(),
        skipped: isSkipped(),
      })
    }
    const token = match[0]
    segments.push({ kind: 'raw', value: token, skipped: isSkipped() })

    const tagName = match[1]?.toLowerCase()
    if (tagName) {
      if (token.startsWith('</')) {
        for (let i = stack.length - 1; i >= 0; i--) {
          if (stack[i]!.tag === tagName) {
            stack.length = i
            break
          }
        }
      } else if (!token.endsWith('/>') && tagName !== 'br' && tagName !== 'hr' && tagName !== 'img' && tagName !== 'meta' && tagName !== 'link') {
        stack.push({ tag: tagName, heading: TITLE_TAGS.has(tagName) ? match.index : undefined })
      }
    }
    lastIndex = match.index + token.length
  }

  if (lastIndex < markup.length) {
    segments.push({
      kind: 'text',
      value: markup.slice(lastIndex),
      heading: currentHeading(),
      skipped: isSkipped(),
    })
  }
  return segments
}

function normalizeRules(rulesJson: string): ExportReplacementRule[] {
  if (!rulesJson) return []
  const parsed = JSON.parse(rulesJson)
  if (!Array.isArray(parsed)) return []
  return parsed.filter((rule): rule is ExportReplacementRule => {
    if (!rule || typeof rule !== 'object') return false
    if (rule.locationAvailable === false) return false
    const active = rule.effectiveEnabled !== undefined ? rule.effectiveEnabled : rule.enabled
    return active !== false
  })
}

export function applyReplacements(markup: string, rulesJson: string, spineHref: string): string {
  const rules = normalizeRules(rulesJson)
  if (!rules.length) return markup

  const segments = parseMarkupSegments(markup)
  const allRuns: Array<{ segmentIndex: number; run: TextRun }> = []
  const headings = new Map<number, TextRun[]>()
  const contentRuns: TextRun[] = []

  for (let i = 0; i < segments.length; i++) {
    const seg = segments[i]!
    if (seg.kind !== 'text' || seg.skipped) continue
    const run = { text: decodeEntities(seg.value) }
    allRuns.push({ segmentIndex: i, run })
    if (seg.heading === undefined) {
      contentRuns.push(run)
    } else {
      const group = headings.get(seg.heading)
      if (group) group.push(run)
      else headings.set(seg.heading, [run])
    }
  }

  if (!allRuns.length) return markup

  const combinedRuns = allRuns.map((item) => item.run)

  for (const rule of rules) {
    if (rule.matchType !== 'pattern' || !rule.pattern) continue
    const engineRule: ReplacementRuleLike = {
      id: rule.id ?? '',
      pattern: rule.pattern,
      replacement: rule.replacement ?? '',
      isRegex: Boolean(rule.isRegex),
      applyTo: rule.applyTo ?? 'content',
    }
    try {
      if (engineRule.applyTo !== 'content') {
        for (const runs of headings.values()) applyRuleToRuns(runs, engineRule)
      }
      if (engineRule.applyTo !== 'title' && contentRuns.length > 0) applyRuleToRuns(contentRuns, engineRule)
    } catch {
      // Isolate malformed rules.
    }
  }

  for (const rule of rules) {
    if (rule.matchType !== 'point') continue
    if (!rule.spineHref || rule.spineHref !== spineHref) continue
    const snapshot = rule.originalText ?? ''
    if (!snapshot || typeof rule.textOffset !== 'number') continue
    const match = findPointMatch(combinedRuns, snapshot, rule.textOffset)
    if (!match) continue
    applyPointMatch(combinedRuns, match, rule.replacement ?? '')
  }

  for (const item of allRuns) {
    const segment = segments[item.segmentIndex]!
    if (item.run.text !== decodeEntities(segment.value)) segment.value = escapeXmlText(item.run.text)
  }
  return segments.map((seg) => seg.value).join('')
}

export function extractPlainText(markup: string): string {
  const segments = parseMarkupSegments(markup)
  const parts: string[] = []
  for (const seg of segments) {
    if (seg.skipped) continue
    if (seg.kind === 'text') {
      parts.push(decodeEntities(seg.value))
      continue
    }
    const token = seg.value
    if (token.startsWith('<![CDATA[')) {
      parts.push(token.slice(9, -3))
      continue
    }
    const brMatch = /^<br\b/i.test(token)
    if (brMatch) {
      parts.push('\n')
      continue
    }
    const closeMatch = /^<\/([a-zA-Z][a-zA-Z0-9:_-]*)\s*>$/.exec(token)
    if (closeMatch && BLOCK_TAGS.has(closeMatch[1]!.toLowerCase())) {
      parts.push('\n')
    }
  }
  return parts.join('')
    .replace(/[ \t]+\n/g, '\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim()
}

export function buildEpubMetadata(inputJson: string): string {
  const parsed = JSON.parse(inputJson) as { metadata: TxtToEpubMetadata; hasCover: boolean }
  return buildTxtEpubMetadata(parsed.metadata, Boolean(parsed.hasCover))
}

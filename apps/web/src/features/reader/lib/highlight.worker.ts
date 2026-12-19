import type { HighlightRuleDef } from '@bookdock/shared'

import { collectHighlightSpans, computeHighlightSegments, HIGHLIGHT_LIMITS, type HighlightSpan } from '@/lib/highlight-match'

self.onmessage = (event: MessageEvent<{ paragraphs: string[]; rule: HighlightRuleDef; order: number; limit: number; preview?: boolean }>) => {
  const { paragraphs, rule, order, limit } = event.data
  if (event.data.preview) {
    const sample = paragraphs[0]?.slice(0, HIGHLIGHT_LIMITS.maxSampleLength) ?? ''
    self.postMessage(sample.split('\n').map(text => computeHighlightSegments(text, [rule])))
    return
  }
  const result: HighlightSpan[][] = []
  let remaining = limit
  for (const text of paragraphs) {
    if (!remaining) break
    const spans = collectHighlightSpans(text, [rule], order).slice(0, remaining)
    remaining -= spans.length
    result.push(spans)
  }
  self.postMessage(result)
}

self.postMessage({ type: 'ready' })

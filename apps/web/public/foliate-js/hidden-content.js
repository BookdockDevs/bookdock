// Subtrees that hold text the reader never shows in the flow. Duokan books keep
// every popup note body inside `.duokan-footnote-content` (an `<ol>` of
// `li.duokan-footnote-item`s) and the reader hides it with `display:none`, so
// search, chapter statistics and TTS must skip it too: otherwise note bodies
// become search hits that navigate nowhere and get read aloud at the end of
// each chapter.
//
// Selector-only on purpose. Walking a chapter with `getComputedStyle` per node
// stalls on large books; a single `closest()` up the ancestor chain is cheap and
// covers authored `display:none` written inline.

export const HIDDEN_CONTENT_SELECTOR = [
    // Duokan popup notes
    '.duokan-footnote-content',
    '.duokan-footnote-item',
    '.epubtype-footnote',
    // EPUB3 footnotes and endnotes, whichever container the book used
    'aside[*|type~="note"]',
    'aside[*|type~="footnote"]',
    'aside[*|type~="endnote"]',
    'aside[*|type~="rearnote"]',
    '[hidden]',
    '[aria-hidden="true"]',
    // inline `display:none` / `visibility:hidden`, with or without a space
    '[style*="display:none" i]',
    '[style*="display: none" i]',
    '[style*="visibility:hidden" i]',
    '[style*="visibility: hidden" i]',
].join(', ')

export const isHiddenContent = element => !!element?.closest?.(HIDDEN_CONTENT_SELECTOR)

export const isHiddenContentNode = node => isHiddenContent(node?.parentElement)

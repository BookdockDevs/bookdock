export function convertPublicationText(doc: Document, convert: (text: string) => string): Document {
  const walker = doc.createTreeWalker(doc.body ?? doc.documentElement, NodeFilter.SHOW_TEXT)
  for (let node = walker.nextNode() as Text | null; node; node = walker.nextNode() as Text | null) {
    if (!node.parentElement || node.parentElement.closest('script, style, textarea')) continue
    const original = node.data
    const converted = convert(original)
    // A length-changing rewrite would shift existing EPUB CFI text offsets.
    node.data = converted.length === original.length ? converted : Array.from(original, (character) => {
      const value = convert(character)
      return value.length === character.length ? value : character
    }).join('')
  }
  return doc
}

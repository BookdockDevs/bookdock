/** Does the heading open with a full-width artwork element? */
function startsWithArtwork(heading: Element): boolean {
  for (const node of Array.from(heading.childNodes)) {
    if (node.nodeType === 3 /* text */) {
      if (/\S/.test(node.textContent ?? '')) return false
      continue
    }
    if (node.nodeType !== 1 /* element */) continue
    const name = (node as Element).localName
    return name === 'img' || name === 'svg' || name === 'image'
  }
  return false
}

export function markEpubChapterTitle(doc: Document, label: string): void {
  const expected = label.replace(/\s+/g, ' ').trim()
  if (!expected) return
  const headings = doc.body?.querySelectorAll('h1, h2, h3, h4, h5, h6, p')
  for (const heading of Array.from(headings ?? []).slice(0, 6)) {
    const title = heading.cloneNode(true) as Element
    for (const br of title.querySelectorAll('br')) br.replaceWith(' ')
    if (title.textContent?.replace(/\s+/g, ' ').trim() !== expected) continue
    // A volume/part plate (`<h1><img/> 第一卷 <div>小镇风云</div></h1>`) is not
    // a text title: the reader's chapter-title spacing would add a gap above
    // the full-bleed artwork and override the book's own bleed margins, which
    // is where "the volume head image does not reach the top" comes from.
    if (startsWithArtwork(heading)) continue
    heading.setAttribute('data-bd-chapter-title', '')
    break
  }
}

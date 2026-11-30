import { beforeAll, describe, expect, it } from 'vitest'

// @ts-expect-error plain vendored ESM without type declarations
import { FootnoteHandler } from '../../public/foliate-js/footnotes.js'

interface MockTarget {
  index: number
  anchor: (doc: Document) => Element | null
}

interface MockBook {
  documents: Document[]
  sections: { createDocument: () => Promise<Document> }[]
  resolveHref: (href: string) => MockTarget | Promise<MockTarget>
}

class MockFootnoteView extends HTMLElement {
  private book: MockBook | null = null

  open(book: MockBook) {
    this.book = book
    return Promise.resolve()
  }

  goTo(index: number) {
    queueMicrotask(() => {
      const doc = this.book?.documents[index]
      if (doc) this.dispatchEvent(new CustomEvent('load', { detail: { doc } }))
    })
    return Promise.resolve()
  }

  close() {}
}

beforeAll(() => {
  customElements.define('foliate-view', MockFootnoteView)
})

function bookFor(target: Element | null, index = 1): MockBook {
  const documents = Array.from({ length: index + 1 }, () => document.implementation.createHTMLDocument())
  const targetDocument = documents[index]
  if (target) targetDocument.body.append(target.cloneNode(true))
  return {
    documents,
    sections: documents.map((doc) => ({ createDocument: () => Promise.resolve(doc) })),
    resolveHref: async () => ({
      index,
      anchor: (doc) => doc.body.firstElementChild,
    }),
  }
}

describe('vendored FootnoteHandler', () => {
  it('extracts a hidden aside into a temporary view for explicit noteref links', async () => {
    const target = document.createElement('aside')
    target.id = 'note-1'
    target.setAttribute('epub:type', 'footnote')
    target.setAttribute('hidden', '')
    target.textContent = '跨章节脚注内容'
    const book = bookFor(target)
    const anchor = document.createElement('a')
    anchor.href = '#note-1'
    anchor.setAttribute('role', 'doc-noteref')
    const event = new CustomEvent('link', { cancelable: true, detail: { a: anchor, href: 'chapter-2.xhtml#note-1' } })
    const handler = new FootnoteHandler()

    const result = await handler.handle(book, event)

    expect(event.defaultPrevented).toBe(true)
    expect(result.kind).toBe('open')
    expect(result.hidden).toBe(true)
    expect(result.type).toBe('footnote')
    expect(result.view).toBeInstanceOf(MockFootnoteView)
    expect(book.documents[1].body.textContent).toContain('跨章节脚注内容')
    expect(result.target.hasAttribute('hidden')).toBe(false)
    handler.dispose(result.view)
    expect(result.view.isConnected).toBe(false)
  })

  it('resolves a same-chapter footnote through the same temporary-view path', async () => {
    const target = document.createElement('p')
    target.textContent = '同章脚注内容'
    const book = bookFor(target, 0)
    const anchor = document.createElement('a')
    anchor.href = '#note-1'
    anchor.setAttribute('epub:type', 'noteref')
    const event = new CustomEvent('link', { cancelable: true, detail: { a: anchor, href: '#note-1' } })

    const result = await new FootnoteHandler().handle(book, event)

    expect(result.kind).toBe('open')
    expect(book.documents[0].body.textContent).toBe('同章脚注内容')
  })

  it('keeps a dt definition and its following dd entries together', async () => {
    const documents = Array.from({ length: 2 }, () => document.implementation.createHTMLDocument())
    documents[1].body.innerHTML = '<dl><dt id="term">术语</dt><dd>第一段定义</dd><dd>第二段定义</dd><dt>下一个术语</dt><dd>其它内容</dd></dl>'
    const book: MockBook = {
      documents,
      sections: documents.map((doc) => ({ createDocument: () => Promise.resolve(doc) })),
      resolveHref: async () => ({
        index: 1,
        anchor: (doc) => doc.querySelector('#term'),
      }),
    }
    const anchor = document.createElement('a')
    anchor.href = 'chapter-2.xhtml#term'
    anchor.setAttribute('epub:type', 'noteref')
    const event = new CustomEvent('link', { cancelable: true, detail: { a: anchor, href: 'chapter-2.xhtml#term' } })

    const result = await new FootnoteHandler().handle(book, event)

    expect(result.kind).toBe('open')
    expect(book.documents[1].body.textContent).toContain('术语第一段定义第二段定义')
    expect(book.documents[1].body.textContent).not.toContain('下一个术语')
  })

  it('opens a bare marker link that points into a note block', async () => {
    const note = document.createElement('p')
    note.className = 'note'
    note.innerHTML = '<a id="m11"></a><a href="part0012.html#w11">[11]</a>垂花门——旧家宅院，进入大门之后，内院院门例有雕刻的垂花。'
    const book = bookFor(note, 0)
    book.resolveHref = (href) => ({ index: 0, anchor: (doc) => doc.getElementById(href.split('#')[1]!) })
    const chapter = document.implementation.createHTMLDocument()
    chapter.body.innerHTML = '<p>正文<a id="w11"></a><a href="part0012.html#m11">[11]</a></p>'
    const a = chapter.querySelector('a[href]')!
    const event = new CustomEvent('link', { cancelable: true, detail: { a, href: 'part0012.html#m11', index: 0 } })

    const result = await new FootnoteHandler().handle(book, event)

    expect(event.defaultPrevented).toBe(true)
    expect(result.kind).toBe('open')
    expect(book.documents[0].body.textContent).toContain('垂花门——旧家宅院')
    expect(book.documents[0].body.textContent).not.toContain('正文')
    expect(book.documents[0].querySelector('p.note')).not.toBeNull()
  })

  it('opens only the alt text for an unlinked Duokan marker', async () => {
    const parent = document.createElement('p')
    parent.innerHTML = '<a class="duokan-footnote"><img alt="&lt;b&gt;注释&lt;/b&gt;"></a>'
    const book = bookFor(null, 0)
    const event = new CustomEvent('link', {
      cancelable: true, detail: { a: parent.firstElementChild, href: '', index: 0 },
    })

    expect(await new FootnoteHandler().handle(book, event)).toMatchObject({
      kind: 'inline', text: '<b>注释</b>',
    })
    expect(event.defaultPrevented).toBe(true)
  })

  it('falls back to a normal jump for a marker link outside any note block', async () => {
    const heading = document.createElement('h1')
    heading.textContent = '第一回'
    const book = bookFor(heading, 0)
    const anchor = document.createElement('a')
    anchor.href = '#ch1'
    anchor.textContent = '[1]'
    const event = new CustomEvent('link', { cancelable: true, detail: { a: anchor, href: '#ch1' } })

    const result = await new FootnoteHandler().handle(book, event)

    expect(result).toEqual({ kind: 'fallback', href: '#ch1' })
  })

  it('returns fallback when an explicit reference cannot be extracted', async () => {
    const book = bookFor(null)
    book.resolveHref = async () => ({
      index: 1,
      anchor: () => null,
    })
    const anchor = document.createElement('a')
    anchor.href = '#missing'
    anchor.setAttribute('epub:type', 'noteref')
    const event = new CustomEvent('link', { cancelable: true, detail: { a: anchor, href: '#missing' } })
    const result = await new FootnoteHandler().handle(book, event)

    expect(result).toEqual({ kind: 'fallback', href: '#missing' })
  })

  it('cancels a request before the target view is created', async () => {
    let resolveTarget!: (target: { index: number; anchor: (doc: Document) => Element | null }) => void
    const book = bookFor(null)
    book.resolveHref = () => new Promise((resolve) => { resolveTarget = resolve })
    const anchor = document.createElement('a')
    anchor.href = '#note-1'
    anchor.setAttribute('epub:type', 'noteref')
    const event = new CustomEvent('link', { cancelable: true, detail: { a: anchor, href: '#note-1' } })
    const handler = new FootnoteHandler()
    const request = handler.handle(book, event) as (Promise<{ kind: string }> & { requestId?: number })

    await Promise.resolve()
    handler.cancel(request.requestId!)
    resolveTarget({ index: 1, anchor: () => null })

    await expect(request).resolves.toMatchObject({ kind: 'cancelled' })
  })
})

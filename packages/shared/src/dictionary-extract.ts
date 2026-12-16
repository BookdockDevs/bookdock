import { load } from 'cheerio/slim'
import { escapeText } from 'entities'

import type { DictionaryExtract } from './dictionary'

const allowed = new Set('p div span section b strong i em u small sup sub ruby rt rp ol ul li dl dt dd h1 h2 h3 h4 h5 h6 blockquote code pre table thead tbody tr th td'.split(' '))

export function extractDictionary(body: string, extract: DictionaryExtract) {
  const output: string[] = []
  let length = 0
  function append(text: string) {
    length += text.length
    if (length > 128_000) throw new Error('Result too large')
    output.push(text)
  }
  function section(content: string, title?: string) {
    if (!content.trim()) return
    if (title) append('<h3>' + escapeText(title) + '</h3>')
    append(content)
  }
  if (extract.mode === 'json') {
    const root: unknown = JSON.parse(body)
    for (const { path, title, limit, format } of extract.sections) {
      let values = [root]
      for (const key of path.split('.')) {
        values = values.flatMap((value): unknown[] => {
          if (Array.isArray(value) && key === '*') return value
          if (!value || typeof value !== 'object' || !Object.hasOwn(value, key)) return []
          return [(value as Record<string, unknown>)[key]]
        })
      }
      const lines = values.flat().filter((v) => ['string', 'number', 'boolean'].includes(typeof v) && String(v).trim())
      const paragraphs = lines.slice(0, limit).map((value) => {
        let text = String(value)
        if (format === 'html') {
          const $ = load(text)
          $('script,style,noscript,template').remove()
          text = $.root().text().trim()
        }
        return text ? '<p>' + escapeText(text) + '</p>' : ''
      })
      section(paragraphs.join(''), title)
    }
  } else {
    const $ = load(body)
    $('script,style,noscript,template,iframe,object,form,svg,math').remove()
    type Node = ReturnType<typeof $.root>[0]['children'][number]
    // Rebuild markup from known tags and escaped text. Never serialize source attributes.
    function render(node: Node, depth: number): string {
      if (depth > 100) throw new Error('Too deeply nested')
      if (node.type === 'text') return escapeText(node.data)
      if (node.type !== 'tag') return ''
      if (node.name === 'br') return '<br>'
      const content = node.children.map((child) => render(child, depth + 1)).join('')
      return allowed.has(node.name) ? '<' + node.name + '>' + content + '</' + node.name + '>' : content
    }
    for (const { selector, title, remove, limit } of extract.sections) {
      const matched = $.root().find(selector)
      const nodes = (limit ? matched.slice(0, limit) : matched).clone()
      for (const unwanted of remove ?? []) nodes.find(unwanted).remove()
      if (nodes.text().trim()) section(nodes.toArray().map((node) => render(node, 0)).join(''), title)
    }
  }
  return output.join('')
}

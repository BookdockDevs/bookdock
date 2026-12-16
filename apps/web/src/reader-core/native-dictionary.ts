import {
  dictionaryRuleImportSchema, dictionaryRulePresets, dictionaryRuleSchema, prepareDictionaryRequest,
  type DictionaryExtract, type DictionaryRule,
} from '@bookdock/shared'
import { extractDictionary } from '@bookdock/shared/dictionary-extract'

import { openMDict } from '../features/dictionaries/mdict'
import { valid } from '../features/dictionaries/mdict-block'
import { dictionaryDocument } from '../features/reader/lib/dictionary-document'

const host = (window as unknown as {
  webkit: { messageHandlers: { dictionary: { postMessage(value: object): Promise<string> } } }
}).webkit.messageHandlers.dictionary

async function archive(file: string) {
  return openMDict(async (offset, length) => {
    const data = new Uint8Array(length)
    for (let start = 0; start < length; start += 512 * 1024) {
      const count = Math.min(512 * 1024, length - start)
      const part = atob(await host.postMessage({ file, offset: offset + start, length: count }))
      valid(part.length === count)
      for (let i = 0; i < count; i++) data[start + i] = part.charCodeAt(i)
    }
    return data
  }, /\.mdd$/i.test(file))
}

const archives = new Map<string, ReturnType<typeof archive>>()
function open(file: string) {
  if (!archives.has(file)) archives.set(file, archive(file))
  return archives.get(file)!
}

async function resource(files: string[], key: string) {
  for (const file of files.filter((name) => /\.mdd$/i.test(name))) {
    const hit = await (await open(file)).find('\\' + key.replaceAll('/', '\\').replace(/^\\+/, ''))
    if (hit) {
      let binary = ''
      for (let i = 0; i < hit.bytes.length; i += 8192) binary += String.fromCharCode(...hit.bytes.subarray(i, i + 8192))
      return btoa(binary)
    }
  }
  return ''
}

interface Action {
  type: string
  files: string[]
  rule: DictionaryRule
  word: string
  key: string
  body: string
  extract: DictionaryExtract
  html: string
  mdx: boolean
}

export async function run(action: Action) {
  const { type, files, word, body } = action
  switch (type) {
    case 'presets': return dictionaryRulePresets
    case 'import': {
      const parsed = dictionaryRuleImportSchema.parse(JSON.parse(body))
      return Array.isArray(parsed) ? parsed : [parsed]
    }
    case 'plan': return prepareDictionaryRequest(dictionaryRuleSchema.parse(action.rule), word)
    case 'extract': {
      const bytes = Uint8Array.from(atob(body), (c) => c.charCodeAt(0))
      const charset = action.key || /<meta[^>]+charset=["']?([\w-]+)/i.exec(new TextDecoder().decode(bytes.subarray(0, 2048)))?.[1]
      const html = extractDictionary(new TextDecoder(charset).decode(bytes), action.extract)
      return { html, status: html ? 'matched' : 'unmatched' }
    }
    case 'validate':
      for (const file of files.filter((name) => /\.md[xd]$/i.test(name))) await archive(file)
      return true
    case 'lookup': {
      const result = await (await open(files.find((name) => /\.mdx$/i.test(name))!)).lookup(word)
      for (const file of files.filter((name) => /\.css$/i.test(name))) {
        if (result.html && !result.html.toLowerCase().includes(file.toLowerCase())) {
          result.html = '<link rel="stylesheet" href="' + encodeURIComponent(file) + '">' + result.html
        }
      }
      return result
    }
    case 'resource': return resource(files, action.key)
    case 'render': {
      const html = await dictionaryDocument(action.html, action.mdx ? 'native' : '', new AbortController().signal,
        { bg: 'transparent', fg: 'CanvasText', accent: 'LinkText' }, async (key) => {
          if (files?.length && !files.includes(key)) {
            const base64 = await resource(files, key)
            return new TextDecoder().decode(Uint8Array.from(atob(base64), (c) => c.charCodeAt(0)))
          }
          return host.postMessage({ css: key })
        })
      return html
        .replace('<head>', '<head><meta name="viewport" content="width=device-width, initial-scale=1">')
        .replace('</head>', '<style>body{font-size:15px;line-height:1.6}</style></head>')
    }
    default: throw new Error('Invalid dictionary operation')
  }
}

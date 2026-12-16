import { dictionaryCandidates } from '@bookdock/shared'

import { checksum, decryptIndex, unpack, valid } from './mdict-block'

export type RangeReader = (offset: number, length: number) => Promise<Uint8Array>
const maxBlock = 32 * 1024 * 1024

class Cursor {
  offset = 0
  constructor(readonly data: Uint8Array, readonly width: number) {}
  number(count = this.width) {
    valid(this.offset + count <= this.data.length)
    let value = 0
    while (count--) value = value * 256 + this.data[this.offset++]
    valid(Number.isSafeInteger(value))
    return value
  }
}

interface Block { offset: number; length: number; size: number }
interface Keys extends Block { first: string; last: string; count: number }
interface RecordBlock extends Block { start: number }

export async function openMDict(read: RangeReader, resource = false) {
  async function range(offset: number, length: number) {
    valid(Number.isSafeInteger(offset) && offset >= 0 && length > 0 && length <= maxBlock)
    const bytes = await read(offset, length)
    valid(bytes.length === length)
    return bytes
  }
  const headerSize = new Cursor(await range(0, 4), 4).number()
  valid(headerSize <= 1048576 && headerSize % 2 === 0)
  const header = await range(4, headerSize)
  const xml = new TextDecoder('utf-16le').decode(header)
  valid(resource ? /<(Library_Data|Dictionary)\b/i.test(xml) : /<Dictionary\b/i.test(xml))
  const attr = (name: string) => new RegExp('\\b' + name + '="([^"]*)"', 'i').exec(xml)?.[1] ?? ''
  const version = Number(attr('GeneratedByEngineVersion'))
  valid(version >= 1 && version < 3)
  const encryption = attr('Encrypted')
  valid(/^(0|2|no)?$/i.test(encryption))
  const wide = version >= 2
  const width = wide ? 8 : 4
  const encoding = resource ? 'utf-16le' : attr('Encoding') || 'utf-8'
  const unit = /^utf-?16/i.test(encoding) ? 2 : 1
  const decoder = new TextDecoder(/^gb/i.test(encoding) ? 'gb18030' : encoding)
  const styles = new Map<string, [string, string]>()
  const lines = attr('StyleSheet').replaceAll('&lt;', '<').replaceAll('&gt;', '>').replaceAll('&quot;', '"')
    .replaceAll('&amp;', '&').replace(/\r\n?/g, '\n').split('\n')
  for (let i = 0; i + 2 < lines.length; i += 3) styles.set(lines[i].trim(), [lines[i + 1], lines[i + 2]])
  let pos = 8 + headerSize
  const keyHeader = new Cursor(await range(pos, wide ? 44 : 16), width)
  pos += keyHeader.data.length
  const count = keyHeader.number(), total = keyHeader.number()
  valid(count > 0 && count <= 200000 && total > 0)
  const indexSize = wide ? keyHeader.number() : 0
  const indexLength = keyHeader.number(), keysLength = keyHeader.number()
  if (wide) valid(checksum(keyHeader.data.subarray(0, 40)) === keyHeader.number(4))
  const index = await range(pos, indexLength)
  pos += indexLength
  if (encryption === '2') decryptIndex(index)
  const info = new Cursor(wide ? await unpack(index, indexSize) : index, width)
  function boundary() {
    const length = info.number(wide ? 2 : 1) * unit
    const start = info.offset
    info.offset += length + (wide ? unit : 0)
    return decoder.decode(info.data.subarray(start, start + length)).replaceAll('\0', '')
  }
  function block(cursor: Cursor): Block {
    const length = cursor.number(), size = cursor.number()
    valid(length >= 8 && length <= maxBlock && size <= maxBlock)
    const offset = pos
    pos += length
    return { offset, length, size }
  }
  const keys: Keys[] = []
  const keyEnd = pos + keysLength
  let entries = 0
  for (let i = 0; i < count; i++) {
    const n = info.number()
    valid(n > 0 && n <= 200000)
    entries += n
    keys.push({ count: n, first: boundary(), last: boundary(), ...block(info) })
  }
  valid(entries === total && pos === keyEnd && info.offset === info.data.length)
  const recordHeader = new Cursor(await range(pos, width * 4), width)
  pos += width * 4
  const recordCount = recordHeader.number()
  valid(recordHeader.number() === total && recordCount <= 400000)
  const length = recordHeader.number(), recordLength = recordHeader.number()
  valid(length === recordCount * width * 2)
  const records = new Cursor(await range(pos, length), width)
  pos += length
  const recordEnd = pos + recordLength
  const blocks: RecordBlock[] = []
  let end = 0
  for (let i = 0; i < recordCount; i++) {
    const item = block(records)
    blocks.push({ ...item, start: end })
    end += item.size
  }
  valid(pos === recordEnd)
  await range(pos - 1, 1)
  async function load(item: Block) {
    return unpack(await range(item.offset, item.length), item.size)
  }
  const fold = (s: string) => resource ? s.toLowerCase().replace(/^\\+/, '') :
    s.toLowerCase().replace(/[\s.,'"/\\@_()[\]{}:;!?-]/g, '')
  async function find(word: string) {
    const normalized = fold(word), lower = word.toLowerCase()
    let match: { key: string; start: number; stop?: number; index: number; rank: number } | undefined
    for (const [index, item] of keys.entries()) {
      if ((normalized < fold(item.first) || normalized > fold(item.last)) &&
          (lower < item.first.toLowerCase() || lower > item.last.toLowerCase())) continue
      const cursor = new Cursor(await load(item), width)
      for (let i = 0; i < item.count; i++) {
        const start = cursor.number()
        const from = cursor.offset
        while (cursor.number(unit) !== 0) { /* null-terminated key */ }
        const key = decoder.decode(cursor.data.subarray(from, cursor.offset - unit))
        const rank = key === word ? 0 : key.toLowerCase() === lower ? 1 : fold(key) === normalized ? 2 : 3
        if (rank < (match?.rank ?? 3)) {
          const stop = i + 1 < item.count ? new Cursor(cursor.data.subarray(cursor.offset), width).number() : undefined
          match = { key, start, stop, index, rank }
        }
        if (!rank) break
      }
      if (match?.rank === 0) break
    }
    if (!match) return null
    const { start, key, index } = match
    const next = keys[index + 1]
    const stop = match.stop ?? (next ? new Cursor(await load(next), width).number() : end)
    valid(stop >= start && stop <= end && stop - start <= (resource ? maxBlock : maxBlock / 4))
    const bytes = new Uint8Array(stop - start)
    for (const item of blocks) {
      if (item.start >= stop) break
      if (item.start + item.size <= start) continue
      const chunk = await load(item)
      bytes.set(chunk.subarray(Math.max(0, start - item.start), stop - item.start), Math.max(0, item.start - start))
    }
    return { key, bytes }
  }
  async function lookup(query: string) {
    const visited = new Set<string>()
    for (let word of dictionaryCandidates(query)) {
      for (let hop = 0; hop < 6 && !visited.has(word); hop++) {
        visited.add(word)
        const hit = await find(word)
        if (!hit) break
        const value = decoder.decode(hit.bytes).replaceAll('\0', '')
        if (value.trim().startsWith('@@@LINK=')) { word = value.trim().slice(8).trim(); continue }
        const html = value.replace(/\x60(\d+)\x60([^\x60]*)/g, (original, id, body) => {
          const tags = styles.get(id)
          return tags ? tags[0] + body + tags[1] : original
        })
        return { headword: hit.key, html }
      }
    }
    return { headword: null, html: '' }
  }
  return { lookup, find }
}

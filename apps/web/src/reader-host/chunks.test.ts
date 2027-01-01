import { describe, expect, it } from 'vitest'

import { READER_CHUNK_BYTES, splitChunkMessages, uint8ToBase64 } from './chunks'

describe('reader host chunks', () => {
  it('encodes bytes as base64', () => {
    expect(uint8ToBase64(new Uint8Array([0, 1, 2, 250, 255]))).toBe('AAEC+v8=')
  })

  it('splits persisted data into offset-ordered 256 KiB chunks', () => {
    const bytes = new Uint8Array(READER_CHUNK_BYTES + 3)
    for (let i = 0; i < bytes.length; i++) bytes[i] = i % 251
    const chunks = splitChunkMessages('epub', bytes)
    expect(chunks.map(chunk => chunk.offset)).toEqual([0, READER_CHUNK_BYTES])
    expect(chunks.map(chunk => chunk.kind)).toEqual(['epub', 'epub'])
    expect(atob(chunks[0].base64).length).toBe(READER_CHUNK_BYTES)
    const tail = atob(chunks[1].base64)
    expect(tail.length).toBe(3)
    expect(tail.charCodeAt(0)).toBe(READER_CHUNK_BYTES % 251)
    expect(tail.charCodeAt(2)).toBe((READER_CHUNK_BYTES + 2) % 251)
  })
})

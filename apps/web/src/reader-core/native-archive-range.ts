const LOCAL_RANGE_BLOCK_SIZE = 64 * 1024
const LOCAL_RANGE_CACHE_BLOCKS = 8

export function cacheLocalArchiveRanges(
  size: number,
  readRange: (offset: number, length: number) => Promise<Uint8Array>,
): (offset: number, length: number) => Promise<Uint8Array> {
  const blocks = new Map<number, Promise<Uint8Array>>()

  function readBlock(start: number) {
    let block = blocks.get(start)
    if (block) {
      blocks.delete(start)
    } else {
      block = readRange(start, Math.min(LOCAL_RANGE_BLOCK_SIZE, size - start)).catch((error) => {
        if (blocks.get(start) === block) blocks.delete(start)
        throw error
      })
    }
    blocks.set(start, block)
    if (blocks.size > LOCAL_RANGE_CACHE_BLOCKS) {
      const oldest = blocks.keys().next()
      if (!oldest.done) blocks.delete(oldest.value)
    }
    return block
  }

  return async (offset, length) => {
    if (offset < 0 || length < 0 || offset + length > size) throw new RangeError('Invalid publication range')
    if (length > LOCAL_RANGE_BLOCK_SIZE) return readRange(offset, length)

    const bytes = new Uint8Array(length)
    for (let copied = 0; copied < length;) {
      const position = offset + copied
      const start = position - position % LOCAL_RANGE_BLOCK_SIZE
      const block = await readBlock(start)
      const from = position - start
      const count = Math.min(length - copied, block.length - from)
      if (count <= 0) throw new Error('Incomplete publication range')
      bytes.set(block.subarray(from, from + count), copied)
      copied += count
    }
    return bytes
  }
}

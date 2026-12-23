import { describe, expect, it, vi } from 'vitest'

import { cacheLocalArchiveRanges } from './native-archive-range'

const blockSize = 64 * 1024

describe('cacheLocalArchiveRanges', () => {
  it('shares reads, preserves byte offsets across blocks and reads the partial tail', async () => {
    const archive = Uint8Array.from({ length: 2 * blockSize + 12 }, (_, index) => index % 251)
    const load = vi.fn(async (offset: number, length: number) => archive.slice(offset, offset + length))
    const read = cacheLocalArchiveRanges(archive.length, load)

    await expect(Promise.all([read(blockSize - 2, 5), read(20, 8), read(blockSize + 6, 32)])).resolves.toEqual([
      archive.slice(blockSize - 2, blockSize + 3),
      archive.slice(20, 28),
      archive.slice(blockSize + 6, blockSize + 38),
    ])
    expect(load.mock.calls).toEqual([[0, blockSize], [blockSize, blockSize]])
    await expect(read(2 * blockSize + 4, 8)).resolves.toEqual(archive.slice(-8))
    expect(load).toHaveBeenLastCalledWith(2 * blockSize, 12)

    await expect(read(8, blockSize + 1)).resolves.toEqual(archive.slice(8, blockSize + 9))
    expect(load).toHaveBeenLastCalledWith(8, blockSize + 1)
  })

  it('retries failed blocks and drops the oldest block at the cache limit', async () => {
    const load = vi.fn(async (_offset: number, length: number) => new Uint8Array(length))
      .mockRejectedValueOnce(new Error('Read failed'))
    const read = cacheLocalArchiveRanges(10 * blockSize, load)

    await expect(read(0, 4)).rejects.toThrow('Read failed')
    await read(0, 4)
    for (let block = 1; block <= 8; block++) await read(block * blockSize, 4)
    await read(0, 4)

    expect(load.mock.calls.filter(([offset]) => offset === 0)).toHaveLength(3)
  })
})

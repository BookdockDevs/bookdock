const limit = 32 * 1024 * 1024

export function valid(condition: unknown): asserts condition {
  if (!condition) throw new Error('Invalid or unsupported dictionary block')
}

// MDict encrypts the key index with a single eight-byte RIPEMD-128 input.
export function indexDigest(input: Uint8Array) {
  const block = new Uint8Array(64)
  block.set(input)
  block[input.length] = 128
  block[56] = input.length * 8
  const words = new DataView(block.buffer)
  const initial = [0x67452301, 0xefcdab89, 0x98badcfe, 0x10325476]
  const order = [
    '0123456789abcdef', '74d1a6f3c0952eb8', '3ae49f812706db5c', '19ba08c4d37fe562',
    '5e7092b4d6f81a3c', '6b370d5aef8c4912', 'f5137e69b8c2a04d', '86413bf05c2d97ae',
  ]
  const shifts = [
    'befc 5879 bdef 6798', '768d b97f 7cf9 b7dc', 'bd67 e9df e8d6 5c75', 'bcef ef98 9e56 865c',
    '899b dff5 778b eec6', '9df7 c89b 77c7 6fdb', '97fb 866e cd5e dd75', 'f58b ee6e 69c9 c5f8',
  ].map((s) => s.replaceAll(' ', ''))
  const constants = [0, 0x5a827999, 0x6ed9eba1, 0x8f1bbcdc, 0x50a28be6, 0x5c4dd124, 0x6d703ef3, 0]
  function lane(right: boolean) {
    let [a, b, c, d] = initial
    for (let i = 0; i < 64; i++) {
      const row = (i >> 4) + (right ? 4 : 0)
      const fn = [b ^ c ^ d, (b & c) | (~b & d), (b | ~c) ^ d, (b & d) | (c & ~d)]
      const x = words.getUint32(parseInt(order[row][i % 16], 16) * 4, true)
      const n = parseInt(shifts[row][i % 16], 16)
      const sum = a + fn[right ? 7 - row : row] + x + constants[row]
      a = d
      d = c
      c = b
      b = (sum << n) | (sum >>> (32 - n))
    }
    return [a, b, c, d]
  }
  const left = lane(false), right = lane(true)
  const result = new DataView(new ArrayBuffer(16))
  for (let i = 0; i < 4; i++) result.setUint32(i * 4, initial[(i + 1) % 4] + left[(i + 2) % 4] + right[(i + 3) % 4], true)
  return new Uint8Array(result.buffer)
}

export function decryptIndex(data: Uint8Array) {
  const key = indexDigest(Uint8Array.of(...data.slice(4, 8), 0x95, 0x36, 0, 0))
  let previous = 0x36
  for (let i = 8; i < data.length; i++) {
    const byte = data[i]
    data[i] = ((byte >> 4) | (byte << 4)) ^ previous ^ (i - 8) ^ key[(i - 8) % 16]
    previous = byte
  }
}

// LZO1X matches can overlap. The previous literal run selects the short opcode.
export function decodeLzo(source: Uint8Array, output: Uint8Array) {
  let pos = 0, end = 0, state = 0
  function byte() {
    valid(pos < source.length)
    return source[pos++]
  }
  function length(n: number, mask: number) {
    if (n) return n
    let size = mask
    while (source[pos] === 0) { pos++; size += 255 }
    return size + byte()
  }
  function literal(count: number) {
    valid(end + count <= output.length && pos + count <= source.length)
    output.set(source.subarray(pos, pos + count), end)
    end += count
    pos += count
    state = Math.min(4, count)
  }
  if (source[0] > 17) literal(byte() - 17)
  while (true) {
    const op = byte()
    if (op < 16 && !state) { literal(length(op, 15) + 3); continue }
    let distance: number, count: number, tail = op & 3
    if (op >= 64) {
      count = (op >> 5) + 1
      distance = 1 + ((op >> 2) & 7) + (byte() << 3)
    } else if (op >= 16) {
      const mask = op >= 32 ? 31 : 7
      count = length(op & mask, mask) + 2
      const pair = byte() | (byte() << 8)
      tail = pair & 3
      distance = (pair >> 2) + (op >= 32 ? 1 : 16384 + ((op & 8) << 11))
      if (op < 32 && distance === 16384) {
        valid(count === 3 && end === output.length && pos === source.length)
        return
      }
    } else {
      count = state === 4 ? 3 : 2
      distance = 1 + (state === 4 ? 2048 : 0) + (op >> 2) + (byte() << 2)
    }
    valid(distance <= end && end + count <= output.length)
    while (count-- > 0) { output[end] = output[end - distance]; end++ }
    literal(tail)
  }
}

export function checksum(bytes: Uint8Array) {
  let a = 1, b = 0
  for (const x of bytes) { a = (a + x) % 65521; b = (b + a) % 65521 }
  return (b * 65536 + a) >>> 0
}

export async function unpack(bytes: Uint8Array, size: number) {
  valid(size >= 0 && size <= limit && bytes.length >= 8)
  const header = new DataView(bytes.buffer, bytes.byteOffset, 8)
  const type = header.getUint32(0, true)
  const data = bytes.slice(8)
  const output = new Uint8Array(size)
  if (type === 0) {
    valid(data.length === size)
    output.set(data)
  } else if (type === 1) decodeLzo(data, output)
  else {
    valid(type === 2)
    const reader = new Blob([data]).stream().pipeThrough(new DecompressionStream('deflate')).getReader()
    let offset = 0
    try {
      while (true) {
        const { done, value } = await reader.read()
        if (done) break
        valid(offset + value.length <= size)
        output.set(value, offset)
        offset += value.length
      }
      valid(offset === size)
    } finally { await reader.cancel() }
  }
  valid(checksum(output) === header.getUint32(4))
  return output
}

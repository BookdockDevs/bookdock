export const READER_CHUNK_BYTES = 256 * 1024

const BASE64_STEP = 0x8000

export function uint8ToBase64(bytes: Uint8Array): string {
  let binary = ''
  for (let i = 0; i < bytes.length; i += BASE64_STEP) {
    binary += String.fromCharCode(...bytes.subarray(i, i + BASE64_STEP))
  }
  return btoa(binary)
}

export interface ReaderChunk {
  kind: string
  offset: number
  base64: string
}

/** Splits persisted bytes into the 256 KiB base64 chunks both native bridges already accept. */
export function splitChunkMessages(kind: string, bytes: Uint8Array, chunkBytes = READER_CHUNK_BYTES): ReaderChunk[] {
  const chunks: ReaderChunk[] = []
  for (let offset = 0; offset < bytes.length; offset += chunkBytes) {
    chunks.push({
      kind,
      offset,
      base64: uint8ToBase64(bytes.subarray(offset, Math.min(bytes.length, offset + chunkBytes))),
    })
  }
  return chunks
}

export async function blobChunks(kind: string, blob: Blob, chunkBytes = READER_CHUNK_BYTES): Promise<ReaderChunk[]> {
  return splitChunkMessages(kind, new Uint8Array(await blob.arrayBuffer()), chunkBytes)
}

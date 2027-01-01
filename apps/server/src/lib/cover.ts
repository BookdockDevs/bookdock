import sharp from 'sharp'

import { log } from './logger'

/**
 * Derived cover tiers. Each tier caps the rendered *width* in pixels, matching
 * the original single-thumbnail generator, and serves WebP.
 *
 * Cover responses are cached as `private, immutable` for a year, so a tier's
 * pixel content is frozen for existing clients. Changing a tier's width in
 * place would serve mixed resolutions under the same URL; add a new tier name
 * (or bump the URL) instead.
 */
export type CoverTier = 'small' | 'medium' | 'large'
export type CoverSize = CoverTier | 'original' | 'thumb'

export const COVER_TIER_WIDTH: Record<CoverTier, number> = {
  small: 240,
  medium: 480,
  large: 960,
}

const COVER_KEY_PATTERN = /\.cover\.[^.]+$/
const COVER_VARIANT_SUFFIX: Record<CoverTier, string> = {
  small: '.thumb.small.webp',
  medium: '.thumb.webp',
  large: '.thumb.large.webp',
}
const COVER_VARIANT_STORAGE_PATTERN = /\.thumb(?:\.(?:small|large))?\.webp$/

export function isCoverTier(value: string | null | undefined): value is CoverTier {
  return value === 'small' || value === 'medium' || value === 'large'
}

/** Unknown or legacy (`thumb`) size params resolve to the medium tier. */
export function resolveCoverSizeParam(value: string | null | undefined): CoverSize {
  if (value === 'original') return 'original'
  if (isCoverTier(value)) return value
  return 'medium'
}

/**
 * Storage key of a derived cover variant, or null when the key does not follow
 * the `.cover.<ext>` shape (legacy keys have no derived variants).
 */
export function coverVariantKey(coverKey: string, tier: CoverTier): string | null {
  if (!COVER_KEY_PATTERN.test(coverKey)) return null
  return coverKey.replace(COVER_KEY_PATTERN, COVER_VARIANT_SUFFIX[tier])
}

/** Storage key of the WebP medium thumbnail (the historical `.thumb.webp`). */
export function coverThumbnailKey(coverKey: string): string {
  return coverVariantKey(coverKey, 'medium') ?? coverKey
}

/** All derived storage keys for a cover key; empty for non-cover keys. */
export function coverVariantKeys(coverKey: string): string[] {
  if (!COVER_KEY_PATTERN.test(coverKey)) return []
  return (Object.keys(COVER_VARIANT_SUFFIX) as CoverTier[]).map((tier) => coverVariantKey(coverKey, tier)!)
}

/**
 * Derived cover thumbnails are regenerable caches. Keeping them local avoids
 * queueing a remote transfer for files that are not registered in `blobs`.
 */
export function isCoverVariantStorageKey(key: string): boolean {
  return (key.startsWith('blobs/') || key.startsWith('covers/')) && COVER_VARIANT_STORAGE_PATTERN.test(key)
}

export function detectImageExtension(buffer: Buffer): string | null {
  if (buffer.length < 4) return null
  if (buffer[0] === 0x89 && buffer[1] === 0x50 && buffer[2] === 0x4e && buffer[3] === 0x47) return 'png'
  if (buffer[0] === 0xff && buffer[1] === 0xd8 && buffer[2] === 0xff) return 'jpg'
  if (buffer.length >= 6 && (buffer.toString('ascii', 0, 6) === 'GIF87a' || buffer.toString('ascii', 0, 6) === 'GIF89a')) return 'gif'
  if (buffer.length >= 12 && buffer.toString('ascii', 0, 4) === 'RIFF' && buffer.toString('ascii', 8, 12) === 'WEBP') return 'webp'
  const header = buffer.toString('utf8', 0, Math.min(buffer.length, 4096)).replace(/^\uFEFF/, '')
  if (/<svg(?:\s|>)/i.test(header)) return 'svg'
  return null
}

export function blobKey(hash: string, ext: string): string {
  return `blobs/${hash.slice(0, 2)}/${hash}${ext}`
}

export async function generateCoverVariant(buffer: Buffer, tier: CoverTier, ext?: string | null): Promise<Buffer | null> {
  const actualExt = ext || detectImageExtension(buffer)
  if (actualExt === 'svg') return buffer
  try {
    return await sharp(buffer)
      .resize({ width: COVER_TIER_WIDTH[tier], withoutEnlargement: true })
      .webp({ quality: 80 })
      .toBuffer()
  } catch (err) {
    log('warn', 'cover_thumbnail_failed', { error: err })
    return null
  }
}

export async function generateCoverThumbnail(buffer: Buffer, ext?: string | null): Promise<Buffer | null> {
  return generateCoverVariant(buffer, 'medium', ext)
}

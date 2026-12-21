export const UPLOAD_ACCEPTED_EXTENSIONS = ['.epub', '.txt'] as const

export function supportedFile(name: string): boolean {
  const lower = name.toLowerCase()
  return UPLOAD_ACCEPTED_EXTENSIONS.some((extension) => lower.endsWith(extension))
}

export function uploadFileIssue(name: string, size: number, maxBytes: number): 'unsupported' | 'too-large' | null {
  if (name.length > 1024 || !supportedFile(name) || !Number.isSafeInteger(size) || size <= 0) return 'unsupported'
  return size > maxBytes ? 'too-large' : null
}

export function formatBytes(bytes: number | null): string {
  if (bytes === null) return '—'
  if (bytes < 1024) return `${bytes} B`
  const units = ['B', 'KB', 'MB', 'GB']
  const unit = Math.min(Math.floor(Math.log(bytes) / Math.log(1024)), units.length - 1)
  return `${Number((bytes / 1024 ** unit).toFixed(1))} ${units[unit]}`
}

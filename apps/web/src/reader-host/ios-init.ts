import { getProgressRestoreTarget, type ProgressRestoreState } from '../reader-core/progress-restoration'
import type { ReaderLabels } from './host'

/** `window.publicationInput` injected by PublicationReader.swift (WKUserScript, document start). */
export interface IosPublicationInput {
  title?: string
  format?: string
  revisionId?: string
  position?: string
  progress?: ProgressRestoreState | null
  theme?: Record<string, unknown> | null
  appearance?: { systemDark?: boolean } | null
  online?: boolean
  localArchiveSize?: number | null
  serverSearch?: boolean
  searchHistory?: string[]
  chineseConversion?: string
  cleanReading?: boolean
  chapterRemainingTimeTemplate?: string
  wordsPerMinute?: number | null
  playMediaLabel?: string
  retryMediaLabel?: string
  fullscreenMediaLabel?: string
  validatingImport?: boolean
  fileName?: string | null
  normalizeTitle?: boolean
  conversionOnly?: boolean
  wordCountOnly?: boolean
  contentRevision?: string
  tocRule?: unknown
  conversion?: unknown
  replacements?: unknown[]
  active?: boolean
  isPad?: boolean
  [key: string]: unknown
}

export interface IosHostInput {
  /** `window.readerLabels` injected by the native side. */
  readerLabels?: Record<string, string>
  /** Current `--bd-safe-area-*` values measured by the adapter before the shell boots. */
  safeArea?: { top: number; right: number; bottom: number; left: number }
}

const READER_LABEL_KEYS = [
  'note', 'footnote', 'endnote', 'biblioentry', 'definition', 'copy', 'copied', 'jump', 'back', 'close',
] as const satisfies readonly (keyof ReaderLabels)[]

/**
 * Maps the iOS publicationInput payload onto the canonical reader init payload consumed by
 * the shared shell (`bootReaderHost` -> `startReading` / `runImportValidation`).
 */
export function normalizeIosInit(input: IosPublicationInput | undefined, env: IosHostInput = {}) {
  const source = input ?? {}
  const labels: Partial<ReaderLabels> = {}
  for (const key of READER_LABEL_KEYS) {
    const value = env.readerLabels?.[key]
    if (typeof value === 'string' && value) labels[key] = value
  }
  const mediaLabels = [
    ['playMedia', source.playMediaLabel],
    ['retryMedia', source.retryMediaLabel],
    ['fullscreenMedia', source.fullscreenMediaLabel],
  ] as const satisfies readonly [keyof ReaderLabels, string | undefined][]
  for (const [key, value] of mediaLabels) {
    if (typeof value === 'string' && value) labels[key] = value
  }

  const revisionId = typeof source.revisionId === 'string' ? source.revisionId : ''
  const conversion = source.conversion && typeof source.conversion === 'object'
    ? source.conversion as Record<string, unknown>
    : null
  const fileName = typeof source.fileName === 'string'
    ? source.fileName
    : typeof conversion?.fileName === 'string' ? conversion.fileName : null
  const contentRevision = typeof source.contentRevision === 'string'
    ? source.contentRevision
    : typeof conversion?.contentRevision === 'string'
      ? conversion.contentRevision
      : typeof conversion?.id === 'string' ? conversion.id : undefined
  const rawProgress = source.progress && typeof source.progress === 'object' ? source.progress : undefined
  const target = getProgressRestoreTarget(rawProgress, revisionId)
  let progress: ProgressRestoreState | undefined = rawProgress
  // iOS falls back to the injected CFI string when progress carries neither a content CFI nor a fraction.
  if (!target.contentCfi && target.fraction === undefined && typeof source.position === 'string' && source.position) {
    progress = { ...(rawProgress ?? {}), cfi: source.position }
  }

  return {
    mode: source.validatingImport ? 'validate-import' : 'read',
    source: source.online ? 'manifest' : 'local',
    format: typeof source.format === 'string' && source.format ? source.format : 'epub',
    title: typeof source.title === 'string' ? source.title : '',
    revisionId,
    localArchiveSize: typeof source.localArchiveSize === 'number' ? source.localArchiveSize : undefined,
    labels: Object.keys(labels).length ? labels : undefined,
    safeArea: env.safeArea,
    themeSource: source.theme && typeof source.theme === 'object' ? source.theme : undefined,
    systemDark: Boolean(source.appearance?.systemDark),
    progress,
    searchHistory: Array.isArray(source.searchHistory) ? source.searchHistory : [],
    serverSearch: Boolean(source.serverSearch),
    chineseConversion: typeof source.chineseConversion === 'string' ? source.chineseConversion : 'off',
    cleanReading: Boolean(source.cleanReading),
    chapterRemainingTimeTemplate: typeof source.chapterRemainingTimeTemplate === 'string' ? source.chapterRemainingTimeTemplate : undefined,
    wordsPerMinute: typeof source.wordsPerMinute === 'number' && Number.isFinite(source.wordsPerMinute) ? source.wordsPerMinute : undefined,
    fileName,
    normalizeTitle: source.normalizeTitle !== false,
    conversionOnly: Boolean(source.conversionOnly),
    wordCountOnly: Boolean(source.wordCountOnly),
    conversion: conversion ? {
      fileName: typeof conversion.fileName === 'string' && conversion.fileName ? conversion.fileName : fileName ?? undefined,
      title: typeof conversion.title === 'string' ? conversion.title : undefined,
      contentRevision,
    } : undefined,
    contentRevision,
    tocRule: source.tocRule,
    // iOS delivers replacement rules inline; the shell expects them after `resolve-replacement-rules`.
    replacements: Array.isArray(source.replacements) ? source.replacements : [],
  }
}

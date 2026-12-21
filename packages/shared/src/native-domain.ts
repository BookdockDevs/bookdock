import { projectDeviceReading, type DeviceReadingRange } from './device-reading-projection'
import { EDGE_CHROMIUM_MAJOR_VERSION, EDGE_CHROMIUM_VERSION, EDGE_DEFAULT_VOICE, EDGE_SPEECH_URL, edgeHeaders } from './edge-speech-codec'
import { getErrorKeyByCode } from './error-keys'
import { LEGADO_ENTRY_MAX_BYTES, normalizeLegado } from './legado-import'
import {
  LOCAL_IMPORT_MAX_IMAGES, LOCAL_IMPORT_MAX_IMAGES_PER_NOTE, LOCAL_IMPORT_MAX_PAYLOAD_BYTES, localBookImportPayloadSchema,
} from './local-book-transfer'
import { REVIEW_BODY_MAX_LENGTH, REVIEW_TITLE_MAX_LENGTH } from './review'
import { reviewExcerpt } from './review-markdown'
import {
  BACKGROUND_OPTIONS, BRAND_OPTIONS, calendarPartsForDay, DEFAULT_SHARE_CARD_PREFS, excerptParagraphs,
  EXCERPT_MAX_CHARS, formatChineseShareDay, formatShareDay, NOTE_MAX_CHARS, QUOTE_MAX_CHARS,
  SHARE_CARD_LABELS, SHARE_CARD_TEMPLATES, shareFileNameForDay, truncateExcerpt, type ShareDay,
} from './share-card'
import { WEREAD_READINFO_ENDPOINT } from './weread-import'

export { getErrorKeyByCode, reviewExcerpt }

export function wereadReadInfoEndpoint() { return WEREAD_READINFO_ENDPOINT }

export function limits() {
  return {
    legadoEntryBytes: LEGADO_ENTRY_MAX_BYTES,
    reviewTitle: REVIEW_TITLE_MAX_LENGTH, reviewBody: REVIEW_BODY_MAX_LENGTH,
    transferImages: LOCAL_IMPORT_MAX_IMAGES, transferImagesPerNote: LOCAL_IMPORT_MAX_IMAGES_PER_NOTE,
    transferPayloadBytes: LOCAL_IMPORT_MAX_PAYLOAD_BYTES,
  }
}

export function validateTransfer(payload: string) {
  return localBookImportPayloadSchema.safeParse(JSON.parse(payload)).success
}

export function shareSpecification() {
  return {
    templates: SHARE_CARD_TEMPLATES, backgrounds: BACKGROUND_OPTIONS, brands: BRAND_OPTIONS,
    defaults: DEFAULT_SHARE_CARD_PREFS, labels: SHARE_CARD_LABELS,
  }
}

export function shareCopy(body: string, quote: string, idea: boolean) {
  const text = truncateExcerpt(body, idea ? NOTE_MAX_CHARS : EXCERPT_MAX_CHARS)
  const paragraphs = excerptParagraphs(text)
  return {
    paragraphs: paragraphs.length ? paragraphs : [text],
    quote: idea && quote ? truncateExcerpt(quote, QUOTE_MAX_CHARS) : null,
    length: [...body].length,
  }
}

export function shareDate(components: ShareDay) {
  return {
    ...calendarPartsForDay(components),
    numeric: formatShareDay(components),
    chinese: formatChineseShareDay(components),
  }
}

export { shareFileNameForDay }

export { edgeBinaryBodyStart, edgeSpeechFrames, parseEdgeTextFrame, parseEdgeWordBoundaries } from './edge-speech-codec'

export function edgeConfiguration() {
  return { url: EDGE_SPEECH_URL, version: EDGE_CHROMIUM_VERSION, major: EDGE_CHROMIUM_MAJOR_VERSION, voice: EDGE_DEFAULT_VOICE }
}

export function edgeFramePath(header: string) {
  return edgeHeaders(header).path ?? null
}

export function legadoPreview(shelf: string, notes: string, durations: string): ReturnType<typeof normalizeLegado> {
  const rows = [shelf, notes, durations].map((json) => {
    const value: unknown = JSON.parse(json)
    if (!Array.isArray(value)) throw new Error('Invalid Legado backup entry')
    return value
  })
  return normalizeLegado(rows[0]!, rows[1]!, rows[2]!)
}

export { normalizeWereadHighlight, normalizeWereadReview, wereadUndatedTotal } from './weread-import'

export function deviceReadingProjection(books: string, range: DeviceReadingRange) {
  return projectDeviceReading(JSON.parse(books), range)
}

export function deviceReadingSummary(books: string, today: string) {
  return deviceReadingProjection(books, { today }).summary
}

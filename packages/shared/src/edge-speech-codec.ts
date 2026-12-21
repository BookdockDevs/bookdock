import type { TtsWordBoundary } from './contract'

export const EDGE_SPEECH_URL = 'wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1'
export const EDGE_CHROMIUM_VERSION = '143.0.3650.75'
export const EDGE_CHROMIUM_MAJOR_VERSION = EDGE_CHROMIUM_VERSION.split('.')[0]

export const EDGE_DEFAULT_VOICE = 'zh-CN-XiaoxiaoNeural'

function edgeLanguage(voice: string) {
  const parts = voice.split('-')
  return parts.length >= 2 ? `${parts[0]}-${parts[1]}` : 'zh-CN'
}

function escapeXml(text: string) {
  return text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&apos;')
}

function edgeSsml(text: string, voice: string, rate: number) {
  const relativeRate = `${rate >= 1 ? '+' : ''}${Math.round((rate - 1) * 100)}%`
  return `<speak version="1.0" xmlns="http://www.w3.org/2001/10/synthesis" xml:lang="${edgeLanguage(voice)}"><voice name="${escapeXml(voice)}"><prosody rate="${relativeRate}" pitch="0Hz">${escapeXml(text)}</prosody></voice></speak>`
}

function edgeFrame(headers: Record<string, string>, body: string) {
  const headerText = Object.entries(headers).map(([key, value]) => `${key}: ${value}`).join('\r\n')
  return `${headerText}\r\n\r\n${body}`
}

export function edgeHeaders(message: string) {
  const separator = message.search(/\r?\n\r?\n/)
  const headerPart = separator >= 0 ? message.slice(0, separator) : message
  const headers: Record<string, string> = {}
  for (const line of headerPart.split(/\r?\n/)) {
    const index = line.indexOf(':')
    if (index > 0) headers[line.slice(0, index).trim().toLowerCase()] = line.slice(index + 1).trim()
  }
  return headers
}

export function parseEdgeTextFrame(message: string) {
  const separator = message.search(/\r?\n\r?\n/)
  const headerEnd = separator >= 0 ? separator : message.length
  return { path: edgeHeaders(message).path, body: separator >= 0 ? message.slice(headerEnd).replace(/^\r?\n\r?\n/, '') : '' }
}

export function edgeBinaryBodyStart(first: number, second: number, length: number): number | null {
  if (length < 2) return null
  const bodyStart = (first * 256 + second) + 2
  return bodyStart <= length ? bodyStart : null
}

export function parseEdgeWordBoundaries(body: string): TtsWordBoundary[] {
  try {
    const metadata = JSON.parse(body) as { Metadata?: Array<{ Type?: unknown; Data?: { Offset?: unknown; Duration?: unknown; text?: { Text?: unknown } } }> }
    return (metadata.Metadata ?? []).flatMap((item) => {
      const { Offset: offset, Duration: duration, text } = item.Data ?? {}
      if (item.Type !== 'WordBoundary' || typeof offset !== 'number' || !Number.isFinite(offset) || offset < 0 || typeof text?.Text !== 'string' || !text.Text) return []
      return [{ offset, duration: typeof duration === 'number' && Number.isFinite(duration) && duration > 0 ? duration : 0, text: text.Text }]
    })
  } catch {
    return []
  }
}

export function edgeSpeechFrames(text: string, voice: string, rate: number, connectionId: string, date: string) {
  const config = edgeFrame({
    'Content-Type': 'application/json; charset=utf-8',
    Path: 'speech.config',
    'X-Timestamp': date,
  }, JSON.stringify({
    context: {
      synthesis: {
        audio: {
          metadataoptions: { sentenceBoundaryEnabled: false, wordBoundaryEnabled: true },
          outputFormat: 'audio-24khz-48kbitrate-mono-mp3',
        },
      },
    },
  }))
  const content = edgeFrame({
    'Content-Type': 'application/ssml+xml',
    Path: 'ssml',
    'X-RequestId': connectionId,
    'X-Timestamp': date,
  }, edgeSsml(text, voice, rate))

  return { config, content }
}

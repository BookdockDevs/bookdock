import { randomUUID } from 'node:crypto'

import type { TtsEdgeSpeechReq, TtsWordBoundary } from '@bookdock/shared'
import WebSocket from 'ws'

import {
  EDGE_CHROMIUM_MAJOR_VERSION, EDGE_CHROMIUM_VERSION, EDGE_DEFAULT_VOICE, EDGE_SPEECH_URL,
  edgeBinaryBodyStart, edgeHeaders, edgeSpeechFrames, parseEdgeTextFrame, parseEdgeWordBoundaries,
} from '@bookdock/shared/edge-speech-codec'

import { AppError } from '../../middleware/error'
import { generateEdgeSecMsGec } from './edge-sec-ms-gec'

const EDGE_API_TOKEN = '6A5AA1D4EAFF4E9FB37E23D68491D6F4'
const EDGE_REQUEST_TIMEOUT_MS = 20_000

export { parseEdgeTextFrame, parseEdgeWordBoundaries } from '@bookdock/shared/edge-speech-codec'

export function parseEdgeBinaryFrame(data: Buffer) {
  if (data.length < 2) return null
  const bodyStart = edgeBinaryBodyStart(data[0]!, data[1]!, data.length)
  if (bodyStart === null) throw new Error('Edge TTS returned an invalid audio frame')
  return { path: edgeHeaders(data.subarray(2, bodyStart).toString('utf8')).path, body: data.subarray(bodyStart) }
}

function edgeRequest(input: TtsEdgeSpeechReq, signal: AbortSignal): Promise<{ audio: Buffer; boundaries: TtsWordBoundary[] }> {
  if (signal.aborted) return Promise.reject(new Error('Edge TTS request was cancelled'))
  const voice = input.voice || EDGE_DEFAULT_VOICE
  const rate = Math.min(2, Math.max(0.5, input.rate ?? 1))
  const connectionId = randomUUID().replaceAll('-', '')
  const params = new URLSearchParams({
    ConnectionId: connectionId,
    TrustedClientToken: EDGE_API_TOKEN,
    'Sec-MS-GEC': generateEdgeSecMsGec(),
    'Sec-MS-GEC-Version': `2-${EDGE_CHROMIUM_VERSION}`,
  })
  const date = new Date().toString()
  const { config, content } = edgeSpeechFrames(input.text, voice, rate, connectionId, date)

  return new Promise((resolve, reject) => {
    const chunks: Buffer[] = []
    const boundaries: TtsWordBoundary[] = []
    let pendingBinary: Promise<void> = Promise.resolve()
    let turnEnded = false
    let settled = false
    let timer: ReturnType<typeof setTimeout> | undefined
    const socket = new WebSocket(`${EDGE_SPEECH_URL}?${params.toString()}`, {
      headers: {
        Accept: '*/*',
        'Accept-Language': 'en-US,en;q=0.9',
        'Cache-Control': 'no-cache',
        Origin: 'chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold',
        Pragma: 'no-cache',
        Cookie: `muid=${randomUUID().replaceAll('-', '').toUpperCase()};`,
        'User-Agent': `Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/${EDGE_CHROMIUM_MAJOR_VERSION}.0.0.0 Safari/537.36 Edg/${EDGE_CHROMIUM_MAJOR_VERSION}.0.0.0`,
      },
    })

    const cleanup = () => {
      signal.removeEventListener('abort', abort)
      if (timer) clearTimeout(timer)
      if (socket.readyState === WebSocket.OPEN || socket.readyState === WebSocket.CONNECTING) socket.close()
    }
    const fail = (error: Error) => {
      if (settled) return
      settled = true
      cleanup()
      reject(error)
    }
    const finish = () => {
      if (settled) return
      settled = true
      cleanup()
      if (!chunks.length) {
        reject(new Error('Edge TTS returned no audio'))
        return
      }
      resolve({ audio: Buffer.concat(chunks), boundaries })
    }
    const finishAfterBinary = () => {
      void pendingBinary.then(finish).catch(() => fail(new Error('Edge TTS returned an invalid audio frame')))
    }
    const abort = () => {
      if (socket.readyState === WebSocket.OPEN || socket.readyState === WebSocket.CONNECTING) socket.terminate()
      fail(new Error('Edge TTS request was cancelled'))
    }

    signal.addEventListener('abort', abort, { once: true })
    timer = setTimeout(() => fail(new Error('Edge TTS request timed out')), EDGE_REQUEST_TIMEOUT_MS)
    socket.on('open', () => {
      socket.send(config)
      socket.send(content)
    })
    socket.on('message', (data, isBinary) => {
      try {
        if (!isBinary) {
          const parsed = parseEdgeTextFrame(data.toString('utf8'))
          if (parsed.path === 'audio.metadata') boundaries.push(...parseEdgeWordBoundaries(parsed.body))
          if (parsed.path === 'turn.end') {
            turnEnded = true
            finishAfterBinary()
          }
          return
        }
        const read = async () => {
          const frame = Buffer.isBuffer(data) ? data : Array.isArray(data) ? Buffer.concat(data) : Buffer.from(data)
          const parsed = parseEdgeBinaryFrame(frame)
          if (parsed?.path === 'audio' && parsed.body.length) chunks.push(parsed.body)
          else if (parsed?.path === 'audio.metadata') boundaries.push(...parseEdgeWordBoundaries(parsed.body.toString('utf8')))
        }
        pendingBinary = pendingBinary.then(read)
        void pendingBinary.catch(() => fail(new Error('Edge TTS returned an invalid audio frame')))
      } catch (error) {
        fail(error instanceof Error ? error : new Error('Edge TTS returned an invalid response'))
      }
    })
    socket.on('error', () => fail(new Error('Edge TTS connection failed')))
    socket.on('close', () => {
      if (settled) return
      if (turnEnded) finishAfterBinary()
      else fail(new Error('Edge TTS connection closed before audio completed'))
    })
  })
}

export async function synthesizeEdgeSpeech(input: TtsEdgeSpeechReq, signal: AbortSignal) {
  try {
    const result = await edgeRequest(input, signal)
    return { audio: result.audio, audioBase64: result.audio.toString('base64'), boundaries: result.boundaries }
  } catch (error) {
    if (signal.aborted) throw new AppError('TTS_PROVIDER_ERROR', 'TTS request was cancelled')
    throw new AppError('TTS_PROVIDER_ERROR', error instanceof Error ? error.message : 'Edge TTS request failed')
  }
}

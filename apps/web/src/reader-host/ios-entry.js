import { bootReaderHost } from './shell.js'
import { normalizeIosInit } from './ios-init'
import { createIosBridge, createIosReaderApi } from './ios-protocol'

const transport = {
  postMessage(message) {
    const handler = globalThis.webkit?.messageHandlers?.reader
    if (!handler) throw new Error('Reader bridge unavailable')
    return handler.postMessage(message)
  },
}

const readerApi = globalThis.bookdockReader
const bridge = createIosBridge(transport, {
  onCurlAutoTurn(requestId, handled) {
    readerApi.completeCurlAutoTurn(requestId, handled)
  },
  onSearchPublication(generation, streamed, failed) {
    if (Number.isInteger(generation) && generation >= 0) {
      readerApi.completePublicationSearch(generation, streamed, failed ? 'partial' : undefined)
    }
  },
})

// Replace the shell's Android-shaped table with the iOS options/return-value surface.
globalThis.bookdockReader = createIosReaderApi(readerApi, bridge)

// iOS serves the reader bundle from a WKURLSchemeHandler and its CSP only allows blob workers.
let replacementWorkerUrl = null
async function prepareReplacementWorker(input) {
  const rules = input?.replacements
  if (!Array.isArray(rules) || !rules.some(rule => rule?.isRegex)) return
  const response = await fetch('reader-replacement-worker.js')
  if (!response.ok) throw new Error('Replacement worker is unavailable')
  replacementWorkerUrl = URL.createObjectURL(new Blob([await response.blob()], { type: 'text/javascript' }))
  window.addEventListener('pagehide', () => URL.revokeObjectURL(replacementWorkerUrl), { once: true })
}

const handlers = []
bootReaderHost({
  platform: 'ios',
  downloadFallback: true,
  acknowledgesSync: true,
  request: (type, fields) => transport.postMessage({ type, ...fields }),
  send: (type, fields) => bridge.send(type, fields),
  onMessage(handler) {
    handlers.push(handler)
  },
  start() {
    const init = normalizeIosInit(globalThis.publicationInput)
    void prepareReplacementWorker(init).then(() => {
      for (const handler of handlers) handler(init)
    }).catch(error => bridge.send('error', { reason: error.message }))
  },
  assetUrl: path => `/${path}`,
  createWorker() {
    if (!replacementWorkerUrl) throw new Error('Replacement worker is unavailable')
    return new Worker(replacementWorkerUrl)
  },
})

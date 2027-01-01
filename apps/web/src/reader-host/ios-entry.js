import { bootReaderHost } from './shell.js'
import { normalizeIosInit } from './ios-init'
import { createIosBridge, createIosReaderApi } from './ios-protocol'

const transport = {
  postMessage(message) {
    const handler = globalThis.webkit?.messageHandlers?.reader
    if (!handler) return undefined
    return handler.postMessage(message)
  },
}

let readerApi = null
const bridge = createIosBridge(transport, {
  onCurlAutoTurn(requestId, handled) {
    readerApi?.completeCurlAutoTurn(requestId, handled)
  },
  onSearchPublication(generation, streamed, failed) {
    if (Number.isInteger(generation) && generation >= 0) {
      readerApi?.completePublicationSearch(generation, streamed, failed ? 'partial' : undefined)
    }
  },
})

// Replace the shell's Android-shaped table with the iOS options/return-value surface.
readerApi = createIosReaderApi(globalThis.bookdockReader, bridge)
globalThis.bookdockReader = readerApi

// iOS serves the reader bundle from a WKURLSchemeHandler and its CSP only allows blob workers.
let replacementWorkerUrl = null
async function prepareReplacementWorker(input) {
  const rules = input?.replacements
  if (!Array.isArray(rules) || !rules.some(rule => rule?.isRegex)) return
  try {
    const response = await fetch('reader-replacement-worker.js')
    if (!response.ok) return
    replacementWorkerUrl = URL.createObjectURL(await response.blob())
    window.addEventListener('pagehide', () => URL.revokeObjectURL(replacementWorkerUrl), { once: true })
  } catch {
    replacementWorkerUrl = null
  }
}

const handlers = []
bootReaderHost({
  platform: 'ios',
  send: (type, fields) => bridge.send(type, fields),
  onMessage(handler) {
    handlers.push(handler)
  },
  start() {
    const init = normalizeIosInit(globalThis.publicationInput, { readerLabels: globalThis.readerLabels })
    void prepareReplacementWorker(globalThis.publicationInput).finally(() => {
      for (const handler of handlers) handler(init)
    })
  },
  assetUrl: path => `/${path}`,
  createWorker() {
    if (!replacementWorkerUrl) throw new Error('Replacement worker is unavailable')
    return new Worker(replacementWorkerUrl)
  },
})

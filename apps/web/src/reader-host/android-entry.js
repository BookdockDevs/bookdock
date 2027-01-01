import { bootReaderHost } from './shell.js'

const bridge = globalThis.bookdockHost
const post = (type, fields = {}) => bridge.postMessage(JSON.stringify({ type, ...fields }))

bootReaderHost({
  platform: 'android',
  send: post,
  onMessage(handler) {
    bridge.onmessage = ({ data }) => {
      handler(JSON.parse(data))
    }
  },
  // The Android WebView interceptor must register each entry request before fetch.
  requiresEntryPreparation: true,
  // Publication resources are served from the local HTTPS origin root on Android.
  start: () => post('start'),
  assetUrl(path) {
    return `/${path}`
  },
})

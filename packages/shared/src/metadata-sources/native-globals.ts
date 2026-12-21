// JavaScriptCore does not provide the Web Platform's URL classes. The built-in
// metadata sources run unchanged on the server (Node) and in the iOS app, so
// the native bundle installs these minimal URL and URLSearchParams shims when
// the host lacks them. They cover the parsing and validation the sources rely
// on instead of shipping a full WHATWG implementation.

const AUTHORITY_PATTERN = /^([a-zA-Z][a-zA-Z\d+.-]*):\/\/([^/?#]*)([^?#]*)(\?[^#]*)?(#.*)?$/
const INVALID_AUTHORITY = /[\s\\<>"{}|^`]/

function hasControlOrSpace(value: string): boolean {
  for (let index = 0; index < value.length; index += 1) {
    const code = value.charCodeAt(index)
    if (code <= 0x20 || code === 0x7f) return true
  }
  return /\s/.test(value)
}

function encodeSearchComponent(value: string): string {
  return encodeURIComponent(value)
    .replace(/[!'()~]/g, (character) => `%${character.charCodeAt(0).toString(16).toUpperCase()}`)
    .replace(/%20/g, '+')
}

function decodeSearchComponent(value: string): string {
  try {
    return decodeURIComponent(value.replace(/\+/g, ' '))
  } catch {
    return value.replace(/\+/g, ' ')
  }
}

class NativeURLSearchParams {
  private readonly pairs: Array<[string, string]> = []

  constructor(init?: string | Record<string, unknown> | Array<[unknown, unknown]>) {
    if (typeof init === 'string') {
      const text = init.startsWith('?') ? init.slice(1) : init
      if (!text) return
      for (const part of text.split('&')) {
        if (!part) continue
        const index = part.indexOf('=')
        const name = index < 0 ? part : part.slice(0, index)
        const value = index < 0 ? '' : part.slice(index + 1)
        this.pairs.push([decodeSearchComponent(name), decodeSearchComponent(value)])
      }
    } else if (Array.isArray(init)) {
      for (const pair of init) {
        this.pairs.push([String(pair[0]), String(pair[1] ?? '')])
      }
    } else if (init && typeof init === 'object') {
      for (const [name, value] of Object.entries(init)) {
        this.pairs.push([name, String(value ?? '')])
      }
    }
  }

  append(name: string, value: string): void {
    this.pairs.push([String(name), String(value)])
  }

  toString(): string {
    return this.pairs
      .map(([name, value]) => `${encodeSearchComponent(name)}=${encodeSearchComponent(value)}`)
      .join('&')
  }
}

class NativeURL {
  readonly protocol: string
  readonly username: string
  readonly password: string
  readonly hostname: string
  readonly port: string
  pathname: string
  readonly search: string
  readonly hash: string

  constructor(input: string) {
    const text = String(input).trim()
    if (!text || hasControlOrSpace(text)) throw new TypeError('Invalid URL')
    const match = AUTHORITY_PATTERN.exec(text)
    if (!match) throw new TypeError('Invalid URL')
    const protocol = `${match[1]!.toLowerCase()}:`
    const authority = match[2]!
    if (!authority || hasControlOrSpace(authority) || INVALID_AUTHORITY.test(authority)) throw new TypeError('Invalid URL')

    let hostPort = authority
    let username = ''
    let password = ''
    const at = authority.lastIndexOf('@')
    if (at >= 0) {
      const userinfo = authority.slice(0, at)
      hostPort = authority.slice(at + 1)
      if (!hostPort) throw new TypeError('Invalid URL')
      const colon = userinfo.indexOf(':')
      if (colon >= 0) {
        username = userinfo.slice(0, colon)
        password = userinfo.slice(colon + 1)
      } else {
        username = userinfo
      }
    }

    let hostname = hostPort
    let port = ''
    if (hostPort.startsWith('[')) {
      const close = hostPort.indexOf(']')
      if (close < 0) throw new TypeError('Invalid URL')
      hostname = hostPort.slice(0, close + 1)
      const rest = hostPort.slice(close + 1)
      if (rest) {
        if (!rest.startsWith(':')) throw new TypeError('Invalid URL')
        port = rest.slice(1)
      }
    } else {
      const colon = hostPort.lastIndexOf(':')
      if (colon >= 0) {
        hostname = hostPort.slice(0, colon)
        port = hostPort.slice(colon + 1)
      }
    }
    if (!hostname || !/^\d*$/.test(port)) throw new TypeError('Invalid URL')
    if (port) {
      const numeric = Number(port)
      if (!Number.isInteger(numeric) || numeric > 65535) throw new TypeError('Invalid URL')
      if ((protocol === 'https:' && numeric === 443) || (protocol === 'http:' && numeric === 80)) port = ''
    }

    this.protocol = protocol
    this.username = username
    this.password = password
    this.hostname = hostname.toLowerCase()
    this.port = port
    this.pathname = match[3] || '/'
    this.search = match[4] ?? ''
    this.hash = match[5] ?? ''
  }

  get host(): string {
    return this.port ? `${this.hostname}:${this.port}` : this.hostname
  }

  get origin(): string {
    return `${this.protocol}//${this.host}`
  }

  get href(): string {
    const credentials = this.username || this.password
      ? `${this.username}${this.password ? `:${this.password}` : ''}@`
      : ''
    return `${this.protocol}//${credentials}${this.host}${this.pathname}${this.search}${this.hash}`
  }

  toString(): string {
    return this.href
  }
}

export function installNativeGlobals(): void {
  const target = globalThis as unknown as { URL?: unknown; URLSearchParams?: unknown }
  if (typeof target.URL !== 'function') target.URL = NativeURL
  if (typeof target.URLSearchParams !== 'function') target.URLSearchParams = NativeURLSearchParams
}

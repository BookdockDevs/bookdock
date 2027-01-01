/**
 * iOS protocol adapter for the shared native reader shell.
 *
 * The shell emits Android-shaped events (and replies to control calls through `requestId` events).
 * iOS receives events through `WKScriptMessageHandlerWithReply`, rejects unknown message types, and
 * awaits `callAsyncJavaScript` return values instead. This module translates shell events into the
 * iOS message protocol and wraps the shell's `bookdockReader` table with iOS result-returning methods.
 */

export type IosNativeMessage = { type: string } & Record<string, unknown>

export interface IosTransport {
  /** `window.webkit.messageHandlers.reader.postMessage`; returns the native reply promise when supported. */
  postMessage(message: IosNativeMessage): unknown
}

export interface IosBridgeHooks {
  /** Shell asks native to perform the animated curl turn and reports the handled flag back. */
  onCurlAutoTurn?(requestId: number, handled: boolean): void
  /** Native finishes the server search stream: resolves the shell's pending `search-publication` promise. */
  onSearchPublication?(generation: number, streamed: boolean, failed: boolean): void
}

export interface IosBridge {
  send(type: string, fields?: Record<string, unknown>): void
  /** Resolves with the payload of the next shell event matching the predicate. */
  waitFor(event: string, predicate?: (fields: Record<string, unknown>) => boolean): Promise<Record<string, unknown>>
}

type Waiter = {
  event: string
  predicate: (fields: Record<string, unknown>) => boolean
  resolve: (fields: Record<string, unknown>) => void
}

/** Events whose `requestId` replies are consumed by the iOS API wrapper instead of native. */
const RESULT_EVENTS = new Set([
  'curl-result',
  'speech-result',
  'search-match-result',
  'bookmark-action-result',
  'replacement-counts-result',
  'ai-context-result',
  'ai-attachment-result',
  'ai-tool-result',
  'ai-citation-jump-result',
  'appearance-patch',
  'notes-export',
])

/** Android-only lifecycle/telemetry events the iOS native bridge does not understand. */
const DROPPED_EVENTS = new Set([
  'boot-timing',
  'annotations-updating',
  'navigated',
  'navigated-history',
  'resolve-replacement-rules',
  'prepare-publication-entry',
  'release-publication-entry',
  'external-link',
  'reopen-for-appearance',
  'sync-restored',
  'native-gutter-limit',
])

const PASSTHROUGH_EVENTS = new Set([
  'chunk',
  'validated',
  'bookmark-state',
  'selection',
  'idea-hit',
  'footnote-state',
  'copy-text',
  'tap',
  'navigation-history',
  'auto-reading-state',
  'inline-media-failed',
  'open-publication-media',
  'speech-interrupted',
  'cancel-publication-search',
  'search',
  'media-overlay-state',
  'end-of-book-action',
])

export function createIosBridge(transport: IosTransport, hooks: IosBridgeHooks = {}): IosBridge {
  const waiters: Waiter[] = []
  let cachedLayout: unknown = null
  let readyDelivered = false
  let pendingPosition: IosNativeMessage | null = null
  let navigationActive = false
  let navigationKind = ''

  const post = (message: IosNativeMessage, onReject?: () => void) => {
    let result: unknown
    try {
      result = transport.postMessage(message)
    } catch {
      onReject?.()
      return
    }
    if (result && typeof (result as Promise<unknown>).then === 'function') {
      ;(result as Promise<unknown>).then(undefined, () => onReject?.())
    }
  }

  const deliver = (message: IosNativeMessage) => post(message)

  const routeResult = (type: string, fields: Record<string, unknown>) => {
    const index = waiters.findIndex(waiter => waiter.event === type && waiter.predicate(fields))
    if (index < 0) return
    const [waiter] = waiters.splice(index, 1)
    waiter!.resolve(fields)
  }

  const translatePosition = (fields: Record<string, unknown>): IosNativeMessage => ({
    type: 'position',
    position: fields.cfi,
    fraction: typeof fields.fraction === 'number' ? fields.fraction : null,
    chapter: fields.chapter ?? '',
    chapterHref: fields.chapterHref ?? '',
    activity: fields.activity ?? 'passive',
    atBookStart: fields.atBookStart === true,
    atBookEnd: fields.atBookEnd === true,
    inLastSection: fields.inLastSection === true,
    curlPage: fields.curlPage ?? null,
    curlVisit: typeof fields.curlVisit === 'number' ? fields.curlVisit : 0,
  })

  const send = (type: string, fields: Record<string, unknown> = {}) => {
    if (type === 'relocate') {
      const message = translatePosition(fields)
      if (readyDelivered) deliver(message)
      else pendingPosition = message
      return
    }
    if (type === 'ready') {
      const readyMessage: IosNativeMessage = {
        type: 'ready',
        chapters: fields.chapters ?? [],
        layout: fields.layout ?? cachedLayout,
        rtl: fields.rtl === true,
        curlPage: fields.curlPage ?? null,
        curlVisit: typeof fields.curlVisit === 'number' ? fields.curlVisit : 0,
        atBookStart: fields.atBookStart === true,
        atBookEnd: fields.atBookEnd === true,
        inLastSection: fields.inLastSection === true,
      }
      readyDelivered = true
      deliver(readyMessage)
      if (pendingPosition) {
        const position = pendingPosition
        pendingPosition = null
        deliver(position)
      }
      return
    }
    if (type === 'appearance-resolved') {
      cachedLayout = fields.layout ?? null
      deliver({ type: 'appearance-layout', layout: fields.layout, renderedPageChanged: fields.renderedPageChanged === true })
      return
    }
    if (type === 'section-loading') {
      deliver({
        type: 'section-loading',
        loading: fields.loading === true,
        jumping: fields.jumping === true,
        cover: fields.cover === true,
      })
      const active = fields.active === true
      const kind = typeof fields.kind === 'string' ? fields.kind : ''
      if (active !== navigationActive || (active && kind !== navigationKind)) {
        navigationActive = active
        navigationKind = kind
        deliver({ type: 'navigation-state', active, kind })
      }
      return
    }
    if (type === 'navigation-error') {
      deliver({ type: 'navigation-failed' })
      return
    }
    if (type === 'error') {
      deliver({ type: 'failed', reason: fields.reason ?? 'open_failed' })
      return
    }
    if (type === 'curl-auto-turn') {
      const requestId = typeof fields.requestId === 'number' ? fields.requestId : -1
      const direction = fields.direction === 'prev' ? 'prev' : 'next'
      let result: unknown
      try {
        result = transport.postMessage({ type: 'curl-auto-turn', direction })
      } catch {
        hooks.onCurlAutoTurn?.(requestId, false)
        return
      }
      if (result && typeof (result as Promise<unknown>).then === 'function') {
        ;(result as Promise<unknown>).then(
          value => hooks.onCurlAutoTurn?.(requestId, value === true),
          () => hooks.onCurlAutoTurn?.(requestId, false),
        )
      } else {
        hooks.onCurlAutoTurn?.(requestId, result === true)
      }
      return
    }
    if (type === 'search-publication') {
      const generation = typeof fields.generation === 'number' ? fields.generation : -1
      let result: unknown
      try {
        result = transport.postMessage({ type: 'search-publication', generation, parameters: fields.parameters })
      } catch {
        hooks.onSearchPublication?.(generation, false, true)
        return
      }
      if (result && typeof (result as Promise<unknown>).then === 'function') {
        ;(result as Promise<unknown>).then(
          value => hooks.onSearchPublication?.(generation, value === true, false),
          () => hooks.onSearchPublication?.(generation, false, true),
        )
      } else {
        hooks.onSearchPublication?.(generation, result === true, false)
      }
      return
    }
    if (RESULT_EVENTS.has(type) || DROPPED_EVENTS.has(type)) {
      routeResult(type, fields)
      return
    }
    if (PASSTHROUGH_EVENTS.has(type)) {
      deliver({ type, ...fields })
    }
  }

  return {
    send,
    waitFor(event, predicate = () => true) {
      return new Promise(resolve => {
        waiters.push({ event, predicate, resolve })
      })
    },
  }
}

export interface IosReaderBase {
  [method: string]: (...args: any[]) => any
}

/**
 * Builds the iOS `window.bookdockReader` surface (options objects + awaited return values) on top of
 * the shell's Android-shaped API. The shell keeps emitting events the Android host expects; requests
 * whose result is a return value on iOS are resolved from the matching `*-result` events.
 */
export function createIosReaderApi(base: IosReaderBase, bridge: IosBridge) {
  let requestSeq = 0
  const nextRequestId = () => ++requestSeq
  let themeSource: unknown
  let systemDark = false

  const request = async <T = Record<string, unknown>>(
    event: string,
    invoke: (requestId: number) => unknown,
    pick: (fields: Record<string, unknown>) => T = fields => fields as T,
  ): Promise<T> => {
    const requestId = nextRequestId()
    const pending = bridge.waitFor(event, fields => fields.requestId === requestId)
    const result = invoke(requestId)
    if (result && typeof (result as Promise<unknown>).catch === 'function') {
      ;(result as Promise<unknown>).catch(() => {})
    }
    return pick(await pending)
  }

  const api: IosReaderBase = {
    setNativeCurl: enabled => base.setNativeCurl(Boolean(enabled)),
    curlPageKey: () => base.curlPageKey(),
    curlPreviewBegin: async (offset: number, sourcePage: string) =>
      request('curl-result', id => base.curlPreviewBegin(id, offset, sourcePage), fields => fields.result),
    curlPreviewEnd: async () =>
      request('curl-result', id => base.curlPreviewEnd(id), fields => fields.result),
    curlTurn: async (direction: string, automatic: boolean, sourcePage: string, sourceVisit: number) =>
      request('curl-result', id => base.curlTurn(id, direction, automatic, sourcePage, sourceVisit), fields => fields.result),
    fixedLayoutZoom: (action: string, scale: number) => base.fixedLayoutZoom(action, scale),
    chapter: (href: string) => base.chapter(href),
    jumpToReplacement: (href: string, textOffset: number, replacement: string) =>
      base.jumpToReplacement(href, textOffset, replacement),
    countReplacements: async (rules: unknown) =>
      request('replacement-counts-result', id => base.countReplacements(id, rules), fields => ({
        counts: fields.counts ?? {},
        complete: fields.complete === true,
      })),
    retryNavigation: () => base.retryNavigation(),
    searchMatch: async (cfi: string, recordHistory = true) =>
      request('search-match-result', id => base.searchMatch(id, cfi, Boolean(recordHistory)), fields => fields.ok === true),
    restoreSyncedPosition: async (cfi: string, fraction: number | null, requestedAt: number) => {
      const result = await base.restoreSyncedPosition(cfi ?? '', typeof fraction === 'number' ? fraction : null, requestedAt)
      return result === true
    },
    fraction: (value: number) => base.fraction(value),
    goBack: () => base.goBack(),
    goForward: () => base.goForward(),
    closeFootnote: () => base.closeFootnote(),
    speech: async (input: Record<string, unknown>) => {
      const fields = await request('speech-result', id => base.speech(id, input))
      if (fields.error) throw new Error(String(fields.error))
      return fields.result ?? null
    },
    setPrefetchActive: (active: boolean) => base.setPrefetchActive(Boolean(active)),
    autoReading: (input: Record<string, unknown>) => base.autoReading(input),
    aiContext: async (cfi: string, includeChapter: boolean) =>
      request('ai-context-result', id => base.aiContext(id, cfi, Boolean(includeChapter)), fields => {
        if (fields.error) throw new Error(String(fields.error))
        return fields.result
      }),
    aiAttachment: async (href: string, nextHref?: string) =>
      request('ai-attachment-result', id => base.aiAttachment(id, href, nextHref), fields => {
        if (fields.error) throw new Error(String(fields.error))
        return fields.text
      }),
    cancelAiRead: (id: string) => base.cancelAiRead(id),
    aiBookTool: async (input: Record<string, unknown>) =>
      request('ai-tool-result', id => base.aiBookTool(id, input), fields => {
        if (fields.error) throw new Error(String(fields.error))
        if (typeof fields.result !== 'string') return fields.result
        try {
          return JSON.parse(fields.result)
        } catch {
          return fields.result
        }
      }),
    jumpToCitation: async (input: Record<string, unknown> = {}) =>
      request('ai-citation-jump-result', id => base.jumpToCitation(id, input), fields => fields.ok === true),
    clearSelection: () => base.clearSelection(),
    appearance: async (options: Record<string, unknown> = {}) => {
      const appearance = options.appearance && typeof options.appearance === 'object'
        ? options.appearance as Record<string, unknown>
        : options
      if (Object.prototype.hasOwnProperty.call(options, 'appearance')
          && Object.prototype.hasOwnProperty.call(options, 'source')) {
        themeSource = options.source ?? null
      } else if (!Object.prototype.hasOwnProperty.call(options, 'appearance')) {
        if (Object.prototype.hasOwnProperty.call(options, 'source')) themeSource = options.source ?? null
      }
      if (typeof appearance.systemDark === 'boolean') systemDark = appearance.systemDark
      return await base.applyAppearance(themeSource, systemDark)
    },
    appearancePatch: (input: Record<string, unknown>) =>
      base.resolveAppearancePatch(input.source, Boolean(input.systemDark), input.action, Boolean(input.forBook)) ?? null,
    search: (input: unknown, generation?: number) => {
      if (input && typeof input === 'object') {
        const query = input as { query?: unknown; generation?: unknown }
        return base.search(query.query, query.generation)
      }
      return base.search(input, generation)
    },
    receiveSearchEvent: (line: string, generation: number) => base.receiveSearchEvent(line, generation),
    setSearchHighlightsVisible: (visible: boolean) => base.setSearchHighlightsVisible(Boolean(visible)),
    clearSearch: (generation?: number) => base.clearSearch(generation),
    clearSearchHistory: () => base.clearSearchHistory(),
    setSearchHistory: (items: string[]) => base.setSearchHistory(items),
    marks: (values: unknown) => base.marks(values),
    bookmarks: (values: unknown) => base.bookmarks(values),
    bookmarkAction: async (input: { cfi?: string; id?: string | null; label?: string } = {}) =>
      request('bookmark-action-result', id => base.bookmarkAction(id, input.label ?? ''), fields => {
        const action = fields.action as Record<string, unknown> | null | undefined
        if (!action) return null
        if (action.id) return action.id === input.id ? action : null
        return action.cfi === input.cfi ? action : null
      }),
    setFocusedAnnotation: (payload: string | { cfi?: string; isFriend?: boolean }) => {
      const cfi = typeof payload === 'string' ? payload : payload?.cfi ?? ''
      const isFriend = typeof payload === 'object' && payload?.isFriend === true
      return base.setFocusedAnnotation(cfi, isFriend)
    },
    setWordsPerMinute: (value: number) => base.setWordsPerMinute(value),
    previous: () => base.turn('prev'),
    next: () => base.turn('next'),
  }

  return api
}

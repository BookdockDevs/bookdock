import { describe, expect, it } from 'vitest'

import { createIosBridge, createIosReaderApi, type IosNativeMessage } from './ios-protocol'

function harness(hooks = {}) {
  const sent: IosNativeMessage[] = []
  const pending: Array<{ resolve: (value: unknown) => void; reject: (error: unknown) => void }> = []
  const bridge = createIosBridge({
    postMessage(message) {
      sent.push(message)
      if (['curl-auto-turn', 'search-publication'].includes(message.type)) {
        return new Promise((resolve, reject) => {
          pending.push({ resolve, reject })
        })
      }
      return undefined
    },
  }, hooks)
  return {
    bridge,
    sent,
    resolveReply: (value: unknown) => pending.shift()?.resolve(value),
    rejectReply: (error: unknown) => pending.shift()?.reject(error),
  }
}

describe('iOS event translation', () => {
  it('buffers position events until ready and enriches ready from the last appearance', () => {
    const { bridge, sent } = harness()
    bridge.send('relocate', { cfi: 'epubcfi(/6/2)', fraction: 0.2, atBookStart: true, curlPage: 'p1', curlVisit: 1 })
    bridge.send('appearance-resolved', { layout: { fontSize: 18 }, renderedPageChanged: true })
    expect(sent).toEqual([{ type: 'appearance-layout', layout: { fontSize: 18 }, renderedPageChanged: true }])

    bridge.send('ready', { chapters: [{ title: 'A', href: 'a' }], rtl: true })
    expect(sent[1]).toEqual({
      type: 'ready',
      chapters: [{ title: 'A', href: 'a' }],
      layout: { fontSize: 18 },
      rtl: true,
      curlPage: null,
      curlVisit: 0,
      atBookStart: false,
      atBookEnd: false,
      inLastSection: false,
    })
    expect(sent[2]).toEqual({
      type: 'position',
      position: 'epubcfi(/6/2)',
      fraction: 0.2,
      chapter: '',
      chapterHref: '',
      activity: 'passive',
      atBookStart: true,
      atBookEnd: false,
      inLastSection: false,
      curlPage: 'p1',
      curlVisit: 1,
    })
  })

  it('synthesizes navigation-state only on transitions and maps errors', () => {
    const { bridge, sent } = harness()
    bridge.send('section-loading', { loading: true, jumping: true, cover: false, active: true, kind: 'jump' })
    bridge.send('section-loading', { loading: true, jumping: true, cover: false, active: true, kind: 'jump' })
    bridge.send('section-loading', { loading: false, jumping: false, cover: false, active: false, kind: 'continuous' })
    bridge.send('navigation-error')
    bridge.send('error', { reason: 'boom' })
    expect(sent.map(message => message.type)).toEqual([
      'section-loading', 'navigation-state',
      'section-loading',
      'section-loading', 'navigation-state',
      'navigation-failed',
      'failed',
    ])
    expect(sent[1]).toEqual({ type: 'navigation-state', active: true, kind: 'jump' })
    expect(sent[4]).toEqual({ type: 'navigation-state', active: false, kind: 'continuous' })
    expect(sent[6]).toEqual({ type: 'failed', reason: 'boom' })
  })

  it('passes through open-image and drops Android-only image-context-menu', () => {
    const { bridge, sent } = harness()
    bridge.send('open-image', { dataBase64: 'AA==', mimeType: 'image/png', alt: 'Fig 1', title: '', sectionIndex: 1, kind: 'image' })
    bridge.send('image-context-menu', { dataBase64: 'AA==', mimeType: 'image/png', alt: 'Fig 1', title: '', sectionIndex: 1, kind: 'image', x: 100, y: 200 })
    expect(sent).toEqual([
      { type: 'open-image', dataBase64: 'AA==', mimeType: 'image/png', alt: 'Fig 1', title: '', sectionIndex: 1, kind: 'image' },
    ])
  })

  it('drops Android-only events and intercepts result events', async () => {
    const { bridge, sent } = harness()
    for (const type of ['boot-timing', 'annotations-updating', 'navigated', 'sync-restored', 'external-link']) {
      bridge.send(type, { requestId: 1 })
    }
    expect(sent).toEqual([])

    const pending = bridge.waitFor('speech-result', fields => fields.requestId === 7)
    bridge.send('speech-result', { requestId: 7, result: { cfi: 'epubcfi(/6/4)' } })
    await expect(pending).resolves.toEqual({ requestId: 7, result: { cfi: 'epubcfi(/6/4)' } })
    bridge.send('speech-result', { requestId: 8, result: null })
    expect(sent).toEqual([])
  })

  it('relays curl-auto-turn and search-publication replies through hooks', async () => {
    const turns: Array<[number, boolean]> = []
    const searches: Array<[number, boolean, boolean]> = []
    const { bridge, sent, resolveReply, rejectReply } = harness({
      onCurlAutoTurn: (requestId, handled) => turns.push([requestId, handled]),
      onSearchPublication: (generation, streamed, failed) => searches.push([generation, streamed, failed]),
    })
    bridge.send('curl-auto-turn', { requestId: 3, direction: 'next' })
    expect(sent[0]).toEqual({ type: 'curl-auto-turn', direction: 'next' })
    resolveReply(true)
    await new Promise(resolve => setTimeout(resolve, 0))
    expect(turns).toEqual([[3, true]])

    bridge.send('curl-auto-turn', { requestId: 4, direction: 'prev' })
    rejectReply(new Error('nope'))
    await new Promise(resolve => setTimeout(resolve, 0))
    expect(turns[1]).toEqual([4, false])

    bridge.send('search-publication', { generation: 2, parameters: { query: 'x' } })
    expect(sent[2]).toEqual({ type: 'search-publication', generation: 2, parameters: { query: 'x' } })
    resolveReply(false)
    await new Promise(resolve => setTimeout(resolve, 0))
    expect(searches[0]).toEqual([2, false, false])

    bridge.send('search-publication', { generation: 3, parameters: { query: 'y' } })
    rejectReply(new Error('offline'))
    await new Promise(resolve => setTimeout(resolve, 0))
    expect(searches[1]).toEqual([3, false, true])
  })
})

describe('iOS reader API wrapper', () => {
  function fakeBase(bridge: ReturnType<typeof harness>['bridge']) {
    return {
      send: bridge.send,
      curlPreviewBegin: (id: number, offset: number, page: string) => {
        bridge.send('curl-result', { requestId: id, result: offset === 1 && page === 'p' ? 'p2' : null })
      },
      curlPreviewEnd: (id: number) => bridge.send('curl-result', { requestId: id, result: { capturedPage: 'p2', restoredPage: 'p1' } }),
      curlTurn: (id: number) => bridge.send('curl-result', { requestId: id, result: { page: 'p3', visit: 2 } }),
      speech: (id: number, input: { action: string }) => {
        if (input.action === 'fail') bridge.send('speech-result', { requestId: id, error: 'speech failed' })
        else bridge.send('speech-result', { requestId: id, result: { cfi: 'epubcfi(/6/8)' } })
      },
      bookmarkAction: (id: number) => bridge.send('bookmark-action-result', {
        requestId: id,
        action: { cfi: 'epubcfi(/6/2)', text: 'Title', contextText: null, chapter: null, chapterHref: null },
      }),
      countReplacements: (id: number) => bridge.send('replacement-counts-result', { requestId: id, counts: { a: 2 }, complete: true }),
      searchMatch: (id: number) => bridge.send('search-match-result', { requestId: id, ok: true }),
      aiContext: (id: number) => bridge.send('ai-context-result', { requestId: id, result: { index: 1 } }),
      aiAttachment: (id: number) => bridge.send('ai-attachment-result', { requestId: id, text: 'chapter text' }),
      aiBookTool: (id: number) => bridge.send('ai-tool-result', { requestId: id, result: JSON.stringify({ ok: 1 }) }),
      jumpToCitation: (id: number) => bridge.send('ai-citation-jump-result', { requestId: id, ok: true }),
      applyAppearance: async (source: unknown, systemDark: boolean) => {
        bridge.send('appearance-resolved', { layout: { source, systemDark }, renderedPageChanged: false })
      },
      resolveAppearancePatch: () => ({ fontSize: 20 }),
      restoreSyncedPosition: async (cfi: string) => cfi === 'ok',
      setFocusedAnnotation: (cfi: string, friend: boolean) => ({ cfi, friend }),
      search: (input: unknown, generation?: number) => ({ input, generation }),
      turn: (direction: string) => direction,
      setWordsPerMinute: (value: number) => value,
    }
  }

  it('resolves request/result methods from shell result events', async () => {
    const { bridge } = harness()
    const base = fakeBase(bridge)
    const api = createIosReaderApi(base, bridge)
    await expect(api.curlPreviewBegin(1, 'p')).resolves.toBe('p2')
    await expect(api.curlPreviewBegin(0, 'p')).resolves.toBeNull()
    await expect(api.curlPreviewEnd()).resolves.toEqual({ capturedPage: 'p2', restoredPage: 'p1' })
    await expect(api.curlTurn('next', true, 'p', 1)).resolves.toEqual({ page: 'p3', visit: 2 })
    await expect(api.speech({ action: 'start' })).resolves.toEqual({ cfi: 'epubcfi(/6/8)' })
    await expect(api.speech({ action: 'fail' })).rejects.toThrow('speech failed')
    await expect(api.countReplacements([])).resolves.toEqual({ counts: { a: 2 }, complete: true })
    await expect(api.searchMatch('epubcfi(/6/2)', true)).resolves.toBe(true)
    await expect(api.aiContext('epubcfi(/6/2)', false)).resolves.toEqual({ index: 1 })
    await expect(api.aiAttachment('a.xhtml')).resolves.toBe('chapter text')
    await expect(api.aiBookTool({ id: 't', name: 'x', arguments: {} })).resolves.toEqual({ ok: 1 })
    await expect(api.jumpToCitation({ cfi: 'epubcfi(/6/2)' })).resolves.toBe(true)
  })

  it('adapts options-object call shapes and return values', async () => {
    const { bridge } = harness()
    const base = fakeBase(bridge)
    const api = createIosReaderApi(base, bridge)

    await expect(api.bookmarkAction({ cfi: 'epubcfi(/6/2)', id: null, label: '书签' })).resolves.toMatchObject({ cfi: 'epubcfi(/6/2)' })
    await expect(api.bookmarkAction({ cfi: 'epubcfi(/6/9)', id: null })).resolves.toBeNull()
    await expect(api.restoreSyncedPosition('ok', null, 5)).resolves.toBe(true)
    await expect(api.restoreSyncedPosition('bad', null, 5)).resolves.toBe(false)
    expect(api.appearancePatch({ source: {}, systemDark: true, action: {}, forBook: false })).toEqual({ fontSize: 20 })
    expect(api.search({ query: 'abc', generation: 4 })).toEqual({ input: 'abc', generation: 4 })
    expect(api.previous()).toBe('prev')
    expect(api.setFocusedAnnotation({ cfi: 'epubcfi(/6/2)', isFriend: true })).toEqual({ cfi: 'epubcfi(/6/2)', friend: true })
    expect(api.setWordsPerMinute(320)).toBe(320)
  })

  it('preserves omitted and cleared sources and propagates layout failures', async () => {
    const { bridge } = harness()
    const api = createIosReaderApi({
      appearance: async (options: unknown) => options,
    }, bridge)
    await expect(api.appearance({ appearance: { systemDark: true }, source: { id: 'theme' } }))
      .resolves.toEqual({ systemDark: true, source: { id: 'theme' } })
    await expect(api.appearance({ appearance: { reduceMotion: true } })).resolves.toEqual({ reduceMotion: true })
    await expect(api.appearance({ appearance: {}, source: null })).resolves.toEqual({ source: null })
    const failing = createIosReaderApi({ appearance: async () => { throw new Error('layout') } }, bridge)
    await expect(failing.appearance({})).rejects.toThrow('layout')
  })
})

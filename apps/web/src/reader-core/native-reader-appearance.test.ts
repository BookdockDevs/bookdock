import { afterEach, expect, it, vi } from 'vitest'

import { createReaderAppearance, prepareSectionFont } from './native-reader-appearance'

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

it('opens on a cache miss and joins the same download when the host reapplies the theme', async () => {
  const download = Promise.withResolvers<Response>()
  const fetch = vi.fn().mockResolvedValueOnce({ ok: false }).mockReturnValueOnce(download.promise)
  vi.stubGlobal('fetch', fetch)
  vi.stubGlobal('URL', class extends URL {
    static createObjectURL() { return 'blob:reader-font' }
    static revokeObjectURL() {}
  })
  const source = { availableFonts: ['account-font'], deviceConfig: JSON.stringify({ global: { fontFamily: 'account-font' } }) }
  const renderer = Object.assign(document.createElement('div'), { getContents: () => [], setStyles: vi.fn() })
  const appearance = createReaderAppearance({ before: vi.fn(), renderer }, null, source)
  try {
    appearance.warmOpeningFont('account-font')
    await vi.waitFor(() => expect(fetch).toHaveBeenCalledTimes(2))
    expect(fetch.mock.calls.map(([url]) => url)).toEqual([
      '/theme-resource?kind=font&id=account-font&cacheOnly=1',
      '/theme-resource?kind=font&id=account-font&cacheOnly=0',
    ])
    await appearance.apply({ source }, false)
    expect(renderer).not.toHaveProperty('prepareSectionFont', expect.any(Function))
    const live = appearance.apply({ source })
    download.resolve(new Response('font'))
    await live
    expect(fetch).toHaveBeenCalledTimes(2)
    expect(renderer).toHaveProperty('prepareSectionFont', expect.any(Function))
    expect(renderer.setStyles.mock.calls.at(-1)?.[0].toString()).toContain('blob:reader-font')
  } finally {
    appearance.dispose()
  }
})

it('waits for the selected chapter face without waiting for unrelated fonts', async () => {
  vi.useFakeTimers()
  const face = Promise.withResolvers<FontFace[]>()
  const load = vi.fn(() => face.promise)
  const doc = { fonts: { load, ready: new Promise(() => {}) } } as unknown as Document
  const rendered = vi.fn()
  const pending = prepareSectionFont(doc, '"bd-native-font-0"').then(rendered)
  await vi.advanceTimersByTimeAsync(30)
  expect(rendered).not.toHaveBeenCalled()
  expect(load).toHaveBeenCalledWith('16px "bd-native-font-0"')
  face.resolve([])
  await pending
  expect(vi.getTimerCount()).toBe(0)
})

it('releases the chapter on a hung or broken face', async () => {
  vi.useFakeTimers()
  const load = vi.fn().mockReturnValueOnce(new Promise(() => {})).mockRejectedValueOnce(new Error('bad font'))
  const doc = { fonts: { load } } as unknown as Document
  const pending = prepareSectionFont(doc, 'test')
  await vi.advanceTimersByTimeAsync(200)
  await pending
  await prepareSectionFont(doc, 'test')
  expect(vi.getTimerCount()).toBe(0)
})

import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, render } from '@testing-library/react'
import { createElement } from 'react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { SettingsSync } from '../providers/SettingsSync'
import { useAuthStore } from '../stores/auth.store'
import { useUiStore } from '../stores/ui.store'
import { useSettingsSyncStore } from '../stores/settings-sync.store'

import { customThemesFromSync } from '../lib/reading-theme'
import { writeStoredSettings } from '../lib/settings-cache'
import { useToastStore } from '../stores/toast.store'
import { READER_SHORTCUT_DEFAULTS, readerShortcutStorageKey } from '../features/reader/lib/reader-shortcuts'
import { useDeviceFontStore } from '../features/device-fonts/store'
import { SettingsPanel } from '../features/reader/components/SettingsPanel'
import { BUILTIN_FONTS } from '../features/reader/fonts'
import { FONT_OPTIONS } from '../features/reader/types'

const theme = { id: 't1', name: 'Theme', colors: { bg: '#fff', fg: '#000', primary: '#00f' } }

describe('customThemesFromSync', () => {
  it('parses a valid synced theme list', () => {
    expect(customThemesFromSync(JSON.stringify([theme]))).toEqual([theme])
  })

  it('filters malformed entries, mirroring the store seed leniency', () => {
    const raw = JSON.stringify([theme, { id: 1 }, null, { id: 'x', name: 'y' }])
    expect(customThemesFromSync(raw)).toEqual([theme])
  })

  it('returns undefined for absent or malformed payloads so local themes survive', () => {
    expect(customThemesFromSync(undefined)).toBeUndefined()
    expect(customThemesFromSync(null)).toBeUndefined()
    expect(customThemesFromSync('not json')).toBeUndefined()
    expect(customThemesFromSync('{}')).toBeUndefined()
  })
})

describe('SettingsSync persistence', () => {
  const baseline = useUiStore.getState()
  const user = { id: 'user-1', username: 'tester', role: 'owner' }

  beforeEach(() => {
    vi.useFakeTimers()
    localStorage.clear()
    useUiStore.setState({
      readingConfig: baseline.readingConfig,
      fontSize: baseline.fontSize,
      fontPreferences: baseline.fontPreferences,
      fontOrder: baseline.fontOrder,
      activePresetId: null,
      boundPresetId: null,
    })
    useAuthStore.getState().setAuth(user)
    vi.stubGlobal('fetch', vi.fn().mockImplementation(async (url: string) => new Response(JSON.stringify({
      data: url === '/api/v1/fonts' ? [] : {},
    }), {
      headers: { 'Content-Type': 'application/json' },
    })))
  })

  afterEach(() => {
    useAuthStore.getState().clearAuth()
    localStorage.clear()
    vi.unstubAllGlobals()
    vi.useRealTimers()
  })

  function mountSync(withPanel = false) {
    return render(createElement(
      QueryClientProvider,
      { client: new QueryClient() },
      createElement(SettingsSync),
      withPanel ? createElement(SettingsPanel) : null,
    ))
  }

  function findPutWithSetting(key: string) {
    return vi.mocked(fetch).mock.calls.find(([url, init]) => {
      if (url !== '/api/v1/settings' || init?.method !== 'PUT' || typeof init.body !== 'string') return false
      return key in JSON.parse(init.body)
    })
  }

  it('keeps existing reading presets when sync returns an unreadable reading config', async () => {
    useUiStore.getState().createReadingPreset('Existing layout')
    const original = useUiStore.getState().readingConfig
    vi.mocked(fetch).mockImplementation(async () => new Response(JSON.stringify({ data: { readingConfig: '' } }), {
      headers: { 'Content-Type': 'application/json' },
    }))
    mountSync()
    await vi.runAllTimersAsync()

    expect(useUiStore.getState().readingConfig).toBe(original)
  })

  it('saves a preset even though creation also changes the active pointer', async () => {
    mountSync()
    await vi.runAllTimersAsync()

    useUiStore.getState().createReadingPreset('护眼')
    await vi.advanceTimersByTimeAsync(1000)

    const put = findPutWithSetting('readingConfig')
    expect(put).toBeDefined()
    const body = JSON.parse(String(put?.[1]?.body)) as { readingConfig: string }
    expect(body.readingConfig).toContain('护眼')
  })

  it('backfills the default undo shortcut into older account settings', async () => {
    const oldShortcuts = JSON.stringify({ toc: READER_SHORTCUT_DEFAULTS.toc })
    vi.mocked(fetch).mockImplementation(async () => new Response(JSON.stringify({ data: { readerShortcuts: oldShortcuts } }), {
      headers: { 'Content-Type': 'application/json' },
    }))
    mountSync()
    await vi.runAllTimersAsync()

    const put = findPutWithSetting('readerShortcuts')
    expect(put).toBeDefined()
    const body = JSON.parse(String(put?.[1]?.body)) as { readerShortcuts: string }
    expect(JSON.parse(body.readerShortcuts)).toMatchObject({ undo: READER_SHORTCUT_DEFAULTS.undo, toc: READER_SHORTCUT_DEFAULTS.toc })
  })

  it('keeps uncached account preferences blocked until a successful retry has been applied', async () => {
    vi.mocked(fetch).mockRejectedValue(new Error('offline'))
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    render(createElement(QueryClientProvider, { client }, createElement(SettingsSync)))
    await vi.runAllTimersAsync()
    expect(useSettingsSyncStore.getState()).toMatchObject({ userId: user.id, ready: false, failed: true })
    vi.mocked(fetch).mockImplementation(async () => new Response(JSON.stringify({ data: {} }), { headers: { 'Content-Type': 'application/json' } }))
    await client.refetchQueries({ queryKey: ['settings'] })
    await vi.runAllTimersAsync()
    expect(useSettingsSyncStore.getState()).toMatchObject({ userId: user.id, ready: true, failed: false })
    client.clear()
  })

  it('saves ordinary reading changes through the same config snapshot', async () => {
    mountSync()
    await vi.runAllTimersAsync()

    useUiStore.getState().setFontSize(26)
    await vi.advanceTimersByTimeAsync(1000)

    const put = findPutWithSetting('readingConfig')
    expect(put).toBeDefined()
    const body = JSON.parse(String(put?.[1]?.body)) as { readingConfig: string }
    expect(body.readingConfig).toContain('"fontSize":26')
  })

  it('saves font visibility and display-name preferences with user settings', async () => {
    mountSync()
    await vi.runAllTimersAsync()

    useUiStore.getState().setFontPreference('serif', { enabled: false, displayName: '正文' })
    await vi.advanceTimersByTimeAsync(1000)

    const put = findPutWithSetting('fontPreferences')
    expect(put).toBeDefined()
    const body = JSON.parse(String(put?.[1]?.body)) as { fontPreferences: Record<string, unknown> }
    expect(body.fontPreferences).toEqual({ serif: { enabled: false, displayName: '正文' } })
  })

  it('saves the custom font display order with user settings', async () => {
    mountSync()
    await vi.runAllTimersAsync()

    useUiStore.getState().setFontOrder(['noto-sans-sc', 'serif', 'custom-1'])
    await vi.advanceTimersByTimeAsync(1000)

    const put = findPutWithSetting('fontOrder')
    expect(put).toBeDefined()
    const body = JSON.parse(String(put?.[1]?.body)) as { fontOrder: string[] }
    expect(body.fontOrder).toEqual(['noto-sans-sc', 'serif', 'custom-1'])
  })

  it('retries a transient write silently and clears the durable snapshot on success', async () => {
    useToastStore.getState().clearToasts()
    mountSync()
    await vi.runAllTimersAsync()
    vi.mocked(fetch).mockRejectedValueOnce(new TypeError('Offline'))
    useUiStore.getState().setFontOrder(['serif'])
    await act(() => vi.advanceTimersByTimeAsync(1100))
    expect(localStorage.getItem('bd-settings-pending')).toContain('serif')
    expect(useToastStore.getState().toasts).toHaveLength(0)
    await act(() => vi.runAllTimersAsync())
    expect(localStorage.getItem('bd-settings-pending')).toBeNull()
    expect(useToastStore.getState().toasts).toHaveLength(0)
  })

  it('reports a rejected settings write and retains the pending change', async () => {
    useToastStore.getState().clearToasts()
    mountSync()
    await act(() => vi.runAllTimersAsync())
    vi.mocked(fetch).mockResolvedValueOnce(new Response(JSON.stringify({
      error: { code: 'INVALID_INPUT', message: 'Invalid settings' },
    }), { status: 400 }))

    act(() => useUiStore.getState().setFontOrder(['serif']))
    await act(() => vi.advanceTimersByTimeAsync(1100))

    expect(localStorage.getItem('bd-settings-pending')).toContain('serif')
    expect(useToastStore.getState().toasts).toEqual([
      expect.objectContaining({ type: 'error', message: { key: 'settings.accountSettingsSyncRejected' } }),
    ])
  })

  it('keeps retrying the latest settings silently through a prolonged outage and recovery', async () => {
    useToastStore.getState().clearToasts()
    mountSync()
    await vi.runAllTimersAsync()
    vi.mocked(fetch).mockRejectedValue(new TypeError('Offline'))
    useUiStore.getState().setFontOrder(['serif'])
    const readerShortcuts = JSON.stringify({ ...READER_SHORTCUT_DEFAULTS, toc: null })
    act(() => window.dispatchEvent(new CustomEvent('bd-settings-shortcuts-save', { detail: { userId: user.id, readerShortcuts } })))
    await act(() => vi.advanceTimersByTimeAsync(16_000))
    expect(useToastStore.getState().toasts).toHaveLength(0)
    expect(JSON.parse(localStorage.getItem('bd-settings-pending')!).payload).toMatchObject({ fontOrder: ['serif'], readerShortcuts })
    const callsBefore = vi.mocked(fetch).mock.calls.length
    await act(() => vi.advanceTimersByTimeAsync(90_000))
    expect(vi.mocked(fetch).mock.calls.length).toBeGreaterThan(callsBefore)
    expect(useToastStore.getState().toasts).toHaveLength(0)
    vi.mocked(fetch).mockImplementation(async () => new Response(JSON.stringify({ data: {} })))
    await act(() => vi.advanceTimersByTimeAsync(30_000))
    expect(localStorage.getItem('bd-settings-pending')).toBeNull()
    expect(useToastStore.getState().toasts).toHaveLength(0)
  })

  it('keeps retrying temporary server responses without reporting a connection failure and retries promptly on reconnect', async () => {
    useToastStore.getState().clearToasts()
    mountSync()
    await vi.runAllTimersAsync()
    vi.mocked(fetch).mockImplementation(async () => new Response(JSON.stringify({
      error: { code: 'INTERNAL_ERROR', message: 'Unavailable' },
    }), { status: 503 }))
    useUiStore.getState().setFontOrder(['serif'])
    await act(() => vi.advanceTimersByTimeAsync(20_000))
    expect(useToastStore.getState().toasts).toHaveLength(0)
    expect(localStorage.getItem('bd-settings-pending')).toContain('serif')
    vi.mocked(fetch).mockImplementation(async () => new Response(JSON.stringify({ data: {} })))
    await act(async () => { window.dispatchEvent(new Event('online')) })
    expect(localStorage.getItem('bd-settings-pending')).toBeNull()
  })

  it('keeps a locally pending change ahead of stale settings on reload', async () => {
    const first = mountSync()
    await vi.runAllTimersAsync()
    useUiStore.getState().createReadingPreset('护眼')
    const activePresetId = useUiStore.getState().activePresetId
    expect(localStorage.getItem('bd-settings-pending')).toContain('护眼')

    first.unmount()
    useUiStore.setState({ readingConfig: baseline.readingConfig, activePresetId })
    vi.mocked(fetch).mockClear()

    mountSync()
    await vi.runAllTimersAsync()

    expect(vi.mocked(fetch)).not.toHaveBeenCalledWith('/api/v1/settings', expect.objectContaining({ method: 'GET' }))
    expect(useUiStore.getState().readingConfig).toContain('护眼')
    expect(findPutWithSetting('readingConfig')).toBeDefined()
  })

  it('does not answer a foreign broadcast that changed nothing', async () => {
    // The observable half of the echo loop. A tab that replies to a payload it
    // did not change is what turned two tabs into a once-a-second PUT storm, so
    // the reply has to be tied to an actual edit.
    const channels: FakeChannel[] = []
    class FakeChannel {
      onmessage: ((e: { data: unknown }) => void) | null = null
      posted: unknown[] = []
      constructor() { channels.push(this) }
      postMessage(data: unknown) { this.posted.push(data) }
      close() { /* nothing to release */ }
    }
    vi.stubGlobal('BroadcastChannel', FakeChannel)

    useUiStore.getState().setCustomThemes([theme])
    mountSync()
    await vi.runAllTimersAsync()

    const inbox = channels.find((c) => c.onmessage)
    expect(inbox).toBeDefined()
    vi.mocked(fetch).mockClear()

    // Another tab answers with byte-identical settings.
    inbox!.onmessage!({
      data: {
        userId: user.id,
        sessionId: 'another-tab',
        settings: { customThemes: JSON.stringify([theme]) },
        activePresetId: null,
      },
    })
    await vi.advanceTimersByTimeAsync(3000)

    // Nothing changed here, so this tab owes the other one no answer.
    expect(channels.every((c) => c.posted.length === 0)).toBe(true)
    expect(vi.mocked(fetch).mock.calls.some(([, init]) => init?.method === 'PUT')).toBe(false)
  })

  it('answers a foreign broadcast that really changed something', async () => {
    const channels: FakeChannel[] = []
    class FakeChannel {
      onmessage: ((e: { data: unknown }) => void) | null = null
      posted: unknown[] = []
      constructor() { channels.push(this) }
      postMessage(data: unknown) { this.posted.push(data) }
      close() { /* nothing to release */ }
    }
    vi.stubGlobal('BroadcastChannel', FakeChannel)

    useUiStore.getState().setCustomThemes([theme])
    mountSync()
    await vi.runAllTimersAsync()

    const inbox = channels.find((c) => c.onmessage)
    const night = { id: 't2', name: 'Night', colors: { bg: '#000', fg: '#eee', primary: '#0af' } }
    inbox!.onmessage!({
      data: {
        userId: user.id,
        sessionId: 'another-tab',
        settings: { customThemes: JSON.stringify([night]) },
        activePresetId: null,
      },
    })
    await vi.advanceTimersByTimeAsync(3000)

    // A real change is still adopted, which is the whole point of the channel.
    expect(useUiStore.getState().customThemes.at(-1)).toEqual(night)
    expect(channels.flatMap((channel) => channel.posted)).toEqual(expect.arrayContaining([
      expect.objectContaining({ userId: user.id }),
    ]))
  })

  it('ignores cross-tab settings from a different account', async () => {
    const channels: FakeChannel[] = []
    class FakeChannel {
      onmessage: ((e: { data: unknown }) => void) | null = null
      posted: unknown[] = []
      constructor() { channels.push(this) }
      postMessage(data: unknown) { this.posted.push(data) }
      close() { /* nothing to release */ }
    }
    vi.stubGlobal('BroadcastChannel', FakeChannel)
    mountSync()
    await vi.runAllTimersAsync()

    const inbox = channels.find((channel) => channel.onmessage)
    expect(inbox).toBeDefined()
    const currentThemes = useUiStore.getState().customThemes
    const otherTheme = { id: 'other', name: 'Other account', colors: { bg: '#000', fg: '#fff', primary: '#f00' } }
    inbox!.onmessage!({
      data: {
        userId: 'user-2',
        sessionId: 'other-account-tab',
        settings: {
          customThemes: JSON.stringify([otherTheme]),
          readerShortcuts: JSON.stringify({ ...READER_SHORTCUT_DEFAULTS, toc: null }),
        },
      },
    })

    expect(useUiStore.getState().customThemes).toEqual(currentThemes)
    expect(localStorage.getItem(readerShortcutStorageKey(user.id))).toBeNull()
    expect(localStorage.getItem(readerShortcutStorageKey('user-2'))).toBeNull()

    window.dispatchEvent(new Event('bd-reader-shortcuts-updated'))
    expect(channels.flatMap((channel) => channel.posted)).toEqual(expect.arrayContaining([
      expect.objectContaining({
        userId: user.id,
        settings: expect.objectContaining({ readerShortcuts: expect.any(String) }),
      }),
    ]))
  })

  it('ignores a synced custom-theme list that is identical in content', () => {
    // The echo loop: a received payload is re-parsed into new theme objects, so
    // reference equality called every reply an edit and two tabs answered each
    // other once a second, forever. Content equality is what says "not a change".
    useUiStore.getState().setCustomThemes([theme])
    const before = useUiStore.getState().customThemes

    // Same content, different array and different object identity.
    useUiStore.getState().setCustomThemes([{ ...theme, colors: { ...theme.colors } }])

    expect(useUiStore.getState().customThemes).toBe(before)
  })

  it('still applies a synced custom-theme list whose content differs', () => {
    useUiStore.getState().setCustomThemes([theme])
    const other = { id: 't2', name: 'Night', colors: { bg: '#000', fg: '#eee', primary: '#0af' } }

    useUiStore.getState().setCustomThemes([other])

    expect(useUiStore.getState().customThemes.at(-1)).toEqual(other)
  })

  it('keeps device font preferences, order and selection out of the account payload', async () => {
    mountSync()
    await vi.runAllTimersAsync()

    const deviceFont = { id: 'device-sync1', family: 'Device Serif', fileName: 'd.ttf', format: 'ttf' as const, size: 1, contentHash: 'h', createdAt: 0 }
    useDeviceFontStore.setState({
      status: 'ready',
      fonts: [deviceFont],
      preferences: { [deviceFont.id]: { displayName: '手写体', enabled: true } },
      order: [deviceFont.id],
      selection: { primary: deviceFont.id, cjk: null },
    })
    useUiStore.getState().setFontSize(28)
    await vi.advanceTimersByTimeAsync(1000)

    const puts = vi.mocked(fetch).mock.calls.filter(([, init]) => init?.method === 'PUT')
    expect(puts.length).toBeGreaterThan(0)
    for (const [, init] of puts) expect(String(init?.body)).not.toContain('device-sync1')

    // Selecting a device font is a device-only write: no account request at all
    const callsBefore = vi.mocked(fetch).mock.calls.length
    useDeviceFontStore.getState().selectCjk('device-sync2')
    await vi.advanceTimersByTimeAsync(2000)
    expect(vi.mocked(fetch).mock.calls.length).toBe(callsBefore)
  })

  it('keeps device font presentation across logout', async () => {
    mountSync()
    await vi.runAllTimersAsync()
    useDeviceFontStore.setState({
      status: 'ready',
      preferences: { 'device-sync1': { displayName: '手写体' } },
      selection: { primary: 'device-sync1', cjk: null },
    })

    useAuthStore.getState().clearAuth()

    expect(useUiStore.getState().fontPreferences).toEqual({})
    expect(useDeviceFontStore.getState().preferences['device-sync1']).toEqual({ displayName: '手写体' })
    expect(useDeviceFontStore.getState().selection).toEqual({ primary: 'device-sync1', cjk: null })
  })

  it('auto-fallback onto a device font never reaches the account payload', async () => {
    mountSync()
    await vi.runAllTimersAsync()

    // Only the device font is enabled, so the SettingsPanel auto-fallback
    // targets it; the fallback must write the device selection, not the
    // synced account font ids.
    const deviceFont = { id: 'device-fb1', family: 'Device SimSun', fileName: 'd.ttf', format: 'ttf' as const, size: 1, contentHash: 'h', createdAt: 0 }
    const onlyDeviceEnabled = Object.fromEntries(
      [...FONT_OPTIONS, ...BUILTIN_FONTS].map(({ id }) => [id, { enabled: false }]),
    )
    useUiStore.setState({ fontPreferences: onlyDeviceEnabled })
    useDeviceFontStore.setState({ status: 'ready', fonts: [deviceFont], preferences: {}, order: [], selection: { primary: null, cjk: null } })
    mountSync(true)
    await vi.advanceTimersByTimeAsync(200)

    expect(useDeviceFontStore.getState().selection).toEqual({ primary: deviceFont.id, cjk: deviceFont.id })
    expect(useUiStore.getState().fontFamily).toBe('sans-serif')
    const puts = vi.mocked(fetch).mock.calls.filter(([, init]) => init?.method === 'PUT')
    for (const [, init] of puts) expect(String(init?.body)).not.toContain('device-fb1')
    // Reset the shared ui store state for later tests in this file
    useUiStore.setState({ fontPreferences: baseline.fontPreferences })
    useDeviceFontStore.setState({ status: 'idle', fonts: [], preferences: {}, order: [], selection: { primary: null, cjk: null } })
  })

  it('keeps anonymous preferences local without a database account', async () => {
    useAuthStore.getState().clearAuth()
    mountSync()
    await vi.runAllTimersAsync()

    useUiStore.getState().setFontPreference('serif', { enabled: false })
    await vi.advanceTimersByTimeAsync(1000)

    expect(vi.mocked(fetch)).not.toHaveBeenCalledWith('/api/v1/settings', expect.anything())
    expect(useUiStore.getState().fontPreferences).toEqual({ serif: { enabled: false } })
  })

  it('never syncs the logout reset back to the server', async () => {
    // A logout must stay local: the reset defaults the snapshots (names
    // survive) but must neither queue a pending snapshot nor PUT, or the next
    // login replays the defaults over the server config.
    mountSync()
    await vi.runAllTimersAsync()

    useUiStore.getState().setFontSize(26)
    await vi.advanceTimersByTimeAsync(1000)
    expect(vi.mocked(fetch).mock.calls.some(([, init]) => init?.method === 'PUT')).toBe(true)
    vi.mocked(fetch).mockClear()

    useAuthStore.getState().clearAuth()
    await vi.advanceTimersByTimeAsync(3000)

    // Local values reset by design (shared browser), server untouched.
    expect(useUiStore.getState().fontSize).not.toBe(26)
    expect(localStorage.getItem('bd-settings-pending')).toBeNull()
    expect(vi.mocked(fetch).mock.calls.some(([, init]) => init?.method === 'PUT')).toBe(false)

    // Re-login may backfill the new shortcut field, but must not replay the
    // logout reset over the server's reading preferences.
    useAuthStore.getState().setAuth(user)
    await vi.runAllTimersAsync()
    const reloginPuts = vi.mocked(fetch).mock.calls.filter(([, init]) => init?.method === 'PUT')
    expect(reloginPuts.every(([, init]) => {
      const body = JSON.parse(String(init?.body)) as Record<string, unknown>
      return 'readerShortcuts' in body && !('readingConfig' in body)
    })).toBe(true)
  })

  it('hydrates useUiStore immediately on mount from cached user settings', () => {
    const cachedSettings = {
      fontPreferences: { 'custom-font': { enabled: true, displayName: 'My Font' } },
      fontOrder: ['custom-font'],
    }
    writeStoredSettings(cachedSettings, user.id)

    mountSync()

    expect(useUiStore.getState().fontPreferences).toEqual(cachedSettings.fontPreferences)
    expect(useUiStore.getState().fontOrder).toEqual(cachedSettings.fontOrder)
  })
})

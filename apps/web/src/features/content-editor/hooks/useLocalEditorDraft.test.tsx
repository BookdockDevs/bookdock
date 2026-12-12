import { act, renderHook, waitFor } from '@testing-library/react'
import { useState } from 'react'
import LocalCatalogProvider from '@/features/local-library/LocalCatalogProvider'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const state = vi.hoisted(() => ({ account: 'user-a', records: new Map<string, any>(), fail: false }))
vi.mock('@/stores/auth.store', () => {
  const useAuthStore = Object.assign((select: (state: unknown) => unknown) => select({ user: { id: state.account } }), { getState: () => ({ user: { id: state.account } }) })
  return { useAuthStore, getAuthSessionRevision: () => 1 }
})
vi.mock('../lib/local-draft-store', () => ({
  DRAFT_MAX_AGE: 90 * 86400000,
  draftKey: (account: string, book: string, format: string, target: unknown) => JSON.stringify([account, format, book, target ?? null]),
  readLocalDraft: async (key: string) => { if (state.fail) throw new Error('unavailable'); return state.records.get(key) },
  replaceLocalDraft: async (key: string, expected: string | null, value: any, valid: () => boolean) => {
    if (state.fail) throw new Error('quota')
    if (!valid() || (state.records.get(key)?.token ?? null) !== expected) return false
    if (value) state.records.set(key, value); else state.records.delete(key)
    return true
  },
}))

import { useLocalEditorDraft } from './useLocalEditorDraft'
import { draftKey } from '../lib/local-draft-store'

const schema = { safeParse: (value: unknown): { success: true; data: { text: string } } | { success: false } => typeof value === 'object' && value !== null && 'text' in value && typeof value.text === 'string' ? { success: true, data: { text: value.text } } : { success: false } }
const initialToken = ['edited']
function options(overrides: Partial<Parameters<typeof useLocalEditorDraft<{ text: string }>>[0]> = {}) {
  return { bookId: 'book', format: 'txt' as const, revisionId: 'rev-1', enabled: true, dirty: true, changeToken: initialToken, payload: () => ({ text: 'edited' }), schema, restore: vi.fn(() => initialToken), ...overrides }
}

describe('local editor recovery', () => {
  beforeEach(() => { state.records.clear(); state.account = 'user-a'; state.fail = false })
  afterEach(() => { vi.useRealTimers() })

  it('keeps local publication recovery owned by the vault across service-account and cross-tab account changes', async () => {
    const config = options()
    const { result, rerender } = renderHook(() => useLocalEditorDraft(config), { wrapper: LocalCatalogProvider })
    await waitFor(() => expect(result.current.ready).toBe(true))
    await act(async () => { expect(await result.current.flush()).toBe(true) })
    const key = [...state.records.keys()][0]!
    expect(JSON.parse(key)[0]).toEqual({ kind: 'local', vaultId: 'device' })
    state.account = 'user-b'; rerender()
    act(() => window.dispatchEvent(new StorageEvent('storage', { key: 'bd-user' })))
    expect(result.current.ready).toBe(true)
    expect(result.current.failure).toBeNull()
    await act(async () => { expect(await result.current.flush({ text: 'Still local' })).toBe(true) })
    expect(state.records.size).toBe(1)
    expect(state.records.get(key).payload).toEqual({ text: 'Still local' })
  })

  it('restores a same-revision draft as saved without rewriting it, then stores new edits', async () => {
    vi.useFakeTimers()
    const key = draftKey('user-a', 'book', 'txt')
    const stored = { version: 1, key, revisionId: 'rev-1', token: 'old', savedAt: Date.now(), payload: { text: 'old draft' } }
    state.records.set(key, stored)
    const { result } = renderHook(() => {
      const [text, setText] = useState('')
      const recovery = useLocalEditorDraft(options({
        changeToken: [text], payload: () => ({ text }),
        restore: ({ text }) => { setText(text); return [text] },
      }))
      return { ...recovery, text, setText }
    })
    await act(async () => {})
    expect(result.current).toMatchObject({ ready: true, status: 'saved', candidate: null, text: 'old draft' })
    await act(async () => { await vi.advanceTimersByTimeAsync(2000) })
    expect(state.records.get(key)).toBe(stored)
    act(() => result.current.setText('new edit'))
    expect(result.current.status).toBe('pending')
    await act(async () => { await vi.advanceTimersByTimeAsync(1000) })
    expect(result.current.status).toBe('saved')
    expect(state.records.get(key).payload).toEqual({ text: 'new edit' })
  })

  it('retains revision conflicts and discards only after explicit choice', async () => {
    const key = draftKey('user-a', 'book', 'txt')
    state.records.set(key, { version: 1, key, revisionId: 'old-revision', token: 'old', savedAt: Date.now(), payload: { text: 'recover me' } })
    const config = options()
    const { result } = renderHook(() => useLocalEditorDraft(config))
    await waitFor(() => expect(result.current.candidate).not.toBeNull())
    act(() => result.current.restore())
    expect(config.restore).not.toHaveBeenCalled()
    await act(async () => result.current.discard())
    expect(state.records.has(key)).toBe(false)
  })

  it('detects another tab, preserves its draft, and reports a failure', async () => {
    const key = draftKey('user-a', 'book', 'txt')
    const { result } = renderHook(() => useLocalEditorDraft(options()))
    await waitFor(() => expect(result.current.ready).toBe(true))
    state.records.set(key, { token: 'other-tab' })
    await waitFor(() => expect(result.current.failure).toContain('另一标签页'), { timeout: 3000 })
    expect(state.records.get(key).token).toBe('other-tab')
  })

  it('flushes the latest edit immediately before leaving', async () => {
    const key = draftKey('user-a', 'book', 'txt')
    const { result } = renderHook(() => useLocalEditorDraft(options()))
    await waitFor(() => expect(result.current.ready).toBe(true))
    let saved = false
    await act(async () => { saved = await result.current.flush({ text: 'last keystroke' }) })
    expect(saved).toBe(true)
    expect(state.records.get(key).payload).toEqual({ text: 'last keystroke' })
  })

  it('refuses to leave as protected if the immediate flush fails', async () => {
    const { result } = renderHook(() => useLocalEditorDraft(options()))
    await waitFor(() => expect(result.current.ready).toBe(true))
    state.fail = true
    let saved = true
    await act(async () => { saved = await result.current.flush() })
    expect(saved).toBe(false)
    expect(result.current.failure).toContain('本地暂存失败')
  })

  it('retains a same-revision record that cannot safely be restored', async () => {
    const key = draftKey('user-a', 'book', 'txt')
    state.records.set(key, { version: 1, key, revisionId: 'rev-1', token: 'old', savedAt: Date.now(), payload: { text: 'draft' } })
    const { result } = renderHook(() => useLocalEditorDraft(options({ restore: () => false })))
    await waitFor(() => expect(result.current.candidate?.token).toBe('old'))
    expect(result.current.failure).toContain('不匹配')
    expect(state.records.get(key).token).toBe('old')
  })

  it('reports storage failures without preventing editing', async () => {
    state.fail = true
    const { result } = renderHook(() => useLocalEditorDraft(options()))
    await waitFor(() => expect(result.current.failure).toContain('本地暂存失败'))
    expect(result.current.ready).toBe(true)
  })

  it('debounces a dirty draft, retains it until cleared, and clears only its own version', async () => {
    const key = draftKey('user-a', 'book', 'txt')
    const { result } = renderHook(() => useLocalEditorDraft(options()))
    await waitFor(() => expect(result.current.ready).toBe(true))
    await waitFor(() => expect(state.records.get(key)?.payload).toEqual({ text: 'edited' }), { timeout: 3000 })
    const saved = state.records.get(key)
    expect(saved.revisionId).toBe('rev-1')
    expect(state.records.get(key)).toEqual(saved)
    await act(async () => result.current.clear())
    expect(state.records.has(key)).toBe(false)
  })

  it('does not report new edits as locally stored until their write completes', async () => {
    const { result, rerender } = renderHook(({ value }) => useLocalEditorDraft(options({ changeToken: [value], payload: () => ({ text: value }) })), { initialProps: { value: 'first' } })
    await waitFor(() => expect(result.current.status).toBe('saved'), { timeout: 3000 })
    rerender({ value: 'second' })
    expect(result.current.status).toBe('pending')
    await waitFor(() => expect(result.current.status).toBe('saved'), { timeout: 3000 })
    expect(state.records.get(draftKey('user-a', 'book', 'txt')).payload.text).toBe('second')
  })

  it('does not recreate the draft while a formal save is being finalized', async () => {
    vi.useFakeTimers()
    const key = draftKey('user-a', 'book', 'txt')
    const { result, rerender } = renderHook(({ saving }) => useLocalEditorDraft(options({ saving })), { initialProps: { saving: false } })
    await act(async () => {})
    await act(async () => { await vi.advanceTimersByTimeAsync(1000) })
    expect(state.records.has(key)).toBe(true)

    rerender({ saving: true })
    await act(async () => { expect(await result.current.clear()).toBe(true) })
    await act(async () => { await vi.advanceTimersByTimeAsync(2000) })
    expect(state.records.has(key)).toBe(false)
  })

  it('cancels pending work when the content target changes', async () => {
    const first = draftKey('user-a', 'book', 'txt')
    const second = draftKey('user-a', 'other', 'txt')
    const { result, rerender } = renderHook(({ bookId }) => useLocalEditorDraft(options({ bookId })), { initialProps: { bookId: 'book' } })
    await waitFor(() => expect(result.current.ready).toBe(true))
    rerender({ bookId: 'other' })
    await waitFor(() => expect(state.records.has(second)).toBe(true), { timeout: 3000 })
    expect(state.records.has(first)).toBe(false)
  })

  it('does not overwrite corrupt or incompatible records', async () => {
    const key = draftKey('user-a', 'book', 'txt')
    state.records.set(key, { version: 900, key, token: 'broken' })
    const { result } = renderHook(() => useLocalEditorDraft(options()))
    await waitFor(() => expect(result.current.failure).toContain('损坏'))
    expect(result.current.ready).toBe(true)
    expect(state.records.get(key).token).toBe('broken')
  })

  it('cleans expired records only for the current account and target', async () => {
    const key = draftKey('user-a', 'book', 'txt')
    const other = draftKey('user-b', 'book', 'txt')
    for (const item of [key, other]) state.records.set(item, { version: 1, key: item, revisionId: 'rev-1', token: item, savedAt: Date.now() - 100 * 86400000, payload: { text: 'old' } })
    const { result } = renderHook(() => useLocalEditorDraft(options({ dirty: false })))
    await waitFor(() => expect(result.current.ready).toBe(true))
    expect(state.records.has(key)).toBe(false)
    expect(state.records.has(other)).toBe(true)
  })

  it('keeps its record token across a source re-initialisation so the save can still clear it', async () => {
    const key = draftKey('user-a', 'book', 'txt')
    const { result, rerender } = renderHook(({ enabled }) => useLocalEditorDraft(options({ enabled })), { initialProps: { enabled: true } })
    await waitFor(() => expect(state.records.get(key)?.payload).toEqual({ text: 'edited' }), { timeout: 3000 })
    // A successful save refreshes the book and re-checks edit permission, which re-runs the
    // initialisation effect without a usable source. The record stays stored, so the token
    // must survive or the following clear() silently leaves the saved draft behind.
    rerender({ enabled: false })
    await waitFor(() => expect(result.current.ready).toBe(false))
    await act(async () => { await result.current.clear() })
    expect(state.records.has(key)).toBe(false)
  })
})

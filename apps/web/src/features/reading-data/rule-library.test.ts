import { IDBFactory } from 'fake-indexeddb'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'

import { apiGet } from '@/api/client'
import { localLibraryRepository as repository } from '@/features/local-library/repository'

import { accountRules } from './rule-library'

const session = vi.hoisted(() => ({ user: { id: 'alice' }, revision: 1 }))
vi.mock('@/stores/auth.store', () => ({
  useAuthStore: { getState: () => session },
  getAuthSessionRevision: () => session.revision,
}))
vi.mock('@/api/client', () => ({ apiGet: vi.fn() }))

const read = () => accountRules('replacements', session.user.id, new AbortController().signal)
const alice = { id: 'a', bookId: null, mine: true, availability: 'user' }

beforeEach(() => {
  vi.stubGlobal('indexedDB', new IDBFactory())
  session.user.id = 'alice'
  vi.mocked(apiGet).mockReset().mockRejectedValue(new TypeError('Failed to fetch'))
})
afterEach(async () => {
  await repository.close()
  vi.unstubAllGlobals()
})

it('isolates personal snapshots, drops shared and book rows and replaces them on reconnect', async () => {
  const live = { data: [alice, { ...alice, bookId: 'private' }, { ...alice, availability: 'instance' }, { ...alice, mine: false }] }
  vi.mocked(apiGet).mockResolvedValueOnce(live)
  expect(await read()).toEqual(live)
  expect(await read()).toEqual({ data: [alice], readOnly: true })
  session.user.id = 'bob'
  await expect(read()).rejects.toThrow('Failed to fetch')
  session.user.id = 'alice'
  vi.mocked(apiGet).mockResolvedValueOnce({ data: [] })
  expect(await read()).toEqual({ data: [] })
  expect(await read()).toEqual({ data: [], readOnly: true })
})

it('rejects late responses and clears denied snapshots without using them', async () => {
  vi.mocked(apiGet).mockResolvedValueOnce({ data: [alice] })
  const pending = read()
  session.revision++
  await expect(pending).rejects.toMatchObject({ name: 'AbortError' })
  await expect(read()).rejects.toThrow('Failed to fetch')
  vi.mocked(apiGet).mockResolvedValueOnce({ data: [alice] })
  await read()
  vi.mocked(apiGet).mockRejectedValueOnce(Object.assign(new Error('denied'), { status: 403 }))
  await expect(read()).rejects.toThrow('denied')
  await expect(read()).rejects.toThrow('Failed to fetch')
})

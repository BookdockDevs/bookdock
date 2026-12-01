import { afterEach, describe, expect, it, vi } from 'vitest'

import { LIBRARY_CACHE_GC_TIME_MS, queryClient } from './query-client'

describe('queryClient library cache retention', () => {
  afterEach(() => {
    queryClient.clear()
    vi.useRealTimers()
  })

  it('retains inactive library and navigation queries past the 5-minute default gcTime', async () => {
    vi.useFakeTimers()

    const keys = [
      ['books', { page: 1 }, 'unified'],
      ['libraries'],
      ['libraries', 'lib-1', 'catalog', { page: 1 }],
      ['shelves'],
      ['tags'],
      ['reading-records', 'summary'],
      ['archive', 'server', 'overview'],
      ['client-catalog', 'local', 'list'],
    ] as const

    for (const queryKey of keys) {
      await queryClient.fetchQuery({ queryKey, queryFn: async () => ({ ok: true }) })
    }
    await queryClient.fetchQuery({ queryKey: ['chapters', 'book-1'], queryFn: async () => ['ch1'] })

    vi.advanceTimersByTime(30 * 60 * 1000)

    for (const queryKey of keys) {
      expect(queryClient.getQueryData(queryKey)).toEqual({ ok: true })
    }
    expect(queryClient.getQueryData(['chapters', 'book-1'])).toBeUndefined()

    vi.advanceTimersByTime(LIBRARY_CACHE_GC_TIME_MS)

    for (const queryKey of keys) {
      expect(queryClient.getQueryData(queryKey)).toBeUndefined()
    }
  })
})

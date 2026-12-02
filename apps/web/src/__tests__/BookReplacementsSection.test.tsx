import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'

import type { TextReplacementRes } from '@bookdock/shared'

import { useBookReplacements, useSetReplacementOverride, useUpdateReplacement } from '@/api/hooks/useReplacements'
import i18n from '../i18n/i18n'
import BookReplacementsSection from '../features/library/components/BookReplacementsSection'

vi.mock('@/api/hooks/useReplacements', () => ({
  useBookReplacements: vi.fn(() => ({ data: { data: [] } })),
  useSetReplacementOverride: vi.fn(() => ({ mutate: vi.fn(), isPending: false })),
  useUpdateReplacement: vi.fn(() => ({ mutate: vi.fn(), isPending: false })),
}))

const rule = (overrides: Partial<TextReplacementRes> = {}): TextReplacementRes => ({
  id: 't1',
  bookId: null,
  scope: 'global',
  matchType: 'pattern',
  pattern: '广告词',
  replacement: null,
  isRegex: false,
  applyTo: 'content',
  enabled: true,
  name: null,
  group: null,
  spineHref: null,
  textOffset: null,
  originalText: null,
  createdAt: 0,
  updatedAt: 0,
  ...overrides,
})

const point = (overrides: Partial<TextReplacementRes> = {}): TextReplacementRes => ({
  id: 'p1',
  bookId: 'b1',
  scope: 'book',
  matchType: 'point',
  pattern: null,
  replacement: '测试一处',
  isRegex: false,
  applyTo: 'content',
  enabled: true,
  name: null,
  group: null,
  spineHref: 'ch12.xhtml',
  textOffset: 3,
  originalText: '每天我都是骑着那辆用了五年的雅迪电动车',
  createdAt: 0,
  updatedAt: 0,
  ...overrides,
})

const mockRules = (list: TextReplacementRes[]) => {
  vi.mocked(useBookReplacements).mockReturnValue({ data: { data: list } } as ReturnType<typeof useBookReplacements>)
}

const mockSetOverride = () => {
  const mutation = { mutate: vi.fn(), isPending: false }
  vi.mocked(useSetReplacementOverride).mockReturnValue(mutation as unknown as ReturnType<typeof useSetReplacementOverride>)
  return mutation
}

describe('BookReplacementsSection', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('zh-CN')
    mockRules([])
  })

  it('toggling without an override sets the flipped effective value', () => {
    const mutation = mockSetOverride()
    mockRules([rule({ enabled: true, effectiveEnabled: true, hasOverride: false })])
    render(<BookReplacementsSection bookId="b1" />)

    fireEvent.click(screen.getByRole('switch'))
    expect(mutation.mutate).toHaveBeenCalledWith(
      { replacementId: 't1', body: { bookId: 'b1', enabled: false } },
      expect.objectContaining({ onError: expect.any(Function) }),
    )
  })

  it('toggling an override back to the global default restores inheritance (null)', () => {
    const mutation = mockSetOverride()
    mockRules([rule({ enabled: true, effectiveEnabled: false, hasOverride: true })])
    render(<BookReplacementsSection bookId="b1" />)

    fireEvent.click(screen.getByRole('switch'))
    expect(mutation.mutate).toHaveBeenCalledWith(
      { replacementId: 't1', body: { bookId: 'b1', enabled: null } },
      expect.objectContaining({ onError: expect.any(Function) }),
    )
  })

  it('lists book-scoped pattern rules with a book-only badge and a direct enabled toggle', () => {
    const updateReplacement = { mutate: vi.fn(), isPending: false }
    vi.mocked(useUpdateReplacement).mockReturnValue(updateReplacement as unknown as ReturnType<typeof useUpdateReplacement>)
    mockRules([
      rule({ id: 's1', bookId: 'b1', scope: 'book', name: '本书专属规则', enabled: true, effectiveEnabled: true }),
    ])
    render(<BookReplacementsSection bookId="b1" />)

    expect(screen.getByText('本书专属规则')).toBeInTheDocument()
    expect(screen.getByText('本书规则')).toBeInTheDocument()

    fireEvent.click(screen.getByRole('switch'))
    // Book-scoped rules flip their own enabled switch — no override layer
    expect(updateReplacement.mutate).toHaveBeenCalledWith(
      { id: 's1', body: { enabled: false } },
      expect.objectContaining({ onError: expect.any(Function) }),
    )
  })

  it('keeps book-scoped rules of other books out of the list', () => {
    mockRules([rule({ id: 's2', bookId: 'other', scope: 'book', name: '别书的规则' })])
    render(<BookReplacementsSection bookId="b1" />)

    expect(screen.queryByText('别书的规则')).not.toBeInTheDocument()
    expect(screen.getByText(/还没有规则/)).toBeInTheDocument()
  })

  it('omits edit/delete buttons without callbacks (book detail view)', () => {
    mockRules([rule({ id: 't1' })])
    render(<BookReplacementsSection bookId="b1" />)

    expect(screen.queryByRole('button', { name: '编辑' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: '删除' })).not.toBeInTheDocument()
  })

  it('merges point patches into the list with a chapter prefix and no point badge', () => {
    mockRules([rule({ id: 't1', name: '去广告' })])
    render(
      <BookReplacementsSection
        bookId="b1"
        points={[point()]}
        chapterOf={(href) => (href === 'ch12.xhtml' ? '第 12 章' : null)}
      />,
    )

    expect(screen.getByText((_, el) => el?.tagName === 'P' && el.textContent?.includes('每天我都是骑着那辆用了五年的雅迪电动车 → 测试一处'))).toBeInTheDocument()
    // the snapshot appears once — no separate title line, no point badge
    expect(screen.getAllByText(/每天我都是骑着那辆/)).toHaveLength(1)
    expect(screen.queryByText('定点补丁')).not.toBeInTheDocument()
  })

  it('keeps unresolved point text visible without allowing a stale jump or re-enable', () => {
    const onJump = vi.fn()
    const { rerender } = render(
      <BookReplacementsSection
        bookId="b1"
        points={[point({ locationAvailable: false })]}
        chapterOf={() => '第 12 章'}
        onJump={onJump}
      />,
    )

    expect(screen.getByText('每天我都是骑着那辆用了五年的雅迪电动车')).toBeInTheDocument()
    expect(screen.getByText('失效')).toBeInTheDocument()
    expect(screen.getByRole('switch')).toBeDisabled()
    expect(screen.queryByRole('button', { name: '第 12 章' })).not.toBeInTheDocument()
    expect(onJump).not.toHaveBeenCalled()

    rerender(<BookReplacementsSection bookId="b1" points={[point()]} invalidIds={['p1']} />)
    expect(screen.getByText('失效')).toBeInTheDocument()
  })

  it('renders an unnamed rule as a single pattern line (no duplicated title)', () => {
    mockRules([rule({ id: 't1', pattern: '那也是我亲侄子', name: null })])
    render(<BookReplacementsSection bookId="b1" />)

    expect(screen.getAllByText((_, el) => el?.tagName === 'P' && el.textContent?.startsWith('那也是我亲侄子'))).toHaveLength(1)
  })

  it('shows a null pattern replacement without extra labels', () => {
    mockRules([rule({ id: 't1', pattern: '广告词', replacement: null })])
    render(<BookReplacementsSection bookId="b1" />)

    const patternEl = screen.getByText('广告词')
    const row = patternEl.closest('p')
    expect(row?.textContent).toBe('广告词')
    expect(row?.textContent).not.toContain('→')
    expect(screen.queryByText('删除')).not.toBeInTheDocument()
  })

  it('shows a null point replacement without extra labels', () => {
    render(
      <BookReplacementsSection
        bookId="b1"
        points={[point({ spineHref: 'ch12.xhtml', originalText: '我掐灭烟蒂', replacement: null })]}
      />,
    )

    const snapshotEl = screen.getByText('我掐灭烟蒂')
    const row = snapshotEl.closest('p')
    expect(row?.textContent).toBe('我掐灭烟蒂')
    expect(row?.textContent).not.toContain('→')
    expect(screen.queryByText('删除')).not.toBeInTheDocument()
  })

  it('calls onJump when clicking chapter link in point row', () => {
    const onJump = vi.fn()
    render(
      <BookReplacementsSection
        bookId="b1"
        points={[point({ spineHref: 'ch1.xhtml' })]}
        chapterOf={() => '第一章'}
        onJump={onJump}
      />,
    )
    fireEvent.click(screen.getByRole('button', { name: '第一章' }))
    expect(onJump).toHaveBeenCalledWith('ch1.xhtml', 3, '测试一处')
  })
})

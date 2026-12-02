import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'

import i18n from '../i18n/i18n'
import VersionSelect from '../features/library/components/VersionSelect'
import type { CatalogBook } from '@bookdock/shared'

function version(overrides: Partial<CatalogBook['versions'][number]> = {}): CatalogBook['versions'][number] {
  return {
    id: 'lbv1', libraryBookId: 'lb1', bookVersionId: 'v1', kind: 'personal', status: 'published',
    name: '', title: null, author: null, description: null, coverKey: null,
    effective: { title: 'City Book', author: 'Someone', description: '', coverKey: null, bookmeta: {}, fileName: null },
    format: 'epub', size: 10, chapterCount: 3, wordCount: 100, guestReadable: false, pinnedAt: null, createdAt: 1, updatedAt: 1,
    ...overrides,
  }
}

const trigger = () => screen.getByRole('button', { name: '版本' })

describe('VersionSelect', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('zh-CN')
  })

  it('falls back to ordinal labels and selects on click', () => {
    const onSelect = vi.fn()
    render(
      <VersionSelect
        versions={[version(), version({ id: 'lbv2', bookVersionId: 'v2' })]}
        selectedId="lbv1"
        onSelect={onSelect}
      />,
    )
    fireEvent.click(trigger())
    expect(screen.getByRole('menuitemradio', { name: /版本 1/ })).toHaveAttribute('aria-checked', 'true')
    fireEvent.click(screen.getByRole('menuitemradio', { name: /版本 2/ }))
    expect(onSelect).toHaveBeenCalledWith('lbv2')
  })

  it('marks the default version and keeps unlisted versions selectable', () => {
    render(
      <VersionSelect
        versions={[version(), version({ id: 'lbv2', bookVersionId: 'v2', status: 'unlisted' })]}
        selectedId="lbv1"
        defaultVersionId="lbv2"
        onSelect={vi.fn()}
      />,
    )
    fireEvent.click(trigger())
    const unlisted = screen.getByRole('menuitemradio', { name: /版本 2/ })
    expect(unlisted).toHaveTextContent('默认')
    expect(screen.queryByText('已隐藏')).not.toBeInTheDocument()
  })
})

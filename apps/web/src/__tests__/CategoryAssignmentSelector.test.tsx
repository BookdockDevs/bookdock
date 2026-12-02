import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'

import type { ClientCategoryView } from '@bookdock/shared'

import CategoryAssignmentSelector from '@/features/library/components/CategoryAssignmentSelector'

vi.mock('@/hooks/useTranslation', () => ({
  useTranslation: () => (key: string) => ({
    'library.keepCategory': 'Keep category',
    'library.uncategorized': 'Uncategorized',
    'library.categoryName': 'Category name',
    'library.apply': 'Apply',
    'library.recommendedCategories': 'Recommended categories',
  })[key] ?? key,
}))

const categories: ClientCategoryView[] = [{
  id: '["Fiction","Mystery"]', libraryId: 'lib', name: 'Mystery', parentId: '["Fiction"]',
  path: ['Fiction', 'Mystery'], pinned: false, hidden: false, bookCount: 1, subtreeBookCount: 1,
  sortOrder: 0, createdAt: 1, updatedAt: 1,
}]

describe('CategoryAssignmentSelector', () => {

  it('keeps unchanged, uncategorized and a chosen existing path distinct', () => {
    const onChange = vi.fn()
    const onKeep = vi.fn()
    const props = { categories, categoryPath: undefined as string[] | null | undefined, allowTemplates: false, allowKeep: true, onKeep, onChange }
    const { rerender } = render(<CategoryAssignmentSelector {...props} />)
    fireEvent.click(screen.getByRole('radio', { name: 'Fiction / Mystery' }))
    expect(onChange).toHaveBeenCalledWith({ categoryPath: ['Fiction', 'Mystery'] })
    rerender(<CategoryAssignmentSelector {...props} categoryPath={null} />)
    expect(screen.getByRole('radio', { name: 'Uncategorized' })).toBeChecked()
    fireEvent.click(screen.getByRole('radio', { name: 'Keep category' }))
    expect(onKeep).toHaveBeenCalledOnce()
  })
})

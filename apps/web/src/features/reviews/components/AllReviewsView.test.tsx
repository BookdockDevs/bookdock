import { render, screen } from '@testing-library/react'
import { QueryClientProvider } from '@tanstack/react-query'
import { expect, it, vi } from 'vitest'

import type { Review, ReviewBookContext } from '@bookdock/shared'

import { queryClient } from '@/lib/query-client'

import AllReviewsView from './AllReviewsView'

import { useAuthStore } from '@/stores/auth.store'

vi.mock('@tanstack/react-router', () => import('@/__tests__/mocks/router-link'))

vi.mock('@/hooks/useTranslation', () => ({
  useTranslation: () => (key: string, params?: Record<string, unknown>) => {
    if (params && 'count' in params) return `${key}:${params.count}`
    return key
  },
}))

const sharedReview: Review = {
  id: 'r-shared',
  rating: 4.0,
  title: null,
  body: '书库可见书评。可展开讨论。',
  bodyFormat: 'plain',
  visibility: 'shared',
  source: null,
  privateLibraryBookId: null,
  provenance: {
    listingId: null,
    bookVersionId: 'v1',
    revisionId: null,
    versionName: '某一版本',
    available: true,
  },
  author: { id: 'u2', name: 'qa-reader', avatarKey: null },
  own: false,
  canDelete: false,
  likeCount: 2,
  liked: false,
  commentCount: 1,
  createdAt: 1000,
  updatedAt: 1000,
  editedAt: null,
}

it('hides the mine tab when the current user has no review', () => {
  useAuthStore.setState({ user: { id: 'u1', username: 'qa-owner', role: 'owner' } })
  const context: ReviewBookContext = {
    composer: {
      anchor: 'source',
      eligible: true,
      sourceReadable: true,
      canPublishShared: true,
      defaultVisibility: 'shared',
      existing: null,
      bookVersionId: 'v1',
    },
    own: null,
    summary: null,
    reviews: [sharedReview],
  }

  render(
    <QueryClientProvider client={queryClient}>
      <AllReviewsView
        context={context}
        canReview={false}
        onOpenCompose={() => {}}
        onOpenEdit={() => {}}
        onOpenReviewDetail={() => {}}
      />
    </QueryClientProvider>,
  )

  expect(screen.getByText('review.filterAll')).toBeTruthy()
  expect(screen.queryByText('review.filterMine')).toBeNull()
})

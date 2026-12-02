import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'

import i18n from '../i18n/i18n'
import LibraryDiscoveryDialog from '../features/library/components/LibraryDiscoveryDialog'
import * as libraryHooks from '../features/library/hooks'

vi.mock('../features/library/hooks', () => ({
  useLibraries: vi.fn(),
  useJoinLibrary: vi.fn(),
}))

const baseLibrary = {
  ownerUserId: 'u1',
  createdAt: 1,
  updatedAt: 2,
  memberCount: 3,
  workCount: 7,
  ownerUsername: 'u1',
}

const mockLibraries = [
  {
    ...baseLibrary,
    id: 'lib-pub-1',
    type: 'shared' as const,
    name: 'Open Books',
    description: 'A great public book club',
    visibility: 'public' as const,
    relation: 'non-member' as const,
  },
  {
    ...baseLibrary,
    id: 'lib-pwd-1',
    type: 'shared' as const,
    name: 'Secret Society',
    description: 'Requires a secret key',
    visibility: 'password' as const,
    relation: 'non-member' as const,
  },
  {
    ...baseLibrary,
    id: 'lib-joined-1',
    type: 'shared' as const,
    name: 'Club Already Joined',
    description: 'Already a member here',
    visibility: 'public' as const,
    relation: 'member' as const,
  },
  {
    ...baseLibrary,
    id: 'lib-private-1',
    type: 'private' as const,
    name: 'My Personal Library',
    description: '',
    visibility: null,
    relation: 'owner' as const,
  },
  {
    ...baseLibrary,
    id: 'lib-invite-1',
    type: 'shared' as const,
    name: 'Invite Only Club',
    description: 'Reachable through its invitation link',
    visibility: 'private' as const,
    relation: 'owner' as const,
  },
]

describe('LibraryDiscoveryDialog', () => {
  const onClose = vi.fn()
  const onSelectLibrary = vi.fn()
  const onJoinWithPassword = vi.fn()
  const mutateJoin = vi.fn()

  beforeEach(async () => {
    vi.clearAllMocks()
    await i18n.changeLanguage('zh-CN')

    ;(libraryHooks.useLibraries as ReturnType<typeof vi.fn>).mockReturnValue({
      data: { data: mockLibraries },
      isLoading: false,
      isError: false,
      isFetching: false,
      refetch: vi.fn(),
    })
    ;(libraryHooks.useJoinLibrary as ReturnType<typeof vi.fn>).mockReturnValue({
      mutate: mutateJoin,
      isPending: false,
    })
  })

  it('renders discoverable libraries and skips private ones, personal or invite-only', () => {
    render(
      <LibraryDiscoveryDialog
        open
        onClose={onClose}
        onSelectLibrary={onSelectLibrary}
        onJoinWithPassword={onJoinWithPassword}
      />,
    )

    expect(screen.getByText('Open Books')).toBeInTheDocument()
    expect(screen.getByText('Secret Society')).toBeInTheDocument()
    expect(screen.getByText('Club Already Joined')).toBeInTheDocument()
    expect(screen.queryByText('My Personal Library')).toBeNull()
    expect(screen.queryByText('Invite Only Club')).toBeNull()
  })

  it('directly joins a public library when clicking join', () => {
    render(
      <LibraryDiscoveryDialog
        open
        onClose={onClose}
        onSelectLibrary={onSelectLibrary}
        onJoinWithPassword={onJoinWithPassword}
      />,
    )

    const joinButtons = screen.getAllByRole('button', { name: '加入' })
    fireEvent.click(joinButtons[0])

    expect(mutateJoin).toHaveBeenCalledWith(
      { libraryId: 'lib-pub-1' },
      expect.anything(),
    )
  })

  it('invokes onJoinWithPassword when clicking password library join button', () => {
    render(
      <LibraryDiscoveryDialog
        open
        onClose={onClose}
        onSelectLibrary={onSelectLibrary}
        onJoinWithPassword={onJoinWithPassword}
      />,
    )

    const joinButtons = screen.getAllByRole('button', { name: '加入' })
    fireEvent.click(joinButtons[1])

    expect(onJoinWithPassword).toHaveBeenCalledWith(
      expect.objectContaining({ id: 'lib-pwd-1', name: 'Secret Society' }),
    )
  })
})

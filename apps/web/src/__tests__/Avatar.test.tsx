import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'

import Avatar from '@/components/ui/Avatar'

describe('Avatar', () => {
  it('keeps decorative avatars out of identity link names in every image state', () => {
    const { rerender, container } = render(<a href="/profile"><Avatar decorative name="Reader" />Reader</a>)
    expect(screen.getByRole('link')).toHaveAccessibleName('Reader')

    rerender(<a href="/profile"><Avatar decorative src="/avatar.png" name="Reader" />Reader</a>)
    expect(screen.getByRole('link')).toHaveAccessibleName('Reader')
    expect(screen.queryByRole('img')).not.toBeInTheDocument()
    fireEvent.load(container.querySelector('img')!)
    expect(screen.getByRole('link')).toHaveAccessibleName('Reader')
    fireEvent.error(container.querySelector('img')!)
    expect(screen.getByRole('link')).toHaveAccessibleName('Reader')
  })

  it('falls back after failure and resets when the URL changes', () => {
    const { rerender } = render(<Avatar src="/broken.png" name="Alice" />)
    fireEvent.error(screen.getByRole('img'))
    expect(screen.getByText('A')).toBeInTheDocument()
    expect(screen.queryByRole('img')).not.toBeInTheDocument()

    rerender(<Avatar src="/new.png" name="Alice" />)
    expect(screen.queryByText('A')).not.toBeInTheDocument()
    expect(screen.getByRole('img')).toHaveClass('opacity-0')
    fireEvent.load(screen.getByRole('img'))
    rerender(<Avatar src="/third.png" name="Alice" />)
    expect(screen.getByRole('img')).toHaveClass('opacity-0')
    rerender(<Avatar src="/new.png" name="Alice" />)
    expect(screen.getByRole('img')).toHaveClass('opacity-0')
  })
})

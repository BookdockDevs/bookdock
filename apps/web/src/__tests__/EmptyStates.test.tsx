import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import EmptyLibrary from '../features/library/components/EmptyLibrary'

/**
 * Two empty states that look alike and mean opposite things. An empty library
 * is fixed by adding books; an empty result is fixed by widening the view.
 * Showing the upload invitation to someone who filtered down to nothing sends
 * them off to do the wrong thing, so the filtered case is its own component.
 */
describe('empty library states', () => {

  it('does not offer uploading when the reader may not upload', () => {
    render(<EmptyLibrary canUpload={false} />)

    expect(screen.queryByText('library.emptyHint')).toBeNull()
    expect(screen.getByText('library.emptyNoUpload')).toBeInTheDocument()
  })
})

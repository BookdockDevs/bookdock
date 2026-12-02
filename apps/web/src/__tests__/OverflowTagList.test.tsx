import { describe, it, expect, vi } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'

import OverflowTagList from '../features/library/components/book-detail/OverflowTagList'

describe('OverflowTagList', () => {

  it('opens popover showing all tags when clicking overflow badge and triggers onTagClick', () => {
    const onTagClick = vi.fn()
    const tags = ['NTL', '剧情', '后宫', '熟女', '人妻', '足交', '古风', '背德', '御姐', '端庄']
    render(<OverflowTagList tags={tags} onTagClick={onTagClick} />)

    const moreBtn = screen.getByText('+6')
    fireEvent.click(moreBtn)

    // Popover opens and shows all tags (including the 5th tag and beyond)
    expect(screen.getByText(/allTags.*10|全部标签.*10/)).toBeInTheDocument()
    const renQiBtn = screen.getByRole('button', { name: '人妻' })
    expect(renQiBtn).toBeInTheDocument()

    fireEvent.click(renQiBtn)
    expect(onTagClick).toHaveBeenCalledWith('人妻')
  })
})

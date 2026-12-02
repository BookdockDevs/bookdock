import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { DEFAULT_SELECTION_TOOLBAR_ORDER } from '@bookdock/shared'

vi.mock('@/hooks/useTranslation', () => ({
  useTranslation: () => (key: string) => key,
}))

import { useUiStore } from '@/stores/ui.store'
import SelectionToolbarPreferenceRow from '@/features/settings/components/SelectionToolbarPreferenceRow'

describe('SelectionToolbarPreferenceRow', () => {
  beforeEach(() => {
    window.localStorage.clear()
    useUiStore.getState().resetSelectionToolbar()
  })

  it('prevents disabling the last remaining active action', () => {
    // Hide 10 actions so only 1 remains
    const allExceptOne = DEFAULT_SELECTION_TOOLBAR_ORDER.slice(1)
    useUiStore.setState({ selectionToolbarHidden: allExceptOne })

    render(<SelectionToolbarPreferenceRow />)
    const lastActive = screen.getByTitle('annotation.drawHighlight / annotation.deleteHighlight')
    expect(lastActive).toHaveAttribute('aria-pressed', 'true')

    fireEvent.click(lastActive)
    // Still not hidden
    expect(useUiStore.getState().selectionToolbarHidden).toEqual(allExceptOne)
  })
})

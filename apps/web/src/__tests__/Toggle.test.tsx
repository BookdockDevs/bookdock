import { describe, expect, it } from 'vitest'
import { render, screen } from '@testing-library/react'

import Toggle from '../components/ui/Toggle'

describe('Toggle', () => {

  it('renders the visible label and uses it as the accessible name', () => {
    render(<Toggle checked={false} onChange={() => {}} label="Regex" />)

    const toggle = screen.getByRole('switch', { name: 'Regex' })
    expect(toggle).toHaveTextContent('Regex')
  })
})

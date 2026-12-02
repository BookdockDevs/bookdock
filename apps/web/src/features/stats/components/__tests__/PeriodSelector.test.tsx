import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'

import { periodRange } from '../../date-utils'
import PeriodSelector from '../PeriodSelector'

vi.mock('react-i18next', () => ({
  initReactI18next: { type: '3rdParty', init: () => undefined },
  useTranslation: () => ({
    t: (key: string) => key,
    i18n: { language: 'zh-CN' },
  }),
}))

vi.mock('@/hooks/useTranslation', () => ({
  useTranslation: () => (key: string, options?: Record<string, unknown>) => {
    if (options?.from && options?.to) return `${options.from}年～${options.to}年`
    if (options?.year) return `${options.year}年`
    return key
  },
}))

describe('PeriodSelector', () => {
  const fixedNow = new Date(2026, 9, 15) // Oct 15, 2026

  it('disables next period button when on current week', () => {
    const currentWeek = periodRange('week', new Date())
    render(
      <PeriodSelector
        period="week"
        range={currentWeek}
        onPeriodChange={vi.fn()}
        onShift={vi.fn()}
      />,
    )
    expect(screen.getByLabelText('stats.nextPeriod')).toBeDisabled()
  })

  it('opens week popover and allows selecting a past week', () => {
    const currentWeek = periodRange('week', fixedNow)
    const onSelectAnchor = vi.fn()
    render(
      <PeriodSelector
        period="week"
        range={currentWeek}
        onPeriodChange={vi.fn()}
        onShift={vi.fn()}
        onSelectAnchor={onSelectAnchor}
      />,
    )

    // Open popover
    fireEvent.click(screen.getByLabelText('stats.selectPeriod'))
    expect(screen.getByText('stats.selectDate')).toBeInTheDocument()

    // Week list should contain weeks of the year; click second week button
    const weekButtons = screen.getAllByRole('button').filter((btn) => btn.textContent?.includes('～'))
    expect(weekButtons.length).toBeGreaterThan(1)
    fireEvent.click(weekButtons[1])
    expect(onSelectAnchor).toHaveBeenCalled()
  })
})

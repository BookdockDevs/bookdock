import { act, fireEvent, render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { ReadingLedgerSession } from '@bookdock/shared'

import { ApiError } from '@/api/client'
import AddRecordDialog from '@/features/reader/components/AddRecordDialog'

const state = vi.hoisted(() => ({
  mutate: vi.fn(),
  addCompletion: vi.fn(),
  update: vi.fn(),
  chapters: [] as Array<{ id: string; title: string; level: number; startOffset: number | null; endOffset: number | null; wordCount?: number }>,
}))
vi.mock('@/api/hooks/reading-records', async (original) => ({
  ...await original<typeof import('@/api/hooks/reading-records')>(),
  useAddReadingRecord: () => ({ mutate: state.mutate, isPending: false }),
  useAddReadingCompletion: () => ({ mutate: state.addCompletion, isPending: false }),
  useUpdateSession: () => ({ mutate: state.update, isPending: false }),
}))
vi.mock('@/features/reader/hooks/useBookChapters', () => ({
  useBookChapters: () => ({ data: { data: state.chapters }, isFetching: false }),
}))
vi.mock('@/hooks/useTranslation', () => ({ useTranslation: () => (key: string) => key }))

function prepare() {
  render(<AddRecordDialog bookId="b1" variant="default" onClose={() => {}} />)
  fireEvent.change(screen.getByLabelText('reader.sessionStartPercent'), { target: { value: '62.32' } })
  fireEvent.change(screen.getByLabelText('reader.sessionEndPercent'), { target: { value: '63.25' } })
  return screen.getByText('library.save').closest('form')!
}

beforeEach(() => {
  vi.clearAllMocks()
  state.chapters = []
  window.localStorage.clear()
})

describe('retroactive reading entry', () => {
  const session: ReadingLedgerSession = {
    id: 'session', source: 'manual', date: '2026-10-18',
    durationSeconds: 1813, startedAt: null, endedAt: null,
    startFraction: 0.2, endFraction: 0.4, progressScale: 0.8,
    coverage: [[0.2, 0.4]], fragments: [], timezone: 'UTC', wordCount: 80000,
  }

  it.each([0.8, null])('preserves original progress when editing only duration at scale %s', (progressScale) => {
    render(<AddRecordDialog bookId="b1" editingSession={{ ...session, progressScale }} onClose={vi.fn()} />)
    expect(screen.queryByLabelText('readingData.markFinished')).not.toBeInTheDocument()
    expect(screen.getByLabelText('reader.sessionStartPercent')).toHaveProperty('disabled', progressScale === null)
    fireEvent.change(screen.getByLabelText('reader.addRecordMinutes'), { target: { value: '31' } })
    fireEvent.submit(screen.getByText('library.save').closest('form')!)
    const body = state.update.mock.calls[0][0].body
    expect(body.durationSeconds).toBe(1860)
    expect(body).not.toHaveProperty('startFraction')
    expect(body).not.toHaveProperty('endFraction')
  })

  it('converts edited display progress back to its original basis without rounding untouched facts', () => {
    render(<AddRecordDialog bookId="b1" editingSession={session} onClose={vi.fn()} />)
    expect(screen.getByLabelText('reader.sessionStartPercent')).toHaveValue(16)
    fireEvent.change(screen.getByLabelText('reader.sessionEndPercent'), { target: { value: '40' } })
    fireEvent.submit(screen.getByText('library.save').closest('form')!)
    expect(state.update.mock.calls[0][0].body).toEqual({ endFraction: 0.5 })
  })

  it('does not turn a finished event into invented coverage', () => {
    render(<AddRecordDialog bookId="b1" onClose={vi.fn()} />)
    fireEvent.click(screen.getByLabelText('readingData.markFinished'))
    expect(screen.getByLabelText('reader.sessionEndPercent')).toHaveValue(null)
    fireEvent.submit(screen.getByText('library.save').closest('form')!)
    expect(state.mutate.mock.calls[0][0]).toMatchObject({ finished: true })
    expect(state.mutate.mock.calls[0][0]).not.toHaveProperty('startFraction')
  })

  it('explains conflicts outside the current book and round without offering replacement', () => {
    const form = prepare()
    fireEvent.submit(form)
    act(() => state.mutate.mock.calls[0][1].onError(new ApiError('VALIDATION_ERROR', 'Overlap', {
      conflictingSessionIds: [], hasUnreplaceableConflicts: true,
    })))
    expect(screen.getByText('readingData.conflictAdjustTime')).toBeInTheDocument()
    expect(screen.queryByLabelText('readingData.replaceConflicts')).not.toBeInTheDocument()
  })

  it('accepts paired progress and preserves decimal precision', () => {
    const form = prepare()
    fireEvent.submit(form)
    expect(state.mutate.mock.calls[0][0]).toEqual(expect.objectContaining({ startFraction: 0.6232, endFraction: 0.6325, source: 'retroactive' }))
    expect(screen.queryByRole('combobox')).not.toBeInTheDocument()
  })

  it('allows clearing the start time to submit without clock time', () => {
    render(<AddRecordDialog bookId="b1" variant="default" onClose={() => {}} />)
    fireEvent.click(screen.getByTitle('readingData.clearTime'))
    fireEvent.submit(screen.getByText('library.save').closest('form')!)
    expect(state.mutate.mock.calls[0][0]).toMatchObject({ startedAt: null, continuous: false })
  })

  it('allows time-only retroactive records without inventing progress', () => {
    render(<AddRecordDialog bookId="b1" variant="default" onClose={() => {}} />)
    fireEvent.submit(screen.getByText('library.save').closest('form')!)
    expect(state.mutate.mock.calls[0][0]).toMatchObject({ source: 'retroactive', durationSeconds: 1800 })
    expect(state.mutate.mock.calls[0][0]).not.toHaveProperty('startFraction')
    expect(state.mutate.mock.calls[0][0]).not.toHaveProperty('endFraction')
  })

  it('rejects partial or decreasing progress and permits equal bounds', () => {
    const form = prepare()
    fireEvent.change(screen.getByLabelText('reader.sessionEndPercent'), { target: { value: '' } })
    fireEvent.submit(form)
    expect(state.mutate).not.toHaveBeenCalled()
    expect(screen.getByText('readingData.requiredProgress')).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText('reader.sessionEndPercent'), { target: { value: '60' } })
    fireEvent.submit(form)
    expect(state.mutate).not.toHaveBeenCalled()
    expect(screen.getByText('readingData.progressOrder')).toBeInTheDocument()
    fireEvent.change(screen.getByLabelText('reader.sessionEndPercent'), { target: { value: '62.32' } })
    fireEvent.submit(form)
    expect(state.mutate.mock.calls[0][0]).toMatchObject({ startFraction: 0.6232, endFraction: 0.6232 })
  })

  it('reuses the submission identity on retry but changes it when the content changes', () => {
    const form = prepare()
    fireEvent.submit(form)
    const first = state.mutate.mock.calls[0][0].requestId
    fireEvent.submit(form)
    expect(state.mutate.mock.calls[1][0].requestId).toBe(first)
    fireEvent.change(screen.getByLabelText('reader.sessionEndPercent'), { target: { value: '65' } })
    fireEvent.submit(form)
    expect(state.mutate.mock.calls[2][0].requestId).not.toBe(first)
  })

  it('only replaces conflicts after explicit consent, cleared when fields change', () => {
    const form = prepare()
    fireEvent.submit(form)
    act(() => state.mutate.mock.calls[0][1].onError(new ApiError('VALIDATION_ERROR', 'Overlap', { conflictingSessionIds: ['s1'] })))
    expect(screen.getByText('library.save')).toBeDisabled()
    fireEvent.click(screen.getByLabelText('readingData.replaceConflicts'))
    fireEvent.submit(form)
    expect(state.mutate.mock.calls[1][0].replaceSessionIds).toEqual(['s1'])
    fireEvent.change(screen.getByLabelText('reader.sessionEndPercent'), { target: { value: '65' } })
    expect(screen.queryByLabelText('readingData.replaceConflicts')).not.toBeInTheDocument()
    fireEvent.submit(form)
    expect(state.mutate.mock.calls[2][0]).not.toHaveProperty('replaceSessionIds')
  })

  it('prefills manual session facts, allows toggling markFinished, and calls onManualSaved on success', () => {
    const onManualSaved = vi.fn()
    const onClose = vi.fn()
    const manualSession = {
      bookId: 'b1',
      userId: 'u1',
      requestId: 'req-manual-1',
      timezone: 'Asia/Shanghai',
      date: '2026-10-25',
      phase: 'paused' as const,
      startedAt: Date.parse('2026-10-25T14:30:00Z'),
      elapsedMs: 45 * 60_000,
      lastResumeAt: null,
      suspendedAt: null,
      startCfi: 'epubcfi(/6/2!/4)',
      startFraction: 0.125,
      startChapterIndex: 1,
      lastCfi: 'epubcfi(/6/4!/8)',
      lastFraction: 0.375,
      lastChapterIndex: 2,
      fragments: [{ startedAt: 1000, endedAt: 2000 }],
      coverage: [[0.125, 0.375]] as [number, number][],
      revisionId: 'rev-1',
      wordCount: 50000,
    }

    render(
      <AddRecordDialog
        bookId="b1"
        variant="reader"
        manualSession={manualSession}
        initialFinished={true}
        onClose={onClose}
        onManualSaved={onManualSaved}
      />,
    )

    expect(screen.getByText('reader.manualTimerSaveTitle')).toBeInTheDocument()
    expect(screen.getByLabelText('reader.addRecordHours')).toHaveValue(0)
    expect(screen.getByLabelText('reader.addRecordMinutes')).toHaveValue(45)
    expect(screen.getByLabelText('reader.sessionStartPercent')).toHaveValue(12.5)
    expect(screen.getByLabelText('reader.sessionEndPercent')).toHaveValue(37.5)
    expect(screen.getByLabelText('readingData.markFinished')).toBeChecked()

    fireEvent.submit(screen.getByText('reader.manualTimerSave').closest('form')!)

    expect(state.mutate).toHaveBeenCalledTimes(1)
    const req = state.mutate.mock.calls[0][0]
    expect(req).toMatchObject({
      bookId: 'b1',
      source: 'manual',
      requestId: 'req-manual-1',
      finished: true,
      durationSeconds: 2700,
      startFraction: 0.125,
      endFraction: 0.375,
      revisionId: 'rev-1',
      wordCount: 50000,
    })

    act(() => state.mutate.mock.calls[0][1].onSuccess())
    expect(onManualSaved).toHaveBeenCalledTimes(1)
    expect(onClose).toHaveBeenCalledTimes(1)
  })
})


describe('capture time fidelity in the shared save dialog', () => {
  it('preserves measured seconds, original start precision and pauses when manual time is unchanged', () => {
    const startedAt = new Date('2026-11-07T08:00:37').getTime()
    const fragments = [{ startedAt, endedAt: startedAt + 1250 }, { startedAt: startedAt + 120000, endedAt: startedAt + 121250 }]
    const manual = { userId: 'reader', bookId: 'b1', requestId: 'precise', deviceId: 'device', timezone: 'Asia/Shanghai', date: '2026-11-07', phase: 'paused' as const, startedAt, elapsedMs: 2500, lastResumeAt: null, suspendedAt: null,
      startCfi: null, lastCfi: null, startFraction: null, lastFraction: null, startChapterIndex: null, lastChapterIndex: null, fragments, coverage: [] as [number, number][] }
    render(<AddRecordDialog bookId="b1" manualSession={manual} onClose={vi.fn()} />)
    fireEvent.submit(screen.getByRole('dialog').querySelector('form')!)
    expect(state.mutate.mock.calls[0][0]).toMatchObject({ source: 'manual', durationSeconds: 3, startedAt, endedAt: startedAt + 121250, continuous: false, fragments, deviceId: 'device' })
  })
  it('keeps an explicitly unknown start untimed rather than fabricating a noon end', () => {
    render(<AddRecordDialog bookId="b1" onClose={vi.fn()} />)
    fireEvent.click(screen.getByTitle('readingData.clearTime'))
    fireEvent.submit(screen.getByText('library.save').closest('form')!)
    expect(state.mutate.mock.calls[0][0]).toMatchObject({ source: 'retroactive', startedAt: null, continuous: false })
    expect(state.mutate.mock.calls[0][0]).not.toHaveProperty('endedAt')
    expect(state.mutate.mock.calls[0][0]).not.toHaveProperty('fragments')
  })
})


describe('versioned local editing precision', () => {
  it.each([0.25, 86400.5])('keeps %s measured seconds unchanged during a progress-only edit', (durationSeconds) => {
    const startedAt = new Date('2026-11-07T08:00:37').getTime()
    const editingSession: ReadingLedgerSession = { id: 'logical', roundId: 'round', source: 'manual', date: '2026-11-07', durationSeconds, startedAt, endedAt: startedAt + durationSeconds * 1000,
      startFraction: 0.1, endFraction: 0.2, progressScale: 1, revisionId: 'revision', wordCount: null, coverage: [[0.1, 0.2]], fragments: [{ startedAt, endedAt: startedAt + durationSeconds * 1000 }], timezone: 'Asia/Shanghai', clientMembers: [{ id: 'actual-member', version: 2 }] }
    render(<AddRecordDialog bookId="b1" editingSession={editingSession} onClose={vi.fn()} />)
    fireEvent.change(screen.getByLabelText('reader.sessionEndPercent'), { target: { value: '30' } })
    const form = screen.getByText('library.save').closest('form')!
    expect(form.checkValidity()).toBe(true)
    expect(screen.getByText('library.save')).not.toBeDisabled()
    fireEvent.submit(form)
    expect(state.update.mock.calls[0][0]).toEqual({ id: 'logical', body: { endFraction: 0.3 }, clientMembers: [{ id: 'actual-member', version: 2 }] })
  })
})

describe('chapter range entry', () => {
  const sampleChapters = [
    { id: 'c0', title: '第一卷', level: 1, startOffset: 0, endOffset: 0, wordCount: 0 },
    { id: 'c1', title: '第一章', level: 2, startOffset: 0, endOffset: 250, wordCount: 250 },
    { id: 'c2', title: '第二章', level: 2, startOffset: 250, endOffset: 500, wordCount: 250 },
    { id: 'c3', title: '第三章', level: 2, startOffset: 500, endOffset: 1000, wordCount: 500 },
  ]

  it('hides chapter mode when no chapter progress mapping is available', () => {
    render(<AddRecordDialog bookId="b1" variant="default" onClose={vi.fn()} />)
    expect(screen.queryByRole('button', { name: 'readingData.progressModeChapter' })).not.toBeInTheDocument()
  })

  it('supports single-chapter selection in one click and multi-chapter range selection', () => {
    state.chapters = sampleChapters
    render(<AddRecordDialog bookId="b1" variant="default" onClose={vi.fn()} />)

    fireEvent.click(screen.getByRole('button', { name: 'readingData.progressModeChapter' }))
    fireEvent.click(screen.getByLabelText('readingData.startChapter'))
    fireEvent.click(screen.getByTitle('第二章'))

    // Picking start auto-fills end to the same chapter for single-chapter logging
    expect(screen.getByLabelText('readingData.startChapter')).toHaveTextContent('第二章')
    expect(screen.getByLabelText('readingData.endChapter')).toHaveTextContent('第二章')

    fireEvent.submit(screen.getByText('library.save').closest('form')!)
    expect(state.mutate.mock.calls[0][0]).toMatchObject({
      startFraction: 0.25,
      endFraction: 0.5,
      startChapterIndex: 2,
      endChapterIndex: 2,
    })

    // End chapter picker disables chapters earlier than start and updates the range
    fireEvent.click(screen.getByLabelText('readingData.endChapter'))
    expect(screen.getByTitle('第一章')).toBeDisabled()
    fireEvent.click(screen.getByTitle('第三章'))

    fireEvent.submit(screen.getByText('library.save').closest('form')!)
    expect(state.mutate.mock.calls[1][0]).toMatchObject({
      startFraction: 0.25,
      endFraction: 1,
      startChapterIndex: 2,
      endChapterIndex: 3,
    })
  })

  it('preserves converted percents when switching to percent mode and clears chapter indices after manual edits', () => {
    state.chapters = sampleChapters
    render(<AddRecordDialog bookId="b1" variant="default" onClose={vi.fn()} />)

    fireEvent.click(screen.getByRole('button', { name: 'readingData.progressModeChapter' }))
    fireEvent.click(screen.getByLabelText('readingData.startChapter'))
    fireEvent.click(screen.getByTitle('第一章'))
    fireEvent.click(screen.getByLabelText('readingData.endChapter'))
    fireEvent.click(screen.getByTitle('第三章'))

    fireEvent.click(screen.getByRole('button', { name: 'readingData.progressModePercent' }))
    expect(screen.getByLabelText('reader.sessionStartPercent')).toHaveValue(0)
    expect(screen.getByLabelText('reader.sessionEndPercent')).toHaveValue(100)

    fireEvent.change(screen.getByLabelText('reader.sessionEndPercent'), { target: { value: '80' } })
    fireEvent.submit(screen.getByText('library.save').closest('form')!)
    expect(state.mutate.mock.calls[0][0]).toMatchObject({ startFraction: 0, endFraction: 0.8 })
    expect(state.mutate.mock.calls[0][0]).not.toHaveProperty('startChapterIndex')
    expect(state.mutate.mock.calls[0][0]).not.toHaveProperty('endChapterIndex')
  })
})

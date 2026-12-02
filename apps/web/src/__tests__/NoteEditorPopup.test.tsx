import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, fireEvent } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'

vi.mock('@/hooks/useTranslation', () => ({ useTranslation: () => (key: string) => key }))

import type { ContentFile } from '@bookdock/shared'

import { useUiStore } from '@/stores/ui.store'
import { NoteEditorPopup } from '../features/reader/components/NoteEditorPopup'

const RECT = { left: 100, top: 300, width: 200, height: 40 }

function renderPopup(props?: Partial<Parameters<typeof NoteEditorPopup>[0]>) {
  const onSave = vi.fn()
  const onClose = vi.fn()
  const utils = render(
    <QueryClientProvider client={new QueryClient()}>
      <NoteEditorPopup rect={RECT} initialNote="" saving={false} onSave={onSave} onClose={onClose} {...props} />
    </QueryClientProvider>,
  )
  return { onSave, onClose, ...utils }
}

describe('NoteEditorPopup', () => {
  beforeEach(() => {
    useUiStore.setState({ readingMode: 'page' })
  })

  it('prefills the draft and submits the trimmed note on publish', () => {
    const { onSave } = renderPopup({ initialNote: 'old note' })
    const textarea = screen.getByPlaceholderText('annotation.notePlaceholder')
    expect(textarea).toHaveValue('old note')
    fireEvent.change(textarea, { target: { value: '  新的想法  ' } })
    fireEvent.click(screen.getByRole('button', { name: 'annotation.publish' }))
    expect(onSave).toHaveBeenCalledWith('新的想法')
  })

  it('keeps the note body visible when editing an idea with images', () => {
    const image: ContentFile = {
      id: 'cfile_abcdefghijklmnopqrstu',
      kind: 'image',
      name: 'idea.png',
      mimeType: 'image/png',
      size: 100,
      url: '/api/v1/content-files/cfile_abcdefghijklmnopqrstu',
    }
    renderPopup({ bookVersionId: 'v1', initialNote: '已有正文', initialImages: [image] })
    const textarea = screen.getByPlaceholderText('annotation.notePlaceholder')
    expect(textarea).toHaveValue('已有正文')
    expect(textarea).toHaveStyle({ height: '88px' })
    expect(screen.getByRole('img', { name: 'idea.png' })).toBeInTheDocument()
  })

  it('closes on Escape and outside mousedown, but not on inside clicks', () => {
    const { onClose } = renderPopup()
    fireEvent.keyDown(document.body, { key: 'Escape' })
    expect(onClose).toHaveBeenCalledTimes(1)
    fireEvent.mouseDown(screen.getByPlaceholderText('annotation.notePlaceholder'))
    expect(onClose).toHaveBeenCalledTimes(1)
    fireEvent.mouseDown(document.body)
    expect(onClose).toHaveBeenCalledTimes(2)
  })

  it('disables the publish button while saving', () => {
    renderPopup({ saving: true })
    expect(screen.getByRole('button', { name: 'annotation.publish' })).toBeDisabled()
  })

  it('disables the publish button while the draft is blank', () => {
    renderPopup()
    const publish = screen.getByRole('button', { name: 'annotation.publish' })
    expect(publish).toBeDisabled()
    const textarea = screen.getByPlaceholderText('annotation.notePlaceholder')
    fireEvent.change(textarea, { target: { value: '   ' } })
    expect(publish).toBeDisabled()
    fireEvent.change(textarea, { target: { value: '想法' } })
    expect(publish).toBeEnabled()
  })

  it('ignores Ctrl+Enter when the draft is blank', () => {
    const { onSave } = renderPopup()
    const textarea = screen.getByPlaceholderText('annotation.notePlaceholder')
    fireEvent.change(textarea, { target: { value: '  ' } })
    fireEvent.keyDown(textarea, { key: 'Enter', ctrlKey: true })
    expect(onSave).not.toHaveBeenCalled()
  })
  it('shows scope only for B and submits the selected scope without clearing a failed draft', () => {
    const onSaveVisibility = vi.fn()
    renderPopup({ initialNote: 'retained draft', initialVisibility: 'shared', visibilityEligible: true, sourceReadable: true, onSaveVisibility })
    const scope = screen.getByRole('combobox')
    expect(scope).toHaveValue('shared')
    fireEvent.change(scope, { target: { value: 'private' } })
    fireEvent.click(screen.getByRole('button', { name: 'annotation.publish' }))
    expect(onSaveVisibility).toHaveBeenCalledWith('retained draft', 'private')
    expect(screen.getByPlaceholderText('annotation.notePlaceholder')).toHaveValue('retained draft')
  })

  it('does not silently downgrade public scope when its source becomes unavailable', () => {
    const onSaveVisibility = vi.fn()
    renderPopup({ initialNote: 'draft', initialVisibility: 'shared', visibilityEligible: true, sourceReadable: false, onSaveVisibility })
    expect(screen.getByRole('combobox')).toHaveValue('shared')
    fireEvent.click(screen.getByRole('button', { name: 'annotation.publish' }))
    expect(onSaveVisibility).toHaveBeenCalledWith('draft', 'shared')
  })

  it('hides scope outside B and prevents dismissal while publication is pending', () => {
    const { onClose } = renderPopup({ initialNote: 'pending draft', saving: true })
    expect(screen.queryByRole('combobox')).toBeNull()
    fireEvent.keyDown(document.body, { key: 'Escape' })
    fireEvent.mouseDown(document.body)
    expect(onClose).not.toHaveBeenCalled()
  })

})

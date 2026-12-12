import { fireEvent, render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import i18n from '@/i18n/i18n'
import { createEpubEditorDraft, editEpubDocument, editEpubTocEntry, jumpEpubEditorDraftHistory } from '../lib/epub-editor-draft'
import EpubEditorDiffModal from './EpubEditorDiffModal'

describe('EpubEditorDiffModal', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('zh-CN')
  })

  it('shows file/toc tabs with prose/source switch and inline title diff, then saves from the modal', () => {
    let draft = createEpubEditorDraft({
      documents: [{ href: 'Text/one.xhtml', content: '<html><head><title>Private</title></head><body><p>Old passage</p></body></html>' }],
      tocEntries: [{ href: 'Text/one.xhtml', title: 'Old title', level: 1 }],
      spineOrder: ['Text/one.xhtml'],
    })
    draft = editEpubDocument(draft, 'Text/one.xhtml', '<html><head><title>Private</title></head><body><p>New passage</p></body></html>')
    draft = editEpubTocEntry(draft, 0, { title: 'New title' })
    const onSave = vi.fn()

    render(<EpubEditorDiffModal draft={draft} saving={false} onClose={vi.fn()} onSave={onSave} />)

    expect(screen.getByLabelText('2 项变更')).toHaveTextContent('2')
    // Default TOC tab combines the TOC title diff and linked document prose diff in one view
    expect(screen.getAllByText('Old').some((el) => el.closest('del'))).toBe(true)
    expect(screen.getAllByText('New').some((el) => el.closest('ins'))).toBe(true)
    expect(screen.queryByText('Private')).not.toBeInTheDocument()

    // Switch to Files tab -> shows real filename (one.xhtml) and allows switching to XHTML source diff
    fireEvent.click(screen.getByRole('tab', { name: /文件/ }))
    expect(screen.getByRole('button', { name: /one\.xhtml/ })).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: '源码' }))
    expect(screen.getAllByText(/<p>/).length).toBeGreaterThanOrEqual(2)

    fireEvent.click(screen.getByRole('button', { name: '保存' }))
    expect(onSave).toHaveBeenCalledOnce()
  })

  it('shows the changed link target when the visible text is unchanged', () => {
    const draft = createEpubEditorDraft({
      documents: [{ href: 'Text/one.xhtml', content: '<html><body><a href="old.xhtml">链接</a></body></html>' }],
      tocEntries: [],
      spineOrder: ['Text/one.xhtml'],
    })
    draft.documents[0]!.content = draft.documents[0]!.content.replace('old.xhtml', 'new.xhtml')

    render(<EpubEditorDiffModal draft={draft} saving={false} onClose={vi.fn()} onSave={vi.fn()} />)

    expect(screen.getByText('old').closest('del')).toBeInTheDocument()
    expect(screen.getByText('new').closest('ins')).toBeInTheDocument()
  })

  it('supports stepping through history, viewing step-only changes, and applying a historical state', () => {
    let draft = createEpubEditorDraft({
      documents: [{ href: 'Text/one.xhtml', content: '<html><body><p>V0</p></body></html>' }],
      tocEntries: [{ href: 'Text/one.xhtml', title: 'Ch1', level: 1 }],
      spineOrder: ['Text/one.xhtml'],
    })
    draft = editEpubDocument(draft, 'Text/one.xhtml', '<html><body><p>V1</p></body></html>')
    draft = editEpubTocEntry(draft, 0, { title: 'Ch1 Revised' })
    const onApplyHistoryIndex = vi.fn()

    render(
      <EpubEditorDiffModal
        draft={draft}
        saving={false}
        onClose={vi.fn()}
        onSave={vi.fn()}
        onApplyHistoryIndex={onApplyHistoryIndex}
      />,
    )

    // Step 2/2 (current) -> step-only mode should show only the TOC title change (1 change)
    fireEvent.click(screen.getByRole('button', { name: /仅看本步/ }))
    expect(screen.getByLabelText('1 项变更')).toHaveTextContent('1')

    // Step back to 1/2 (history preview)
    fireEvent.click(screen.getByRole('button', { name: '上一步' }))
    expect(screen.getByText('1/2')).toBeInTheDocument()
    const applyBtn = screen.getByRole('button', { name: '应用此状态到草稿' })
    fireEvent.click(applyBtn)
    expect(onApplyHistoryIndex).toHaveBeenCalledWith(1)

    // Verify lossless pointer jump preserves redo stack
    const jumped = jumpEpubEditorDraftHistory(draft, 1)
    expect(jumped.tocEntries[0]!.title).toBe('Ch1')
    expect(jumped.undoStack).toHaveLength(1)
    expect(jumped.redoStack).toHaveLength(1)
  })

  it('triggers discard from the diff modal footer when changes exist', () => {
    const draft = createEpubEditorDraft({
      documents: [{ href: 'Text/one.xhtml', content: '<html><body><p>Old</p></body></html>' }],
      tocEntries: [],
      spineOrder: ['Text/one.xhtml'],
    })
    draft.documents[0]!.content = '<html><body><p>New</p></body></html>'
    const onDiscard = vi.fn()

    render(<EpubEditorDiffModal draft={draft} saving={false} onClose={vi.fn()} onSave={vi.fn()} onDiscard={onDiscard} />)

    fireEvent.click(screen.getByRole('button', { name: '放弃草稿' }))
    expect(onDiscard).toHaveBeenCalledOnce()
  })
})

import { fireEvent, render, screen } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import i18n from '@/i18n/i18n'
import {
  adjustEditorUnitLevel,
  createEditorDraft,
  editEditorUnit,
  jumpEditorDraftHistory,
  moveEditorUnitsBy,
} from '../lib/editor-draft'
import { ContentEditorDiffModal } from './ContentEditorDiffModal'

describe('ContentEditorDiffModal', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('zh-CN')
  })

  it('displays inline title diff, level badge, and chapter order summary', () => {
    let draft = createEditorDraft([
      { id: 'c1', title: '第一章 初遇', content: '内容一', level: 0 },
      { id: 'c2', title: '第二章 启程', content: '内容二', level: 0 },
    ])
    draft = editEditorUnit(draft, 'c1', { title: '第一章 重逢' })
    draft = adjustEditorUnitLevel(draft, 'c2', 1)
    draft = moveEditorUnitsBy(draft, ['c2'], 'up')

    render(
      <ContentEditorDiffModal
        open
        draft={draft}
        resolveRuleLabel={(selection, fallback) => selection.label ?? fallback}
        onClose={vi.fn()}
        onSave={vi.fn()}
      />,
    )

    // Inline diff for title on first chapter
    expect(screen.getByText('初遇').closest('del')).toBeInTheDocument()
    expect(screen.getByText('重逢').closest('ins')).toBeInTheDocument()

    // Structure group shows order summary
    fireEvent.click(screen.getByRole('button', { name: /章节顺序调整/ }))
    expect(screen.getByText('2 项位置变化')).toBeInTheDocument()
  })

  it('supports history preview, step-only diff, and lossless jump back to an earlier step', () => {
    let draft = createEditorDraft([
      { id: 'c1', title: '第一章', content: '原文一', level: 0 },
      { id: 'c2', title: '第二章', content: '原文二', level: 0 },
    ])
    draft = editEditorUnit(draft, 'c1', { content: '第一次修改' })
    draft = editEditorUnit(draft, 'c2', { content: '第二章新内容' })
    const onApplyHistoryIndex = vi.fn()

    render(
      <ContentEditorDiffModal
        open
        draft={draft}
        resolveRuleLabel={(selection, fallback) => selection.label ?? fallback}
        onClose={vi.fn()}
        onSave={vi.fn()}
        onApplyHistoryIndex={onApplyHistoryIndex}
      />,
    )

    // Step-only diff on step 2/2 should only show c2 (not c1 from step 1)
    fireEvent.click(screen.getByRole('button', { name: /仅看本步/ }))
    expect(screen.getByLabelText('1 项变更')).toHaveTextContent('1')
    expect(screen.queryByRole('button', { name: /第一章/ })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: /第二章/ })).toBeInTheDocument()

    // Step back from 2/2 to 1/2
    fireEvent.click(screen.getByRole('button', { name: '上一步' }))
    expect(screen.getByText('1/2')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: '应用此状态到草稿' }))
    expect(onApplyHistoryIndex).toHaveBeenCalledWith(1)

    const jumped = jumpEditorDraftHistory(draft, 1)
    expect(jumped.units[0]!.content).toBe('第一次修改')
    expect(jumped.units[1]!.content).toBe('原文二')
    expect(jumped.undoStack).toHaveLength(1)
    expect(jumped.redoStack).toHaveLength(1)
  })
})

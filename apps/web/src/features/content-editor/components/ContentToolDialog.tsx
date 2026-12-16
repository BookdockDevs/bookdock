import type { EditorTxtRechapterStep, EditorTxtSparseSaveReq, TocRulePattern, TocRuleRes } from '@bookdock/shared'
import type { EditorTocRuleSelection, EditorUnit } from '../lib/editor-draft'
import ContentAppendModal from './ContentAppendModal'
import ContentRechapterModal from './ContentRechapterModal'

interface ContentToolDialogProps {
  mode: 'add' | 'rechapter'
  bookId: string
  initialText: string
  remoteDraft?: EditorTxtSparseSaveReq
  rulesReadOnly?: boolean
  rules: TocRuleRes[]
  customPatterns?: TocRulePattern[]
  existingUnits: readonly EditorUnit[]
  initialRuleId?: string | null
  unitCount: number
  defaultInsertIndex: number
  onApply: (units: EditorUnit[], insertIndex: number, selection: EditorTocRuleSelection, step?: EditorTxtRechapterStep) => void
  onClose: () => void
}

export default function ContentToolDialog({
  mode,
  bookId,
  initialText,
  remoteDraft,
  rulesReadOnly,
  rules,
  customPatterns,
  existingUnits,
  initialRuleId,
  unitCount,
  defaultInsertIndex,
  onApply,
  onClose,
}: ContentToolDialogProps) {
  if (mode === 'add') {
    return (
      <ContentAppendModal
        bookId={bookId}
        initialText={initialText}
        existingUnits={existingUnits}
        rules={rules}
        customPatterns={customPatterns}
        initialRuleId={initialRuleId}
        unitCount={unitCount}
        defaultInsertIndex={defaultInsertIndex}
        onApply={onApply}
        onClose={onClose}
      />
    )
  }

  return (
    <ContentRechapterModal
      rulesReadOnly={rulesReadOnly}
      initialText={initialText}
      remoteDraft={remoteDraft ? { bookId, draft: remoteDraft } : undefined}
      rules={rules}
      customPatterns={customPatterns}
      initialRuleId={initialRuleId}
      unitCount={unitCount}
      onApply={onApply}
      onClose={onClose}
    />
  )
}

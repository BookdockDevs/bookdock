import { useLocalReader } from '@/features/reading-data/reader-source-context'
import { useCallback, useEffect, useMemo, useState, useSyncExternalStore } from 'react'

import type { TextReplacementRes } from '@bookdock/shared'

import { useBookReplacements, useDeleteReplacement } from '@/api/hooks/useReplacements'
import { useTranslation } from '@/hooks/useTranslation'
import { notify } from '@/lib/notifications'
import { getSessionEpoch, onSessionScopeChange } from '@/lib/session-scope'

import ReplacementForm from '../../settings/components/ReplacementForm'
import BookReplacementsSection from '../../library/components/BookReplacementsSection'
import Modal from '@/components/ui/Modal'
import ConfirmDialog from '@/components/ui/ConfirmDialog'
import { useReaderApi } from '../hooks/useReaderApi'
import type { ReplacementCountInputRule } from '../lib/text-replacements'
import { useReaderState } from '../state/reader-state'

interface BookReplacementsDialogProps {
  bookId: string
  onClose: () => void
}

type FormState = { mode: 'create' } | { mode: 'edit'; rule: TextReplacementRes } | null

// Match counts are expensive to (re)compute for big books. Keyed by
// namespace|book + content revision + rule signature, so reopening the dialog
// or toggling a rule never rescans (a rule edit changes the signature), and a
// revision change cannot show counts computed against old content.
const countCache = new Map<string, Record<string, number>>()
onSessionScopeChange(() => countCache.clear())

export default function BookReplacementsDialog({ bookId, onClose }: BookReplacementsDialogProps) {
  const local = useLocalReader()
  const _ = useTranslation()
  const { renderer } = useReaderApi()
  const { data } = useBookReplacements(bookId, local?.ref)
  const deleteReplacement = useDeleteReplacement()
  const invalidIds = useReaderState((s) => s.invalidReplacementIds)
  const tocItems = useReaderState((s) => s.tocItems)
  const pointPatches = useMemo(
    () => (data?.data ?? []).filter((r) => r.matchType === 'point'),
    [data],
  )
  // Per-rule match counts ("N 处"): computed by the renderer over the whole
  // book, re-run only when the matching fields change (a toggle refetch keeps
  // the same signature and must not spin the counts again).
  const patternRules = useMemo(
    () => (data?.data ?? []).filter((r) => r.matchType === 'pattern' && r.id),
    [data],
  )
  const countSignature = useMemo(
    () => JSON.stringify(patternRules.filter((rule) => rule.pattern)
      .map(({ id, matchType, pattern, isRegex, applyTo }) => ({ id, matchType, pattern, isRegex, applyTo }))
      .sort((a, b) => a.id.localeCompare(b.id))),
    [patternRules],
  )
  const epoch = useSyncExternalStore(onSessionScopeChange, getSessionEpoch)
  const revision = renderer?.serverRevisionId?.() ?? null
  const cacheKey = JSON.stringify([epoch, local?.namespace, bookId, revision, countSignature])
  const [countResult, setCountResult] = useState<{ key: string; counts: Record<string, number> }>()
  const counts = countResult?.key === cacheKey ? countResult.counts : undefined
  useEffect(() => {
    if (!renderer || countSignature === '[]') return
    const cached = countCache.get(cacheKey)
    if (cached) {
      setCountResult({ key: cacheKey, counts: cached })
      return
    }
    const controller = new AbortController()
    // Start after Strict Mode's synchronous setup/cleanup replay.
    void Promise.resolve().then(async () => {
      if (controller.signal.aborted) return
      const rules: ReplacementCountInputRule[] = JSON.parse(countSignature)
      const result = await renderer.countReplacementMatches(rules, controller.signal)
      if (controller.signal.aborted || epoch !== getSessionEpoch() || result.status !== 'complete' || result.revisionId !== revision) return
      countCache.set(cacheKey, result.counts)
      setCountResult({ key: cacheKey, counts: result.counts })
    }).catch(() => {})
    return () => controller.abort()
  }, [cacheKey, countSignature, epoch, renderer, revision])

  // "N 处" only matters for rules that are actually effective in this book:
  // a global rule switched off here (or a disabled rule) shows no count —
  // the counting itself stays signature-cached so toggles never re-walk.
  const effectiveCounts = useMemo(() => {
    const out: Record<string, number> = {}
    for (const r of patternRules) {
      if ((r.effectiveEnabled ?? r.enabled) && counts?.[r.id] !== undefined) out[r.id] = counts[r.id]
    }
    return out
  }, [patternRules, counts])

  // Point patches read in TOC order (chapter context), ties by creation time
  const chapterIndex = useMemo(() => {
    const map = new Map<string, number>()
    tocItems.forEach((t, i) => { if (!map.has(t.href)) map.set(t.href, i) })
    return map
  }, [tocItems])
  const chapterOf = useCallback(
    (href: string | null) => (href ? tocItems.find((t) => t.href === href)?.label ?? null : null),
    [tocItems],
  )
  const sortedPoints = useMemo(() => [...pointPatches].sort((a, b) =>
    ((chapterIndex.get(a.spineHref ?? '') ?? Number.MAX_SAFE_INTEGER)
      - (chapterIndex.get(b.spineHref ?? '') ?? Number.MAX_SAFE_INTEGER))
    || a.createdAt - b.createdAt,
  ), [pointPatches, chapterIndex])

  const [form, setForm] = useState<FormState>(null)
  // Mirrors ReplacementForm's save state so the modal's back/close entry is
  // held while a submission is in flight.
  const [formSaving, setFormSaving] = useState(false)
  const [pendingDelete, setPendingDelete] = useState<TextReplacementRes | null>(null)

  // ConfirmDialog awaits this, so failures surface inline there; the dialog
  // closes only after the rule is actually gone.
  async function confirmDelete() {
    if (!pendingDelete) return
    const target = pendingDelete
    await deleteReplacement.mutateAsync(target.clientVersion === undefined ? target.id : { id: target.id, expectedVersion: target.clientVersion })
    if (form?.mode === 'edit' && form.rule.id === target.id) setForm(null)
    notify.success({ key: 'toast.rulesDeleted', params: { count: 1 } })
    setPendingDelete(null)
  }

  function onDelete(rule: TextReplacementRes) {
    setPendingDelete(rule)
  }

  const handleJump = useCallback(
    (spineHref: string, textOffset?: number | null, replacement?: string | null) => {
      const target = textOffset == null
        ? spineHref
        : `replacement-hit:${encodeURIComponent(spineHref)}:${textOffset}:${encodeURIComponent(replacement ?? '')}`
      void renderer?.display(target)
      onClose()
    },
    [renderer, onClose],
  )

  const effectiveCount = useMemo(() => {
    const effectivePoints = sortedPoints.filter(
      (p) => (p.effectiveEnabled ?? p.enabled) && !invalidIds?.includes(p.id),
    ).length
    const effectivePatterns = patternRules.filter(
      (r) => (r.effectiveEnabled ?? r.enabled),
    ).length
    return effectivePoints + effectivePatterns
  }, [sortedPoints, patternRules, invalidIds])

  return (
    // data-settings-toggle: this dialog is portaled to body, so it lives
    // OUTSIDE the SettingsPopover DOM — without the ignore flag the popover's
    // capture-phase document click handler would treat every interaction
    // inside the dialog as a click outside and close itself (unmounting the
    // dialog along with it). Same mechanism as the preset context menu.
    <>
      <Modal
        variant="reader"
        title={
          form ? (
            _(form.mode === 'create' ? 'settings.replacementsNew' : 'settings.replacementsEdit')
          ) : (
            <div className="flex items-center gap-1.5 min-w-0">
              <span>{_('reader.replacements')}</span>
              {effectiveCount > 0 && (
                <span className="inline-flex items-center rounded-full bg-stone-500/10 px-1.5 py-0.5 text-[11px] font-medium tabular-nums text-stone-500 dark:text-stone-400">
                  {effectiveCount}
                </span>
              )}
            </div>
          )
        }
        // The X always closes; in form mode that means "back to the list" —
        // held while the embedded form is saving.
        onClose={() => {
          if (formSaving) return
          if (form) setForm(null)
          else onClose()
        }}
        containerProps={{ 'data-settings-toggle': '' }}
        actions={!form && (
          <button
            type="button"
            onClick={() => setForm({ mode: 'create' })}
            aria-label={_('settings.replacementsNew')}
            title={_('settings.replacementsNew')}
            className="flex h-7 w-7 items-center justify-center rounded-lg text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/10 hover:text-current"
          >
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <path d="M12 5v14M5 12h14" />
            </svg>
          </button>
        )}
      >
        {form ? (
          <ReplacementForm
            bookId={bookId}
            initial={form.mode === 'edit' ? form.rule : null}
            onSavingChange={setFormSaving}
            onDone={() => { setFormSaving(false); setForm(null) }}
          />
        ) : (
          <BookReplacementsSection
            bookId={bookId}
            bookRef={local?.ref}
            counts={effectiveCounts}
            points={sortedPoints}
            chapterOf={chapterOf}
            invalidIds={invalidIds}
            onJump={handleJump}
            onEdit={(rule) => setForm({ mode: 'edit', rule })}
            onDelete={onDelete}
          />
        )}
      </Modal>
      {pendingDelete && (
        <ConfirmDialog
          title={_('settings.confirmDeleteTitle')}
          message={_('settings.replacementsDeleteConfirm', { name: pendingDelete.name?.trim() || pendingDelete.pattern || _('library.unknown') })}
          confirmLabel={_('settings.confirmDeleteAction')}
          errorFallback="reader.replacementDeleteFailed"
          onConfirm={confirmDelete}
          onClose={() => setPendingDelete(null)}
        />
      )}
    </>
  )
}

import { useEffect, useMemo, useRef, useState } from 'react'

import {
  dictionaryRuleFileSchema,
  dictionaryRuleSchema,
  type DictionaryItem,
  type DictionaryRule,
  type DictionaryRuleDetail,
  type DictionaryRulePreview,
  type DictionaryScope,
} from '@bookdock/shared'

import { ApiError } from '@/api/client'
import { Button } from '@/components/ui/Button'
import CodeEditor, { type CodeIssue } from '@/components/ui/CodeEditor'
import Modal from '@/components/ui/Modal'
import SegmentedControl from '@/components/ui/SegmentedControl'
import DictionaryDefinition from '@/features/reader/components/DictionaryDefinition'
import { useTranslation } from '@/hooks/useTranslation'
import { getUserErrorMessage } from '@/lib/error-message'
import { formatBytes } from '@/lib/utils'

export interface DictionaryEditorSavePayload {
  name: string
  scope?: DictionaryScope
  rule?: DictionaryRule
  revision?: string
  throughServer?: boolean
}

interface DictionaryEditorProps {
  /** Null opens the editor in create-rule mode. */
  item: DictionaryItem | null
  detail?: DictionaryRuleDetail
  accountId: string | null
  initialThroughServer?: boolean
  canUseServerPreview: boolean
  canEditScope: boolean
  saving: boolean
  onClose: () => void
  onSave: (payload: DictionaryEditorSavePayload) => void | Promise<void>
  onPreview: (rule: DictionaryRule, word: string, throughServer: boolean, signal: AbortSignal) => Promise<DictionaryRulePreview>
}

const DEFAULT_ONLINE_RULE_TEMPLATE = JSON.stringify(
  {
    kind: 'online',
    request: {
      method: 'GET',
      url: 'https://example.com/define/{{word}}',
    },
    extract: {
      mode: 'css',
      sections: [
        {
          selector: '.definition',
        },
      ],
    },
  },
  null,
  2,
)

function FileTextIcon() {
  return (
    <svg className="h-4 w-4 shrink-0 text-stone-400 dark:text-stone-500" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M6 3h8l4 4v14H6z" />
      <path d="M14 3v5h5M9 13h6M9 17h6" />
    </svg>
  )
}

function inputClassName() {
  return 'h-9 w-full rounded-lg border border-stone-200 bg-white px-2.5 text-sm text-stone-700 outline-none transition-colors placeholder:text-stone-400 focus:border-stone-400 dark:border-stone-700 dark:bg-stone-900 dark:text-stone-200 dark:placeholder:text-stone-500 dark:focus:border-stone-500'
}

function lineFromJsonSyntaxError(text: string, error: unknown): number {
  const msg = error instanceof Error ? error.message : ''
  const lineMatch = /line\s+(\d+)/i.exec(msg)
  if (lineMatch) return Number(lineMatch[1])
  const posMatch = /position\s+(\d+)/i.exec(msg)
  if (posMatch) {
    const pos = Math.min(Number(posMatch[1]), text.length)
    return text.slice(0, pos).split('\n').length
  }
  return 1
}

function lineForSchemaPath(text: string, path: readonly PropertyKey[]): number {
  const lines = text.split('\n')
  for (let i = path.length - 1; i >= 0; i -= 1) {
    const segment = path[i]
    if (typeof segment !== 'string') continue
    const token = `"${segment}"`
    const idx = lines.findIndex((line) => line.includes(token))
    if (idx >= 0) return idx + 1
  }
  return 1
}

function validateOnlineRuleJson(text: string, invalidFileMessage: string, invalidRuleMessage: string): CodeIssue[] {
  if (!text.trim()) return [{ line: 1, message: invalidRuleMessage }]
  let raw: unknown
  try {
    raw = JSON.parse(text)
  } catch (error) {
    return [{
      line: lineFromJsonSyntaxError(text, error),
      message: error instanceof Error ? error.message : invalidFileMessage,
    }]
  }

  const isEnvelope = Boolean(raw && typeof raw === 'object' && 'rule' in raw)
  if (isEnvelope) {
    const parsed = dictionaryRuleFileSchema.safeParse(raw)
    if (parsed.success) {
      if (parsed.data.rule.kind !== 'online') {
        return [{ line: lineForSchemaPath(text, ['kind']), message: invalidRuleMessage }]
      }
      return []
    }
    return parsed.error.issues.map((issue) => ({
      line: lineForSchemaPath(text, issue.path),
      message: issue.path.length ? `${issue.path.join('.')}: ${issue.message}` : issue.message,
    }))
  }

  const parsed = dictionaryRuleSchema.safeParse(raw)
  if (parsed.success) {
    if (parsed.data.kind !== 'online') {
      return [{ line: lineForSchemaPath(text, ['kind']), message: invalidRuleMessage }]
    }
    return []
  }
  return parsed.error.issues.map((issue) => ({
    line: lineForSchemaPath(text, issue.path),
    message: issue.path.length ? `${issue.path.join('.')}: ${issue.message}` : issue.message,
  }))
}

export default function DictionaryEditor({
  item,
  detail,
  accountId,
  initialThroughServer = false,
  canUseServerPreview,
  canEditScope,
  saving,
  onClose,
  onSave,
  onPreview,
}: DictionaryEditorProps) {
  const _ = useTranslation()
  const isCreate = item === null
  const isRuleEditable = isCreate || Boolean(item.mine && detail)
  const initialRule = detail?.rule
  const initialKind: 'online' | 'external' = initialRule?.kind ?? 'online'

  const [name, setName] = useState(item?.name ?? '')
  const [scope, setScope] = useState<DictionaryScope>(item?.scope ?? 'user')
  const [kind, setKind] = useState<'online' | 'external'>(initialKind)
  const [externalUrl, setExternalUrl] = useState(initialRule?.kind === 'external' ? initialRule.url : '')
  const [jsonText, setJsonText] = useState(() =>
    initialRule?.kind === 'online' ? JSON.stringify(initialRule, null, 2) : DEFAULT_ONLINE_RULE_TEMPLATE,
  )
  const [validationError, setValidationError] = useState<string | null>(null)

  const [testWord, setTestWord] = useState('')
  const [throughServer, setThroughServer] = useState(initialThroughServer)
  const [previewPending, setPreviewPending] = useState(false)
  const [previewResult, setPreviewResult] = useState<DictionaryRulePreview | null>(null)
  const [previewError, setPreviewError] = useState<string | null>(null)
  const previewAbort = useRef<AbortController | null>(null)

  useEffect(() => () => { previewAbort.current?.abort() }, [])

  const jsonIssues = useMemo(() => {
    if (!isRuleEditable || kind !== 'online') return []
    return validateOnlineRuleJson(jsonText, _('dictionary.invalidRuleFile'), _('dictionary.invalidRule'))
  }, [isRuleEditable, kind, jsonText, _])

  function resolveValidatedRule(): { name: string; rule: DictionaryRule } | null {
    if (kind === 'external') {
      const parsed = dictionaryRuleSchema.safeParse({ kind: 'external', url: externalUrl.trim() })
      if (!parsed.success) {
        setValidationError(parsed.error.issues[0]?.message || _('dictionary.invalidRule'))
        return null
      }
      setValidationError(null)
      return { name: name.trim(), rule: parsed.data }
    }

    let raw: unknown
    try {
      raw = JSON.parse(jsonText)
    } catch {
      setValidationError(_('dictionary.invalidRuleFile'))
      return null
    }

    const asFile = dictionaryRuleFileSchema.safeParse(raw)
    if (asFile.success) {
      if (asFile.data.rule.kind !== 'online') {
        setValidationError(_('dictionary.invalidRule'))
        return null
      }
      if (!name.trim()) setName(asFile.data.name)
      setValidationError(null)
      return { name: name.trim() || asFile.data.name, rule: asFile.data.rule }
    }

    const asRule = dictionaryRuleSchema.safeParse(raw)
    if (asRule.success) {
      if (asRule.data.kind !== 'online') {
        setValidationError(_('dictionary.invalidRule'))
        return null
      }
      setValidationError(null)
      return { name: name.trim(), rule: asRule.data }
    }

    setValidationError(asRule.error.issues[0]?.message || _('dictionary.invalidRule'))
    return null
  }

  const ruleChanged = useMemo(() => {
    if (!isRuleEditable || isCreate || !detail) return false
    if (kind === 'external') {
      return JSON.stringify({ kind: 'external', url: externalUrl.trim() }) !== JSON.stringify(detail.rule)
    }
    try {
      const raw = JSON.parse(jsonText)
      const candidate = raw && typeof raw === 'object' && 'rule' in raw ? (raw as { rule: unknown }).rule : raw
      return JSON.stringify(candidate) !== JSON.stringify(detail.rule)
    } catch {
      return true
    }
  }, [isRuleEditable, isCreate, detail, kind, externalUrl, jsonText])

  async function handlePreview() {
    const word = testWord.trim()
    if (!word || previewPending) return
    const validated = resolveValidatedRule()
    if (!validated) return
    previewAbort.current?.abort()
    const controller = new AbortController()
    previewAbort.current = controller
    setPreviewPending(true)
    setPreviewError(null)
    setPreviewResult(null)
    try {
      const result = await onPreview(validated.rule, word, canUseServerPreview && throughServer && validated.rule.kind === 'online', controller.signal)
      if (!controller.signal.aborted) setPreviewResult(result)
    } catch (error) {
      if (controller.signal.aborted) return
      if (error instanceof ApiError && error.code === 'DICTIONARY_INVALID') {
        setPreviewError(_('dictionary.invalidDestination'))
      } else {
        setPreviewError(getUserErrorMessage(error, _, 'dictionary.failed'))
      }
    } finally {
      if (previewAbort.current === controller) setPreviewPending(false)
    }
  }

  function handleSubmit(event: React.FormEvent) {
    event.preventDefault()
    if (!isRuleEditable) {
      const trimmed = name.trim()
      if (!trimmed) return
      void onSave({ name: trimmed, ...(canEditScope ? { scope } : {}) })
      return
    }
    const validated = resolveValidatedRule()
    if (!validated) return
    const finalName = name.trim() || validated.name
    if (!finalName) return
    const serverPref = canUseServerPreview && validated.rule.kind === 'online' ? { throughServer } : {}
    if (isCreate) {
      void onSave({ name: finalName, rule: validated.rule, ...(canEditScope ? { scope } : {}), ...serverPref })
      return
    }
    void onSave({
      name: finalName,
      ...(canEditScope ? { scope } : {}),
      ...(ruleChanged ? { rule: validated.rule, revision: detail?.revision } : {}),
      ...serverPref,
    })
  }

  function handleFormatJson() {
    try {
      const parsed = JSON.parse(jsonText)
      setJsonText(JSON.stringify(parsed, null, 2))
      setValidationError(null)
    } catch { /* syntax error is already highlighted by CodeEditor */ }
  }

  const showReEnableHint = !isCreate && item.kind === 'online' && item.enabled && ruleChanged
  const showKindControl = isRuleEditable && isCreate
  const showQueryModeControl = isRuleEditable && canUseServerPreview && kind === 'online'
  const showScopeControl = canEditScope
  const extraTopControls = Number(showKindControl) + Number(showQueryModeControl) + Number(showScopeControl)
  const splitTopRows = extraTopControls >= 3
  const topGridClass = splitTopRows
    ? 'grid grid-cols-1 gap-3 sm:grid-cols-[1fr_172px] sm:items-end'
    : extraTopControls === 2
      ? 'grid grid-cols-1 gap-3 sm:grid-cols-[1fr_148px_148px] sm:items-end'
      : extraTopControls === 1
        ? 'grid grid-cols-1 gap-3 sm:grid-cols-[1fr_172px] sm:items-end'
        : ''

  return (
    <Modal
      title={_(isCreate ? 'dictionary.newRule' : 'dictionary.edit')}
      size={isRuleEditable && kind === 'online' ? 'wide' : 'default'}
      onClose={onClose}
      footer={
        <div className="flex w-full items-center justify-between gap-3">
          <div className="min-w-0 text-xs text-amber-600 dark:text-amber-400">
            {showReEnableHint && <span>{_('dictionary.ruleEditDisables')}</span>}
          </div>
          <div className="flex shrink-0 items-center gap-2">
            <Button type="button" variant="secondary" size="sm" onClick={onClose} disabled={saving}>
              {_('library.cancel')}
            </Button>
            <Button
              type="submit"
              form="dictionary-editor-form"
              size="sm"
              disabled={saving || !name.trim() || (isRuleEditable && kind === 'online' && jsonIssues.length > 0)}
            >
              {_('library.save')}
            </Button>
          </div>
        </div>
      }
    >
      <form id="dictionary-editor-form" onSubmit={handleSubmit} className="flex flex-col gap-4">
        <div className={topGridClass}>
          <label className="block">
            <span className="mb-1 block text-xs text-stone-500 dark:text-stone-400">{_('dictionary.name')}</span>
            <input
              type="text"
              autoFocus
              value={name}
              onChange={(event) => setName(event.target.value)}
              maxLength={100}
              className={inputClassName()}
            />
          </label>

          {showKindControl && (
            <fieldset className="space-y-1">
              <legend className="text-xs text-stone-500 dark:text-stone-400">{_('dictionary.ruleKind')}</legend>
              <SegmentedControl
                ariaLabel={_('dictionary.ruleKind')}
                fullWidth
                size="md"
                pending={saving}
                value={kind}
                onChange={(next) => {
                  setKind(next)
                  setValidationError(null)
                  setPreviewResult(null)
                  setPreviewError(null)
                }}
                options={[
                  { value: 'online', label: _('dictionary.kindOnline') },
                  { value: 'external', label: _('dictionary.kindExternal') },
                ]}
              />
            </fieldset>
          )}

          {!splitTopRows && showQueryModeControl && (
            <fieldset className="space-y-1">
              <legend className="text-xs text-stone-500 dark:text-stone-400">{_('dictionary.queryMode')}</legend>
              <SegmentedControl
                ariaLabel={_('dictionary.queryMode')}
                fullWidth
                size="md"
                pending={saving}
                value={throughServer ? 'server' : 'direct'}
                onChange={(next) => setThroughServer(next === 'server')}
                options={[
                  { value: 'direct', label: _('dictionary.queryModeDirect') },
                  { value: 'server', label: _('dictionary.queryModeServer') },
                ]}
              />
            </fieldset>
          )}

          {!splitTopRows && showScopeControl && (
            <fieldset className="space-y-1">
              <legend className="text-xs text-stone-500 dark:text-stone-400">{_('settings.resourceScope')}</legend>
              <SegmentedControl
                ariaLabel={_('settings.resourceScope')}
                fullWidth
                size="md"
                pending={saving}
                value={scope}
                onChange={setScope}
                options={(['user', 'instance'] as DictionaryScope[]).map((value) => ({
                  value,
                  label: _(value === 'user' ? 'settings.resourceScopeUser' : 'settings.resourceScopeInstance'),
                }))}
              />
            </fieldset>
          )}
        </div>

        {splitTopRows && (
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            {showQueryModeControl && (
              <fieldset className="space-y-1">
                <legend className="text-xs text-stone-500 dark:text-stone-400">{_('dictionary.queryMode')}</legend>
                <SegmentedControl
                  ariaLabel={_('dictionary.queryMode')}
                  fullWidth
                  size="md"
                  pending={saving}
                  value={throughServer ? 'server' : 'direct'}
                  onChange={(next) => setThroughServer(next === 'server')}
                  options={[
                    { value: 'direct', label: _('dictionary.queryModeDirect') },
                    { value: 'server', label: _('dictionary.queryModeServer') },
                  ]}
                />
              </fieldset>
            )}
            {showScopeControl && (
              <fieldset className="space-y-1">
                <legend className="text-xs text-stone-500 dark:text-stone-400">{_('settings.resourceScope')}</legend>
                <SegmentedControl
                  ariaLabel={_('settings.resourceScope')}
                  fullWidth
                  size="md"
                  pending={saving}
                  value={scope}
                  onChange={setScope}
                  options={(['user', 'instance'] as DictionaryScope[]).map((value) => ({
                    value,
                    label: _(value === 'user' ? 'settings.resourceScopeUser' : 'settings.resourceScopeInstance'),
                  }))}
                />
              </fieldset>
            )}
          </div>
        )}

        {!isRuleEditable && item && (
          <div className="flex flex-col gap-2 rounded-xl border border-stone-200 bg-stone-50 px-3 py-2.5 text-xs text-stone-500 dark:border-stone-800 dark:bg-stone-800/60 dark:text-stone-400">
            {item.fileNames.length > 0 ? item.fileNames.map((fileName, idx) => (
              <div key={fileName} className="flex min-w-0 items-center justify-between gap-2.5">
                <div className="flex min-w-0 items-center gap-2">
                  <FileTextIcon />
                  <span className="min-w-0 truncate font-mono text-[11px]" title={fileName}>{fileName}</span>
                </div>
                {idx === 0 && (
                  <span className="shrink-0 tabular-nums text-stone-400 dark:text-stone-500">{formatBytes(item.size)}</span>
                )}
              </div>
            )) : 'domain' in item ? (
              <div className="flex min-w-0 items-center justify-between gap-2">
                <span className="truncate font-mono text-[11px]">{item.domain}</span>
                <span className="shrink-0 text-stone-400 dark:text-stone-500">
                  {_(item.kind === 'external' ? 'dictionary.kindExternal' : 'dictionary.kindOnline')}
                </span>
              </div>
            ) : null}
          </div>
        )}

        {isRuleEditable && kind === 'external' && (
          <label className="block">
            <span className="mb-1 block text-xs text-stone-500 dark:text-stone-400">{_('dictionary.urlTemplate')}</span>
            <input
              type="url"
              value={externalUrl}
              onChange={(event) => {
                setExternalUrl(event.target.value)
                setValidationError(null)
              }}
              placeholder="https://example.com/search?q={{word}}"
              className={`${inputClassName()} font-mono text-xs`}
            />
          </label>
        )}

        {isRuleEditable && kind === 'online' && (
          <CodeEditor
            value={jsonText}
            onChange={(value) => {
              setJsonText(value)
              setValidationError(null)
            }}
            language="json"
            ariaLabel={_('dictionary.ruleJson')}
            className="h-[360px]"
            height="100%"
            minHeight="0"
            showStats={false}
            issues={jsonIssues}
            extraHeaderActions={
              <button
                type="button"
                onClick={handleFormatJson}
                title={_('dictionary.formatJson')}
                aria-label={_('dictionary.formatJson')}
                className="flex h-6 w-6 items-center justify-center rounded-md text-current/60 transition-colors hover:bg-stone-500/10 hover:text-current"
              >
                <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                  <path d="M4 6h16" />
                  <path d="M8 12h12" />
                  <path d="M8 18h12" />
                  <path d="M4 12h.01" />
                  <path d="M4 18h.01" />
                </svg>
              </button>
            }
          />
        )}

        {validationError && (
          <p role="alert" className="text-xs text-red-600 dark:text-red-400">
            {validationError}
          </p>
        )}

        {isRuleEditable && (
          <div className="space-y-2 border-t border-stone-200/80 pt-3 dark:border-stone-800">
            <div className="flex items-center gap-2">
              <input
                type="text"
                value={testWord}
                onChange={(event) => setTestWord(event.target.value)}
                onKeyDown={(event) => {
                  if (event.key === 'Enter') {
                    event.preventDefault()
                    void handlePreview()
                  }
                }}
                placeholder={_('dictionary.previewWordPlaceholder')}
                aria-label={_('dictionary.previewWordPlaceholder')}
                className={`${inputClassName()} min-w-0 flex-1`}
              />
              <Button
                type="button"
                variant="secondary"
                size="sm"
                className="h-9 shrink-0 px-3.5"
                disabled={previewPending || !testWord.trim() || (kind === 'online' && jsonIssues.length > 0)}
                onClick={() => void handlePreview()}
              >
                {_(previewPending ? 'dictionary.previewRunning' : 'dictionary.previewAction')}
              </Button>
            </div>

            {previewError && (
              <p role="status" className="rounded-lg bg-red-50/70 px-2.5 py-2 text-xs text-red-600 dark:bg-red-950/30 dark:text-red-400">
                {previewError}
              </p>
            )}

            {previewResult && (
              <div className="overflow-hidden rounded-xl border border-stone-200 bg-white dark:border-stone-800 dark:bg-stone-950/40">
                <div className="flex items-center justify-between border-b border-stone-200/80 bg-stone-50/80 px-2.5 py-1.5 text-xs text-stone-500 dark:border-stone-800 dark:bg-stone-900/60 dark:text-stone-400">
                  <span>
                    {previewResult.mode === 'external'
                      ? _('dictionary.previewExternal')
                      : previewResult.status === 'matched'
                        ? _('dictionary.previewMatched')
                        : _('dictionary.previewUnmatched')}
                  </span>
                  <span className="tabular-nums">{previewResult.elapsedMs} ms</span>
                </div>
                {previewResult.mode === 'inline' && previewResult.status === 'matched' ? (
                  <DictionaryDefinition
                    accountId={accountId}
                    id=""
                    html={previewResult.html}
                    surface="app"
                    className="h-40 w-full"
                  />
                ) : previewResult.mode === 'external' ? (
                  <div className="px-3 py-2.5 text-xs text-stone-600 dark:text-stone-300">
                    <a
                      href={previewResult.externalUrl}
                      target="_blank"
                      rel="noopener noreferrer"
                      className="break-all font-mono text-[11px] underline underline-offset-2 hover:text-stone-900 dark:hover:text-stone-100"
                    >
                      {previewResult.externalUrl}
                    </a>
                  </div>
                ) : (
                  <p className="px-3 py-2.5 text-xs text-stone-500 dark:text-stone-400">
                    {_('dictionary.notFound')}
                  </p>
                )}
              </div>
            )}
          </div>
        )}
      </form>
    </Modal>
  )
}

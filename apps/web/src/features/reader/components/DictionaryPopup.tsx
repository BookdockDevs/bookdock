import { useCallback, useEffect, useRef, useState } from 'react'

import { ApiError } from '@/api/client'
import { useDictionaryAction, useDictionaryLibrary } from '@/api/hooks/useDictionaryLibrary'
import SmartMenu from '@/components/ui/SmartMenu'
import { displayDictionaryName, isServerProxyEnabled } from '@/features/dictionaries/library'
import { isNonCorsDictionaryDomain, type EntryResult } from '@/features/dictionaries/lookup'
import { useTranslation } from '@/hooks/useTranslation'
import i18n from '@/i18n/i18n'
import { isAccessRevocationError } from '@/lib/error-message'
import type { MenuAnchor } from '@/lib/menu-anchor'
import { useAuthStore } from '@/stores/auth.store'

import { useReaderState } from '../state/reader-state'
import type { SelectionInfo } from '../types'
import { CheckIcon, CloseIcon, DictionaryIcon } from './annotation-icons'
import DictionaryDefinition from './DictionaryDefinition'
import SelectionUtilityPopup from './SelectionUtilityPopup'

const DICTIONARY_HEADER_HEIGHT = 41
const DICTIONARY_MIN_HEIGHT = 180
const DICTIONARY_MAX_HEIGHT = 420

interface DictionaryPopupProps {
  target: SelectionInfo
}

function ExternalLinkIcon({ size = 13 }: { size?: number }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <path d="M15 3h6v6" />
      <path d="M10 14 21 3" />
      <path d="M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6" />
    </svg>
  )
}

function errorExternalUrl(error: unknown): string | undefined {
  if (!(error instanceof ApiError) || !error.details || typeof error.details !== 'object') return undefined
  const value = (error.details as { externalUrl?: unknown }).externalUrl
  return typeof value === 'string' && /^https:\/\//i.test(value) ? value : undefined
}

export default function DictionaryPopup({ target }: DictionaryPopupProps) {
  const _ = useTranslation()
  const accountId = useAuthStore((state) => state.user?.id ?? null)
  const [requestAccountId] = useState(accountId)
  const available = accountId === requestAccountId
  const list = useDictionaryLibrary(available)
  const library = available ? list.data : undefined
  const action = useDictionaryAction(library)
  const revoked = isAccessRevocationError(list.error)
  const enabled = available && !revoked ? (library?.items?.filter((item) => item.enabled) ?? []) : []
  const [selected, setSelected] = useState<string | null>(null)
  const id =
    selected && enabled.some((item) => item.id === selected)
      ? selected
      : enabled.find((item) => item.id === library?.lastUsedId)?.id ?? enabled[0]?.id ?? null
  const [history, setHistory] = useState(() => [target.text.trim().replace(/\s+/g, ' ')])
  const word = history[history.length - 1]!

  const [lookupState, setLookupState] = useState<{
    pending: boolean
    result?: EntryResult
    error?: unknown
  }>({ pending: false })
  const [contentHeight, setContentHeight] = useState<number | null>(null)

  const abortRef = useRef<AbortController | null>(null)
  const seqRef = useRef(0)
  const actionRef = useRef(action)
  actionRef.current = action
  const current = enabled.find((item) => item.id === id)
  const preferServer = Boolean(
    library?.source === 'account' &&
    current?.kind === 'online' &&
    current.mine &&
    isServerProxyEnabled(library.account, current.id, isNonCorsDictionaryDomain(current.domain)),
  )

  const runLookup = useCallback((targetId: string, targetWord: string, throughServer = false) => {
    abortRef.current?.abort()
    const controller = new AbortController()
    abortRef.current = controller
    const seq = ++seqRef.current
    setLookupState({ pending: true })
    void actionRef.current
      .mutateAsync({ kind: 'lookup', id: targetId, word: targetWord, throughServer, signal: controller.signal })
      .then((data) => {
        if (seq !== seqRef.current || controller.signal.aborted) return
        setLookupState({ pending: false, result: data as EntryResult })
      })
      .catch((error) => {
        if (seq !== seqRef.current || controller.signal.aborted) return
        setLookupState({ pending: false, error })
      })
  }, [])

  const libraryOwnerKey = library ? `${library.account ?? 'device'}:${library.epoch}:${library.source}` : null
  useEffect(() => {
    setContentHeight(null)
    if (!available || !libraryOwnerKey || !id || !word.trim() || word.length > 500) {
      abortRef.current?.abort()
      setLookupState({ pending: false })
      return
    }
    runLookup(id, word, preferServer)
    return () => { abortRef.current?.abort() }
  }, [available, libraryOwnerKey, id, word, preferServer, runLookup])

  const trigger = useRef<HTMLButtonElement>(null)
  const menu = useRef<HTMLDivElement>(null)
  const [anchor, setAnchor] = useState<MenuAnchor | null>(null)
  const close = () => useReaderState.getState().setDictionaryTarget(null)
  const result = available && !revoked && !isAccessRevocationError(lookupState.error) ? lookupState.result : undefined
  const showManage = available && !list.isPending && !list.isError && !enabled.length

  const hasMatchedDefinition = Boolean(
    result && (
      (result.mode === 'mdx' && result.headword) ||
      (result.mode === 'inline' && result.status === 'matched')
    ),
  )
  const inlineExternalUrl = result?.mode === 'inline' ? result.externalUrl : undefined
  const fallbackExternalUrl =
    (result?.mode === 'external' ? result.externalUrl : undefined) ??
    inlineExternalUrl ??
    errorExternalUrl(lookupState.error)

  function getStatusMessage(): string {
    if (!available) return _('dictionary.accountRequired')
    if (revoked || isAccessRevocationError(lookupState.error)) return _('dictionary.accessRequired')
    if (word.length > 500) return _('dictionary.tooLong')
    if (lookupState.error instanceof ApiError) {
      if (lookupState.error.code === 'DICTIONARY_CHANGED') return _('dictionary.changed')
      if (lookupState.error.code === 'DICTIONARY_TIMEOUT') return _('dictionary.timeout')
      if (lookupState.error.code === 'DICTIONARY_INVALID' && current?.kind === 'online') {
        return _('dictionary.invalidDestination')
      }
    }
    if (list.isError || lookupState.error) return _('dictionary.failed')
    if (showManage) return _(library?.items.length ? 'dictionary.noneEnabled' : 'dictionary.empty')
    return _('dictionary.notFound')
  }

  const showRetry = available && (list.isError || Boolean(lookupState.error))
  const hasActionButtons = showRetry || Boolean(fallbackExternalUrl)
  const popupHeight = hasMatchedDefinition && contentHeight !== null ? contentHeight + DICTIONARY_HEADER_HEIGHT : undefined
  const showBottomFade = popupHeight !== undefined && popupHeight > DICTIONARY_MAX_HEIGHT

  return (
    <SelectionUtilityPopup
      title={_('dictionary.title')}
      kind="dictionary"
      target={target}
      height={popupHeight}
      minHeight={DICTIONARY_MIN_HEIGHT}
      maxHeight={DICTIONARY_MAX_HEIGHT}
      onClose={close}
    >
      {/* Consolidated Single-Bar Header */}
      <div className="flex h-10 shrink-0 items-center justify-between gap-2 border-b border-[var(--bd-read-accent)]/40 px-3.5">
        <div className="flex min-w-0 flex-1 items-center gap-1">
          {history.length > 1 && (
            <button
              type="button"
              aria-label={_('dictionary.back')}
              onClick={() => setHistory((items) => items.slice(0, -1))}
              className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/10 hover:text-[var(--bd-read-text)]"
            >
              <svg
                width="15"
                height="15"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <path d="m15 18-6-6 6-6" />
              </svg>
            </button>
          )}
          <span className="flex min-w-0 items-center gap-1.5 text-sm font-medium">
            <span className="shrink-0 text-[var(--bd-read-primary)]">
              <DictionaryIcon />
            </span>
            <span className="truncate" title={word || _('dictionary.title')}>
              {word || _('dictionary.title')}
            </span>
          </span>
          {hasMatchedDefinition && inlineExternalUrl && (
            <a
              href={inlineExternalUrl}
              target="_blank"
              rel="noopener noreferrer"
              aria-label={_('dictionary.openExternal')}
              title={_('dictionary.openExternal')}
              className="flex h-6 w-6 shrink-0 items-center justify-center rounded-md text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/10 hover:text-[var(--bd-read-text)]"
            >
              <ExternalLinkIcon size={13} />
            </a>
          )}
        </div>

        <div className="flex shrink-0 items-center gap-1.5">
          {enabled.length > 0 && (
            <>
              <button
                ref={trigger}
                type="button"
                disabled={list.isPending}
                onClick={() => {
                  if (anchor) {
                    setAnchor(null)
                    return
                  }
                  const el = trigger.current
                  if (el) setAnchor({ kind: 'element', el, placement: 'below', align: 'end' })
                }}
                aria-haspopup="listbox"
                aria-expanded={Boolean(anchor)}
                title={current ? displayDictionaryName(current, i18n.language) : _('dictionary.loading')}
                className={`flex h-7 max-w-[160px] items-center gap-1 rounded-lg border border-[var(--bd-read-accent)]/60 bg-[var(--bd-read-accent)]/15 px-2 text-xs font-medium text-[var(--bd-read-text)] transition-colors hover:border-[var(--bd-read-accent)] hover:bg-[var(--bd-read-accent)]/25 focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-[var(--bd-read-primary)] disabled:opacity-40 sm:max-w-[210px] ${
                  anchor ? 'border-[var(--bd-read-accent)] bg-[var(--bd-read-accent)]/30' : ''
                }`}
              >
                <span className="truncate">{current ? displayDictionaryName(current, i18n.language) : _('dictionary.loading')}</span>
                <svg
                  className={`h-3 w-3 shrink-0 text-[var(--bd-read-sub)] transition-transform ${anchor ? 'rotate-180' : ''}`}
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="1.8"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                  aria-hidden="true"
                >
                  <path d="m7 10 5 5 5-5" />
                </svg>
              </button>

              <SmartMenu
                innerRef={menu}
                triggerRef={trigger}
                anchor={anchor}
                size={{ width: 176, height: Math.min(240, enabled.length * 36 + 40) }}
                variant="reader"
                className="z-[80]"
                onClose={() => setAnchor(null)}
              >
                <div
                  role="listbox"
                  aria-label={_('dictionary.title')}
                  data-reader-dictionary-popover
                  className="p-1"
                >
                  {enabled.map((item) => {
                    const isSelected = item.id === id
                    return (
                      <button
                        key={item.id}
                        type="button"
                        role="option"
                        aria-selected={isSelected}
                        onClick={() => {
                          setSelected(item.id)
                          setAnchor(null)
                        }}
                        className={`flex min-h-7.5 w-full items-center justify-between gap-1.5 rounded-lg px-2 py-1 text-left text-xs transition-colors ${
                          isSelected
                            ? 'bg-[var(--bd-read-primary)]/15 font-medium text-[var(--bd-read-text)]'
                            : 'text-[var(--bd-read-text)] hover:bg-stone-500/10'
                        }`}
                      >
                        <span className="min-w-0 flex-1 truncate">{displayDictionaryName(item, i18n.language)}</span>
                        {item.kind === 'external' && !isSelected && (
                          <span className="shrink-0 text-[var(--bd-read-sub)]">
                            <ExternalLinkIcon size={11} />
                          </span>
                        )}
                        {isSelected && (
                          <span className="shrink-0 text-[var(--bd-read-primary)]">
                            <CheckIcon size={13} className="stroke-[2.2]" />
                          </span>
                        )}
                      </button>
                    )
                  })}
                  <a
                    href="/settings?section=reading&focus=dictionary"
                    onClick={close}
                    className="mt-1 flex items-center gap-1.5 border-t border-[var(--bd-read-accent)]/30 px-2 pt-1.5 pb-1 text-xs text-[var(--bd-read-sub)] transition-colors hover:text-[var(--bd-read-text)]"
                  >
                    <span>{_('dictionary.manage')}</span>
                  </a>
                </div>
              </SmartMenu>
            </>
          )}

          <button
            type="button"
            aria-label={_('translation.close')}
            onClick={close}
            className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full text-[var(--bd-read-sub)] transition-colors hover:bg-stone-500/10 hover:text-[var(--bd-read-text)]"
          >
            <CloseIcon />
          </button>
        </div>
      </div>

      {hasMatchedDefinition && result && (result.mode === 'mdx' || result.mode === 'inline') && (
        <div className="relative flex min-h-0 flex-1">
          <DictionaryDefinition
            key={`${library?.account ?? 'device'}:${id}:${word}`}
            accountId={library?.account ?? null}
            id={result.mode === 'mdx' ? id! : ''}
            html={result.html}
            onContentHeight={setContentHeight}
            onNavigate={(next) => {
              if (next.trim() && next.length <= 100) setHistory((items) => [...items.slice(-19), next])
            }}
          />
          {showBottomFade && (
            <div
              aria-hidden="true"
              className="pointer-events-none absolute inset-x-0 bottom-0 h-4 bg-gradient-to-t from-[var(--bd-read-bg)] to-transparent"
            />
          )}
        </div>
      )}

      {!hasMatchedDefinition && result?.mode === 'external' && (
        <div className="flex min-h-0 flex-1 flex-col items-center justify-center gap-3 p-6 text-center">
          <div className="space-y-1">
            <p className="max-w-[260px] truncate text-sm font-medium text-[var(--bd-read-text)]" title={result.query}>
              {result.query}
            </p>
            {current && 'domain' in current && (
              <p className="text-xs text-[var(--bd-read-sub)]">{current.domain}</p>
            )}
          </div>
          <a
            href={result.externalUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex items-center gap-1.5 rounded-lg border border-[var(--bd-read-accent)]/80 bg-stone-500/5 px-3.5 py-1.5 text-xs font-medium text-[var(--bd-read-text)] transition-colors hover:border-[var(--bd-read-accent)] hover:bg-stone-500/10 active:scale-95"
          >
            <span>{_('dictionary.openExternal')}</span>
            <ExternalLinkIcon size={12} />
          </a>
        </div>
      )}

      {!hasMatchedDefinition && result?.mode !== 'external' && (
        <div className="flex min-h-0 flex-1 flex-col items-center justify-center gap-3 p-6 text-center text-xs text-[var(--bd-read-sub)]">
          {available && (list.isPending || lookupState.pending) ? (
            <div className="flex items-center gap-2">
              <svg
                className="h-4 w-4 animate-spin text-[var(--bd-read-primary)]"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
              >
                <path d="M21 12a9 9 0 1 1-6.219-8.56" />
              </svg>
              <span role="status">{_('dictionary.loading')}</span>
            </div>
          ) : (
            <>
              {showManage && (
                <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-stone-500/10 text-[var(--bd-read-sub)]">
                  <DictionaryIcon />
                </div>
              )}
              <p role="status" className="max-w-[230px] leading-relaxed">
                {getStatusMessage()}
              </p>
              {hasActionButtons && (
                <div className="flex flex-wrap items-center justify-center gap-2">
                  {showRetry && (
                    <button
                      type="button"
                      onClick={() => {
                        if (list.isError || (lookupState.error instanceof ApiError && lookupState.error.code === 'DICTIONARY_CHANGED')) {
                          void list.refetch()
                        } else if (id) {
                          runLookup(id, word, preferServer)
                        }
                      }}
                      className="rounded-lg border border-[var(--bd-read-accent)] px-3 py-1 text-xs text-[var(--bd-read-text)] transition-colors hover:bg-stone-500/10"
                    >
                      {_('dictionary.retry')}
                    </button>
                  )}
                  {fallbackExternalUrl && (
                    <a
                      href={fallbackExternalUrl}
                      target="_blank"
                      rel="noopener noreferrer"
                      className="inline-flex items-center gap-1 rounded-lg border border-[var(--bd-read-accent)]/70 px-3 py-1 text-xs text-[var(--bd-read-text)] transition-colors hover:bg-stone-500/10"
                    >
                      <span>{_('dictionary.openExternal')}</span>
                      <ExternalLinkIcon size={11} />
                    </a>
                  )}
                </div>
              )}
              {showManage && (
                <a
                  href="/settings?section=reading&focus=dictionary"
                  onClick={close}
                  className="inline-flex items-center gap-1.5 rounded-lg border border-[var(--bd-read-accent)]/80 bg-stone-500/5 px-3.5 py-1.5 text-xs font-medium text-[var(--bd-read-text)] transition-colors hover:border-[var(--bd-read-accent)] hover:bg-stone-500/10 active:scale-95"
                >
                  <span>{_(library?.items.length ? 'dictionary.manage' : 'dictionary.import')}</span>
                  <svg className="h-3 w-3 text-[var(--bd-read-sub)]" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                    <path d="m9 18 6-6-6-6" />
                  </svg>
                </a>
              )}
            </>
          )}
        </div>
      )}
    </SelectionUtilityPopup>
  )
}

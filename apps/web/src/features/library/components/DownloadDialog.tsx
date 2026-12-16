import { deviceBookReplacements } from '@/features/reading-data/rule-library'
import { useEffect, useRef, useState } from 'react'
import { useQueries } from '@tanstack/react-query'

import { clientScopeKey, type BookFormat, type ClientBookRef } from '@bookdock/shared'

import { apiGet } from '@/api/client'
import { Button } from '@/components/ui/Button'
import Modal from '@/components/ui/Modal'
import { localLibraryRepository } from '@/features/local-library/repository'
import { isDeviceBook } from '@/features/reading-data/book-source'
import { useTranslation } from '@/hooks/useTranslation'
import { getUserErrorMessage } from '@/lib/error-message'
import { formatBytes } from '@/lib/utils'
import { useAuthStore } from '@/stores/auth.store'

import { createBooksArchive, deliverBlob, prepareBookFile, type BookDownloadProgress, type BookDownloadRequest, type PreparedBookFile } from '../download'

interface DownloadBookTarget {
  ref?: ClientBookRef
  id: string
  title: string
  format: BookFormat
  versionLabel?: string
}

interface DownloadDialogProps {
  books: DownloadBookTarget[]
  userId: string | null
  onClose: () => void
}

type DownloadChoice = { format: 'keep' | 'epub' | 'txt'; edited: boolean }
type DownloadActivity =
  | { stage: 'waiting' }
  | { stage: 'downloading'; loaded: number; total: number | null }
  | { stage: 'archiving'; completed: number; total: number }
type ReplacementResponse = { data: Array<{ enabled: boolean; effectiveEnabled?: boolean; locationAvailable?: boolean }> }

function savedChoice(userId: string, batch: boolean): DownloadChoice {
  try {
    const key = batch ? `bd-download-choice:batch:${userId}` : `bd-download-choice:${userId}`
    const saved = JSON.parse(localStorage.getItem(key) ?? 'null')
    if (batch && saved?.format === 'keep') return { format: 'keep', edited: saved.edited === true }
    if (saved?.format === 'epub' || saved?.format === 'txt') return { format: saved.format, edited: saved.edited === true }
  } catch {
    // Device storage is optional.
  }
  return { format: batch ? 'keep' : 'epub', edited: false }
}

export default function DownloadDialog({ books, userId, onClose }: DownloadDialogProps) {
  const _ = useTranslation()
  const local = books.every((book) => isDeviceBook(book.ref))
  const preferenceOwner = local ? JSON.stringify(clientScopeKey(books[0].ref!.scope)) : userId!
  const batch = books.length > 1
  const preferenceKey = batch ? `bd-download-choice:batch:${preferenceOwner}` : `bd-download-choice:${preferenceOwner}`
  const [choice, setChoice] = useState<DownloadChoice>(() => savedChoice(preferenceOwner, batch))
  const account = useAuthStore((state) => state.user?.id ?? null)
  const ruleQueries = useQueries({
    queries: books.map((book) => ({
      // A mixed batch asks each book's own authority, so the key is per book
      // too: a device book's rules must not land in a server cache entry.
      queryKey: isDeviceBook(book.ref)
        ? ['client-replacements', book.ref.scope.vaultId, 'book', book.id, account]
        : ['replacements', 'book', book.id, account],
      queryFn: ({ signal }: { signal: AbortSignal }) => {
        if (isDeviceBook(book.ref)) return deviceBookReplacements(localLibraryRepository, book.ref.scope.vaultId, book.ref.bookId, signal)
        return apiGet<ReplacementResponse>(`/replacements?bookId=${book.id}`)
      },
      networkMode: isDeviceBook(book.ref) ? 'always' as const : 'online' as const,
    })),
  })
  const rulesFailed = ruleQueries.some((query) => query.isError)
  const hasRules = ruleQueries.map((query) => (query.data?.data ?? []).some((rule) => rule.locationAvailable !== false && (rule.effectiveEnabled ?? rule.enabled)))
  const effectiveFormat = (book: DownloadBookTarget) => choice.format === 'keep' ? book.format : choice.format
  const requiresRuleLookup = (book: DownloadBookTarget) => book.format === 'txt' || effectiveFormat(book) === 'txt'
  const supportsEdited = books.some((book, index) => hasRules[index] && (book.format === 'txt' || effectiveFormat(book) === 'txt'))
  const edited = choice.edited && supportsEdited
  const [preparing, setPreparing] = useState(false)
  const [activity, setActivity] = useState<DownloadActivity | null>(null)
  const [waitingSeconds, setWaitingSeconds] = useState(0)
  const [error, setError] = useState('')
  const [progress, setProgress] = useState(0)
  const [failedIds, setFailedIds] = useState<string[]>([])
  const [files, setFiles] = useState<Record<string, PreparedBookFile>>({})
  const filesRef = useRef(files)
  filesRef.current = files
  const pending = useRef(false)
  const controller = useRef<AbortController | null>(null)
  const userAtStart = useRef(userId)

  useEffect(() => {
    if (!preparing || activity?.stage !== 'waiting') {
      setWaitingSeconds(0)
      return
    }
    setWaitingSeconds(0)
    const timer = window.setInterval(() => setWaitingSeconds((s) => s + 1), 1000)
    return () => window.clearInterval(timer)
  }, [preparing, activity?.stage])

  useEffect(() => () => {
    controller.current?.abort()
    controller.current = null
    filesRef.current = {}
  }, [])
  function close() {
    controller.current?.abort()
    controller.current = null
    filesRef.current = {}
    setFiles({})
    onClose()
  }

  function currentUser() {
    if (local) return true
    return userAtStart.current === userId && useAuthStore.getState().user?.id === userId
  }

  async function deliver(prepared: Record<string, PreparedBookFile>, signal?: AbortSignal) {
    if (!currentUser()) return
    if (batch) {
      const preparedList = Object.values(prepared)
      setActivity({ stage: 'archiving', completed: 0, total: preparedList.length })
      const archive = await createBooksArchive(preparedList, signal, (completedCount, archiveTotal) => {
        setActivity({ stage: 'archiving', completed: completedCount, total: archiveTotal })
      })
      if (signal?.aborted || !currentUser()) return
      const now = new Date()
      const date = `${now.getFullYear()}${String(now.getMonth() + 1).padStart(2, '0')}${String(now.getDate()).padStart(2, '0')}`
      const time = `${String(now.getHours()).padStart(2, '0')}${String(now.getMinutes()).padStart(2, '0')}${String(now.getSeconds()).padStart(2, '0')}`
      deliverBlob(archive, `bookdock-books-${date}-${time}-${Object.keys(prepared).length}-books.zip`)
    } else {
      const file = Object.values(prepared)[0]
      if (signal?.aborted || !currentUser()) return
      if (file) deliverBlob(file.blob, file.filename)
    }
    try {
      localStorage.setItem(preferenceKey, JSON.stringify({ format: choice.format, edited }))
    } catch {
      // A completed download does not depend on preference storage.
    }
    close()
  }

  async function prepare(ids: string[]) {
    const targets = ids.map((id) => books.findIndex((book) => book.id === id)).filter((index) => index >= 0)
    const ruleLookupPending = choice.edited && targets.some((index) => requiresRuleLookup(books[index]!) && (ruleQueries[index]?.isPending || ruleQueries[index]?.isFetching))
    if (pending.current || ruleLookupPending || !currentUser()) return
    pending.current = true
    setPreparing(true)
    setError('')
    setProgress(0)
    const abortController = new AbortController()
    controller.current = abortController
    const nextFiles = { ...filesRef.current }
    const failed: string[] = []
    let completed = 0
    try {
      for (const id of ids) {
        if (abortController.signal.aborted || !currentUser()) return
        const bookIndex = books.findIndex((book) => book.id === id)
        const book = books[bookIndex]
        if (!book) continue
        if (choice.edited && requiresRuleLookup(book) && ruleQueries[bookIndex]?.isError) {
          failed.push(id)
          setError(_('library.downloadRulesFailed'))
          completed++
          setProgress(completed)
          continue
        }
        try {
          const request: BookDownloadRequest = {
            ref: book.ref,
            id: book.id,
            title: book.title,
            sourceFormat: book.format,
            format: effectiveFormat(book),
            edited: edited && Boolean(hasRules[bookIndex]) && (book.format === 'txt' || effectiveFormat(book) === 'txt'),
          }
          const handleProgress = (next: BookDownloadProgress) => {
            if (abortController.signal.aborted) return
            setActivity(next.phase === 'waiting'
              ? { stage: 'waiting' }
              : { stage: 'downloading', loaded: next.loaded, total: next.total })
          }
          nextFiles[id] = await prepareBookFile(request, abortController.signal, handleProgress)
        } catch (err) {
          if (abortController.signal.aborted) return
          failed.push(id)
          setError(getUserErrorMessage(err, _, 'errors.downloadFailed'))
        }
        completed++
        setProgress(completed)
      }
      if (abortController.signal.aborted || !currentUser()) return
      filesRef.current = nextFiles
      setFiles(nextFiles)
      setFailedIds(failed)
      if (failed.length === 0) await deliver(nextFiles, abortController.signal)
    } catch (err) {
      if (!abortController.signal.aborted) setError(getUserErrorMessage(err, _, 'errors.downloadFailed'))
    } finally {
      if (controller.current === abortController) controller.current = null
      pending.current = false
      setPreparing(false)
      setActivity(null)
    }
  }

  async function deliverSuccessful() {
    if (pending.current) return
    pending.current = true
    setPreparing(true)
    setError('')
    const abortController = new AbortController()
    controller.current = abortController
    try {
      await deliver(filesRef.current, abortController.signal)
    } catch (err) {
      if (!abortController.signal.aborted && currentUser()) setError(getUserErrorMessage(err, _, 'errors.downloadFailed'))
    } finally {
      if (controller.current === abortController) controller.current = null
      pending.current = false
      setPreparing(false)
      setActivity(null)
    }
  }

  const total = books.length
  const failureCount = failedIds.length
  const successCount = Object.keys(files).length
  const idsToPrepare = failureCount > 0 ? failedIds : books.filter((book) => !files[book.id]).map((book) => book.id)
  const ruleLookupPending = choice.edited && idsToPrepare.some((id) => {
    const index = books.findIndex((book) => book.id === id)
    return index >= 0 && requiresRuleLookup(books[index]!) && (ruleQueries[index]?.isPending || ruleQueries[index]?.isFetching)
  })
  const title = batch
    ? _('library.downloadSelectedTitle', { count: books.length })
    : _('library.downloadTitle', { title: books[0]?.title ?? '' })

  const downloadPercent = activity?.stage === 'downloading' && activity.total && activity.total > 0
    ? Math.min(100, Math.round((activity.loaded / activity.total) * 100))
    : activity?.stage === 'archiving' && activity.total > 0
      ? Math.min(100, Math.round((activity.completed / activity.total) * 100))
      : null

  const activityLabel = activity?.stage === 'waiting'
    ? (waitingSeconds >= 2 ? _('library.downloadGeneratingElapsed', { seconds: waitingSeconds }) : _('library.downloadGenerating'))
    : activity?.stage === 'downloading'
      ? (batch ? _('library.downloadTransferringBatch', { current: Math.min(progress + 1, total), total }) : _('library.downloadTransferring'))
      : activity?.stage === 'archiving'
        ? _('library.downloadArchiving')
        : null

  const activityDetail = activity?.stage === 'downloading'
    ? (activity.total && activity.total > 0
      ? `${formatBytes(activity.loaded)} / ${formatBytes(activity.total)} · ${downloadPercent}%`
      : activity.loaded > 0
        ? _('library.downloadDownloadedSize', { size: formatBytes(activity.loaded) })
        : null)
    : activity?.stage === 'archiving'
      ? `${activity.completed}/${activity.total}`
      : null

  return (
    <Modal title={title} size="sm" onClose={close} footer={
      <div className="flex w-full justify-end gap-2">
        <Button variant="secondary" onClick={close}>{_('library.cancel')}</Button>
        {failureCount > 0 && successCount > 0 && (
          <Button variant="secondary" disabled={preparing} onClick={() => void deliverSuccessful()}>{_('library.downloadSuccessCount', { count: successCount })}</Button>
        )}
        <Button disabled={preparing || ruleLookupPending} onClick={() => void (failureCount === 0 && successCount === total && successCount > 0 ? deliverSuccessful() : prepare(idsToPrepare))}>
          {preparing && (
            <svg aria-hidden="true" className="h-3.5 w-3.5 shrink-0 animate-spin" viewBox="0 0 24 24" fill="none">
              <circle className="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" strokeWidth="3" />
              <path className="opacity-85" fill="currentColor" d="M4 12a8 8 0 0 1 8-8v3a5 5 0 0 0-5 5H4Z" />
            </svg>
          )}
          {preparing ? (batch ? _('library.downloadProgress', { current: progress, total }) : _('library.downloadPreparing')) : failureCount > 0 ? _('library.retryFailedCount', { count: failureCount }) : _('library.download')}
        </Button>
      </div>
    }>
      <div className="space-y-4">
        {books[0]?.versionLabel && !batch && <p className="text-xs text-stone-500">{books[0].versionLabel}</p>}
        <fieldset disabled={preparing} className="space-y-2">
          <legend className="text-xs text-stone-500">{_('library.downloadFormat')}</legend>
          <div className="flex gap-2">
            {(batch ? ['keep', 'epub', 'txt'] as const : ['epub', 'txt'] as const).map((format) => (
              <button key={format} type="button" aria-pressed={choice.format === format}
                onClick={() => { setChoice({ ...choice, format }); setError(''); setFailedIds([]); filesRef.current = {}; setFiles({}) }}
                className={`relative flex flex-1 items-center gap-2 rounded-xl border p-3 text-left text-xs font-semibold transition-all ${choice.format === format ? 'border-stone-800 bg-stone-50/70 text-stone-900 shadow-2xs dark:border-stone-300 dark:bg-stone-800/80 dark:text-stone-100' : 'border-stone-200/90 bg-white text-stone-900 hover:border-stone-300 dark:border-stone-800 dark:bg-stone-900/60 dark:text-stone-50 dark:hover:border-stone-700'}`}>
                <span className="min-w-0 flex-1">{format === 'keep' ? _('library.downloadKeepFormats') : format.toUpperCase()}</span>
                {choice.format === format && <svg aria-hidden="true" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" className="shrink-0"><circle cx="12" cy="12" r="10" /><path d="m9 12 2 2 4-4" /></svg>}
              </button>
            ))}
          </div>
        </fieldset>
        {supportsEdited && (
          <fieldset disabled={preparing} className="space-y-2">
            <legend className="text-xs text-stone-500">{_('library.downloadContent')}</legend>
            <div className="flex gap-2">
              {[false, true].map((value) => (
                <label key={String(value)} className={`relative flex flex-1 cursor-pointer items-center gap-2 rounded-xl border p-3 text-left text-xs font-semibold transition-all focus-within:ring-2 focus-within:ring-stone-400 ${edited === value ? 'border-stone-800 bg-stone-50/70 text-stone-900 shadow-2xs dark:border-stone-300 dark:bg-stone-800/80 dark:text-stone-100' : 'border-stone-200/90 bg-white text-stone-900 hover:border-stone-300 dark:border-stone-800 dark:bg-stone-900/60 dark:text-stone-50 dark:hover:border-stone-700'}`}>
                  <input className="sr-only" type="radio" name="download-content" checked={edited === value} onChange={() => { setChoice({ ...choice, edited: value }); setError(''); setFailedIds([]); filesRef.current = {}; setFiles({}) }} />
                  <span className="min-w-0 flex-1">{_('library.' + (value ? 'edited' : 'original'))}</span>
                  {edited === value && <svg aria-hidden="true" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" className="shrink-0"><circle cx="12" cy="12" r="10" /><path d="m9 12 2 2 4-4" /></svg>}
                </label>
              ))}
            </div>
          </fieldset>
        )}
        {edited && !batch && <p className="text-xs text-stone-500">{_('library.downloadEditedHint')}</p>}
        {rulesFailed && <div role="alert" className="space-y-2 text-sm text-red-600">
          <p>{_('library.downloadRulesFailed')}</p>
          <button type="button" onClick={() => { for (const query of ruleQueries) void query.refetch() }} className="underline">{_('common.retry')}</button>
        </div>}
        {preparing && activity && activityLabel && (
          <div role="status" aria-live="polite" className="space-y-2 rounded-xl border border-stone-200/90 bg-stone-50/80 p-3 dark:border-stone-800 dark:bg-stone-900/70">
            <div className="flex items-center justify-between gap-2 text-xs">
              <span className="flex min-w-0 items-center gap-2 font-medium text-stone-700 dark:text-stone-200">
                <svg aria-hidden="true" className="h-3.5 w-3.5 shrink-0 animate-spin text-stone-500 dark:text-stone-400" viewBox="0 0 24 24" fill="none">
                  <circle className="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" strokeWidth="3" />
                  <path className="opacity-85" fill="currentColor" d="M4 12a8 8 0 0 1 8-8v3a5 5 0 0 0-5 5H4Z" />
                </svg>
                <span className="truncate">{activityLabel}</span>
              </span>
              {activityDetail && (
                <span className="shrink-0 tabular-nums text-stone-500 dark:text-stone-400">{activityDetail}</span>
              )}
            </div>
            <div className="h-1.5 w-full overflow-hidden rounded-full bg-stone-200/80 dark:bg-stone-800">
              {downloadPercent !== null ? (
                <div
                  className="h-full rounded-full bg-stone-800 transition-[width] duration-150 ease-out dark:bg-stone-200"
                  style={{ width: `${downloadPercent}%` }}
                />
              ) : (
                <div className="h-full w-full animate-pulse rounded-full bg-stone-400/70 dark:bg-stone-500/70" />
              )}
            </div>
          </div>
        )}
        {failureCount > 0 && <p role="status" className="text-sm text-stone-600 dark:text-stone-300">{_('library.downloadBatchResult', { succeeded: successCount, failed: failureCount })}</p>}
        {error && <p role="alert" className="text-sm text-red-600">{error}</p>}
      </div>
    </Modal>
  )
}

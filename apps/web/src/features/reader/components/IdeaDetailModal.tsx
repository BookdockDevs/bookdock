import { useState } from 'react'

import { useQueryClient } from '@tanstack/react-query'
import { useNavigate } from '@tanstack/react-router'

import type { AnnotationUpdateReq } from '@bookdock/shared'

import ConfirmDialog from '@/components/ui/ConfirmDialog'
import Modal from '@/components/ui/Modal'
import QueryErrorState from '@/components/ui/QueryErrorState'
import { buildAnnotationCopyText } from '@/features/reader/lib/annotation-text'
import type { ReaderReturn } from '@/features/reader/reader-return'
import { useReaderState } from '@/features/reader/state/reader-state'
import { catalogBookTarget } from '@/features/reading-data/catalog-navigation'
import { useTranslation } from '@/hooks/useTranslation'
import { getUserErrorMessage, getUserErrorNotification } from '@/lib/error-message'
import { notify } from '@/lib/notifications'

import { cn } from '@/lib/utils'

import { useLocalReader } from '../../reading-data/reader-source-context'
import { useAnnotations, useDeleteAnnotation, useUpdateAnnotation } from '../hooks/useAnnotations'
import { useIdeaAction, useIdeaComposer, useIdeaDiscussion } from '../hooks/useIdeas'
import { ChevronLeftIcon, QuoteLeftIcon } from './annotation-icons'
import AnnotationInlineEditor from './AnnotationInlineEditor'
import IdeaDetailCard from './IdeaDetailCard'
import IdeaDiscussionPanel from './IdeaDiscussionPanel'
import type { IdeaEntry } from './IdeaOverlay'
import ShareCardDialog from './share/ShareCardDialog'

/**
 * The reader's idea detail card (author + note + quote + like/comment counts +
 * discussion thread), mounted in a centered modal. Reading-theme variables are
 * scoped to this subtree so the shared card renders identically without any
 * reader-file changes.
 */
export default function IdeaDetailModal({ ideaId, bookVersionId, title, onClose, onShare, onEdit, onDelete, initialTab, focusCommentId, theme = 'reader', sourceAvailable = true, readerReturn, onBeforeReaderNavigate }: {
  ideaId: string
  bookVersionId: string
  title: string
  onClose: () => void
  onShare?: (entry: IdeaEntry) => void
  onEdit?: (entry: IdeaEntry) => void
  onDelete?: (entry: IdeaEntry) => void
  initialTab?: 'comments' | 'likes'
  focusCommentId?: string
  sourceAvailable?: boolean
  theme?: 'reader' | 'app'
  readerReturn?: ReaderReturn
  onBeforeReaderNavigate?: () => void
}) {
  const _ = useTranslation()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const local = useLocalReader()
  const [editing, setEditing] = useState(false)
  const [editError, setEditError] = useState<string | null>(null)
  const [confirmDelete, setConfirmDelete] = useState(false)
  const shareTarget = useReaderState((s) => s.shareTarget)
  const setShareTarget = useReaderState((s) => s.setShareTarget)
  const annotations = useAnnotations(bookVersionId, { enabled: !!local })
  const discussion = useIdeaDiscussion(ideaId, bookVersionId)
  const composer = useIdeaComposer(bookVersionId, !local && !onEdit && editing)
  const updateAnnotation = useUpdateAnnotation(bookVersionId)
  const deleteAnnotation = useDeleteAnnotation(bookVersionId)
  const source = local ? annotations : discussion
  const likeAction = useIdeaAction(ideaId, bookVersionId)
  const modalVariant = theme === 'reader' ? 'reader' : 'default'
  if (source.isPending) {
    return (
      <Modal title={title} onClose={onClose} closeLabel={_('library.close')} variant={modalVariant} size="xl" centered>
        <div role="status" className="h-48 animate-pulse rounded-xl bg-stone-500/10" />
      </Modal>
    )
  }
  if (source.isError || !source.data) {
    return (
      <Modal title={title} onClose={onClose} closeLabel={_('library.close')} variant={modalVariant} size="xl" centered>
        <QueryErrorState isRetrying={source.isFetching} onRetry={() => void source.refetch()} />
      </Modal>
    )
  }
  const idea = discussion.data?.data.idea
  const annotation = local ? annotations.data?.data.find((item) => item.id === ideaId && item.type === 'note') : idea?.annotation
  if (!annotation) return (
    <Modal title={title} onClose={onClose} closeLabel={_('library.close')} variant={modalVariant}>
      <QueryErrorState isRetrying={source.isFetching} onRetry={() => void source.refetch()} />
    </Modal>
  )
  const entry: IdeaEntry = local ? {
    annotation, own: true, locationAvailable: sourceAvailable && annotation.locationAvailable !== false,
  } : {
    annotation, authorId: idea!.author.id, authorName: idea!.author.name,
    authorAvatarKey: idea!.author.avatarKey, own: idea!.own, canDelete: idea!.canDelete,
    liked: idea!.liked, likeCount: idea!.likeCount, commentCount: idea!.commentCount,
    locationAvailable: sourceAvailable && idea!.locationAvailable !== false,
  }
  const jumpHref = entry.locationAvailable ? `/books/${encodeURIComponent(bookVersionId)}?annotation=${encodeURIComponent(annotation.id)}` : null
  const jumpTarget = catalogBookTarget({ id: bookVersionId, ref: local?.ref, sourceUnavailable: false })
  const effectiveOnShare = onShare ?? (entry.own ? (item: IdeaEntry) => {
    setShareTarget({
      text: item.annotation.text,
      chapter: item.annotation.chapter,
      note: item.annotation.note ?? undefined,
      createdAt: item.annotation.createdAt,
    })
  } : undefined)
  const effectiveOnEdit = onEdit ?? (!local && entry.own ? () => {
    setEditError(null)
    setEditing(true)
  } : undefined)
  const effectiveOnDelete = onDelete ?? (!local && (entry.own || entry.canDelete) ? () => {
    setConfirmDelete(true)
  } : undefined)

  function handleSaveEdit(value: string, visibility?: 'private' | 'shared', files?: Pick<AnnotationUpdateReq, 'imageIds' | 'draftId'>) {
    if (!annotation || updateAnnotation.isPending) return
    setEditError(null)
    updateAnnotation.mutate({
      id: annotation.id,
      body: { note: value, visibility, ...files },
    }, {
      onSuccess: () => {
        setEditing(false)
        void queryClient.invalidateQueries({ queryKey: ['archive'] })
      },
      onError: (error) => {
        setEditError(getUserErrorMessage(error, _, 'annotation.editSaveFailed'))
      },
    })
  }

  function handleConfirmDelete() {
    if (!annotation || deleteAnnotation.isPending) return
    deleteAnnotation.mutate(annotation.id, {
      onSuccess: () => {
        setConfirmDelete(false)
        void queryClient.invalidateQueries({ queryKey: ['archive'] })
        notify.success({ key: 'annotation.ideaDeleted' })
        onClose()
      },
      onError: (error) => notify.error(getUserErrorNotification(error, 'annotation.deleteFailed')),
    })
  }

  return (
    <>
      <Modal title={title} onClose={onClose} closeLabel={_('library.close')} variant={modalVariant} size="xl" centered hideHeader contentClassName="!flex-none !overflow-hidden !p-0">
        <div className="flex min-h-0 max-h-[calc(100dvh-2rem)] flex-col overflow-hidden">
          {editing ? (
            <div className="flex min-h-0 flex-1 flex-col">
              <div className={cn(
                'flex shrink-0 items-center gap-2 border-b border-stone-200/40 px-3 pt-3 pb-2 dark:border-stone-800/40',
                theme === 'reader' ? 'bg-[var(--bd-read-bg)]' : 'bg-white dark:bg-stone-900',
              )}>
                <button
                  type="button"
                  disabled={updateAnnotation.isPending}
                  onClick={() => { setEditing(false); setEditError(null) }}
                  title={_('common.back')}
                  aria-label={_('common.back')}
                  className={cn(
                    '-ml-1 flex h-8 w-8 shrink-0 items-center justify-center rounded-full transition-colors hover:bg-stone-500/10 hover:text-current cursor-pointer disabled:opacity-40',
                    theme === 'reader' ? 'text-[var(--bd-read-sub)]' : 'text-stone-500 dark:text-stone-400',
                  )}
                >
                  <ChevronLeftIcon />
                </button>
                <span className="truncate text-sm font-semibold">{_('annotation.editNote')}</span>
              </div>
              <div className="min-h-0 flex-1 overflow-y-auto reader-scrollbar px-5 py-4 space-y-4">
                {annotation.text?.trim() && (
                  <div className="rounded-xl border border-stone-200/50 bg-stone-500/[0.04] p-3 text-left dark:border-stone-800/50 dark:bg-stone-500/[0.08]">
                    <div className={cn('flex items-center gap-1.5', theme === 'reader' ? 'text-[var(--bd-read-sub)]' : 'text-stone-500 dark:text-stone-400')}>
                      <QuoteLeftIcon height={13} />
                    </div>
                    <p className={cn('mt-1.5 line-clamp-3 whitespace-pre-wrap text-sm leading-6', theme === 'reader' ? 'text-[var(--bd-read-sub)]' : 'text-stone-500 dark:text-stone-400')}>
                      {annotation.text}
                    </p>
                  </div>
                )}
                <div className={cn(
                  'rounded-xl border p-3.5',
                  theme === 'reader'
                    ? 'border-[var(--bd-read-accent)]/35 bg-stone-500/[0.03]'
                    : 'border-stone-200/80 bg-stone-50/60 dark:border-stone-800 dark:bg-stone-900/50',
                )}>
                  <AnnotationInlineEditor
                    saving={updateAnnotation.isPending}
                    error={editError}
                    initial={annotation.note ?? ''}
                    placeholder={_('annotation.notePlaceholder')}
                    onSave={handleSaveEdit}
                    bookVersionId={!local ? bookVersionId : undefined}
                    targetId={annotation.id}
                    initialImages={annotation.images}
                    initialVisibility={annotation.visibility ?? 'private'}
                    visibilityEligible={composer.data?.data.eligible}
                    sourceReadable={composer.data?.data.sourceReadable}
                    onCancel={() => { setEditing(false); setEditError(null) }}
                    theme={theme}
                    closeOnOutsideClick={false}
                    minRows={4}
                    className="p-0"
                  />
                </div>
              </div>
            </div>
          ) : (
            <IdeaDetailCard
              detail={entry}
              liked={entry.liked}
              privateNote={!!local}
              theme={theme}
              surface
              onBack={onClose}
              onJump={jumpHref ? () => {
                onBeforeReaderNavigate?.()
                if (local) {
                  void navigate({ to: jumpTarget.to, params: jumpTarget.params, search: { annotation: annotation.id } })
                } else if (readerReturn) {
                  void navigate({ to: jumpTarget.to, params: jumpTarget.params, search: { annotation: annotation.id }, state: (previous) => ({ ...previous, readerReturn }) })
                } else {
                  window.location.assign(jumpHref)
                }
              } : undefined}
              onToggleLike={local ? undefined : () => likeAction.mutate({ type: 'like', liked: !entry.liked }, {
                onSuccess: () => void queryClient.invalidateQueries({ queryKey: ['archive'] }),
                onError: (error) => notify.error(getUserErrorNotification(error, 'comment.actionFailed')),
              })}
              onCopy={() => {
                const text = buildAnnotationCopyText(annotation, _('reader.bookmark'))
                if (!text) return
                void navigator.clipboard.writeText(text).then(
                  () => notify.success({ key: 'reader.copied' }),
                  () => notify.error({ key: 'reader.copyFailed' }),
                )
              }}
              onShare={effectiveOnShare}
              onEdit={effectiveOnEdit}
              onDelete={effectiveOnDelete}
            >
              {!local && idea && <IdeaDiscussionPanel
                ideaId={annotation.id}
                bookId={bookVersionId}
                detailLayout
                theme={theme}
                initialCommentCount={idea.commentCount}
                initialLikeCount={idea.likeCount}
                initialTab={initialTab}
                focusCommentId={focusCommentId}
                createdAt={annotation.createdAt}
                editedAt={annotation.editedAt}
              />}
            </IdeaDetailCard>
          )}
        </div>
      </Modal>
      {confirmDelete && (
        <ConfirmDialog
          title={_('archive.deleteIdeaTitle')}
          message={_('archive.deleteIdeaMessage')}
          confirmLabel={_('reader.delete')}
          confirmVariant="danger"
          confirmDisabled={deleteAnnotation.isPending}
          onClose={() => { if (!deleteAnnotation.isPending) setConfirmDelete(false) }}
          onConfirm={handleConfirmDelete}
        />
      )}
      {!onShare && shareTarget && (
        <ShareCardDialog bookId={bookVersionId} fallbackTitle={title} />
      )}
    </>
  )
}

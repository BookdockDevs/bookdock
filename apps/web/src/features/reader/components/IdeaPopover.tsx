import { useState } from 'react'
import { Link } from '@tanstack/react-router'

import type { ContentFile } from '@bookdock/shared'

import ContentImagePreview from '@/features/content-files/components/ContentImagePreview'
import { useContentImages } from '@/features/content-files/hooks/useContentImages'
import { useTranslation } from '@/hooks/useTranslation'

import type { SelectionInfo } from '../types'
import {
  ArrowUpRightIcon,
  BulbIcon,
  CloseIcon,
  CopyIcon,
  PencilIcon,
  ShareIcon,
  TrashIcon,
} from './annotation-icons'
import { formatFullDateTime, formatRelativeTime } from './format-relative-time'
import type { IdeaEntry } from './IdeaOverlay'
import SelectionUtilityPopup from './SelectionUtilityPopup'

const MAX_PREVIEW_IMAGES = 3

interface IdeaPopoverProps {
  target: SelectionInfo
  entry: IdeaEntry
  local: boolean
  onEdit: (entry: IdeaEntry) => void
  onCopy: (entry: IdeaEntry) => void
  onShare: (entry: IdeaEntry) => void
  onDelete: (entry: IdeaEntry) => void
  onWriteOwnIdea: () => void
  onOpenDetail: (entry: IdeaEntry) => void
  onClose: () => void
}

function GlobeIcon({ size = 12 }: { size?: number }) {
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
      <circle cx="12" cy="12" r="10" />
      <path d="M2 12h20" />
      <path d="M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z" />
    </svg>
  )
}

function SmallChevronRight() {
  return (
    <svg
      width="12"
      height="12"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2.2"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <path d="m9 18 6-6-6-6" />
    </svg>
  )
}

function PopoverImageStrip({
  images: sourceImages,
  onTapOverflow,
}: {
  images: ContentFile[]
  onTapOverflow: () => void
}) {
  const images = useContentImages(sourceImages)
  const [previewIndex, setPreviewIndex] = useState<number | null>(null)
  const [failedIds, setFailedIds] = useState<string[]>([])

  if (!images?.length) return null

  const visible = images.slice(0, MAX_PREVIEW_IMAGES)
  const overflowCount = Math.max(0, images.length - MAX_PREVIEW_IMAGES)

  return (
    <>
      <div className="flex items-center gap-2">
        {visible.map((image, index) => {
          const isOverflowSlot = overflowCount > 0 && index === visible.length - 1
          const failed = Boolean(image.resourceUnavailable || failedIds.includes(image.id))
          return (
            <button
              key={image.id}
              type="button"
              onClick={() => {
                if (isOverflowSlot) onTapOverflow()
                else if (!failed) setPreviewIndex(index)
              }}
              className="relative h-14 w-14 shrink-0 overflow-hidden rounded-lg border border-stone-500/15 bg-stone-500/10 cursor-pointer transition-opacity hover:opacity-90"
            >
              {failed ? (
                <span className="flex h-full w-full items-center justify-center text-[10px] text-[var(--bd-read-sub)]">
                  !
                </span>
              ) : (
                <img
                  src={image.url || undefined}
                  alt={image.name}
                  loading="lazy"
                  decoding="async"
                  className="h-full w-full object-cover"
                  onError={() => setFailedIds((prev) => (prev.includes(image.id) ? prev : [...prev, image.id]))}
                />
              )}
              {isOverflowSlot && (
                <span className="absolute inset-0 flex items-center justify-center bg-black/45 text-xs font-semibold tabular-nums text-white">
                  +{overflowCount}
                </span>
              )}
            </button>
          )
        })}
      </div>
      {previewIndex !== null && (
        <ContentImagePreview
          images={images}
          initialIndex={previewIndex}
          onClose={() => setPreviewIndex(null)}
        />
      )}
    </>
  )
}

export function IdeaPopover({
  target,
  entry,
  local,
  onEdit,
  onCopy,
  onShare,
  onDelete,
  onWriteOwnIdea,
  onOpenDetail,
  onClose,
}: IdeaPopoverProps) {
  const _ = useTranslation()

  const noteBody = (entry.annotation.note ?? '').trim()
  const images = entry.annotation.images ?? []
  const isLongText = noteBody.length > 105 || noteBody.split('\n').length > 4
  const hasExtraImages = images.length > MAX_PREVIEW_IMAGES
  const likeCount = entry.likeCount ?? 0
  const commentCount = entry.commentCount ?? 0
  const isShared = !local && (entry.annotation.visibility === 'shared' || likeCount > 0 || commentCount > 0)
  const showDetailRow = isShared || isLongText || hasExtraImages
  const timestamp = entry.annotation.updatedAt || entry.annotation.createdAt
  const detailText =
    likeCount > 0 || commentCount > 0
      ? _('annotation.popoverStats', { likes: likeCount, comments: commentCount })
      : _('annotation.viewDetail')

  return (
    <SelectionUtilityPopup
      title={_('annotation.idea')}
      kind="idea"
      target={target}
      maxWidth={300}
      minHeight={0}
      maxHeight={360}
      onClose={onClose}
    >
      <div className="flex h-9 shrink-0 items-center gap-1.5 border-b border-[var(--bd-read-accent)]/35 px-3">
        <div className="flex min-w-0 items-center gap-1.5 text-xs text-[var(--bd-read-sub)]">
          {!entry.own ? (
            <>
              {entry.authorName &&
                (entry.authorId ? (
                  <Link
                    to="/profile"
                    search={{ userId: entry.authorId }}
                    onClick={(event) => event.stopPropagation()}
                    className="truncate font-semibold text-[var(--bd-read-text)] hover:underline"
                  >
                    {entry.authorName}
                  </Link>
                ) : (
                  <span className="truncate font-semibold text-[var(--bd-read-text)]">{entry.authorName}</span>
                ))}
              {timestamp > 0 && (
                <>
                  <span className="opacity-60">·</span>
                  <span
                    title={formatFullDateTime(_, timestamp)}
                    className="shrink-0 opacity-75"
                  >
                    {formatRelativeTime(_, timestamp)}
                  </span>
                </>
              )}
            </>
          ) : (
            <>
              <span className="text-amber-500 dark:text-amber-400">
                <BulbIcon size={14} />
              </span>
              <span className="truncate font-medium text-[var(--bd-read-text)]">{_('annotation.idea')}</span>
            </>
          )}
        </div>

        <div className="ml-auto flex shrink-0 items-center gap-0.5">
          <button
            type="button"
            onClick={() => onOpenDetail(entry)}
            title={_('annotation.openIdeaDetail')}
            aria-label={_('annotation.openIdeaDetail')}
            className="flex h-6 w-6 items-center justify-center rounded-full text-[var(--bd-read-sub)] opacity-75 transition-all hover:bg-stone-500/10 hover:text-[var(--bd-read-text)] hover:opacity-100 cursor-pointer"
          >
            <ArrowUpRightIcon size={13} />
          </button>

          <button
            type="button"
            onClick={onClose}
            title={_('library.close')}
            aria-label={_('library.close')}
            className="flex h-6 w-6 items-center justify-center rounded-full text-[var(--bd-read-sub)] opacity-75 transition-all hover:bg-stone-500/10 hover:text-[var(--bd-read-text)] hover:opacity-100 cursor-pointer"
          >
            <CloseIcon size={14} />
          </button>
        </div>
      </div>

      <div className="flex flex-col gap-2 px-3.5 pt-3 pb-2">
        {noteBody && (
          <p className="whitespace-pre-wrap text-sm leading-relaxed text-[var(--bd-read-text)] line-clamp-5 select-text">
            {noteBody}
          </p>
        )}

        {images.length > 0 && (
          <PopoverImageStrip
            images={images}
            onTapOverflow={() => onOpenDetail(entry)}
          />
        )}
      </div>

      {entry.own ? (
        <div className="flex flex-col px-3 pb-2">
          <div className="flex items-center gap-1">
            {timestamp > 0 && (
              <span
                title={formatFullDateTime(_, timestamp)}
                className="px-0.5 text-xs text-[var(--bd-read-sub)] opacity-65"
              >
                {formatRelativeTime(_, timestamp)}
              </span>
            )}

            <div className="ml-auto flex items-center gap-0.5">
              <button
                type="button"
                onClick={() => onEdit(entry)}
                title={_('annotation.editNote')}
                aria-label={_('annotation.editNote')}
                className="flex h-7 w-7 items-center justify-center rounded-full text-[var(--bd-read-sub)] opacity-70 transition-all hover:bg-stone-500/10 hover:text-[var(--bd-read-text)] hover:opacity-100 cursor-pointer [&>svg]:h-3.5 [&>svg]:w-3.5"
              >
                <PencilIcon />
              </button>
              {noteBody && (
                <button
                  type="button"
                  onClick={() => onCopy(entry)}
                  title={_('annotation.copy')}
                  aria-label={_('annotation.copy')}
                  className="flex h-7 w-7 items-center justify-center rounded-full text-[var(--bd-read-sub)] opacity-70 transition-all hover:bg-stone-500/10 hover:text-[var(--bd-read-text)] hover:opacity-100 cursor-pointer"
                >
                  <CopyIcon size={14} />
                </button>
              )}
              <button
                type="button"
                onClick={() => onShare(entry)}
                title={_('annotation.share')}
                aria-label={_('annotation.share')}
                className="flex h-7 w-7 items-center justify-center rounded-full text-[var(--bd-read-sub)] opacity-70 transition-all hover:bg-stone-500/10 hover:text-[var(--bd-read-text)] hover:opacity-100 cursor-pointer"
              >
                <ShareIcon size={14} />
              </button>
              <button
                type="button"
                onClick={() => onDelete(entry)}
                title={_('reader.delete')}
                aria-label={_('reader.delete')}
                className="flex h-7 w-7 items-center justify-center rounded-full text-[var(--bd-read-sub)] opacity-70 transition-all hover:bg-red-500/10 hover:text-red-500 hover:opacity-100 cursor-pointer"
              >
                <TrashIcon size={14} />
              </button>
            </div>
          </div>

          {showDetailRow && (
            <div className="mt-1.5 flex items-center justify-between gap-2 border-t border-[var(--bd-read-accent)]/25 pt-1.5 text-xs text-[var(--bd-read-sub)]">
              <button
                type="button"
                onClick={() => onOpenDetail(entry)}
                className="flex min-w-0 items-center gap-1.5 px-0.5 transition-colors hover:text-[var(--bd-read-text)] cursor-pointer"
              >
                {isShared && <GlobeIcon size={12} />}
                <span className="truncate">{detailText}</span>
                <SmallChevronRight />
              </button>
            </div>
          )}
        </div>
      ) : (
        <div className="flex items-center justify-between gap-2 border-t border-[var(--bd-read-accent)]/25 px-3.5 py-2 text-xs">
          <button
            type="button"
            onClick={onWriteOwnIdea}
            className="flex items-center gap-1.5 font-medium text-[var(--bd-read-primary)] transition-opacity hover:opacity-80 cursor-pointer [&>svg]:h-3.5 [&>svg]:w-3.5"
          >
            <PencilIcon />
            <span>{_('annotation.writeMyIdea')}</span>
          </button>

          <button
            type="button"
            onClick={() => onOpenDetail(entry)}
            className="flex items-center gap-1 text-[var(--bd-read-sub)] transition-colors hover:text-[var(--bd-read-text)] cursor-pointer"
          >
            <span>{detailText}</span>
            <SmallChevronRight />
          </button>
        </div>
      )}
    </SelectionUtilityPopup>
  )
}

import { useState } from 'react'

import BookCover, { BOOK_COVER_RADIUS_SMALL } from '@/features/library/components/BookCover'

import type { ClientReadingBookView } from '@bookdock/shared'

interface StatsBookCoverProps {
  item: ClientReadingBookView
}

export default function StatsBookCover({ item }: StatsBookCoverProps) {
  const [error, setError] = useState(false)

  if (item.ref) return <BookCover book={{ ref: item.ref, id: item.bookId, title: item.title, coverKey: item.coverKey, coverPaletteId: item.coverPaletteId, coverPaletteKey: item.coverPaletteKey }} className="h-14 w-10 shrink-0" size="sm" />

  if (item.coverKey && !error) {
    return (
      <img
        src={`/api/v1/books/${item.bookId}/cover?v=${encodeURIComponent(item.coverKey)}`}
        alt={item.title}
        className={`h-14 w-10 shrink-0 ${BOOK_COVER_RADIUS_SMALL} border border-black/8 object-cover text-transparent dark:border-white/10`}
        onError={() => setError(true)}
        decoding="async"
        loading="lazy"
      />
    )
  }

  const initial = item.title.trim().match(/[\p{L}\p{N}]/u)?.[0]?.toUpperCase() ?? '?'
  return (
    <div className={`flex h-14 w-10 shrink-0 items-center justify-center ${BOOK_COVER_RADIUS_SMALL} border border-black/8 bg-stone-100 text-stone-500 dark:border-white/10 dark:bg-stone-800 dark:text-stone-400`}>
      <span className="select-none font-serif text-base font-medium opacity-90">{initial}</span>
    </div>
  )
}

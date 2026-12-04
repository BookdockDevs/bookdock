import { useLayoutEffect, useState } from 'react'
import { useQuery } from '@tanstack/react-query'

import BookCoverImage from '../library/components/BookCoverImage'
import type { BookCoverProps } from '../library/components/BookCoverImage'
import { localLibraryRepository } from '../local-library/repository'
import { catalogQueryKey } from './catalog'
import { useLocalCatalog } from './catalog-source-context'
import { localCoverPoolKey, peekLocalCoverUrl, releaseLocalCoverUrl, retainLocalCoverUrl } from './local-cover-url-pool'

export default function SourceBookCover(props: BookCoverProps) {
  const ref = props.book.ref!
  const source = useLocalCatalog()
  const poolKey = localCoverPoolKey(ref)
  const cover = useQuery({
    networkMode: 'always',
    staleTime: Infinity,
    queryKey: catalogQueryKey(ref.scope, 'cover', [ref.bookId, props.book.clientVersion]),
    queryFn: async ({ signal }) => {
      const blob = await (source ? source.operations.getCover(ref) : localLibraryRepository.getCover(ref))
      signal.throwIfAborted()
      return blob
    },
  })
  const pooledUrl = peekLocalCoverUrl(poolKey, cover.data)
  const [lease, setLease] = useState<{ blob: Blob; url: string } | null>(null)
  useLayoutEffect(() => {
    const blob = cover.data
    if (!blob) { setLease(null); return }
    const url = retainLocalCoverUrl(poolKey, blob)
    setLease((current) => (current?.blob === blob && current.url === url ? current : { blob, url }))
    return () => releaseLocalCoverUrl(poolKey, url)
  }, [poolKey, cover.data])
  const coverSrc = pooledUrl ?? (cover.data && lease?.blob === cover.data ? lease.url : null)
  return <BookCoverImage {...props} coverSrc={coverSrc} />
}

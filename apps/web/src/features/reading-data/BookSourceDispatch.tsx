import { lazy, Suspense } from 'react'
import { useParams } from '@tanstack/react-router'

import ReaderPending, { ReaderOpeningIndicatorProvider } from '@/features/reader/components/ReaderPending'
import ContentEditorPending from '@/features/content-editor/components/ContentEditorPending'
import { useRouteBookIsLocal } from './reader-repository'

const Reader = lazy(() => import('@/features/reader/Reader'))
const LocalReaderRoute = lazy(() => import('@/features/local-library/LocalReaderRoute'))
const LocalCatalogProvider = lazy(() => import('@/features/local-library/LocalCatalogProvider'))
const ContentEditorPage = lazy(() => import('@/features/content-editor/ContentEditorPage'))

/**
 * Single-route source dispatch: the route id resolves against the device
 * vault, and the matching surface renders. Both branches stay lazily loaded so
 * remote readers never pull the vault bundle and vice versa.
 */
export function BookReaderDispatch() {
  const { id } = useParams({ strict: false }) as { id: string }
  const accountPinned = new URLSearchParams(window.location.search).has('account')
  const { data: isLocal, isPending } = useRouteBookIsLocal(accountPinned ? undefined : id)
  return (
    <ReaderOpeningIndicatorProvider key={id}>
      {!accountPinned && isPending ? <ReaderPending /> : (
        <Suspense fallback={<ReaderPending />}>
          {isLocal ? <LocalReaderRoute /> : <Reader />}
        </Suspense>
      )}
    </ReaderOpeningIndicatorProvider>
  )
}

export function BookEditorDispatch() {
  const { id } = useParams({ strict: false }) as { id: string }
  const { data: isLocal, isPending } = useRouteBookIsLocal(id)
  if (isPending) return <ContentEditorPending />
  const page = <Suspense fallback={<ContentEditorPending />}><ContentEditorPage /></Suspense>
  if (!isLocal) return page
  return (
    <Suspense fallback={<ContentEditorPending />}>
      <LocalCatalogProvider>{page}</LocalCatalogProvider>
    </Suspense>
  )
}

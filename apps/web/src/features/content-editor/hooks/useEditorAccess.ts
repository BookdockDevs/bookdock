import { useQuery } from '@tanstack/react-query'
import { useLocalCatalog } from '@/features/reading-data/catalog-source-context'
import { useEffect, useRef, useState } from 'react'
import { useAuthStore, getAuthSessionRevision } from '@/stores/auth.store'
import { fetchEditorAccess, type ManagedEditorTarget } from './useEditorContent'

export function useEditorAccess(bookId: string, revisionId: string | null | undefined, target?: ManagedEditorTarget, enabled = true) {
  const local = useLocalCatalog()
  const deviceKey = local ? `local:${JSON.stringify(local.scope)}:${bookId}` : null
  const device = useQuery({
    queryKey: ['content-editor', deviceKey, 'access', revisionId],
    queryFn: () => local!.operations.editorAccess({ scope: local!.scope, bookId }, revisionId!),
    enabled: Boolean(local && enabled && revisionId), networkMode: 'always',
    placeholderData: (previous, query) => query?.queryKey[1] === deviceKey ? previous : undefined,
  })
  const account = useAuthStore((state) => state.user?.id ?? null)
  const role = useAuthStore((state) => state.user?.role ?? null)
  const targetKey = JSON.stringify(target ?? null)
  const scope = JSON.stringify([account, role, getAuthSessionRevision(), bookId, targetKey, enabled])
  const identity = JSON.stringify([scope, revisionId])
  const [result, setResult] = useState<{ identity: string; scope: string; status: 'allowed' | 'error' } | null>(null)
  const accountEpoch = useRef(0)
  useEffect(() => {
    let active = true
    const session = getAuthSessionRevision()
    const epoch = accountEpoch.current
    if (local || !enabled || !account || !revisionId) return () => { active = false }
    const actualTarget = JSON.parse(targetKey) as ManagedEditorTarget | null
    void fetchEditorAccess(bookId, actualTarget ?? undefined).then(({ data }) => {
      if (active && epoch === accountEpoch.current && session === getAuthSessionRevision()) setResult({ identity, scope, status: data.revisionId === revisionId ? 'allowed' : 'error' })
    }).catch(() => { if (active && epoch === accountEpoch.current && session === getAuthSessionRevision()) setResult({ identity, scope, status: 'error' }) })
    return () => { active = false }
  }, [account, bookId, revisionId, targetKey, scope, identity, enabled, local])
  useEffect(() => {
    const onStorage = (event: StorageEvent) => {
      if (!local && event.key === 'bd-user') { accountEpoch.current++; setResult({ identity, scope, status: 'error' }) }
    }
    window.addEventListener('storage', onStorage)
    return () => window.removeEventListener('storage', onStorage)
  }, [identity, local, scope])
  if (local) return device.isPlaceholderData ? 'rechecking' : device.isSuccess ? 'allowed' : device.isError ? 'error' : 'pending'
  if (!account) return 'error'
  if (result?.identity === identity) return result.status
  return result?.scope === scope && result.status === 'allowed' ? 'rechecking' : 'pending'
}

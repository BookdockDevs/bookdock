import type { TextReplacementRes, TocRuleListRes } from '@bookdock/shared'

import { apiGet } from '@/api/client'
import { localLibraryRepository, type LocalLibraryRepository } from '@/features/local-library/repository'
import { getAuthSessionRevision, useAuthStore } from '@/stores/auth.store'

type Lists = { 'toc-rules': TocRuleListRes; replacements: { data: TextReplacementRes[] } }
export type RuleList<K extends keyof Lists> = Lists[K] & { readOnly?: boolean }

export function ruleSession() {
  const account = useAuthStore.getState().user?.id
  const revision = getAuthSessionRevision()
  return {
    account,
    check(signal?: AbortSignal) {
      signal?.throwIfAborted()
      if (revision !== getAuthSessionRevision() || useAuthStore.getState().user?.id !== account) {
        throw new DOMException('Rule account changed', 'AbortError')
      }
    },
  }
}

function disconnected(error: unknown) {
  if (error instanceof DOMException) return error.name === 'TimeoutError'
  if (!(error instanceof Error)) return false
  if ('status' in error && error.status) return false
  return error instanceof TypeError
    || ('code' in error && error.code === 'NETWORK_ERROR')
}

export async function accountRules<K extends keyof Lists>(kind: K, account: string, signal: AbortSignal, repository = localLibraryRepository): Promise<RuleList<K>> {
  const session = ruleSession()
  if (account !== session.account) throw new DOMException('Rule account changed', 'AbortError')
  session.check(signal)
  let live: Lists[K]
  try {
    live = await apiGet<Lists[K]>('/' + kind, { signal, timeoutMs: 3500 })
  } catch (error) {
    if (!disconnected(error)) {
      if (error instanceof Error && 'status' in error && (error.status === 401 || error.status === 403)) {
        await repository.ruleSnapshot(account, kind, null).catch(() => {})
      }
      throw error
    }
    session.check(signal)
    const saved = await repository.ruleSnapshot<Lists[K]>(account, kind, undefined, signal)
    session.check(signal)
    if (!saved) throw error
    return { ...saved, readOnly: true }
  }
  session.check(signal)
  // Shared definitions and rules for other books are never promoted to offline globals.
  const snapshot = { ...live, data: live.data.filter((row) => row.mine && row.availability === 'user' && (!('bookId' in row) || row.bookId === null)) }
  await repository.ruleSnapshot(account, kind, snapshot, signal).catch(() => {})
  session.check(signal)
  return live
}

export async function rulesForTxtImport(repository: LocalLibraryRepository, vaultId: string, signal: AbortSignal) {
  const session = ruleSession()
  if (!session.account) {
    const rules = await repository.readTocRules(vaultId)
    session.check(signal)
    return rules.data
  }
  try {
    return (await accountRules('toc-rules', session.account, signal, repository)).data
  } catch (error) {
    session.check(signal)
    if (error instanceof DOMException && error.name === 'AbortError') throw error
    return []
  }
}

export async function deviceBookReplacements(repository: LocalLibraryRepository, vaultId: string, bookId: string, signal: AbortSignal) {
  const session = ruleSession()
  const vault = await repository.readReplacements(vaultId, bookId)
  session.check(signal)
  if (!session.account) return vault
  const own = vault.data.filter((row) => row.bookId === bookId)
  const account = await accountRules('replacements', session.account, signal, repository).catch(() => null)
  session.check(signal)
  if (!account) return { data: own }
  const overrides = await repository.accountOverrides(vaultId, bookId, session.account)
  session.check(signal)
  const globals = account.data.filter((row) => row.bookId === null).map((row) => ({
    ...row, hasOverride: overrides[row.id] !== undefined, effectiveEnabled: overrides[row.id] ?? row.enabled,
  }))
  return { data: [...globals, ...own], readOnly: account.readOnly }
}

import { useEffect, useRef, useState, useSyncExternalStore } from 'react'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { Outlet, useLocation, useNavigate } from '@tanstack/react-router'

import { AppShell } from '@/components/layout/AppShell'
import { Button } from '@/components/ui/Button'
import { ApiError, apiGet, UNAUTHORIZED_EVENT } from '@/api/client'
import { useInstanceInfo, useLogout, ME_QUERY_KEY } from '@/features/auth/hooks'
import { clearReaderTarget, pendingReaderTarget, readerTarget, rememberReaderTarget } from '@/features/auth/reader-return'
import { reportBrowserTimezone } from '@/features/auth/report-timezone'
import { personalOpeningQueryKey, readPersonalOpening } from '@/features/reading-data/remote-reader-opening'
import { useRouteBookIsLocal } from '@/features/reading-data/reader-repository'
import { VaultAvailabilityContext } from '@/features/reading-data/vault-availability'
import { isOfflineOrNetworkError } from '@/features/remote-cache/offline-sync'
import { libraryInviteParam, PENDING_INVITE_KEY } from '@/features/library/invite-link'
import { fetchCatalogHome, primeCatalogHome } from '@/features/library/catalog-home-bootstrap'
import { useTranslation } from '@/hooks/useTranslation'
import { isAccessRevocationError } from '@/lib/error-message'
import { getContentAccountScope, getSessionEpoch, onSessionScopeChange } from '@/lib/session-scope'
import { readStoredSettings } from '@/lib/settings-cache'
import { getAuthSessionRevision, useAuthStore } from '@/stores/auth.store'
import { useUiStore } from '@/stores/ui.store'
import type { MeRes } from '@bookdock/shared'

const PUBLIC_PATHS = ['/login', '/register', '/setup']
const GUEST_ALLOWED_CACHE_KEY = 'bd-instance-guest-allowed'

function readCachedGuestAllowed(): boolean {
  try {
    return typeof localStorage !== 'undefined' && localStorage.getItem(GUEST_ALLOWED_CACHE_KEY) === '1'
  } catch {
    return false
  }
}

function writeCachedGuestAllowed(allowed: boolean): void {
  try {
    if (typeof localStorage !== 'undefined') {
      localStorage.setItem(GUEST_ALLOWED_CACHE_KEY, allowed ? '1' : '0')
    }
  } catch {
    // Storage quota or private mode failures are non-fatal.
  }
}

/** `/library/+<code>` carries its own code, so it is public by prefix. */
function isPublicPath(pathname: string) {
  return PUBLIC_PATHS.includes(pathname) || pathname.startsWith('/library/')
}

function AppLoadingScreen() {
  const _ = useTranslation()
  return (
    <div
      role="status"
      aria-busy="true"
      aria-label={_('common.loading') || '加载中…'}
      className="flex min-h-screen items-center justify-center bg-stone-50 dark:bg-stone-950"
    >
      <div className="flex flex-col items-center gap-3">
        <div className="flex h-12 w-12 items-center justify-center rounded-2xl bg-white shadow-xs dark:bg-stone-900" aria-hidden="true">
          <svg
            viewBox="0 0 32 32"
            fill="none"
            className="h-6 w-6 animate-pulse text-stone-700 dark:text-stone-200"
          >
            <path d="M13.7 3.4C13.5 2.5 14.5 2.0 15.3 2.6C21.8 7.1 25.4 12.6 25.0 19.3C25.0 20.1 24.3 20.7 23.5 20.6C19.5 19.6 15.5 19.8 11.6 20.7C10.8 20.8 10.3 20.1 10.6 19.3C12.6 14.4 13.7 8.9 13.7 3.4Z" fill="currentColor" />
            <path d="M2.0 23.6C7.3 22.1 11.9 21.6 16.0 21.6C20.1 21.6 24.7 22.1 30.0 23.6C30.7 23.8 31.0 24.5 30.5 25.0C27.7 26.9 22.0 27.3 16.9 28.3C16.3 28.4 15.7 28.4 15.1 28.3C10.0 27.3 4.3 26.9 1.5 25.0C1.0 24.5 1.3 23.8 2.0 23.6Z" fill="currentColor" opacity="0.74" />
          </svg>
        </div>
      </div>
    </div>
  )
}

export function RootComponent() {
  const authUser = useAuthStore((s) => s.user)
  const queryClient = useQueryClient()
  const pathname = useLocation().pathname
  const pageSize = useUiStore((s) => s.libraryPageSize) || 24
  const showHidden = useUiStore((s) => s.revealHidden && s.revealHiddenUserId === authUser?.id)
  const [homeAttempt, setHomeAttempt] = useState<{ key: string; applied: boolean }>()
  const homeKey = authUser && pathname === '/' && !window.location.search
    ? JSON.stringify([authUser.id, getAuthSessionRevision(), pageSize, showHidden]) : undefined
  const waitingForHome = Boolean(
    homeKey
    && homeAttempt?.key !== homeKey
    && !queryClient.getQueryData(ME_QUERY_KEY)
    && (typeof navigator === 'undefined' || navigator.onLine !== false),
  )
  const instanceQuery = useInstanceInfo({ enabled: !waitingForHome })
  const instance = instanceQuery.data?.data
  useEffect(() => {
    if (instance?.initialized) {
      writeCachedGuestAllowed(Boolean(instance.allowGuestAccess))
    }
  }, [instance])
  useEffect(() => {
    if (!waitingForHome || !homeKey || !authUser) return
    let active = true
    const userId = authUser.id
    void fetchCatalogHome(queryClient, userId, pageSize, showHidden).then((home) => {
      if (!active || useAuthStore.getState().user?.id !== userId) return
      primeCatalogHome(queryClient, home)
      setHomeAttempt({ key: homeKey, applied: true })
    }).catch(() => {
      if (active) setHomeAttempt({ key: homeKey, applied: false })
    })
    return () => { active = false }
  }, [waitingForHome, homeKey, authUser, queryClient, pageSize, showHidden])
  // The device vault is available to signed-in users (even offline/unreachable)
  // and to guests when the instance enables guest access (live or cached).
  const cachedGuestAllowed = readCachedGuestAllowed()
  const vaultAllowed = authUser !== null || instance?.allowGuestAccess === true || (!instance && cachedGuestAllowed)
  if (waitingForHome) return <AppLoadingScreen />
  const bootstrapped = Boolean(homeKey && homeAttempt?.key === homeKey && homeAttempt.applied)
  return <VaultAvailabilityContext.Provider value={vaultAllowed}><RemoteRootComponent bootstrapped={bootstrapped} /></VaultAvailabilityContext.Provider>
}

function RemoteRootComponent({ bootstrapped }: { bootstrapped: boolean }) {
  const _ = useTranslation()
  const navigate = useNavigate()
  const location = useLocation()
  const queryClient = useQueryClient()
  const setAuth = useAuthStore((s) => s.setAuth)
  const clearAuth = useAuthStore((s) => s.clearAuth)
  const authUser = useAuthStore((s) => s.user)
  const logout = useLogout()
  const recoveringUnauthorizedSession = useRef(false)
  const pathname = location.pathname
  const currentReaderTarget = readerTarget(pathname, window.location.search)
  const search = new URLSearchParams(location.searchStr ?? window.location.search)
  const expectedAccount = currentReaderTarget ? search.get('account') : null
  const bookRouteMatch = /^\/books\/([\w-]{1,128})(?:\/editor)?$/.exec(pathname)
  const routeBookId = bookRouteMatch?.[1]
  const isLegadoLogin = pathname === '/login' && new URLSearchParams(window.location.search).get('legado') === '1'
  const isPublic = isPublicPath(pathname)
  const isLibraryInvite = pathname.startsWith('/library/')
  const shouldProbeSession = pathname === '/login' || isLibraryInvite || !isPublic

  const candidateBookId = search.has('account') ? undefined : routeBookId
  const localBookQuery = useRouteBookIsLocal(candidateBookId)
  const isLocalBook = localBookQuery.data === true
  const resolvingLocalBook = Boolean(candidateBookId) && localBookQuery.isPending
  const requestedLibraryId = pathname === '/' ? search.get('libraryId') : null
  const isDeviceSurface = isLocalBook
    || (pathname === '/' && !requestedLibraryId)
    || pathname === '/archive'
    || pathname === '/settings'

  const instanceQuery = useInstanceInfo()
  const instance = instanceQuery.data?.data
  const cachedGuestAllowed = readCachedGuestAllowed()
  const hasDeviceOfflineAuth = authUser !== null || instance?.allowGuestAccess === true || (!instance && cachedGuestAllowed)
  const epoch = useSyncExternalStore(onSessionScopeChange, getSessionEpoch)
  const readerBookId = currentReaderTarget && !window.location.search ? pathname.split('/').at(-1) : undefined
  const storedReaderUser = readerBookId && authUser && getContentAccountScope() === `u:${authUser.id}`
    && readStoredSettings(authUser.id) ? authUser.id : undefined

  // Session state comes from the cookie; /auth/me doubles as the guard probe.
  const meQuery = useQuery({
    queryKey: ME_QUERY_KEY,
    queryFn: ({ signal }) => apiGet<{ data: MeRes }>('/auth/me', signal),
    retry: false,
    // Guest injection is only reachable after initialization, so me is only
    // meaningful once the instance has a password user.
    enabled: shouldProbeSession && (Boolean(instance?.initialized) || !!storedReaderUser && !instance),
    refetchOnMount: bootstrapped ? false : 'always',
    staleTime: pathname === '/login' ? 0 : 60_000,
  })

  const currentMe = meQuery.data?.data
  const meUnavailable = meQuery.isError && !(meQuery.error instanceof ApiError && meQuery.error.status)
    && isOfflineOrNetworkError(meQuery.error)
  const instanceUnavailable = instanceQuery.isError && !(instanceQuery.error instanceof ApiError && instanceQuery.error.status)
    && isOfflineOrNetworkError(instanceQuery.error)
  const canResumeBeforeProbe = !!storedReaderUser && (!instance || instance.initialized)
    && (!instanceQuery.isError || instanceUnavailable) && (!meQuery.isError || meUnavailable)
    && (!currentMe || currentMe.guest !== true && currentMe.id === storedReaderUser)
  const localReader = useQuery({
    queryKey: personalOpeningQueryKey(epoch, storedReaderUser, readerBookId),
    queryFn: async ({ signal }) => {
      const opening = await readPersonalOpening(readerBookId!, storedReaderUser!)
      signal.throwIfAborted()
      return opening
    },
    enabled: !isLocalBook && canResumeBeforeProbe && (!instance || !currentMe || meUnavailable),
    networkMode: 'always',
    retry: false,
    gcTime: 0,
    staleTime: Infinity,
  })
  const provisionalReader = !isLocalBook && canResumeBeforeProbe && Boolean(localReader.data)

  useEffect(() => {
    const refreshAccount = (event: StorageEvent) => {
      const id = useAuthStore.getState().user?.id
      if (event.key === 'bd-user' && id && getContentAccountScope() !== `u:${id}`) {
        void queryClient.resetQueries({ queryKey: ME_QUERY_KEY, exact: true })
      }
    }
    window.addEventListener('storage', refreshAccount)
    return () => window.removeEventListener('storage', refreshAccount)
  }, [queryClient])

  useEffect(() => {
    const onUnauthorized = () => {
      if (isPublic || recoveringUnauthorizedSession.current) return
      recoveringUnauthorizedSession.current = true
      queryClient.removeQueries({ predicate: (query) => query.queryKey[0] !== 'auth' })
      void queryClient.resetQueries({ queryKey: ME_QUERY_KEY, exact: true })
      rememberReaderTarget(pathname, window.location.search)
      navigate({ to: '/login', replace: true })
    }
    window.addEventListener(UNAUTHORIZED_EVENT, onUnauthorized)
    return () => window.removeEventListener(UNAUTHORIZED_EVENT, onUnauthorized)
  }, [pathname, isPublic, navigate, queryClient])

  useEffect(() => {
    const me = meQuery.data?.data
    // Guests have no account to attach a timezone to, and the Legado facade
    // refuses them anyway.
    if (!me || me.guest === true) return
    void reportBrowserTimezone(me.id).catch(() => {})
  }, [meQuery.data])

  useEffect(() => {
    if (resolvingLocalBook) return
    if (storedReaderUser && meQuery.isError && isAccessRevocationError(meQuery.error)) {
      clearAuth()
      rememberReaderTarget(pathname, window.location.search)
      navigate({ to: '/login', replace: true })
      return
    }
    if (!instance) {
      if (storedReaderUser && currentMe && !meQuery.isFetching) {
        if (currentMe.guest === true) clearAuth()
        else if (currentMe.id !== storedReaderUser) setAuth(currentMe)
      }
      return
    }
    if (!instance.initialized) {
      // Setup is mandatory on first run: the instance always starts with an
      // owner account; guest access can be enabled by the owner afterwards.
      if (pathname !== '/setup') navigate({ to: '/setup' })
      return
    }
    if (pathname === '/setup') {
      navigate({ to: '/login' })
      return
    }
    const registrationMode = instance.registrationMode ?? (instance.allowRegistration ? 'open' : 'closed')
    if (pathname === '/register' && registrationMode === 'closed') {
      navigate({ to: '/login' })
      return
    }
    if (pathname === '/login') {
      if (meQuery.isPending || meQuery.isFetching) return
      const me = meQuery.isError ? undefined : meQuery.data?.data
      if (me) recoveringUnauthorizedSession.current = false
      if (me && me.guest !== true) {
        setAuth(me)
        if (isLegadoLogin) {
          clearReaderTarget()
          window.location.assign('/')
        } else {
          const pending = sessionStorage.getItem(PENDING_INVITE_KEY)
          if (pending) clearReaderTarget()
          const target = pending ? null : pendingReaderTarget()
          if (target) { window.location.assign(target); return }
          navigate(pending
            ? { to: '/library/$token', params: { token: libraryInviteParam(pending) }, replace: true }
            : { to: '/', replace: true })
        }
      } else clearAuth()
      return
    }
    if (isLibraryInvite) {
      if (meQuery.isPending || meQuery.isFetching) return
      const me = meQuery.isError ? undefined : meQuery.data?.data
      if (me && me.guest !== true) setAuth(me)
      else clearAuth()
      return
    }
    if (isPublic) return
    if (meQuery.isPending || meQuery.isFetching) return
    recoveringUnauthorizedSession.current = false
    const me = meQuery.isError ? undefined : meQuery.data?.data
    if (me && me.guest !== true) {
      recoveringUnauthorizedSession.current = false
      setAuth(me)
      if (currentReaderTarget && (!expectedAccount || expectedAccount === me.id)) clearReaderTarget()
      return
    }
    if (meUnavailable && canResumeBeforeProbe && (localReader.isPending || provisionalReader)) return
    if (meUnavailable && isDeviceSurface && hasDeviceOfflineAuth) return
    clearAuth()
    // No session: guests pass through only when guest access is enabled.
    if (!instance.allowGuestAccess || expectedAccount) {
      rememberReaderTarget(pathname, window.location.search)
      navigate({ to: '/login' })
    }
  }, [instance, pathname, currentReaderTarget, expectedAccount, isPublic, isLibraryInvite, isLegadoLogin, isLocalBook, isDeviceSurface, hasDeviceOfflineAuth, resolvingLocalBook, meQuery.isPending, meQuery.isFetching, meQuery.isError, meQuery.error, meQuery.data, currentMe, storedReaderUser, meUnavailable, canResumeBeforeProbe, localReader.isPending, provisionalReader, navigate, setAuth, clearAuth])

  if (expectedAccount && currentMe && currentMe.guest !== true && currentMe.id !== expectedAccount && !meQuery.isPending && !meQuery.isFetching) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-slate-50 p-6 dark:bg-slate-950">
        <div className="w-full max-w-md rounded-2xl border border-slate-200 bg-white p-7 dark:border-slate-800 dark:bg-slate-900">
          <h1 className="mb-3 text-xl font-semibold">{_('auth.extensionAccountMismatch')}</h1>
          <p className="mb-6 text-sm leading-6 text-slate-500">{_('auth.extensionAccountMismatchHint', { username: currentMe.username })}</p>
          <div className="flex flex-wrap gap-3">
            <Button disabled={logout.isPending} onClick={() => { rememberReaderTarget(pathname, window.location.search); logout.mutate() }}>{_('auth.switchAccount')}</Button>
            <Button variant="secondary" onClick={() => { clearReaderTarget(); void navigate({ to: '/' }) }}>{_('errors.backToLibrary')}</Button>
          </div>
        </div>
      </div>
    )
  }

  if (instanceQuery.isError && !instance && !(isDeviceSurface && hasDeviceOfflineAuth) && !(resolvingLocalBook && hasDeviceOfflineAuth) && !provisionalReader && !(canResumeBeforeProbe && localReader.isPending)) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-stone-50 p-4 dark:bg-stone-950">
        <div className="w-full max-w-sm rounded-2xl border border-stone-200 bg-white p-6 text-center shadow-sm dark:border-stone-800 dark:bg-stone-900">
          <p role="alert" className="mb-4 text-sm text-red-600 dark:text-red-400">{_('auth.instanceLoadFailed')}</p>
          <Button type="button" onClick={() => void instanceQuery.refetch()}>{_('auth.retry')}</Button>
        </div>
      </div>
    )
  }

  const instanceBlocked = instanceQuery.isError || instanceQuery.fetchStatus === 'paused' || instanceQuery.failureCount > 0
  const meBlocked = meQuery.isError || meQuery.fetchStatus === 'paused' || meQuery.failureCount > 0
  const deviceOfflineReady = isDeviceSurface && hasDeviceOfflineAuth

  let ready = false
  if (isLocalBook && hasDeviceOfflineAuth) {
    ready = true
  } else if (instance) {
    if (!instance.initialized) {
      ready = pathname === '/setup'
    } else if (isPublic) {
      const registrationMode = instance.registrationMode ?? (instance.allowRegistration ? 'open' : 'closed')
      ready = pathname !== '/setup'
        && !(pathname === '/register' && registrationMode === 'closed')
        && !(pathname === '/login' && (meQuery.isPending || meQuery.isFetching || (meQuery.data && meQuery.data.data.guest !== true)))
    } else if (meQuery.isPending) {
      // Only the initial probe may withhold the shell. `isFetching` also covers
      // background refetches (focus, reconnect, identity invalidation) and those
      // must not tear down the outlet: unmounting and remounting the reader
      // reads as the tool icons disappearing and growing back.
      ready = deviceOfflineReady && meBlocked
    } else if (meQuery.data && !meQuery.isError) {
      ready = true
    } else {
      ready = (deviceOfflineReady && meUnavailable) || instance.allowGuestAccess
    }
  } else if (deviceOfflineReady && instanceBlocked) {
    ready = true
  }
  // `setAuth` runs in an effect, so a deep link can paint one frame with
  // `authUser === null` while /auth/me already names the account. Rendering then
  // gives the shell key 'anonymous' followed by the user id, which remounts the
  // whole reader and its dock. Hold the shell until the store catches up.
  // Paths that never probe the session (/register, /setup) cannot seed the store,
  // so waiting there would only strand the page on this screen.
  const queriedMe = meQuery.data?.data
  const identitySettled = (isLocalBook && hasDeviceOfflineAuth) || !shouldProbeSession || !queriedMe || (queriedMe.guest === true ? !authUser : authUser?.id === queriedMe.id)
  if ((!ready && !provisionalReader) || !identitySettled) {
    return <AppLoadingScreen />
  }

  return (
    <AppShell key={isLocalBook && hasDeviceOfflineAuth ? 'device-book' : authUser?.id ?? 'anonymous'}>
      <Outlet />
    </AppShell>
  )
}

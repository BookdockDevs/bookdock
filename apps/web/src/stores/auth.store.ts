import { create } from 'zustand'

import { requestScheduler } from '@/api/request-scheduler'
import { clearReaderContentStore } from '@/features/reader/lib/idb-chapter-store'
import { bindReadingPreferenceAccount } from '@/features/reader/lib/reading-preference-owner'
import { clearLibraryNamesSnapshot } from '@/lib/library-name-cache'
import { invalidateReaderSession, resetSessionScope, setSessionAccount } from '@/lib/session-scope'
import { clearStoredSettings } from '@/lib/settings-cache'
import { useUiStore } from './ui.store'

export interface AuthUser {
  id: string
  username: string
  role: string
  /** Content-hash addressed avatar key; see avatarUrl() in lib/avatar */
  avatarKey?: string | null
  privateLibraryId?: string
  createdAt?: number
}

export function getUserDisplayName(user: AuthUser | null | undefined, guestLabel: string): string {
  return user?.username || guestLabel
}

interface AuthState {
  user: AuthUser | null
  setAuth: (user: AuthUser) => void
  updateUser: (patch: Partial<AuthUser>) => void
  clearAuth: () => void
}

function readStoredUser(): AuthState['user'] {
  if (typeof window === 'undefined') return null
  try {
    const stored = JSON.parse(localStorage.getItem('bd-user') ?? 'null')
    return stored?.guest === true || stored?.role === 'guest' ? null : stored
  } catch {
    return null
  }
}

let authSessionRevision = 0

export function getAuthSessionRevision(): number {
  return authSessionRevision
}

// The session lives in an HttpOnly cookie; the store only mirrors the user profile for
// UI display so a reload does not flash logged-out chrome before /auth/me resolves.
const initialUser = readStoredUser()
setSessionAccount(initialUser?.id ?? null)

if (typeof window !== 'undefined') {
  window.addEventListener('storage', (event) => {
    if (event.key === 'bd-user') void clearReaderContentStore()
  })
}

export const useAuthStore = create<AuthState>((set) => ({
  user: initialUser,
  setAuth: (user) => {
    const previousUser = useAuthStore.getState().user
    const accountChanged = setSessionAccount(user.id)
    const identityChanged = !previousUser || previousUser.id !== user.id || previousUser.role !== user.role
    if (identityChanged) {
      authSessionRevision += 1
      clearLibraryNamesSnapshot()
    }
    if (accountChanged) {
      void clearReaderContentStore()
    } else if (identityChanged) {
      invalidateReaderSession()
      void clearReaderContentStore()
    }
    if (typeof window !== 'undefined') {
      localStorage.setItem('bd-user', JSON.stringify(user))
    }
    bindReadingPreferenceAccount(user.id)
    set({ user })
    useUiStore.getState().bindRevealHiddenUser(user.id)
  },
  updateUser: (patch) => {
    set((state) => {
      if (!state.user) return state
      if (patch.role !== undefined && patch.role !== state.user.role) {
        authSessionRevision += 1
        clearLibraryNamesSnapshot()
        invalidateReaderSession()
        void clearReaderContentStore()
      }
      const user = { ...state.user, ...patch }
      if (typeof window !== 'undefined') {
        localStorage.setItem('bd-user', JSON.stringify(user))
      }
      return { user }
    })
  },
  clearAuth: () => {
    authSessionRevision += 1
    clearLibraryNamesSnapshot()
    resetSessionScope()
    void clearReaderContentStore()
    if (!useAuthStore.getState().user) { bindReadingPreferenceAccount(null); return }
    // Drop the session before resetting preferences: the settings subscription
    // skips syncing while logged out, so the reset below stays local and can
    // never be mistaken for a user edit and PUT back to the server.
    set({ user: null })
    useUiStore.getState().bindRevealHiddenUser(null)
    if (typeof window !== 'undefined') {
      localStorage.removeItem('bd-user')
      clearStoredSettings()
      // Every server-owned preference returns to its default. Device-adaptation
      // keys (sidebar width, grid columns, page size, and the reader-panel view
      // preferences) are deliberately left alone — they describe the screen, not
      // the reader, so a shared browser keeps them across accounts.
      useUiStore.getState().resetUserScopedPrefs()
    }
    bindReadingPreferenceAccount(null)
  },
}))

useAuthStore.subscribe((state, previous) => {
  if (state.user?.id === previous.user?.id && state.user?.role === previous.user?.role) return
  requestScheduler.cancelOtherSessions(getAuthSessionRevision())
})

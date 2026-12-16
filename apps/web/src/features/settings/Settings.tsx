import { useLocalCatalog } from '@/features/reading-data/catalog-source-context'
import type { SettingsSearch } from '@/routes/settings'
import { useEffect, useRef, useState, type ReactNode } from 'react'
import { Link, useNavigate, useSearch } from '@tanstack/react-router'

import { Button } from '@/components/ui/Button'
import QueryErrorState from '@/components/ui/QueryErrorState'
import { useInstanceInfo } from '@/features/auth/hooks'
import { useLibraries } from '@/features/library/hooks'

import { useBackNavigation } from '@/hooks/useBackNavigation'
import { usePageTitle } from '@/hooks/usePageTitle'
import DefaultAddDestinationRow from './components/DefaultAddDestinationRow'
import { useTranslation } from '@/hooks/useTranslation'
import { useAuthStore } from '@/stores/auth.store'
import { cn } from '@/lib/utils'

import InstanceInvitesSection from './components/InstanceInvitesSection'
import InstanceSettingsSection from './components/InstanceSettingsSection'
import StorageBackendSection from './components/StorageBackendSection'
import DeviceStorageSection from './components/DeviceStorageSection'
import UserManagementSection from './components/UserManagementSection'
import LibraryManagementSection from './components/LibraryManagementSection'
import LanguageSwitcher from './components/LanguageSwitcher'
import LibraryPreferenceRows from './components/LibraryPreferenceRows'
import SelectionToolbarPreferenceRow from './components/SelectionToolbarPreferenceRow'
import TrashSettingsRow from './components/TrashSettingsRow'
import TitleSettingsRow from './components/TitleSettingsRow'
import UploadSettingsSection from './components/UploadSettingsSection'
import FontsSettingsSection from './components/FontsSettingsSection'
import ReplacementsSettingsSection from './components/ReplacementsSettingsSection'
import ReadingThemesSettingsSection from './components/ReadingThemesSettingsSection'
import TocRulesSettingsSection from './components/TocRulesSettingsSection'
import TtsSettingsSection from './components/TtsSettingsSection'
import AiSettingsSection from './components/AiSettingsSection'
import DictionariesSettingsSection from './components/DictionariesSettingsSection'
import LegadoSettingsSection from './components/LegadoSettingsSection'
import MetadataSourcesSection from './components/MetadataSourcesSection'
import StorageConnectionsSection from './components/StorageConnectionsSection'
import AccessTokensSection from './components/AccessTokensSection'
import AboutSettingsSection from './components/AboutSettingsSection'
import SettingsCard from './components/SettingsCard'

type SectionId = 'general' | 'reading' | 'library' | 'integrations' | 'about' | 'admin'

export default function Settings() {
  const _ = useTranslation()
  const local = useLocalCatalog()
  const onBack = useBackNavigation('/')
  const user = useAuthStore((s) => s.user)
  const isOwner = user?.role === 'owner'
  // Guest sessions share one anonymous identity and cannot manage tokens at all.
  const isGuest = !user
  const {
    data: userLibrariesData,
    isLoading: isLibrariesLoading,
    isError: isLibrariesError,
    isFetching: isLibrariesFetching,
    refetch: refetchLibraries,
  } = useLibraries({ enabled: Boolean(user) })
  const { data: instanceData } = useInstanceInfo({ enabled: !local })
  const registrationMode = instanceData?.data.registrationMode ?? (instanceData?.data.allowRegistration ? 'open' : 'closed')
  const userUploadAllowed = instanceData?.data.allowUserUpload !== false
  // Undefined/absent instance info (local surface, old instance) reads as allowed;
  // the owner always bypasses the member resource-upload switch.
  const userResourceUploadAllowed = isOwner || instanceData?.data.allowUserResourceUpload !== false
  // Unified shelf: anonymous visitors with vault access still get the
  // device-level library preferences on the common settings surface.
  const guestVaultAccess = instanceData?.data.allowGuestAccess === true
  const showWebDav = !isGuest && (isOwner || userUploadAllowed)
  const hasManageableLibraries = (userLibrariesData?.data ?? []).some(
    (lib) => lib.type === 'shared' && (lib.relation === 'owner' || lib.relation === 'admin'),
  )
  const canAccessAdmin = !local && (isOwner || hasManageableLibraries)
  const search = useSearch({ strict: false }) as SettingsSearch
  const navigate = useNavigate()
  const active = search.section ?? 'general'
  const activeSectionLabel = active === 'general'
    ? _('settings.general')
    : active === 'reading'
      ? _('settings.reading')
      : active === 'library'
        ? _('settings.library')
        : active === 'integrations'
          ? _('settings.integrations')
          : active === 'about' && !isGuest
            ? _('settings.about')
            : active === 'admin' && canAccessAdmin
              ? _('settings.admin')
              : undefined
  usePageTitle(activeSectionLabel
    ? _('settings.sectionDocumentTitle', { section: activeSectionLabel })
    : _('settings.title'))
  const [visitedSections, setVisitedSections] = useState<Set<SectionId>>(() => new Set([search.section ?? 'general']))
  const [showBackToTop, setShowBackToTop] = useState(false)
  const scrollPositionsRef = useRef<Partial<Record<SectionId, number>>>({})
  const prevActiveRef = useRef<SectionId>(active)

  useEffect(() => {
    setVisitedSections((prev) => (prev.has(active) ? prev : new Set(prev).add(active)))
    const sectionChanged = prevActiveRef.current !== active
    prevActiveRef.current = active
    if (search.section === 'reading' && (search.focus === 'tts' || search.focus === 'dictionary' || search.focus === 'ai')) {
      const targetId = search.focus === 'tts' ? 'tts-settings' : search.focus === 'ai' ? 'ai-settings' : 'dictionary-settings'
      const scrollToTarget = () => {
        const el = document.getElementById(targetId)
        if (el) {
          el.scrollIntoView({ behavior: 'smooth', block: 'start' })
          return true
        }
        return false
      }
      window.requestAnimationFrame(() => {
        if (!scrollToTarget()) {
          const timer = window.setTimeout(scrollToTarget, 80)
          return () => window.clearTimeout(timer)
        }
      })
      const fallbackTimer = window.setTimeout(scrollToTarget, 160)
      return () => window.clearTimeout(fallbackTimer)
    }
    if (sectionChanged) {
      window.scrollTo({ top: scrollPositionsRef.current[active] ?? 0, behavior: 'auto' })
    }
  }, [active, search.focus, search.section])

  useEffect(() => {
    const handleScroll = () => {
      setShowBackToTop(window.scrollY > 300)
    }
    window.addEventListener('scroll', handleScroll, { passive: true })
    return () => window.removeEventListener('scroll', handleScroll)
  }, [])

  const handleSectionChange = (id: SectionId) => {
    if (id === active) {
      scrollPositionsRef.current[id] = 0
      window.scrollTo({ top: 0, behavior: 'smooth' })
      if (!search.focus) return
    } else {
      scrollPositionsRef.current[active] = window.scrollY
    }
    void navigate({
      to: '/settings',
      search: { ...search, section: id, focus: undefined },
      state: (prev) => prev,
      replace: true,
      resetScroll: false,
    })
  }

  const sections: { id: SectionId; label: string; icon: ReactNode }[] = [
    {
      id: 'general',
      label: _('settings.general'),
      icon: (
        <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
          <line x1="4" x2="20" y1="21" y2="21" />
          <line x1="4" x2="20" y1="14" y2="14" />
          <line x1="4" x2="20" y1="7" y2="7" />
          <circle cx="9" cy="7" r="2" />
          <circle cx="15" cy="14" r="2" />
          <circle cx="7" cy="21" r="2" />
        </svg>
      ),
    },
    {
      id: 'reading',
      label: _('settings.reading'),
      icon: (
        <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
          <path d="M2 3h6a4 4 0 0 1 4 4v14a3 3 0 0 0-3-3H2z" />
          <path d="M22 3h-6a4 4 0 0 0-4 4v14a3 3 0 0 1 3-3h7z" />
        </svg>
      ),
    },
    {
      id: 'library',
      label: _('settings.library'),
      icon: (
        <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
          <path d="m16 6 4 14" />
          <path d="M12 6v14" />
          <path d="M8 8v12" />
          <path d="M4 4v16" />
        </svg>
      ),
    },
    {
      id: 'integrations',
      label: _('settings.integrations'),
      icon: (
        <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
          <circle cx="18" cy="5" r="3" />
          <circle cx="6" cy="12" r="3" />
          <circle cx="18" cy="19" r="3" />
          <line x1="8.59" y1="13.51" x2="15.42" y2="17.49" />
          <line x1="15.41" y1="6.51" x2="8.59" y2="10.49" />
        </svg>
      ),
    },
    ...(canAccessAdmin
      ? [
          {
            id: 'admin' as const,
            label: _('settings.admin'),
            icon: (
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
                <path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10" />
              </svg>
            ),
          },
        ]
      : []),
    // Guests share one anonymous identity; version and release info is admin-facing.
    ...(isGuest
      ? []
      : [
          {
            id: 'about' as const,
            label: _('settings.about'),
            icon: (
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
                <circle cx="12" cy="12" r="9" />
                <path d="M12 11v5" />
                <path d="M12 8h.01" />
              </svg>
            ),
          },
        ]),
  ]

  return (
    <div className="mx-auto flex max-w-4xl flex-col p-4 sm:p-6">
      <header className="sticky top-0 z-30 -mx-4 -mt-4 mb-4 flex items-center justify-between border-b border-stone-200/70 bg-stone-50/85 px-4 py-3 backdrop-blur-md dark:border-stone-800/70 dark:bg-stone-950/85 sm:-mx-6 sm:-mt-6 sm:mb-6 sm:px-6">
        <div className="flex items-center gap-3">
          <Link
            to="/"
            onClick={onBack}
            aria-label={_('settings.back')}
            className="flex h-8 w-8 items-center justify-center rounded-lg text-stone-500 transition-colors hover:bg-stone-200/60 hover:text-stone-800 dark:text-stone-400 dark:hover:bg-stone-800 dark:hover:text-stone-200"
            title={_('settings.back')}
          >
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <path d="M19 12H5" />
              <path d="m12 19-7-7 7-7" />
            </svg>
          </Link>
          <h1 className="text-xl font-bold tracking-tight sm:text-2xl">{_('settings.title')}</h1>
        </div>
      </header>

      <div className="flex flex-col gap-4 sm:flex-row sm:items-start sm:gap-6">
        <nav className="sticky top-[53px] z-20 -mx-4 flex w-auto shrink-0 gap-1 overflow-x-auto border-b border-stone-200/60 bg-stone-50/95 px-4 py-2 backdrop-blur-md dark:border-stone-800/60 dark:bg-stone-950/95 sm:top-20 sm:mx-0 sm:w-44 sm:flex-col sm:overflow-visible sm:border-b-0 sm:bg-transparent sm:p-0 sm:backdrop-blur-none dark:sm:bg-transparent">
          {sections.map((s) => (
            <button
              key={s.id}
              type="button"
              onClick={() => handleSectionChange(s.id)}
              className={cn(
                'flex items-center gap-2.5 shrink-0 whitespace-nowrap rounded-xl px-3 py-2 text-left text-[13px] transition-all',
                active === s.id
                  ? 'bg-white font-medium text-stone-900 shadow-sm ring-1 ring-stone-200/70 dark:bg-stone-800 dark:text-stone-50 dark:ring-stone-700/60 dark:shadow-xs'
                  : 'text-stone-500 hover:bg-stone-200/50 hover:text-stone-900 dark:text-stone-400 dark:hover:bg-stone-800/50 dark:hover:text-stone-100',
              )}
            >
              <span className={cn('shrink-0 transition-colors', active === s.id ? 'text-stone-700 dark:text-stone-200' : 'text-stone-400 dark:text-stone-500')}>
                {s.icon}
              </span>
              {s.label}
            </button>
          ))}
          {!isOwner && isLibrariesLoading && search.section === 'admin' && (
            <div className="h-9 w-20 sm:w-full animate-pulse rounded-xl bg-stone-200/60 dark:bg-stone-800/60 motion-reduce:animate-none" />
          )}
        </nav>

        <div className="min-w-0 flex-1">
          {!isOwner && isLibrariesLoading && active === 'admin' && (
            <div className="flex flex-col gap-6" role="status" aria-busy="true">
              <div className="h-64 animate-pulse rounded-2xl border border-stone-200/80 bg-white p-6 dark:border-stone-800 dark:bg-stone-900 motion-reduce:animate-none" />
            </div>
          )}
          {!isOwner && isLibrariesError && active === 'admin' && (
            <div className="flex flex-col gap-6">
              <QueryErrorState
                className="rounded-2xl border border-stone-200/80 bg-white p-6 dark:border-stone-800 dark:bg-stone-900"
                isRetrying={isLibrariesFetching}
                onRetry={() => void refetchLibraries()}
              />
            </div>
          )}
          {!isOwner && !isLibrariesLoading && !isLibrariesError && !canAccessAdmin && active === 'admin' && (
            <div className="flex flex-col items-center justify-center rounded-2xl border border-stone-200 bg-white p-8 text-center shadow-sm sm:p-12 dark:border-stone-800 dark:bg-stone-900">
              <div className="flex h-12 w-12 items-center justify-center rounded-2xl bg-amber-500/10 text-amber-600 dark:bg-amber-500/20 dark:text-amber-400">
                <svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                  <path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10" />
                </svg>
              </div>
              <h2 className="mt-4 text-base font-semibold text-stone-900 dark:text-stone-100">{_('errors.forbidden')}</h2>
              <p className="mt-1.5 max-w-md text-xs leading-relaxed text-stone-500 text-pretty dark:text-stone-400">{_('settings.adminAccessDenied') || '您没有管理权限'}</p>
            </div>
          )}
          {visitedSections.has('general') && (
            <div className={active === 'general' ? 'flex flex-col gap-6' : 'hidden'}>
              <SettingsCard
                icon={<LayoutIcon className="h-5 w-5" />}
                iconBgClass="bg-emerald-500/10 text-emerald-600 dark:bg-emerald-500/20 dark:text-emerald-400"
                title={_('settings.interface')}
              >
                <div className="pt-1 pb-1">
                  <span className="text-xs font-semibold tracking-wider text-stone-400 dark:text-stone-500">
                    {_('settings.groupGeneral')}
                  </span>
                </div>
                <LanguageSwitcher />
                {(local || !isGuest || guestVaultAccess) && (
                  <>
                    <div className="border-t border-stone-100 dark:border-stone-800" />
                    <div className="pt-2.5 pb-1">
                      <span className="text-xs font-semibold tracking-wider text-stone-400 dark:text-stone-500">
                        {_('settings.groupLibrary')}
                      </span>
                    </div>
                    <LibraryPreferenceRows />
                  </>
                )}
                <div className="border-t border-stone-100 dark:border-stone-800" />
                <div className="pt-2.5 pb-1">
                  <span className="text-xs font-semibold tracking-wider text-stone-400 dark:text-stone-500">
                    {_('settings.groupReading')}
                  </span>
                </div>
                <SelectionToolbarPreferenceRow />
              </SettingsCard>
              <DeviceStorageSection active={active === 'general'} />
            </div>
          )}
          {visitedSections.has('reading') && (
            <div className={active === 'reading' ? 'flex flex-col gap-6' : 'hidden'}>
              {/* 外观 → 模型/服务 → 阅读辅助 → 规则编辑：
                  越常改的越靠上，出问题才来配的规则类沉底。 */}
              <ReadingThemesSettingsSection />
              <FontsSettingsSection canUploadResources={userResourceUploadAllowed} />
              <TtsSettingsSection id="tts-settings" />
              <AiSettingsSection id="ai-settings" />
              <DictionariesSettingsSection key={'dict-' + (user?.id ?? 'device')} canImportDictionaries={userResourceUploadAllowed} />
              {/* The route also admits offline guests without a live instance response. */}
              <TocRulesSettingsSection key={'toc-' + (user?.id ?? 'device')} />
              <ReplacementsSettingsSection key={'replacements-' + (user?.id ?? 'device')} />
            </div>
          )}
          {visitedSections.has('library') && (
            <div className={active === 'library' ? 'flex flex-col gap-6' : 'hidden'}>
              {local || (isGuest && guestVaultAccess) ? (
                <>
                  <SettingsCard icon={<LibraryShelfIcon />} title={_('settings.groupLibrary')}><LibraryPreferenceRows /></SettingsCard>
                  <SettingsCard
                    icon={<UploadBoxIcon className="h-5 w-5" />}
                    iconBgClass="bg-blue-500/10 text-blue-600 dark:bg-blue-500/20 dark:text-blue-400"
                    title={_('settings.upload')}
                  >
                    <TitleSettingsRow />
                  </SettingsCard>
                  <TrashSettingsRow />
                </>
              ) : isGuest ? (
                <GuestFeatureGateSection
                  title={_('settings.guestLibraryTitle')}
                  description={_('settings.guestLibraryDesc')}
                  icon={<LibraryShelfIcon />}
                />
              ) : (
                <>
                  <LibraryManagementSection />
                  <SettingsCard
                    icon={<UploadBoxIcon className="h-5 w-5" />}
                    iconBgClass="bg-blue-500/10 text-blue-600 dark:bg-blue-500/20 dark:text-blue-400"
                    title={_('settings.upload')}
                  >
                    <TitleSettingsRow />
                    <div className="border-t border-stone-100 dark:border-stone-800" />
                    <DefaultAddDestinationRow serverUploadDisabled={!isOwner && !userUploadAllowed} />
                    {isOwner && <UploadSettingsSection />}
                  </SettingsCard>
                  <TrashSettingsRow />
                </>
              )}
            </div>
          )}
          {visitedSections.has('integrations') && (
            <div className={active === 'integrations' ? 'flex flex-col gap-6' : 'hidden'}>
              {isGuest ? (
                <GuestFeatureGateSection
                  title={_('settings.guestIntegrationsTitle')}
                  description={_('settings.guestIntegrationsDesc')}
                  icon={<IntegrationIcon />}
                />
              ) : (
                <>
                  <AccessTokensSection />
                  <LegadoSettingsSection />
                  <MetadataSourcesSection />
                  {showWebDav && <StorageConnectionsSection />}
                </>
              )}
            </div>
          )}
          {!isGuest && visitedSections.has('about') && (
            <div className={active === 'about' ? 'flex flex-col gap-6' : 'hidden'}>
              <AboutSettingsSection />
            </div>
          )}
          {canAccessAdmin && visitedSections.has('admin') && (
            <div className={active === 'admin' ? 'flex flex-col gap-6' : 'hidden'}>
              {isOwner && <InstanceSettingsSection />}
              {isOwner && registrationMode !== 'closed' && <InstanceInvitesSection />}
              {isOwner && <StorageBackendSection active={active === 'admin'} />}
              <UserManagementSection
                tab={!isOwner ? 'library' : search.userTab ?? 'instance'}
                libraryId={search.libraryId}
                lockTab={!isOwner ? 'library' : undefined}
                onContextChange={(userTab, libraryId) => {
                  void navigate({
                    to: '/settings',
                    search: { ...search, userTab, libraryId },
                    state: (prev) => prev,
                    replace: true,
                    resetScroll: false,
                  })
                }}
              />
            </div>
          )}
        </div>
      </div>

      {showBackToTop && (
        <button
          type="button"
          onClick={() => window.scrollTo({ top: 0, behavior: 'smooth' })}
          aria-label="回到顶部"
          title="回到顶部"
          className="fixed bottom-6 right-6 z-40 flex h-10 w-10 items-center justify-center rounded-full border border-stone-200/80 bg-white/90 text-stone-600 shadow-md backdrop-blur-sm transition-all hover:bg-white hover:text-stone-900 hover:shadow-lg active:scale-95 dark:border-stone-700/80 dark:bg-stone-800/90 dark:text-stone-300 dark:hover:bg-stone-800 dark:hover:text-stone-100"
        >
          <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
            <path d="m18 15-6-6-6 6" />
          </svg>
        </button>
      )}
    </div>
  )
}

interface GuestFeatureGateSectionProps {
  title: string
  description: string
  icon: ReactNode
}

function GuestFeatureGateSection({ title, description, icon }: GuestFeatureGateSectionProps) {
  const local = useLocalCatalog()
  const _ = useTranslation()
  const navigate = useNavigate()
  const { data: instanceData } = useInstanceInfo({ enabled: !local })
  const isUninitialized = local ? false : !instanceData?.data?.initialized

  return (
    <section className="flex flex-col items-center justify-center rounded-2xl border border-stone-200 bg-white p-8 text-center shadow-sm sm:p-12 dark:border-stone-800 dark:bg-stone-900">
      <div className="flex h-12 w-12 items-center justify-center rounded-2xl bg-amber-500/10 text-amber-600 dark:bg-amber-500/20 dark:text-amber-400">
        {icon}
      </div>
      <h2 className="mt-4 text-base font-semibold text-stone-900 dark:text-stone-100">{title}</h2>
      <p className="mt-1.5 max-w-md text-xs leading-relaxed text-stone-500 text-pretty dark:text-stone-400">{description}</p>
      <Button
        variant="primary"
        size="sm"
        className="mt-5 gap-1.5"
        onClick={() => void navigate({ to: isUninitialized ? '/setup' : '/login' })}
      >
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" className="shrink-0" aria-hidden="true">
          <path d="M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4" />
          <path d="m10 17 5-5-5-5" />
          <path d="M15 12H3" />
        </svg>
        {isUninitialized ? _('auth.setPassword') : _('auth.signIn')}
      </Button>
    </section>
  )
}

function LibraryShelfIcon({ className = 'h-6 w-6' }: { className?: string }) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round" className={className} aria-hidden="true">
      <path d="m16 6 4 14" />
      <path d="M12 6v14" />
      <path d="M8 8v12" />
      <path d="M4 4v16" />
    </svg>
  )
}

function IntegrationIcon({ className = 'h-6 w-6' }: { className?: string }) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round" className={className} aria-hidden="true">
      <circle cx="18" cy="5" r="3" />
      <circle cx="6" cy="12" r="3" />
      <circle cx="18" cy="19" r="3" />
      <line x1="8.59" y1="13.51" x2="15.42" y2="17.49" />
      <line x1="15.41" y1="6.51" x2="8.59" y2="10.49" />
    </svg>
  )
}

function UploadBoxIcon({ className = 'h-5 w-5' }: { className?: string }) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round" className={className} aria-hidden="true">
      <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
      <polyline points="17 8 12 3 7 8" />
      <line x1="12" y1="3" x2="12" y2="15" />
    </svg>
  )
}

function LayoutIcon({ className = 'h-5 w-5' }: { className?: string }) {
  return (
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round" className={className} aria-hidden="true">
      <rect x="3" y="3" width="18" height="18" rx="2" />
      <path d="M3 9h18" />
      <path d="M9 21V9" />
    </svg>
  )
}

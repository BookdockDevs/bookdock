import { createPortal } from 'react-dom'
import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from 'react'

import { useQuery } from '@tanstack/react-query'

import type { BookDetailRes } from '@bookdock/shared'

import { apiGet } from '@/api/client'
import { useLocalReader } from '@/features/reading-data/reader-source-context'
import { useFonts } from '@/api/hooks/useFonts'
import QueryErrorState from '@/components/ui/QueryErrorState'
import { useDialogLayout } from '@/components/ui/dialog-layout-context'
import { useTranslation } from '@/hooks/useTranslation'
import { avatarUrl } from '@/lib/avatar'
import { notify } from '@/lib/notifications'
import { formatAuthorList } from '@/lib/utils'
import { getUserDisplayName, useAuthStore } from '@/stores/auth.store'
import { useUiStore } from '@/stores/ui.store'
import i18n from '@/i18n/i18n'
import { useInstanceInfo } from '@/features/auth/hooks'

import { markEscConsumed } from '../../lib/esc-consumed'

import { useReaderState } from '../../state/reader-state'
import { useDeviceFontStore } from '@/features/device-fonts/store'
import { ensureDeviceFontFace, releaseDeviceFontFace } from '../../fonts'
import { buildFontOptions, ensureBuiltinFontLoaded, isRetiredLatinFont, resolveDualFont, useFontLoaderStore, waitForCardFont, type FontOption } from '../../fonts'
import { CheckIcon, CloseIcon, CopyIcon, DownloadIcon, SpinnerIcon } from '../annotation-icons'
import ShareCard, { SHARE_CARD_WIDTH } from './ShareCard'
import { BACKGROUND_OPTIONS, BRAND_OPTIONS, SHARE_CARD_TEMPLATES, loadShareCardPrefs, saveShareCardPrefs, type ShareCardPrefs } from './card-prefs'
import { copyCardBlob, downloadCardBlob, getCardBlob, withCardExportTimeout } from './export-image'
import { embedCardFonts } from './embed-fonts'
import { formatChineseDate, formatShareDate, shareFileName } from './share-text'

const EDGE_FADE_PX = 24

interface ScrollableOptionRowProps {
  activeKey: string
  /** Identity for the current dialog session; resets initial auto-reveal on reopen. */
  sessionKey: unknown
  /** Changes when the rendered option list updates (e.g. async font catalog load). */
  listSignature: string
  className: string
  children: ReactNode
}

/** Horizontal option strip that reveals the selected item on open and applies
 *  a dynamic edge fade only on sides with hidden overflow. */
function ScrollableOptionRow({
  activeKey,
  sessionKey,
  listSignature,
  className,
  children,
}: ScrollableOptionRowProps) {
  const rowRef = useRef<HTMLDivElement>(null)
  const revealedSessionRef = useRef<unknown>(null)
  const prevActiveKeyRef = useRef(activeKey)
  const [fade, setFade] = useState({ left: false, right: false })

  const updateFade = useCallback(() => {
    const el = rowRef.current
    if (!el) return
    const left = el.scrollLeft > 2
    const right = el.scrollLeft + el.clientWidth < el.scrollWidth - 2
    setFade((prev) => (prev.left === left && prev.right === right ? prev : { left, right }))
  }, [])

  useLayoutEffect(() => {
    const el = rowRef.current
    if (!el) return
    const ro = new ResizeObserver(updateFade)
    ro.observe(el)
    return () => ro.disconnect()
  }, [updateFade])

  useLayoutEffect(() => {
    const el = rowRef.current
    if (!el) return
    const activeEl = el.querySelector<HTMLElement>('[data-active="true"]')
    const maxScroll = Math.max(0, el.scrollWidth - el.clientWidth)

    if (activeEl && revealedSessionRef.current !== sessionKey) {
      revealedSessionRef.current = sessionKey
      prevActiveKeyRef.current = activeKey
      if (maxScroll > 0) {
        const centered = activeEl.offsetLeft - (el.clientWidth - activeEl.offsetWidth) / 2
        el.scrollLeft = Math.max(0, Math.min(maxScroll, centered))
      }
      updateFade()
      return
    }

    if (activeEl && prevActiveKeyRef.current !== activeKey) {
      prevActiveKeyRef.current = activeKey
      if (maxScroll > 0) {
        const itemLeft = activeEl.offsetLeft
        const itemRight = itemLeft + activeEl.offsetWidth
        const visibleLeft = el.scrollLeft + EDGE_FADE_PX
        const visibleRight = el.scrollLeft + el.clientWidth - EDGE_FADE_PX
        if (itemLeft < visibleLeft || itemRight > visibleRight) {
          const target = Math.max(0, Math.min(maxScroll, itemLeft - (el.clientWidth - activeEl.offsetWidth) / 2))
          if (typeof el.scrollTo === 'function') {
            el.scrollTo({ left: target, behavior: 'smooth' })
          } else {
            el.scrollLeft = target
          }
        }
      }
    }

    updateFade()
  }, [activeKey, sessionKey, listSignature, updateFade])

  const maskImage =
    fade.left && fade.right
      ? `linear-gradient(to right, transparent, black ${EDGE_FADE_PX}px, black calc(100% - ${EDGE_FADE_PX}px), transparent)`
      : fade.left
        ? `linear-gradient(to right, transparent, black ${EDGE_FADE_PX}px, black)`
        : fade.right
          ? `linear-gradient(to right, black, black calc(100% - ${EDGE_FADE_PX}px), transparent)`
          : undefined

  return (
    <div
      ref={rowRef}
      data-fade={fade.left && fade.right ? 'both' : fade.left ? 'left' : fade.right ? 'right' : undefined}
      onScroll={updateFade}
      onWheel={(e) => {
        if (e.deltaY !== 0) e.currentTarget.scrollLeft += e.deltaY
      }}
      style={maskImage ? { maskImage, WebkitMaskImage: maskImage } : undefined}
      className={`relative flex min-w-0 flex-1 items-center overflow-x-auto no-scrollbar ${className}`}
    >
      {children}
    </div>
  )
}

interface ShareCardDialogProps {
  bookId: string
  /** Archive metadata used when the book detail request fails (e.g. sharing
   * an excerpt from an imported or deleted-book archive entry). */
  fallbackTitle?: string
  fallbackAuthor?: string
}

/** Centered modal with a live card preview and image export actions. The card
 * DOM stays at SHARE_CARD_WIDTH; the preview scales down via transform on
 * smaller screens while the card node is exported with embedded fonts on save/copy. */
export default function ShareCardDialog({ bookId, fallbackTitle, fallbackAuthor }: ShareCardDialogProps) {
  const _ = useTranslation()
  const dialogLayout = useDialogLayout()
  const shareTarget = useReaderState((s) => s.shareTarget)
  const setShareTarget = useReaderState((s) => s.setShareTarget)
  const user = useAuthStore((s) => s.user)
  const authorName = getUserDisplayName(user, _('auth.guest'))
  const avatarKey = useAuthStore((s) => s.user?.avatarKey)
  const fontPreferences = useUiStore((s) => s.fontPreferences)
  const fontOrder = useUiStore((s) => s.fontOrder)
  const local = useLocalReader()
  const serviceAccount = useAuthStore((s) => s.user)
  // Same builtin-download policy as the settings page: members of instances
  // that keep resource uploads off never see never-fetched builtin fonts
  const { data: instanceInfo } = useInstanceInfo({ enabled: !local })
  const builtinDownloadsAllowed = serviceAccount?.role === 'owner' || instanceInfo?.data.allowUserResourceUpload !== false
  const bookQuery = useQuery({
    queryKey: ['book', local?.namespace ?? bookId],
    networkMode: local ? 'always' : 'online',
    queryFn: () => local ? local.getBook() : apiGet<{ data: BookDetailRes }>(`/books/${bookId}`),
    // Only fetched for the open dialog: a pre-mounted dialog would otherwise
    // fire a doomed request for archive-only ids on every page load.
    enabled: !!shareTarget,
  })
  const fontsEnabled = !local || Boolean(shareTarget && user)
  const fontsQuery = useFonts(fontsEnabled)
  const fontsData = fontsQuery.data
  const fontsPending = fontsEnabled && fontsQuery.isPending
  const fontsError = fontsEnabled && fontsQuery.isError
  const uploadedFonts = useMemo(() => fontsData?.data ?? [], [fontsData])
  // Device fonts join the picker regardless of the server font list state
  const deviceFontStatus = useDeviceFontStore((s) => s.status)
  const deviceFonts = useDeviceFontStore((s) => s.fonts)
  const devicePreferences = useDeviceFontStore((s) => s.preferences)
  const deviceOrder = useDeviceFontStore((s) => s.order)
  useEffect(() => {
    if (shareTarget) void useDeviceFontStore.getState().ensureLoaded()
  }, [shareTarget])
  const deviceCatalog = useMemo(
    () => ({ fonts: deviceFonts, preferences: devicePreferences, order: deviceOrder }),
    [deviceFonts, devicePreferences, deviceOrder],
  )
  const fontLoadedIds = useFontLoaderStore((s) => s.loadedIds)
  const fontLoadingIds = useFontLoaderStore((s) => s.loadingIds)
  const fontLatinIds = useFontLoaderStore((s) => s.latinIds)
  // Rebuild the catalog when the UI language changes: localized font names
  const uiLanguage = i18n.language
  const fontOptions = useMemo(
    () => buildFontOptions(uploadedFonts, { loadedIds: fontLoadedIds, loadingIds: fontLoadingIds, latinIds: fontLatinIds }, fontPreferences, fontOrder, deviceCatalog, builtinDownloadsAllowed),
    // loaded/loading ids feed a builtin option's status icon
    // uiLanguage: buildFontOptions resolves localized names per UI language
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [uploadedFonts, fontLoadedIds, fontLoadingIds, fontLatinIds, fontPreferences, fontOrder, deviceCatalog, builtinDownloadsAllowed, uiLanguage],
  )
  const enabledFontOptions = useMemo(() => fontOptions.filter((option) => option.enabled), [fontOptions])
  const enabledCjkOptions = useMemo(() => enabledFontOptions.filter((option) => !option.latin), [enabledFontOptions])

  const previewRef = useRef<HTMLDivElement>(null)
  const cardRef = useRef<HTMLDivElement>(null)
  const [{ scale, height }, setMetrics] = useState({ scale: 1, height: 0 })
  const [copying, setCopying] = useState(false)
  const [copied, setCopied] = useState(false)
  const copiedTimerRef = useRef<number | null>(null)
  const [saving, setSaving] = useState(false)
  const exporting = copying || saving
  const [prefs, setPrefs] = useState<ShareCardPrefs>(loadShareCardPrefs)

  useEffect(() => {
    setCopied(false)
    if (copiedTimerRef.current !== null) {
      window.clearTimeout(copiedTimerRef.current)
      copiedTimerRef.current = null
    }
  }, [shareTarget, prefs])

  useEffect(() => () => {
    if (copiedTimerRef.current !== null) window.clearTimeout(copiedTimerRef.current)
  }, [])

  useEffect(() => {
    if (!shareTarget || fontsPending || fontsError || deviceFontStatus !== 'ready') return
    const primaryFallback = enabledFontOptions[0]
    const cjkFallback = enabledCjkOptions[0] ?? primaryFallback
    const patch: Partial<ShareCardPrefs> = {}
    if (!enabledFontOptions.some((option) => option.id === prefs.font) && !isRetiredLatinFont(prefs.font) && primaryFallback) patch.font = primaryFallback.id
    if (!enabledCjkOptions.some((option) => option.id === prefs.cjkFont) && cjkFallback) patch.cjkFont = cjkFallback.id
    if (Object.keys(patch).length > 0) setPrefs((current) => ({ ...current, ...patch }))
  }, [enabledFontOptions, enabledCjkOptions, prefs.font, prefs.cjkFont, shareTarget, fontsPending, fontsError, deviceFontStatus])

  const resolvedFont = useMemo(
    () => resolveDualFont(prefs.font, prefs.cjkFont, uploadedFonts, fontPreferences, fontOrder, deviceCatalog, {}, builtinDownloadsAllowed),
    // The resolver reads the session glyph classification from the font store.
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [prefs.font, prefs.cjkFont, uploadedFonts, fontPreferences, fontOrder, fontLatinIds, deviceCatalog, builtinDownloadsAllowed],
  )
  // Register the selected device faces in the main document so the card
  // preview renders them; the pooled URLs live as long as the dialog does.
  const selectedDeviceFonts = [...new Set([resolvedFont.primary.device, resolvedFont.companion.device].filter((font) => font !== undefined))]
  const selectedDeviceKey = selectedDeviceFonts.map((font) => font.id).join('\u0000')
  useEffect(() => {
    if (!shareTarget || selectedDeviceFonts.length === 0) return
    selectedDeviceFonts.forEach((font) => { void ensureDeviceFontFace(font) })
    return () => {
      selectedDeviceFonts.forEach((font) => releaseDeviceFontFace(font.id))
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [shareTarget, selectedDeviceKey])
  const book = bookQuery.data?.data
  const title = book?.title ?? fallbackTitle ?? ''
  const bookAuthor = useMemo(
    () => (book ? formatAuthorList(book.authors, book.author ?? '') : fallbackAuthor ?? ''),
    [book, fallbackAuthor],
  )

  useLayoutEffect(() => {
    if (!shareTarget) return
    function onKeyDown(e: KeyboardEvent) {
      if (e.key === 'Escape') {
        markEscConsumed()
        setShareTarget(null)
      }
    }
    window.addEventListener('keydown', onKeyDown)

    return () => {
      window.removeEventListener('keydown', onKeyDown)
    }
  }, [shareTarget, setShareTarget])

  useLayoutEffect(() => {
    const el = previewRef.current
    const card = cardRef.current
    if (!el || !card) return
    const update = () => {
      const available = el.clientWidth
      const s = Math.min(1, available / SHARE_CARD_WIDTH)
      const nextHeight = card.offsetHeight * s
      setMetrics((prev) => (prev.scale === s && prev.height === nextHeight ? prev : { scale: s, height: nextHeight }))
    }
    update()
    const ro = new ResizeObserver(update)
    ro.observe(el)
    ro.observe(card)
    return () => ro.disconnect()
  }, [prefs, shareTarget, book, resolvedFont])

  if (!shareTarget) return null

  if (bookQuery.isError && fallbackTitle === undefined) {
    return createPortal(
      <div
        data-reader-modal=""
        className={`fixed inset-0 z-[70] flex items-end justify-center overscroll-none bg-black/50 p-0 pb-[env(safe-area-inset-bottom)] sm:items-center sm:p-4 ${dialogLayout.className} animate-modal-backdrop`}
        style={dialogLayout.style}
        onClick={() => setShareTarget(null)}
      >
        <div
          className="w-full max-w-xl rounded-t-2xl bg-white pb-[env(safe-area-inset-bottom)] shadow-xl sm:rounded-2xl dark:bg-stone-900 animate-modal-panel"
          onClick={(e) => e.stopPropagation()}
        >
          <div className="flex justify-end px-4 pt-3">
            <button
              type="button"
              onClick={() => setShareTarget(null)}
              title={_('share.close')}
              className="flex h-8 w-8 items-center justify-center rounded-full text-stone-400 transition-colors hover:bg-stone-500/10 hover:text-stone-600 dark:hover:text-stone-200"
            >
              <CloseIcon />
            </button>
          </div>
          <QueryErrorState className="px-6 pb-6 pt-2" isRetrying={bookQuery.isFetching} onRetry={bookQuery.refetch} />
        </div>
      </div>,
      document.body,
    )
  }

  const fileName = shareFileName(title)
  const fontStack = resolvedFont.stack
  const showCjkFontPicker = resolvedFont.primary.latin

  function patchPrefs(patch: Partial<ShareCardPrefs>) {
    setPrefs((prev) => {
      const next = { ...prev, ...patch }
      saveShareCardPrefs(next)
      return next
    })
  }

  function onSelectFont(opt: FontOption) {
    patchPrefs({ font: opt.id })
    if (opt.source === 'builtin') ensureBuiltinFontLoaded(opt.id)
  }

  function onSelectCjkFont(opt: FontOption) {
    patchPrefs({ cjkFont: opt.id })
    if (opt.source === 'builtin') ensureBuiltinFontLoaded(opt.id)
  }

  async function exportBlob(): Promise<Blob> {
    const node = cardRef.current
    if (!node) throw new Error('Card node missing')
    const text = node.textContent || '汉'
    const faces = resolvedFont.primary.latin
      ? [resolvedFont.primary, resolvedFont.companion]
      : [resolvedFont.primary]
    await Promise.all(faces.map((face) => waitForCardFont(face, text)))
    const css = await embedCardFonts(faces, text)
    return await getCardBlob(node, css)
  }

  async function saveImage() {
    if (exporting) return
    setSaving(true)
    try {
      const blob = await withCardExportTimeout(exportBlob())
      downloadCardBlob(blob, fileName)
    } catch (err) {
      console.error('[share] save image failed', err)
      notify.error({ key: 'share.exportFailed' })
    } finally {
      setSaving(false)
    }
  }

  async function copyImage() {
    if (exporting) return
    setCopying(true)
    try {
      const blob = await withCardExportTimeout(exportBlob())
      if (await copyCardBlob(blob)) {
        notify.success({ key: 'share.copied' })
        setCopied(true)
        if (copiedTimerRef.current !== null) window.clearTimeout(copiedTimerRef.current)
        copiedTimerRef.current = window.setTimeout(() => {
          setCopied(false)
          copiedTimerRef.current = null
        }, 2000)
        return
      }
      notify.error({ key: 'share.copyFailed' })
    } catch (err) {
      console.error('[share] copy image failed', err)
      notify.error({ key: 'share.exportFailed' })
    } finally {
      setCopying(false)
    }
  }

  return createPortal(
    <div
      data-reader-modal=""
      className={`fixed inset-0 z-[70] flex items-end justify-center overscroll-none bg-black/50 p-0 pb-[env(safe-area-inset-bottom)] sm:items-center sm:p-4 ${dialogLayout.className} animate-modal-backdrop`}
      style={dialogLayout.style}
      onClick={() => setShareTarget(null)}
    >
      <div
        className="flex max-h-[calc(100dvh-1rem)] w-full max-w-xl flex-col overflow-hidden rounded-t-2xl bg-white pb-[env(safe-area-inset-bottom)] shadow-2xl sm:max-h-[92vh] sm:rounded-2xl dark:bg-stone-900 animate-modal-panel"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-center justify-between px-5 pt-3.5 pb-2">
          <span className="text-sm font-semibold tracking-wide text-stone-700 dark:text-stone-300">
            {_('annotation.shareExcerpt')}
          </span>
          <button
            type="button"
            onClick={() => setShareTarget(null)}
            title={_('share.close')}
            className="flex h-7 w-7 items-center justify-center rounded-full text-stone-400 transition-colors hover:bg-stone-500/10 hover:text-stone-600 dark:hover:text-stone-200"
          >
            <CloseIcon size={16} />
          </button>
        </div>
        <div ref={previewRef} className="flex min-h-[380px] flex-1 justify-center overflow-y-auto overscroll-contain bg-white [contain:layout_paint] custom-scrollbar [scrollbar-gutter:stable] px-4 py-3 sm:px-6 dark:bg-stone-900">
          <div style={{ width: SHARE_CARD_WIDTH * scale, height: height || undefined }} className="shrink-0 flex justify-center self-start">
            <div style={{ transform: scale < 1 ? `scale(${scale})` : undefined, transformOrigin: 'top center', width: SHARE_CARD_WIDTH }}>
              <ShareCard
                ref={cardRef}
                text={shareTarget.text}
                title={title}
                author={bookAuthor}
                chapter={shareTarget.chapter}
                template={prefs.template}
                fontStack={fontStack}
                background={prefs.background}
                brand={prefs.brand}
                note={shareTarget.note}
                authorName={authorName}
                avatarUrl={avatarUrl(avatarKey, 'static')}
                writtenAt={shareTarget.createdAt ? _('share.writtenAt', { date: formatShareDate(shareTarget.createdAt) }) : undefined}
                writtenAtCn={shareTarget.createdAt ? _('share.writtenAtCn', { date: formatChineseDate(shareTarget.createdAt) }) : undefined}
              />
            </div>
          </div>
        </div>
        <div className="shrink-0 border-t border-stone-200/70 bg-stone-50/50 px-4 pt-3.5 pb-4 sm:px-6 dark:border-stone-800/80 dark:bg-stone-900/50">
          <div className="space-y-2">
            <div className="flex items-center gap-2">
              <span className="w-8 shrink-0 text-xs font-medium text-stone-400 dark:text-stone-500">
                {_('share.templateLabel')}
              </span>
              <ScrollableOptionRow
                activeKey={prefs.template}
                sessionKey={shareTarget}
                listSignature={SHARE_CARD_TEMPLATES.join(',')}
                className="gap-1.5 py-1 px-0.5 pr-1"
              >
                {SHARE_CARD_TEMPLATES.map((t) => {
                  const active = prefs.template === t
                  return (
                    <button
                      key={t}
                      type="button"
                      data-active={active || undefined}
                      onClick={() => patchPrefs({ template: t })}
                      className={`shrink-0 rounded-full px-3 py-1 text-xs transition-all ${
                        active
                          ? 'bg-stone-900 font-medium text-white shadow-xs dark:bg-stone-100 dark:text-stone-900'
                          : 'bg-stone-200/70 text-stone-600 hover:bg-stone-200 hover:text-stone-900 dark:bg-stone-800 dark:text-stone-300 dark:hover:bg-stone-700 dark:hover:text-stone-100'
                      }`}
                    >
                      {_(`share.template.${t}`)}
                    </button>
                  )
                })}
              </ScrollableOptionRow>
            </div>
            <div className="flex items-center gap-2">
              <span className="w-8 shrink-0 text-xs font-medium text-stone-400 dark:text-stone-500">
                {_('share.font')}
              </span>
              <ScrollableOptionRow
                activeKey={prefs.font}
                sessionKey={shareTarget}
                listSignature={enabledFontOptions.map((o) => o.id).join(',')}
                className="gap-1.5 py-1 px-0.5 pr-1"
              >
                {enabledFontOptions.map((opt) => {
                  const active = prefs.font === opt.id || (isRetiredLatinFont(prefs.font) && opt.stack === resolvedFont.primary.stack)
                  return (
                    <button
                      key={opt.id}
                      type="button"
                      data-active={active || undefined}
                      onClick={() => onSelectFont(opt)}
                      style={{ fontFamily: opt.stack }}
                      className={`flex shrink-0 items-center gap-1 rounded-full px-3 py-1 text-xs transition-all ${
                        active
                          ? 'bg-stone-900 font-medium text-white shadow-xs dark:bg-stone-100 dark:text-stone-900'
                          : 'border border-stone-300/80 bg-white text-stone-700 hover:border-stone-400 hover:text-stone-900 dark:border-stone-700/80 dark:bg-stone-800/80 dark:text-stone-300 dark:hover:border-stone-500 dark:hover:text-stone-100'
                      }`}
                    >
                      <span>{opt.name}</span>
                      {opt.status === 'loading' && <SpinnerIcon size={12} />}
                    </button>
                  )
                })}
              </ScrollableOptionRow>
            </div>
            {showCjkFontPicker && (
              <div className="flex items-center gap-2">
                <span className="w-8 shrink-0 text-xs font-medium text-stone-400 dark:text-stone-500">
                  {_('share.cjkFont')}
                </span>
                <ScrollableOptionRow
                  activeKey={prefs.cjkFont}
                  sessionKey={shareTarget}
                  listSignature={enabledCjkOptions.map((o) => o.id).join(',')}
                  className="gap-1.5 py-1 px-0.5 pr-1"
                >
                  {enabledCjkOptions.map((opt) => {
                    const active = prefs.cjkFont === opt.id
                    return (
                      <button
                        key={opt.id}
                        type="button"
                        data-active={active || undefined}
                        onClick={() => onSelectCjkFont(opt)}
                        style={{ fontFamily: opt.stack }}
                        className={`flex shrink-0 items-center gap-1 rounded-full px-3 py-1 text-xs transition-all ${
                          active
                            ? 'bg-stone-900 font-medium text-white shadow-xs dark:bg-stone-100 dark:text-stone-900'
                            : 'border border-stone-300/80 bg-white text-stone-700 hover:border-stone-400 hover:text-stone-900 dark:border-stone-700/80 dark:bg-stone-800/80 dark:text-stone-300 dark:hover:border-stone-500 dark:hover:text-stone-100'
                        }`}
                      >
                        <span>{opt.name}</span>
                        {opt.status === 'loading' && <SpinnerIcon size={12} />}
                      </button>
                    )
                  })}
                </ScrollableOptionRow>
              </div>
            )}
            <div className="flex items-center gap-2">
              <span className="w-8 shrink-0 text-xs font-medium text-stone-400 dark:text-stone-500">
                {_('share.background')}
              </span>
              <ScrollableOptionRow
                activeKey={prefs.background}
                sessionKey={shareTarget}
                listSignature={BACKGROUND_OPTIONS.map((b) => b.id).join(',')}
                className="gap-2.5 py-2.5 px-1.5"
              >
                {BACKGROUND_OPTIONS.map((b) => {
                  const active = prefs.background === b.id
                  return (
                    <button
                      key={b.id}
                      type="button"
                      data-active={active || undefined}
                      onClick={() => patchPrefs({ background: b.id })}
                      title={_(`share.bg.${b.id}`)}
                      style={{ background: b.colors.bg }}
                      className={`h-6 w-6 shrink-0 rounded-full transition-all ${
                        active
                          ? 'ring-2 ring-stone-900 ring-offset-2 shadow-xs dark:ring-stone-100 dark:ring-offset-stone-900'
                          : 'border border-stone-300/80 hover:scale-110 dark:border-stone-600'
                      }`}
                    />
                  )
                })}
              </ScrollableOptionRow>
            </div>
            <div className="flex items-center gap-2">
              <span className="w-8 shrink-0 text-xs font-medium text-stone-400 dark:text-stone-500">
                {_('share.brandLabel')}
              </span>
              <div className="inline-flex rounded-lg bg-stone-200/60 p-0.5 dark:bg-stone-800">
                {BRAND_OPTIONS.map((b) => {
                  const active = prefs.brand === b
                  return (
                    <button
                      key={b}
                      type="button"
                      translate="no"
                      onClick={() => patchPrefs({ brand: b })}
                      className={`notranslate rounded-md px-2.5 py-1 text-xs transition-all ${
                        active
                          ? 'bg-white font-medium text-stone-900 shadow-xs dark:bg-stone-700 dark:text-stone-100'
                          : 'text-stone-500 hover:text-stone-900 dark:text-stone-400 dark:hover:text-stone-200'
                      }`}
                    >
                      {_(`share.brand.${b}`)}
                    </button>
                  )
                })}
              </div>
            </div>
          </div>
          <div className="mt-4 flex items-center gap-3 pt-1">
            <button
              type="button"
              onClick={() => void copyImage()}
              disabled={exporting}
              className="flex flex-1 items-center justify-center gap-2 rounded-xl border border-stone-300/80 bg-white py-2.5 px-4 text-xs sm:text-sm font-medium text-stone-700 transition-colors hover:bg-stone-50 hover:text-stone-900 disabled:opacity-50 dark:border-stone-700 dark:bg-stone-800/80 dark:text-stone-200 dark:hover:bg-stone-700 dark:hover:text-stone-100"
            >
              {copying ? <SpinnerIcon size={16} /> : copied ? <CheckIcon size={16} /> : <CopyIcon size={16} />}
              <span>{copied ? _('common.copied') : _('share.copyImage')}</span>
            </button>
            <button
              type="button"
              onClick={() => void saveImage()}
              disabled={exporting}
              className="flex flex-1 items-center justify-center gap-2 rounded-xl bg-stone-900 py-2.5 px-4 text-xs sm:text-sm font-medium text-white shadow-xs transition-colors hover:bg-stone-800 disabled:opacity-50 dark:bg-stone-100 dark:text-stone-900 dark:hover:bg-white"
            >
              {saving ? <SpinnerIcon size={16} /> : <DownloadIcon size={16} />}
              <span>{_('share.saveImage')}</span>
            </button>
          </div>
        </div>
      </div>
    </div>,
    document.body,
  )
}

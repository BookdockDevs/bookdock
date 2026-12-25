import { mergeReaderBookGroups, readerBookSettingsSchema } from '@bookdock/shared'
import type { InstanceThemeLibraryRes, ReaderBookDisplaySettings } from '@bookdock/shared'

import { READING_PROFILE_DEFAULTS, parseReadingConfig, pickReadingPresetSnapshot } from '@/features/reader/lib/reading-profiles'
import { mergeBookSettings } from '@/features/reader/lib/view-settings'
import { FONT_OPTIONS, isRetiredLatinFont } from '@/features/reader/types'
import { resolveAppearance, themeApplication, toggleAppearanceHighlight, type GlobalAppearanceState } from '@/features/reading-theme/appearance'
import { INITIAL_THEME_LIBRARY, findThemeCombination, materializeTheme, mergeInstanceThemeLibrary, readThemeLibrary } from '@/features/reading-theme/theme-library'
import { readingThemeSlot } from '@/lib/reading-theme'

export interface NativeReadingThemeInput {
  readingConfig?: string
  deviceConfig?: string
  trial?: string
  customThemes?: string
  deviceThemes?: string
  instanceThemes?: string
  bookSettings?: string
  activePresetId?: string
  availableFonts?: string[]
  hiddenFontIDs?: string[]
}

const NATIVE_READING_DEFAULTS = {
  ...READING_PROFILE_DEFAULTS, fontSize: 20, lineHeight: 1.6, readingMode: 'page' as const,
  pagePageWidth: 0, scrollPageWidth: 0, pageHorizontalPadding: 8, scrollHorizontalPadding: 8,
  pageVerticalPadding: 0, scrollVerticalPadding: 0, showHeader: false, showFooter: true,
  headerLeft: 'none' as const, footerLeft: 'none' as const, footerCenter: 'chapter' as const, footerRight: 'none' as const,
}

export type NativeAppearanceAction =
  | { kind: 'theme'; id: string }
  | { kind: 'palette'; id: string }
  | { kind: 'css'; mode: 'follow' | 'off' | 'card'; id?: string | null }
  | { kind: 'highlight'; id: string }

export function resolveNativeReadingBackground(input: NativeReadingThemeInput, systemDark: boolean): string {
  return resolveNativeThemeState(input, systemDark).pageBackground
}

export function resolveNativeReadingTheme(
  input: NativeReadingThemeInput | undefined, systemDark: boolean, pickTheme?: string, forBook = false,
) {
  const { layout, theme, pageBackground, library, appearance, book, resolved, presets, effectivePresetId, mode, slot, presetSnapshot } =
    resolveNativeThemeState(input, systemDark)
  const palettesById = new Map(library.palettes.map(palette => [palette.id, palette]))
  const themes = library.themes.map(({ id, name, cards }) => {
    const palette = cards.paletteId ? palettesById.get(cards.paletteId) : undefined
    return {
      id,
      name,
      colors: palette?.colors,
      wallpaper: palette?.wallpaperAssetId ? palette : undefined,
      hasCss: Boolean(cards.cssId),
      highlightCount: cards.highlightIds.length,
    }
  })
  const palettes = library.palettes.map(palette => ({
    id: palette.id, name: palette.name, colors: palette.colors,
    wallpaper: palette.wallpaperAssetId ? palette : undefined,
  }))
  const cssCards = library.css.map(({ id, name }) => ({ id, name }))
  const highlightCards = library.highlights.map(({ id, name }) => ({ id, name }))
  const cssMode = book?.theme?.css?.mode ?? appearance.cssMode
  const themePatch = pickTheme
    ? buildNativeAppearancePatch(library, appearance, book, resolved, slot, { kind: 'theme', id: pickTheme }, forBook)
    : undefined
  const otherSlot = slot === 'light' ? 'dark' : 'light'
  const otherResolved = resolveAppearance(library, appearance, book?.theme, otherSlot)
  const currentThemeId = resolved.selectedThemeId ?? resolved.candidateThemeId
  const otherThemeId = otherResolved.selectedThemeId ?? otherResolved.candidateThemeId
  const lightThemeId = slot === 'light' ? currentThemeId : otherThemeId
  const darkThemeId = slot === 'dark' ? currentThemeId : otherThemeId
  return {
    layout,
    theme,
    pageBackground,
    themes,
    palettes,
    cssCards,
    highlightCards,
    presets,
    effectivePresetId,
    selectedThemeId: resolved.selectedThemeId,
    lightThemeId,
    darkThemeId,
    effectivePaletteId: resolved.effectivePaletteId,
    effectiveCssId: resolved.cssId,
    cssMode,
    effectiveHighlightIds: resolved.highlightIds,
    mode,
    slot,
    themePatch,
    presetSnapshot,
  }
}

export function resolveNativeAppearancePatch(
  input: NativeReadingThemeInput | undefined,
  systemDark: boolean,
  action: NativeAppearanceAction,
  forBook = false,
): Record<string, unknown> | undefined {
  const { library, appearance, book, resolved, slot } = resolveNativeThemeState(input, systemDark)
  return buildNativeAppearancePatch(library, appearance, book, resolved, slot, action, forBook)
}

function buildNativeAppearancePatch(
  library: ReturnType<typeof mergeInstanceThemeLibrary>,
  appearance: GlobalAppearanceState,
  book: ReturnType<typeof readerBookSettingsSchema.safeParse>['data'],
  resolved: ReturnType<typeof resolveAppearance>,
  slot: ReturnType<typeof readingThemeSlot>,
  action: NativeAppearanceAction,
  forBook: boolean,
): Record<string, unknown> | undefined {
  if (action.kind === 'theme') {
    const selection = findThemeCombination(library, action.id)
    if (!selection) return undefined
    if (forBook) {
      const cssMode = book?.theme?.css?.mode ?? appearance.cssMode
      const changes = themeApplication(selection, resolved, cssMode === 'follow',
        book?.theme?.highlights ?? { adds: [], removes: [] }, appearance.highlightRemoves)
      const updated = mergeReaderBookGroups(book ?? {}, { theme: {
        selections: { [slot]: { themeId: selection.id, paletteId: selection.cards.paletteId ? null : resolved.effectivePaletteId } },
        ...changes,
      } })
      return { ...updated.theme }
    }
    const changes = themeApplication(selection, resolved, appearance.cssMode === 'follow', {
      adds: appearance.highlightAdds, removes: appearance.highlightRemoves,
    })
    return {
      [slot === 'dark' ? 'darkReadingThemeId' : 'lightReadingThemeId']: selection.id,
      [slot === 'dark' ? 'darkPaletteId' : 'lightPaletteId']: selection.cards.paletteId ? null : resolved.effectivePaletteId,
      highlightAdds: changes.highlights?.adds ?? [], highlightRemoves: changes.highlights?.removes ?? [],
      ...(changes.css ? { appearanceCssMode: changes.css.mode, appearanceCssId: changes.css.cssId ?? null } : {}),
    }
  }
  if (action.kind === 'palette') {
    if (!library.palettes.some(palette => palette.id === action.id)) return undefined
    if (forBook) {
      const existingSlot = book?.theme?.selections?.[slot]
      const updated = mergeReaderBookGroups(book ?? {}, {
        theme: { selections: { [slot]: { themeId: existingSlot?.themeId ?? null, paletteId: action.id } } },
      })
      return { ...updated.theme }
    }
    return { [slot === 'dark' ? 'darkPaletteId' : 'lightPaletteId']: action.id }
  }
  if (action.kind === 'css') {
    const cssId = action.mode === 'card' ? (action.id ?? null) : null
    if (action.mode === 'card' && (!cssId || !library.css.some(card => card.id === cssId))) return undefined
    if (forBook) {
      const css = action.mode === 'card' ? { mode: 'card' as const, cssId } : { mode: action.mode }
      const updated = mergeReaderBookGroups(book ?? {}, { theme: { css } })
      return { ...updated.theme }
    }
    return { appearanceCssMode: action.mode, appearanceCssId: cssId }
  }
  if (!library.highlights.some(rule => rule.id === action.id)) return undefined
  const highlights = toggleAppearanceHighlight(library, appearance, forBook ? (book?.theme ?? {}) : undefined, slot, action.id)
  if (!highlights) return undefined
  if (forBook) {
    const updated = mergeReaderBookGroups(book ?? {}, { theme: { highlights } })
    return { ...updated.theme }
  }
  return { highlightAdds: highlights.adds, highlightRemoves: highlights.removes }
}

interface ParsedNativeThemeInput {
  input: {
    readingConfig?: string
    deviceConfig?: string
    trial?: string
    customThemes?: string
    deviceThemes?: string
    instanceThemes?: string
    bookSettings?: string
    activePresetId?: string
    availableFonts?: string[]
    hiddenFontIDs?: string[]
  }
  layout: ReturnType<typeof mergeBookSettings> & { pageCurlEnabled: boolean }
  library: ReturnType<typeof mergeInstanceThemeLibrary>
  effectiveLibrary: ReturnType<typeof mergeInstanceThemeLibrary>
  appearance: GlobalAppearanceState
  book: ReturnType<typeof readerBookSettingsSchema.safeParse>['data']
  presets: Array<{ id: string; name: string }>
  effectivePresetId: string | null
  mode: 'system' | 'light' | 'dark'
  presetSnapshot: ReturnType<typeof pickReadingPresetSnapshot>
  trialCards: {
    themeCards?: { paletteId: string | null; cssId: string | null; highlightIds: string[] }
    paletteId?: string
    cssId?: string
    highlightId?: string
  } | null
}

let cachedParsedNativeInput: ParsedNativeThemeInput | null = null

function sameStringArray(a: string[] | undefined, b: string[] | undefined): boolean {
  if (a === b) return true
  if (!a || !b || a.length !== b.length) return false
  for (let i = 0; i < a.length; i++) {
    if (a[i] !== b[i]) return false
  }
  return true
}

function matchesCachedNativeInput(
  cached: ParsedNativeThemeInput['input'],
  input: NativeReadingThemeInput | undefined,
): boolean {
  return cached.readingConfig === input?.readingConfig
    && cached.deviceConfig === input?.deviceConfig
    && cached.trial === input?.trial
    && cached.customThemes === input?.customThemes
    && cached.deviceThemes === input?.deviceThemes
    && cached.instanceThemes === input?.instanceThemes
    && cached.bookSettings === input?.bookSettings
    && cached.activePresetId === input?.activePresetId
    && sameStringArray(cached.availableFonts, input?.availableFonts)
    && sameStringArray(cached.hiddenFontIDs, input?.hiddenFontIDs)
}

function getParsedNativeThemeInput(input: NativeReadingThemeInput | undefined): ParsedNativeThemeInput {
  if (cachedParsedNativeInput && matchesCachedNativeInput(cachedParsedNativeInput.input, input)) {
    return cachedParsedNativeInput
  }
  const account = parseReadingConfig(input?.readingConfig, { preservePartialPresets: true })
  const device = parseJSON(input?.deviceConfig) as (NonNullable<ReturnType<typeof parseReadingConfig>> & {
    global: { pageCurlEnabled?: boolean }
  }) | undefined
  const rawBook = parseJSON(input?.bookSettings) as { layout?: { lineHeight?: unknown } } | undefined
  const parsedBook = readerBookSettingsSchema.safeParse({ ...rawBook, layout: { ...rawBook?.layout, lineHeight: undefined } })
  const book = parsedBook.success ? parsedBook.data : undefined
  if (book?.layout && typeof rawBook?.layout?.lineHeight === 'number') {
    book.layout.lineHeight = Math.max(1, Math.min(3, rawBook.layout.lineHeight))
  }
  const global = { ...NATIVE_READING_DEFAULTS, ...device?.global }
  const presetMap = new Map((device?.presets ?? []).map(preset => [preset.id, preset]))
  for (const preset of account?.presets ?? []) presetMap.set(preset.id, preset)
  const active = input?.activePresetId ? presetMap.get(input.activePresetId) : undefined
  const effectivePresetId = active?.id ?? null
  const activeFields = active ? pickReadingPresetSnapshot(active.snapshot) : {}
  const overrides = Object.fromEntries(Object.entries(activeFields).filter(([, value]) => value !== undefined))
  const snapshot = { ...global, ...overrides }
  const profile = readerBookSettingsSchema.safeParse({
    font: snapshot, layout: { ...snapshot, lineHeight: undefined }, display: snapshot,
  })
  const groups = profile.success ? profile.data : undefined
  const lineHeight = typeof snapshot.lineHeight === 'number' ? Math.max(1, Math.min(3, snapshot.lineHeight)) : NATIVE_READING_DEFAULTS.lineHeight
  const mergedLayout = mergeBookSettings({
    ...NATIVE_READING_DEFAULTS, ideaDisplayMode: 'sidebar',
    ...groups?.font, ...groups?.layout, ...groups?.display, lineHeight,
  }, book)
  const bookDisplay = book?.display
  const presetDisplay = readerBookSettingsSchema.shape.display.safeParse(activeFields).data
  const hasPageMode = (display?: ReaderBookDisplaySettings) => display?.readingMode !== undefined
    || display?.pageAnimation !== undefined || display?.pageCurlEnabled !== undefined
  const modeSource = [bookDisplay, presetDisplay].find(hasPageMode) ?? global
  const layout = {
    ...mergedLayout,
    pageCurlEnabled: mergedLayout.readingMode === 'page' && mergedLayout.pageAnimation && modeSource.pageCurlEnabled === true,
  }
  const personal = readThemeLibrary(input?.customThemes) ?? INITIAL_THEME_LIBRARY
  const deviceLibrary = readThemeLibrary(input?.deviceThemes)
  const localThemes = deviceLibrary?.themes.filter(item => !input?.customThemes || !INITIAL_THEME_LIBRARY.themes.some(builtin => builtin.id === item.id)) ?? []
  const localPalettes = deviceLibrary?.palettes.filter(item => !input?.customThemes || !INITIAL_THEME_LIBRARY.palettes.some(builtin => builtin.id === item.id)) ?? []
  const combined = {
    themes: [...personal.themes.filter(item => !localThemes.some(local => local.id === item.id)), ...localThemes],
    palettes: [...personal.palettes.filter(item => !localPalettes.some(local => local.id === item.id)), ...localPalettes],
    css: [...personal.css.filter(item => !deviceLibrary?.css.some(local => local.id === item.id)), ...(deviceLibrary?.css ?? [])],
    highlights: [...personal.highlights.filter(item => !deviceLibrary?.highlights.some(local => local.id === item.id)), ...(deviceLibrary?.highlights ?? [])],
  }
  const instance = parseJSON(input?.instanceThemes) as InstanceThemeLibraryRes | undefined
  const library = mergeInstanceThemeLibrary({
    ...combined,
    themes: [...INITIAL_THEME_LIBRARY.themes.filter(theme => !combined.themes.some(item => item.id === theme.id)), ...combined.themes],
    palettes: [...INITIAL_THEME_LIBRARY.palettes.filter(palette => !combined.palettes.some(item => item.id === palette.id)), ...combined.palettes],
  }, instance)
  const mode = global.readingThemeMode === 'light' || global.readingThemeMode === 'dark' ? global.readingThemeMode : 'system'
  const appearance: GlobalAppearanceState = {
    lightReadingThemeId: stringOrNull(global.lightReadingThemeId) ?? 'paper',
    darkReadingThemeId: stringOrNull(global.darkReadingThemeId) ?? 'night',
    lightPaletteId: stringOrNull(global.lightPaletteId),
    darkPaletteId: stringOrNull(global.darkPaletteId),
    cssMode: global.appearanceCssMode === 'off' || global.appearanceCssMode === 'card' ? global.appearanceCssMode : 'follow',
    cssId: stringOrNull(global.appearanceCssId),
    highlightAdds: strings(global.highlightAdds),
    highlightRemoves: strings(global.highlightRemoves),
  }
  const trial = readThemeLibrary(input?.trial)
  const effectiveLibrary = trial ? {
    ...library,
    palettes: [...trial.palettes, ...library.palettes],
    css: [...trial.css, ...library.css],
    highlights: [...trial.highlights, ...library.highlights],
  } : library
  const trialCards = trial ? {
    themeCards: trial.themes[0]?.cards,
    paletteId: trial.palettes[0]?.id,
    cssId: trial.css[0]?.id,
    highlightId: trial.highlights[0]?.id,
  } : null
  const presets = [...presetMap.values()].map(({ id, name }) => ({ id, name }))
  const presetSnapshot = pickReadingPresetSnapshot({
    ...snapshot, ...book?.font, ...book?.layout, ...book?.display, ...layout,
  })
  const availableFonts = input?.availableFonts && new Set(input.availableFonts)
  const hiddenFonts = new Set(input?.hiddenFontIDs)
  const font = [layout.fontFamily, groups?.font?.fontFamily, global.fontFamily].find((id): id is string => {
    if (typeof id !== 'string' || !id) return false
    if (id === 'sans-serif' || isRetiredLatinFont(id)) return true
    return !hiddenFonts.has(id) && (!availableFonts || availableFonts.has(id) || FONT_OPTIONS.some(option => option.id === id))
  })
  layout.fontFamily = font && !isRetiredLatinFont(font) ? font : 'sans-serif'

  cachedParsedNativeInput = {
    input: {
      readingConfig: input?.readingConfig,
      deviceConfig: input?.deviceConfig,
      trial: input?.trial,
      customThemes: input?.customThemes,
      deviceThemes: input?.deviceThemes,
      instanceThemes: input?.instanceThemes,
      bookSettings: input?.bookSettings,
      activePresetId: input?.activePresetId,
      availableFonts: input?.availableFonts ? [...input.availableFonts] : undefined,
      hiddenFontIDs: input?.hiddenFontIDs ? [...input.hiddenFontIDs] : undefined,
    },
    layout,
    library,
    effectiveLibrary,
    appearance,
    book,
    presets,
    effectivePresetId,
    mode,
    presetSnapshot,
    trialCards,
  }
  return cachedParsedNativeInput
}

function resolveNativeThemeState(input: NativeReadingThemeInput | undefined, systemDark: boolean) {
  const parsed = getParsedNativeThemeInput(input)
  const slot = readingThemeSlot(parsed.mode, systemDark ? 'dark' : 'light')
  const resolved = resolveAppearance(parsed.library, parsed.appearance, parsed.book?.theme, slot)
  const trialCards = parsed.trialCards
  const theme = materializeTheme(parsed.effectiveLibrary, {
    id: 'book-appearance', name: '',
    cards: trialCards?.themeCards ?? {
      paletteId: trialCards?.paletteId ?? resolved.effectivePaletteId,
      cssId: trialCards?.cssId ?? resolved.cssId,
      highlightIds: trialCards?.highlightId
        ? [trialCards.highlightId, ...resolved.highlightIds.filter(id => id !== trialCards.highlightId)]
        : resolved.highlightIds,
    },
  })
  const pageBackground = theme.colors.pageBg ?? theme.colors.bg
  return {
    layout: parsed.layout,
    theme,
    pageBackground,
    library: parsed.library,
    appearance: parsed.appearance,
    book: parsed.book,
    resolved,
    presets: parsed.presets,
    effectivePresetId: parsed.effectivePresetId,
    mode: parsed.mode,
    slot,
    presetSnapshot: parsed.presetSnapshot,
  }
}

function parseJSON(raw: string | undefined): unknown {
  try { return raw ? JSON.parse(raw) : undefined } catch { return undefined }
}

const stringOrNull = (value: unknown): string | null => typeof value === 'string' ? value : null
const strings = (value: unknown): string[] => Array.isArray(value) ? value.filter(item => typeof item === 'string') : []

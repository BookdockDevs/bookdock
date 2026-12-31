import type { ReaderBookGroupsPatch, ReaderBookThemeSettings } from '@bookdock/shared'
import { mergeReaderBookGroups, readerBookThemeSettingsSchema } from '@bookdock/shared'

import type { BaseThemeColors, ReadingThemeSlot } from '@/lib/reading-theme'
import { PRESET_READING_THEMES } from '@/lib/reading-theme'

import { findThemeCombination, resolveDefaultThemeChoice, upsertThemeCard, type ReadingThemeLibrary, type SavedReadingTheme } from './theme-library'

type SlotOverrides = Pick<ReaderBookThemeSettings, 'lightCss' | 'darkCss' | 'lightHighlights' | 'darkHighlights'>
type Layers = Pick<ReaderBookThemeSettings, 'css' | 'highlights'>

export function readSlotOverrides(raw: Partial<Record<keyof SlotOverrides, unknown>>): SlotOverrides {
  const shape = readerBookThemeSettingsSchema.shape
  return {
    lightCss: shape.lightCss.safeParse(raw.lightCss ?? undefined).data,
    darkCss: shape.darkCss.safeParse(raw.darkCss ?? undefined).data,
    lightHighlights: shape.lightHighlights.safeParse(raw.lightHighlights ?? undefined).data,
    darkHighlights: shape.darkHighlights.safeParse(raw.darkHighlights ?? undefined).data,
  }
}

export function slotPatch(slot: ReadingThemeSlot, { css, highlights }: Layers): SlotOverrides {
  const patch: SlotOverrides = {}
  if (css) patch[`${slot}Css`] = css
  if (highlights) patch[`${slot}Highlights`] = highlights
  return patch
}

export function appearanceLayers(global: GlobalAppearanceState, book: ReaderBookThemeSettings | undefined, slot: ReadingThemeSlot) {
  const bookCss = book?.[`${slot}Css`] ?? book?.css
  const css = bookCss ?? global[`${slot}Css`] ?? { mode: global.cssMode, cssId: global.cssId }
  const highlights = global[`${slot}Highlights`] ?? { adds: global.highlightAdds, removes: global.highlightRemoves }
  const bookHighlights = book?.[`${slot}Highlights`] ?? book?.highlights
  const legacyCss = bookCss ? undefined : book?.selections?.[slot]?.legacyCards?.cssId
  return { css, legacyCss, highlights, bookHighlights }
}

/** Global appearance layers (readingConfig.global; independent of presets). */
export interface GlobalAppearanceState extends SlotOverrides {
  lightReadingThemeId: string
  darkReadingThemeId: string
  lightPaletteId: string | null
  darkPaletteId: string | null
  cssMode: 'follow' | 'off' | 'card'
  cssId: string | null
  highlightAdds: string[]
  highlightRemoves: string[]
}

/** The appearance as it resolves for one slot, after every layer. */
export interface ResolvedAppearance {
  /** The theme the selection chain points at for this slot (the judged candidate). */
  candidateThemeId: string
  /** The theme shown as selected; null means there is no unambiguous match. */
  selectedThemeId: string | null
  /** Explicit-or-theme palette; null = nothing pins a palette. */
  paletteId: string | null
  /** Concrete palette used for colors (falls back to the slot's built-in). */
  effectivePaletteId: string
  cssId: string | null
  highlightIds: string[]
}

export function slotFallbackPaletteId(slot: ReadingThemeSlot): string {
  return slot === 'dark' ? 'night' : 'paper'
}

/** Palette colors for an id, falling back to the slot's built-in palette. */
export function paletteColorsOf(library: ReadingThemeLibrary, paletteId: string | null, slot: ReadingThemeSlot): BaseThemeColors {
  const fallbackId = slotFallbackPaletteId(slot)
  const palette = (paletteId ? library.palettes.find((item) => item.id === paletteId) : undefined)
    ?? (paletteId ? PRESET_READING_THEMES.find((item) => item.id === paletteId) : undefined)
    ?? library.palettes.find((item) => item.id === fallbackId)
    ?? PRESET_READING_THEMES.find((item) => item.id === fallbackId)
    ?? PRESET_READING_THEMES[0]!
  return palette.colors
}

function themePaletteOf(theme: SavedReadingTheme | undefined): string | null {
  return theme?.cards.paletteId ?? null
}

/**
 * Layered highlight resolution: the candidate theme's rules, then the global
 * removes and adds, then the book's removes and adds. Dedupe keeps the first
 * occurrence. Every enabled rule enters the list — there is no count cap.
 */
export function applyHighlightLayers(
  base: string[],
  globalRemoves: string[],
  globalAdds: string[],
  book?: ReaderBookThemeSettings['highlights'],
): string[] {
  const globallyRemoved = new Set(globalRemoves)
  const bookRemoved = new Set(book?.removes ?? [])
  const bookAdded = new Set(book?.adds ?? [])
  const ids: string[] = []
  const seen = new Set<string>()
  const push = (id: string) => {
    // The book layer is the most specific one: its adds resurrect a globally
    // removed rule, and its removes hide anything the upper layers enable.
    if (seen.has(id) || bookRemoved.has(id)) return
    if (globallyRemoved.has(id) && !bookAdded.has(id)) return
    seen.add(id)
    ids.push(id)
  }
  for (const id of base) push(id)
  for (const id of globalAdds) push(id)
  for (const id of book?.adds ?? []) push(id)
  return ids
}

export function toggleAppearanceHighlight(
  library: ReadingThemeLibrary,
  global: GlobalAppearanceState,
  book: ReaderBookThemeSettings | undefined,
  slot: ReadingThemeSlot,
  id: string,
): NonNullable<ReaderBookThemeSettings['highlights']> | null {
  const current = resolveAppearance(library, global, book, slot)
  const { highlights, bookHighlights } = appearanceLayers(global, book, slot)
  const { adds, removes } = book ? bookHighlights ?? { adds: [], removes: [] } : highlights
  if (current.highlightIds.includes(id)) {
    return { adds: adds.filter((rule) => rule !== id), removes: [...new Set([...removes, id])] }
  }
  return { adds: [...new Set([...adds, id])], removes: removes.filter((rule) => rule !== id) }
}

export function themeApplication(
  theme: SavedReadingTheme,
  current: ResolvedAppearance,
  followsThemeCss: boolean,
  ownHighlights: NonNullable<ReaderBookThemeSettings['highlights']>,
  inheritedRemovals: string[] = [],
): Pick<ReaderBookThemeSettings, 'css' | 'highlights'> {
  const required = new Set(theme.cards.highlightIds)
  const css = theme.cards.cssId
    ? { mode: 'follow' as const }
    : followsThemeCss && current.cssId ? { mode: 'card' as const, cssId: current.cssId } : undefined
  const retainedAdds = required.size ? inheritedRemovals.filter((id) => required.has(id)) : current.highlightIds
  return {
    css,
    highlights: {
      adds: [...new Set([...retainedAdds, ...ownHighlights.adds])],
      removes: ownHighlights.removes.filter((id) => !required.has(id)),
    },
  }
}

export function themeSlotPatch(
  theme: SavedReadingTheme,
  current: ResolvedAppearance,
  global: GlobalAppearanceState,
  book: ReaderBookThemeSettings | undefined,
  slot: ReadingThemeSlot,
): SlotOverrides {
  const { css, legacyCss, highlights, bookHighlights } = appearanceLayers(global, book, slot)
  const own = book ? bookHighlights ?? { adds: [], removes: [] } : highlights
  return slotPatch(slot, themeApplication(theme, current, css.mode === 'follow' || legacyCss !== undefined,
    own, book ? highlights.removes : []))
}

/** Whether `candidate` is shown as selected for the resolved state. */
export function themeMatchesState(
  library: ReadingThemeLibrary,
  candidateThemeId: string,
  resolved: { paletteId: string | null; cssId: string | null; highlightIds: string[] },
): boolean {
  const theme = findThemeCombination(library, candidateThemeId)
  if (!theme) return false
  const { paletteId, cssId, highlightIds } = theme.cards
  if (paletteId != null && resolved.paletteId !== paletteId) return false
  if (cssId != null && resolved.cssId !== cssId) return false
  if (highlightIds.length > 0) {
    // The theme's rules must all still be enabled with their relative order
    // unchanged (an order-preserving subsequence of the effective list).
    let cursor = 0
    for (const id of highlightIds) {
      const found = resolved.highlightIds.indexOf(id, cursor)
      if (found === -1) return false
      cursor = found + 1
    }
  }
  return true
}

/**
 * The appearance that results from applying `theme` in the reader's editing
 * scope — the same writes `pickTheme` performs, re-resolved so a trial shows
 * exactly what applying would produce. A theme keeps the components it does
 * not define, and an unsaved editor draft resolves against a library extended
 * with the draft itself.
 */
export function trialAppearanceAfterTheme(
  library: ReadingThemeLibrary,
  global: GlobalAppearanceState,
  book: ReaderBookThemeSettings | undefined,
  slot: ReadingThemeSlot,
  theme: SavedReadingTheme,
): ResolvedAppearance {
  const trialLibrary = { ...library, themes: upsertThemeCard(library.themes, theme) }
  if (book) {
    const resolved = resolveAppearance(trialLibrary, global, book, slot)
    const patch: ReaderBookGroupsPatch['theme'] = {
      selections: { [slot]: { themeId: theme.id, paletteId: theme.cards.paletteId ? null : resolved.effectivePaletteId } },
      ...themeSlotPatch(theme, resolved, global, book, slot),
    }
    const nextBook = mergeReaderBookGroups({ theme: book }, { theme: patch }).theme
    return resolveAppearance(trialLibrary, global, nextBook, slot)
  }
  const resolved = resolveAppearance(trialLibrary, global, undefined, slot)
  const nextGlobal: GlobalAppearanceState = {
    ...global,
    ...(slot === 'dark'
      ? { darkReadingThemeId: theme.id, darkPaletteId: theme.cards.paletteId ? null : resolved.effectivePaletteId }
      : { lightReadingThemeId: theme.id, lightPaletteId: theme.cards.paletteId ? null : resolved.effectivePaletteId }),
    ...themeSlotPatch(theme, resolved, global, undefined, slot),
  }
  return resolveAppearance(trialLibrary, nextGlobal, undefined, slot)
}

export function resolveSlotTheme(
  library: ReadingThemeLibrary,
  global: GlobalAppearanceState,
  book: ReaderBookThemeSettings | undefined,
  slot: ReadingThemeSlot,
) {
  const fallbackId = slotFallbackPaletteId(slot)
  const slotDefaultId = resolveDefaultThemeChoice(
    library,
    slot === 'dark' ? global.darkReadingThemeId : global.lightReadingThemeId,
    fallbackId,
  ) ?? fallbackId
  const bookSlot = book?.selections?.[slot]
  const bookTheme = findThemeCombination(library, bookSlot?.themeId ?? undefined)
  return {
    id: bookTheme?.id ?? slotDefaultId,
    theme: bookTheme ?? findThemeCombination(library, slotDefaultId),
    isBookTheme: bookTheme !== undefined,
  }
}

export function resolveAppearance(
  library: ReadingThemeLibrary,
  global: GlobalAppearanceState,
  book: ReaderBookThemeSettings | undefined,
  slot: ReadingThemeSlot,
): ResolvedAppearance {
  const { id: candidateThemeId, theme: candidate, isBookTheme } = resolveSlotTheme(library, global, book, slot)
  const bookSlot = book?.selections?.[slot]

  const globalPalette = slot === 'dark' ? global.darkPaletteId : global.lightPaletteId
  const paletteId = bookSlot?.paletteId ?? (isBookTheme ? null : globalPalette) ?? themePaletteOf(candidate)
  const effectivePaletteId = paletteId ?? slotFallbackPaletteId(slot)

  const themeCssId = candidate?.cards.cssId ?? null
  const { css, legacyCss, highlights, bookHighlights } = appearanceLayers(global, book, slot)
  const cssChoice = legacyCss !== undefined ? legacyCss
    : css.mode === 'card' ? css.cssId : css.mode === 'follow' ? themeCssId : null

  const cssId = cssChoice && library.css.some((item) => item.id === cssChoice) ? cssChoice : null
  const base = bookSlot?.legacyCards?.highlightIds ?? candidate?.cards.highlightIds ?? []
  const rules = new Set(library.highlights.map((rule) => rule.id))
  const highlightIds = applyHighlightLayers(
    base.filter((id) => rules.has(id)),
    highlights.removes,
    highlights.adds.filter((id) => rules.has(id)),
    bookHighlights && { ...bookHighlights, adds: bookHighlights.adds.filter((id) => rules.has(id)) },
  )

  let selectedThemeId: string | null = candidateThemeId
  if (!themeMatchesState(library, candidateThemeId, { paletteId, cssId, highlightIds })) {
    const matches = library.themes.filter(({ cards }) =>
      cards.paletteId === effectivePaletteId &&
      cards.cssId === cssId &&
      cards.highlightIds.length === highlightIds.length &&
      cards.highlightIds.every((id, index) => id === highlightIds[index]))
    selectedThemeId = matches.length === 1 ? matches[0]!.id : null
  }

  return {
    candidateThemeId,
    selectedThemeId,
    paletteId,
    effectivePaletteId,
    cssId,
    highlightIds,
  }
}

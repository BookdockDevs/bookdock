import { describe, expect, it } from 'vitest'

import { composeMarginalLine, estimateRemainingMinutes } from '../features/reader/lib/marginals'
import { foldReadingChange, parseReadingConfig, serializeReadingConfig } from '../features/reader/lib/reading-profiles'
import { resolveNativeAppearancePatch, resolveNativeReadingBackground, resolveNativeReadingTheme } from './native-appearance'

const personal = JSON.stringify({
  version: 3,
  palettes: [{ id: 'personal', name: 'Personal', colors: { bg: '#ffeecc', fg: '#111111', primary: '#887766' } }],
  css: [], highlights: [],
  themes: [{ id: 'day', name: 'Day', cards: { paletteId: 'personal', cssId: null, highlightIds: [] } }],
})

const instance = JSON.stringify({
  palettes: [{ id: 'instance', name: 'Instance', colors: { bg: '#112233', fg: '#eeeeee', primary: '#99aabb' }, wallpaperAssetId: 'wall' }],
  css: [{ id: 'ink', name: 'Ink', contentCss: 'p { color: #eeddcc; }', uiCss: '', assets: [] }],
  highlights: [{ id: 'match', name: 'Match', pattern: 'verified', enabled: true, isRegex: false }],
  themes: [{ id: 'evening', name: 'Evening', cards: { paletteId: 'instance', cssId: 'ink', highlightIds: ['match'] } }],
})

const readingConfig = JSON.stringify({
  global: { readingThemeMode: 'system', lightReadingThemeId: 'day', darkReadingThemeId: 'evening', fontSize: 23 },
  presets: [{ id: 'large', name: 'Large', snapshot: { fontSize: 34 } }],
})

describe('native appearance', () => {
  it('uses the current page color when reopening a book and honors per-slot overrides', () => {
    const source = {
      deviceConfig: JSON.stringify({ global: { lightReadingThemeId: 'cream' } }),
      bookSettings: JSON.stringify({ theme: { selections: { dark: { themeId: 'sepia', paletteId: null } } } }),
    }
    const changed = {
      ...source,
      customThemes: JSON.stringify({
        version: 3,
        palettes: [{ id: 'dual', name: 'Dual', colors: { bg: '#8899aa', outsideBg: '#8899aa', pageBg: '#ddeeff', fg: '#112233', primary: '#445566' } }],
        css: [], highlights: [],
        themes: [{ id: 'new', name: 'New', cards: { paletteId: 'dual', cssId: null, highlightIds: [] } }],
      }),
      deviceConfig: JSON.stringify({ global: { lightReadingThemeId: 'new' } }),
    }

    expect(resolveNativeReadingBackground(source, false)).toBe('#F4ECE4')
    expect(resolveNativeReadingBackground(changed, false)).toBe('#ddeeff')
    expect(resolveNativeReadingBackground(changed, true)).toBe('#DFECE4')
    const forcedLight = JSON.stringify({ global: { readingThemeMode: 'light', lightReadingThemeId: 'new' } })
    expect(resolveNativeReadingBackground({ ...changed, deviceConfig: forcedLight }, true)).toBe('#ddeeff')
  })

  it('exposes the displayed theme match and both slot theme ids', () => {
    const source = {
      deviceConfig: JSON.stringify({ global: { lightReadingThemeId: 'cream', lightPaletteId: 'sepia', darkReadingThemeId: 'night' } }),
      bookSettings: JSON.stringify({ theme: { selections: { dark: { themeId: 'paper', paletteId: null } } } }),
    }

    expect(resolveNativeReadingTheme(source, false)).toMatchObject({
      selectedThemeId: 'sepia', effectivePaletteId: 'sepia', lightThemeId: 'sepia', darkThemeId: 'paper',
    })
    expect(resolveNativeReadingTheme(source, true)).toMatchObject({
      selectedThemeId: 'paper', effectivePaletteId: 'paper', lightThemeId: 'sepia', darkThemeId: 'paper',
    })

    const customSource = {
      ...source,
      instanceThemes: instance,
      deviceConfig: JSON.stringify({ global: { lightReadingThemeId: 'cream', lightPaletteId: 'sepia', highlightAdds: ['match'] } }),
    }
    expect(resolveNativeReadingTheme(customSource, false)).toMatchObject({
      selectedThemeId: null, effectivePaletteId: 'sepia', lightThemeId: 'cream', darkThemeId: 'paper',
    })
  })

  it('skips hidden font choices in reading order without replacing the saved choice', () => {
    const source = {
      bookSettings: JSON.stringify({ font: { fontFamily: 'device-book' } }),
      deviceConfig: JSON.stringify({
        global: { fontFamily: 'device-default' },
        presets: [{ id: 'active', name: 'Active', snapshot: { fontFamily: 'device-preset' } }],
      }),
      activePresetId: 'active',
      availableFonts: ['device-book', 'device-preset', 'device-default'],
    }

    const hidden = resolveNativeReadingTheme({ ...source, hiddenFontIDs: ['device-book'] }, false)
    expect(hidden.layout.fontFamily).toBe('device-preset')
    expect(hidden.presetSnapshot.fontFamily).toBe('device-book')
    expect(resolveNativeReadingTheme({ ...source, availableFonts: ['device-default'] }, false).layout.fontFamily).toBe('device-default')
    expect(resolveNativeReadingTheme({ ...source, availableFonts: [] }, false).layout.fontFamily).toBe('sans-serif')
    expect(resolveNativeReadingTheme(source, false).layout.fontFamily).toBe('device-book')
  })

  it('keeps the chapter estimate field in device defaults, account presets and book overrides', () => {
    const source = {
      deviceConfig: JSON.stringify({ global: { footerRight: 'chapterRemainingTime' } }),
      readingConfig: JSON.stringify({
        global: {},
        presets: [{ id: 'remaining', name: 'Remaining', snapshot: { headerRight: 'chapterRemainingTime' } }],
      }),
      activePresetId: 'remaining',
      bookSettings: JSON.stringify({ display: { footerLeft: 'chapterRemainingTime' } }),
    }

    expect(resolveNativeReadingTheme(source, false).layout).toMatchObject({
      footerRight: 'chapterRemainingTime',
      headerRight: 'chapterRemainingTime',
      footerLeft: 'chapterRemainingTime',
    })
  })

  it('rounds up the chapter estimate and leaves its slot empty when data is missing', () => {
    const fields = ['none', 'chapter', 'chapterRemainingTime'] as const
    const context = {
      bookTitle: 'Book', chapterTitle: 'Chapter',
      chapterFraction: undefined, bookFraction: undefined, chapterWordCount: undefined,
    }
    expect(estimateRemainingMinutes(801)).toBe(2)
    expect(estimateRemainingMinutes(1000, 400)).toBe(3)
    expect(estimateRemainingMinutes(1000, 20)).toBe(2)
    expect(estimateRemainingMinutes(1000, 10_000)).toBe(2)
    expect(estimateRemainingMinutes(1000, null)).toBe(2)
    expect(composeMarginalLine([...fields], context)).toEqual(['', 'Chapter', ''])
    expect(composeMarginalLine([...fields], { ...context, chapterRemainingTime: '2 min left' }))
      .toEqual(['', 'Chapter', '2 min left'])
  })

  it('trials a draft without changing the saved selection or library', () => {
    const trial = JSON.stringify({ version: 3, themes: [], css: [], highlights: [],
      palettes: [{ id: 'draft', name: 'Test', colors: { bg: '#abc123', fg: '#111111', primary: '#123456' } }] })
    const before = resolveNativeReadingTheme({}, false)
    const preview = resolveNativeReadingTheme({ trial }, false)
    expect(preview.theme.colors.bg).toBe('#abc123')
    expect(preview.palettes).toEqual(before.palettes)
    expect(preview.selectedThemeId).toBe(before.selectedThemeId)
    expect(resolveNativeReadingTheme({}, false).theme).toEqual(before.theme)
  })

  it('includes a device theme alongside account and instance themes', () => {
    const deviceThemes = JSON.stringify({
      version: 3,
      palettes: [{ id: 'device-ink', name: 'Device Ink', colors: { bg: '#123456', fg: '#eeeeee', primary: '#556677' } }],
      css: [], highlights: [],
      themes: [{ id: 'device-day', name: 'Local Day', cards: { paletteId: 'device-ink', cssId: null, highlightIds: [] } }],
    })
    const deviceConfig = JSON.stringify({ global: { lightReadingThemeId: 'device-day' } })
    const result = resolveNativeReadingTheme({ deviceThemes, deviceConfig, customThemes: personal, instanceThemes: instance }, false)
    expect(result.theme.colors.bg).toBe('#123456')
    expect(result.themes.map(theme => theme.id)).toEqual(expect.arrayContaining(['device-day', 'day', 'evening']))
  })
  it('starts from mobile defaults while exposing the account libraries and named presets', () => {
    const source = { readingConfig, customThemes: personal, instanceThemes: instance }
    const light = resolveNativeReadingTheme(source, false)
    const dark = resolveNativeReadingTheme(source, true)
    const scroll = resolveNativeReadingTheme({ ...source, deviceConfig: JSON.stringify({ global: { readingMode: 'scroll' } }) }, false)
    expect(light.layout).toMatchObject({ fontSize: 20, lineHeight: 1.6, readingMode: 'page', horizontalPadding: 24 })
    expect(scroll.layout).toMatchObject({ readingMode: 'scroll', horizontalPadding: 24 })
    expect(light.theme.colors.bg).toBe('#F4F4F4')
    expect(dark.theme.colors.bg).toBe('#111111')
    expect(light.presets).toContainEqual({ id: 'large', name: 'Large' })
    expect(light.themes.map(theme => theme.id)).toEqual(expect.arrayContaining(['day', 'evening']))
  })

  it('uses an explicitly activated preset and then local book overrides without changing the theme', () => {
    const deviceConfig = JSON.stringify({ global: { fontSize: 22, lightReadingThemeId: 'day', darkReadingThemeId: 'evening' } })
    const source = { readingConfig, deviceConfig, customThemes: personal, instanceThemes: instance }
    const bookSettings = JSON.stringify({ boundPresetId: 'large', layout: { lineHeight: 2.2 } })
    const input = { ...source, bookSettings, activePresetId: 'large' }
    const resolved = resolveNativeReadingTheme(input, false)
    expect(resolved.layout).toMatchObject({ fontSize: 34, lineHeight: 2.2 })
    expect(resolved.theme.colors.bg).toBe('#ffeecc')
    const deselected = resolveNativeReadingTheme({ ...input, activePresetId: undefined }, false)
    expect(deselected.layout).toMatchObject({ fontSize: 22, lineHeight: 2.2 })
    expect(deselected.theme).toEqual(resolved.theme)
    expect(resolveNativeReadingTheme(source, true).theme).toMatchObject({
      colors: { bg: '#112233' },
      wallpaperAssetId: 'wall',
      contentCss: 'p { color: #eeddcc; }',
      highlightRules: [{ id: 'match', enabled: true }],
    })
  })

  it('overlays a partial device preset without resetting other mobile defaults', () => {
    const source = {
      deviceConfig: JSON.stringify({
        global: { readingMode: 'scroll', scrollHorizontalPadding: 28, pageHorizontalPadding: 12 },
        presets: [{ id: 'device', name: 'Device', snapshot: { fontWeight: 500, pageHorizontalPadding: 24 } }],
      }),
      bookSettings: JSON.stringify({ layout: { paragraphSpacing: 0.7 } }),
      activePresetId: 'device',
    }
    expect(resolveNativeReadingTheme(source, false).layout).toMatchObject({
      readingMode: 'scroll',
      fontWeight: 500,
      horizontalPadding: 28,
      paragraphSpacing: 0.7,
    })
  })

  it('inherits the device conversion and layout when an account preset omits those fields', () => {
    const source = {
      deviceConfig: JSON.stringify({ global: { chineseConversion: 'traditional', fontSize: 26, lineHeight: 2.2 } }),
      readingConfig: JSON.stringify({
        global: { chineseConversion: 'off', lineHeight: 1.5 },
        presets: [
          { id: 'partial', name: 'Partial', snapshot: { fontWeight: 700 } },
          { id: 'simplified', name: 'Simplified', snapshot: { chineseConversion: 'simplified' } },
        ],
      }),
    }
    expect(resolveNativeReadingTheme({ ...source, activePresetId: 'partial' }, false).layout).toMatchObject({
      chineseConversion: 'traditional', fontSize: 26, lineHeight: 2.2, fontWeight: 700,
    })
    expect(resolveNativeReadingTheme({ ...source, activePresetId: 'simplified' }, false).layout.chineseConversion).toBe('simplified')
    expect(resolveNativeReadingTheme({
      ...source, activePresetId: 'simplified', bookSettings: JSON.stringify({ display: { chineseConversion: 'off' } }),
    }, false).layout.chineseConversion).toBe('off')
  })

  it('resolves curl at the display scope and preserves it when Web edits unrelated preset fields', () => {
    const curl = { readingMode: 'page', pageAnimation: true, pageCurlEnabled: true }
    const source = { deviceConfig: JSON.stringify({ global: curl }) }
    const resolveDisplay = (display: Record<string, unknown>) => resolveNativeReadingTheme({
      ...source, bookSettings: JSON.stringify({ display }),
    }, false).layout
    expect(resolveDisplay({ readingMode: 'scroll', pageCurlEnabled: false })).toMatchObject({
      readingMode: 'scroll', pageCurlEnabled: false,
    })
    expect(resolveDisplay({ pageAnimation: true }).pageCurlEnabled).toBe(false)
    expect(resolveDisplay({ pageAnimation: false }).pageCurlEnabled).toBe(false)
    expect(resolveDisplay({ showHeader: true }).pageCurlEnabled).toBe(true)

    const account = parseReadingConfig(JSON.stringify({
      global: {}, presets: [{ id: 'curl', name: 'Curl', snapshot: curl }],
    }))!
    const resolvePreset = (config: typeof account) => resolveNativeReadingTheme({
      readingConfig: serializeReadingConfig(config), activePresetId: 'curl',
    }, false).layout
    expect(resolvePreset(foldReadingChange(account, 'fontSize', 26, 'curl'))).toMatchObject({
      fontSize: 26, pageCurlEnabled: true,
    })
    expect(resolvePreset(foldReadingChange(account, 'pageAnimation', false, 'curl')).pageCurlEnabled).toBe(false)
  })

  it('applies themes to the current slot while preserving the local mode and independent book slots', () => {
    const source = { readingConfig, customThemes: personal, instanceThemes: instance }
    expect(resolveNativeReadingTheme(source, true, 'evening').themePatch).toEqual(expect.objectContaining({
      darkReadingThemeId: 'evening', darkPaletteId: null, darkCss: { mode: 'follow' },
    }))
    expect(resolveNativeReadingTheme(source, false, 'evening', true).themePatch).toEqual(expect.objectContaining({
      selections: { light: { themeId: 'evening', paletteId: null } }, lightCss: { mode: 'follow' },
    }))
    const forced = resolveNativeReadingTheme({ ...source, deviceConfig: JSON.stringify({
      global: { readingThemeMode: 'light', lightReadingThemeId: 'day' },
    }) }, true)
    expect(forced.mode).toBe('light')
    expect(forced.slot).toBe('light')
    expect(forced.theme.colors.bg).toBe('#ffeecc')
  })

  it('exposes palettes, css cards, highlight rules and builds mix-and-match patches', () => {
    const source = { readingConfig, customThemes: personal, instanceThemes: instance }
    const resolved = resolveNativeReadingTheme(source, false)
    expect(resolved.palettes.map(item => item.id)).toEqual(expect.arrayContaining(['paper', 'personal', 'instance']))
    expect(resolved.palettes.find(item => item.id === 'instance')?.wallpaper?.wallpaperAssetId).toBe('wall')
    expect(resolved.themes.find(item => item.id === 'evening')?.wallpaper?.wallpaperAssetId).toBe('wall')
    expect(resolved.cssCards).toEqual([{ id: 'ink', name: 'Ink' }])
    expect(resolved.highlightCards).toEqual([{ id: 'match', name: 'Match' }])
    expect(resolved.effectivePaletteId).toBe('paper')
    expect(resolved.cssMode).toBe('follow')
    expect(resolved.effectiveCssId).toBeNull()
    expect(resolved.effectiveHighlightIds).toEqual([])

    expect(resolveNativeAppearancePatch(source, false, { kind: 'palette', id: 'personal' })).toEqual({ lightPaletteId: 'personal' })
    expect(resolveNativeAppearancePatch(source, true, { kind: 'palette', id: 'instance' }, true)).toEqual({
      selections: { dark: { themeId: null, paletteId: 'instance' } },
    })
    expect(resolveNativeAppearancePatch(source, false, { kind: 'css', mode: 'card', id: 'ink' })).toEqual({
      lightCss: { mode: 'card', cssId: 'ink' },
    })
    expect(resolveNativeAppearancePatch(source, false, { kind: 'css', mode: 'off' }, true)).toEqual({
      lightCss: { mode: 'off' },
    })
    expect(resolveNativeAppearancePatch(source, false, { kind: 'highlight', id: 'match' })).toEqual({
      lightHighlights: { adds: ['match'], removes: [] },
    })
    expect(resolveNativeAppearancePatch(source, false, { kind: 'highlight', id: 'match' }, true)).toEqual({
      lightHighlights: { adds: ['match'], removes: [] },
    })
  })

  it.each([false, true])('isolates edits across automatic switches with legacy defaults (book=%s)', (forBook) => {
    const source = { instanceThemes: instance, deviceConfig: '{}', bookSettings: '{}' }
    const global = forBook ? {} : { appearanceCssMode: 'card', appearanceCssId: 'ink', highlightAdds: ['match'] }
    const theme = forBook ? { css: { mode: 'card', cssId: 'ink' }, highlights: { adds: ['match'], removes: [] } } : undefined
    source.deviceConfig = JSON.stringify({ global })
    source.bookSettings = JSON.stringify({ theme })
    const enabled = { effectiveCssId: 'ink', effectiveHighlightIds: ['match'] }
    const disabled = { effectiveCssId: null, effectiveHighlightIds: [] }
    expect(resolveNativeReadingTheme(source, true)).toMatchObject(enabled)
    for (const action of [{ kind: 'css', mode: 'off' }, { kind: 'highlight', id: 'match' }] as const) {
      const patch = resolveNativeAppearancePatch(source, true, action, forBook)
      if (forBook) source.bookSettings = JSON.stringify({ theme: patch })
      else source.deviceConfig = JSON.stringify({ global: { ...JSON.parse(source.deviceConfig).global, ...patch } })
    }
    expect(resolveNativeReadingTheme(source, true)).toMatchObject(disabled)
    expect(resolveNativeReadingTheme(source, false)).toMatchObject(enabled)
    expect(resolveNativeReadingTheme(source, true)).toMatchObject(disabled)
  })

  it('reuses cached parsed input across systemDark flips and invalidates when input changes', () => {
    const source = {
      readingConfig,
      deviceConfig: JSON.stringify({ global: { readingThemeMode: 'system', lightReadingThemeId: 'day', darkReadingThemeId: 'evening' } }),
      customThemes: personal,
      instanceThemes: instance,
    }
    const light = resolveNativeReadingTheme(source, false)
    const dark = resolveNativeReadingTheme(source, true)
    const lightAgain = resolveNativeReadingTheme({ ...source }, false)
    expect(light.theme.colors.bg).toBe('#ffeecc')
    expect(dark.theme.colors.bg).toBe('#112233')
    expect(lightAgain.theme.colors.bg).toBe('#ffeecc')

    const updated = {
      ...source,
      deviceConfig: JSON.stringify({ global: { readingThemeMode: 'system', lightReadingThemeId: 'cream', darkReadingThemeId: 'evening' } }),
    }
    expect(resolveNativeReadingTheme(updated, false).theme.colors.bg).toBe('#F4ECE4')
  })
})

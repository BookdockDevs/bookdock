import { describe, expect, it } from 'vitest'

import {
  READING_PROFILE_DEFAULTS,
  READING_PROFILE_KEYS,
  createReadingPreset,
  deleteReadingPreset,
  emptyConfig,
  foldReadingChange,
  nextPresetName,
  parseReadingConfig,
  pickReadingPresetSnapshot,
  pickReadingSnapshot,
  renameReadingPreset,
  resolveProfileSnapshot,
  resolveSnapshot,
  serializeReadingConfig,
  type ReadingConfig,
  type ReadingPreset,
} from '../reading-profiles'

function snapshot(overrides: Record<string, unknown> = {}): ReturnType<typeof pickReadingSnapshot> {
  return pickReadingSnapshot({ ...READING_PROFILE_DEFAULTS, ...overrides })
}

function configWith(preset: ReadingPreset): ReadingConfig {
  return { global: snapshot({ fontSize: 16 }), presets: [preset] }
}

describe('reading profiles', () => {
  it('covers every reading-menu setting', () => {
    expect(READING_PROFILE_KEYS).toHaveLength(59)
    expect(READING_PROFILE_KEYS).toContain('cleanReading')
    expect(READING_PROFILE_KEYS).toContain('readingThemeMode')
    // Appearance layers are global-only keys: presets never capture them
    for (const key of ['lightPaletteId', 'darkPaletteId', 'lightCss', 'darkCss', 'lightHighlights', 'darkHighlights', 'appearanceCssMode', 'appearanceCssId', 'highlightAdds', 'highlightRemoves']) {
      expect(READING_PROFILE_KEYS).toContain(key)
      expect(pickReadingPresetSnapshot(snapshot({ [key]: 'x' } as never))).not.toHaveProperty(key)
    }
    expect(READING_PROFILE_KEYS).toContain('fontFamily')
    expect(READING_PROFILE_KEYS).toContain('cjkFontFamily')
    expect(READING_PROFILE_KEYS).toContain('fontSize')
    expect(READING_PROFILE_KEYS).toContain('scrollPageWidth')
    expect(READING_PROFILE_KEYS).toContain('clickAreaMode')
    expect(READING_PROFILE_KEYS).toContain('chapterTitleBottomSpacing')
  })

  it('parses and round-trips a config', () => {
    const cfg = configWith({ id: 'p1', name: '护眼', snapshot: pickReadingPresetSnapshot(snapshot({ fontSize: 22 })) })
    const raw = serializeReadingConfig(cfg)
    expect(parseReadingConfig(raw)).toEqual(cfg)
  })

  it('defaults every key, so a config predating a new one does not resolve it to undefined', () => {
    // A config written before a key existed carries no value for it; resolving
    // that to `undefined` used to blank the setting outright.
    const legacy = JSON.stringify({ global: { fontSize: 20, readingMode: 'scroll' }, presets: [] })
    const parsed = parseReadingConfig(legacy)!
    for (const key of READING_PROFILE_KEYS) {
      expect(parsed.global[key]).toBeDefined()
    }
    expect(parsed.global.fontSize).toBe(20)
    expect(parsed.global.clickAreaMode).toBe('standard')
    expect(parsed.global.showHeader).toBe(false)
    expect(parsed.global.showFriendIdeas).toBe(true)
    expect(parsed.global.cleanReading).toBe(false)
  })

  it('backfills the mode-mirror fields from the matching backing field', () => {
    // pageWidth/horizontalPadding/verticalPadding mirror whichever mode is
    // active, so a scroll config missing them recovers the reader's own values
    // rather than a page-mode zero.
    const legacy = JSON.stringify({
      global: { readingMode: 'scroll', scrollPageWidth: 640, scrollHorizontalPadding: 12, scrollVerticalPadding: 30 },
      presets: [],
    })
    const global = parseReadingConfig(legacy)!.global
    expect(global.pageWidth).toBe(640)
    expect(global.horizontalPadding).toBe(12)
    expect(global.verticalPadding).toBe(30)
  })

  it('backfills mirror fields from the page-mode backing values in page mode', () => {
    const legacy = JSON.stringify({
      global: { readingMode: 'page', pagePageWidth: 900, pageHorizontalPadding: 40, pageVerticalPadding: 28 },
      presets: [],
    })
    const global = parseReadingConfig(legacy)!.global
    expect(global.pageWidth).toBe(900)
    expect(global.horizontalPadding).toBe(40)
  })

  it('prefers a stored mirror value over the backing fallback', () => {
    expect(resolveProfileSnapshot(READING_PROFILE_DEFAULTS as never, { pageWidth: 700, scrollPageWidth: 640 }).pageWidth).toBe(700)
  })

  it('returns null for corrupt or missing payloads', () => {
    expect(parseReadingConfig(null)).toBeNull()
    expect(parseReadingConfig('')).toBeNull()
    expect(parseReadingConfig('not json')).toBeNull()
    expect(parseReadingConfig('{"presets":[]}')).toBeNull()
    expect(parseReadingConfig('{"global":null}')).toBeNull()
  })

  it('drops malformed presets but keeps valid ones', () => {
    const cfg = parseReadingConfig(JSON.stringify({
      global: snapshot(),
      presets: [{ id: 'ok', name: '好', snapshot: snapshot() }, { id: 'bad' }, null],
    }))
    expect(cfg?.presets).toHaveLength(1)
    expect(cfg?.presets[0].id).toBe('ok')
  })

  it('creates a preset without touching activation state', () => {
    const { config, preset } = createReadingPreset(
      configWith({ id: 'p1', name: 'x', snapshot: snapshot() }),
      '护眼',
      snapshot({ fontSize: 20 }),
    )
    expect(config.presets).toHaveLength(2)
    expect(config.presets[1]).toEqual(preset)
    expect(preset.name).toBe('护眼')
    expect('active' in config).toBe(false)
  })

  it('captures the effective clean-reading value in a new preset', () => {
    const { preset } = createReadingPreset(configWith({ id: 'p1', name: 'x', snapshot: snapshot() }), '纯净', snapshot({ cleanReading: true }))
    expect(preset.snapshot.cleanReading).toBe(true)
  })

  it('renames a preset in place', () => {
    const next = renameReadingPreset(configWith({ id: 'p1', name: 'old', snapshot: snapshot() }), 'p1', 'new')
    expect(next.presets[0].name).toBe('new')
  })

  it('deletes a preset without touching activation state', () => {
    const cfg: ReadingConfig = {
      global: snapshot(),
      presets: [
        { id: 'p1', name: 'a', snapshot: snapshot() },
        { id: 'p2', name: 'b', snapshot: snapshot() },
      ],
    }
    const next = deleteReadingPreset(cfg, 'p2')
    expect(next.presets.map((p) => p.id)).toEqual(['p1'])
    expect('active' in next).toBe(false)
  })

  it('folds changes into the target preset when one is given', () => {
    const preset = { id: 'p1', name: 'x', snapshot: snapshot({ fontSize: 20 }) }
    const next = foldReadingChange(configWith(preset), 'fontSize', 24, 'p1')
    expect(next.presets[0].snapshot.fontSize).toBe(24)
    expect(next.global.fontSize).toBe(16)
  })

  it('routes a theme setting to global even when a layout preset is targeted', () => {
    const preset = { id: 'p1', name: 'Layout', snapshot: pickReadingPresetSnapshot(snapshot({ fontSize: 20 })) }
    const next = foldReadingChange(configWith(preset), 'darkReadingThemeId', 'cream', 'p1')
    expect(next.global.darkReadingThemeId).toBe('cream')
    expect(next.presets[0]).toEqual(preset)
  })

  it('folds changes into the global config without a target', () => {
    const next = foldReadingChange(configWith({ id: 'p1', name: 'x', snapshot: snapshot() }), 'fontSize', 19, null)
    expect(next.global.fontSize).toBe(19)
    expect(next.presets[0].snapshot.fontSize).toBe(READING_PROFILE_DEFAULTS.fontSize)
  })

  it('folds a dangling target into the global config (resolution fallback)', () => {
    const next = foldReadingChange(configWith({ id: 'p1', name: 'x', snapshot: snapshot() }), 'fontSize', 19, 'gone')
    expect(next.global.fontSize).toBe(19)
  })

  it('resolves the snapshot from the preset or the global config', () => {
    const preset = { id: 'p1', name: 'x', snapshot: snapshot({ fontSize: 20 }) }
    expect(resolveSnapshot(configWith(preset), 'p1').fontSize).toBe(20)
    expect(resolveSnapshot(configWith(preset), null).fontSize).toBe(16)
    expect(resolveSnapshot(configWith(preset), 'gone').fontSize).toBe(16)
  })

  it('auto-names new presets without collision', () => {
    const cfg = configWith({ id: 'p1', name: '预设 1', snapshot: snapshot() })
    expect(nextPresetName(cfg, '预设')).toBe('预设 2')
  })

  it('starts with an empty config', () => {
    const cfg = emptyConfig(snapshot({ fontSize: 15 }))
    expect(cfg.presets).toEqual([])
    expect(cfg.global.fontSize).toBe(15)
  })
})

import { describe, expect, it } from 'vitest'

import { normalizeIosInit } from './ios-init'

describe('normalizeIosInit', () => {
  it('maps the iOS publication input onto the shared reader init payload', () => {
    const init = normalizeIosInit({
      title: 'Book',
      format: 'epub',
      revisionId: 'rev-1',
      online: true,
      appearance: { systemDark: true },
      theme: { deviceConfig: '{}' },
      playMediaLabel: 'Play',
      retryMediaLabel: 'Retry',
      fullscreenMediaLabel: 'Fullscreen',
      searchHistory: ['term'],
      serverSearch: true,
      chineseConversion: 'traditional',
      cleanReading: true,
      chapterRemainingTimeTemplate: '{minutes} left',
      wordsPerMinute: 280,
      progress: { contentCfi: 'epubcfi(/6/2)', fraction: 0.4 },
      validatingImport: true,
      fileName: 'book.epub',
      normalizeTitle: false,
      conversionOnly: true,
      conversion: { id: 'conv-1', title: 'Converted', fileName: 'raw.txt', contentRevision: 'txt-rev' },
      tocRule: { id: 'rule' },
      replacements: [{ id: 'r1' }],
    }, {
      readerLabels: { note: '注', copy: '复制' },
      safeArea: { top: 44, right: 0, bottom: 34, left: 0 },
    })

    expect(init).toMatchObject({
      mode: 'validate-import',
      source: 'manifest',
      title: 'Book',
      revisionId: 'rev-1',
      systemDark: true,
      themeSource: { deviceConfig: '{}' },
      progress: { contentCfi: 'epubcfi(/6/2)', fraction: 0.4 },
      searchHistory: ['term'],
      serverSearch: true,
      chineseConversion: 'traditional',
      cleanReading: true,
      wordsPerMinute: 280,
      fileName: 'book.epub',
      normalizeTitle: false,
      conversionOnly: true,
      conversion: { fileName: 'raw.txt', title: 'Converted', contentRevision: 'txt-rev' },
      contentRevision: 'txt-rev',
      tocRule: { id: 'rule' },
      replacements: [{ id: 'r1' }],
      safeArea: { top: 44, right: 0, bottom: 34, left: 0 },
    })
    expect(init.labels).toEqual({
      note: '注',
      copy: '复制',
      playMedia: 'Play',
      retryMedia: 'Retry',
      fullscreenMedia: 'Fullscreen',
    })
  })

  it('falls back to the injected position CFI when progress has no content CFI or fraction', () => {
    const init = normalizeIosInit({
      revisionId: 'rev-2',
      position: 'epubcfi(/6/4)',
      progress: { locationAvailable: true },
    })
    expect(init.source).toBe('local')
    expect(init.mode).toBe('read')
    expect(init.format).toBe('epub')
    expect(init.progress).toMatchObject({ cfi: 'epubcfi(/6/4)', locationAvailable: true })
    expect(init.normalizeTitle).toBe(true)
    expect(init.replacements).toEqual([])
  })
})

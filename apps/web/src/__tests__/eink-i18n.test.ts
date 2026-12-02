import { describe, expect, it } from 'vitest'

import { resolveLanguage } from '../eink/i18n'

describe('Kindle language', () => {
  it('follows query, saved preference, browser language, then the Chinese fallback', () => {
    expect(resolveLanguage('en-US', 'zh-CN', ['zh-CN'])).toBe('en')
    expect(resolveLanguage(null, 'zh-CN', ['en-US'])).toBe('zh-CN')
    expect(resolveLanguage(null, null, ['en-US'])).toBe('en')
    expect(resolveLanguage(null, null, ['zh-CN'])).toBe('zh-CN')
    expect(resolveLanguage(null, null, ['fr-FR'])).toBe('zh-CN')
  })

})

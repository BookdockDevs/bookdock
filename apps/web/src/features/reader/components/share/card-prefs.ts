import { BACKGROUND_OPTIONS, BRAND_CYCLE, DEFAULT_SHARE_CARD_PREFS, SHARE_CARD_TEMPLATES } from '@bookdock/shared/share-card'
import type { ShareCardBackground, ShareCardBrand, ShareCardPrefs, ShareCardTemplate } from '@bookdock/shared/share-card'

export { BACKGROUND_OPTIONS, BRAND_OPTIONS, cardColors, DEFAULT_SHARE_CARD_PREFS, nextBrand, SHARE_CARD_TEMPLATES } from '@bookdock/shared/share-card'
export type { BackgroundOption, CardColors, ShareCardBackground, ShareCardBrand, ShareCardPrefs, ShareCardTemplate } from '@bookdock/shared/share-card'

const STORAGE_KEY = 'bd-share-card-prefs'
const BACKGROUND_IDS = BACKGROUND_OPTIONS.map((b) => b.id)

/** Card-appearance prefs live only in localStorage: export cosmetics have no
 *  cross-device sync value and stay decoupled from the reading theme */
export function loadShareCardPrefs(): ShareCardPrefs {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (!raw) return DEFAULT_SHARE_CARD_PREFS
    const parsed = JSON.parse(raw) as Partial<ShareCardPrefs>
    return {
      template: SHARE_CARD_TEMPLATES.includes(parsed.template as ShareCardTemplate)
        ? (parsed.template as ShareCardTemplate)
        : DEFAULT_SHARE_CARD_PREFS.template,
      // Any non-empty id is accepted: builtin/uploaded registry ids resolve at
      // render time and unknown ids fall back to the default stack there
      font: typeof parsed.font === 'string' && parsed.font !== ''
        ? parsed.font
        : DEFAULT_SHARE_CARD_PREFS.font,
      cjkFont: typeof parsed.cjkFont === 'string' && parsed.cjkFont !== ''
        ? parsed.cjkFont
        : DEFAULT_SHARE_CARD_PREFS.cjkFont,
      background: BACKGROUND_IDS.includes(parsed.background as ShareCardBackground)
        ? (parsed.background as ShareCardBackground)
        : DEFAULT_SHARE_CARD_PREFS.background,
      brand: BRAND_CYCLE.includes(parsed.brand as ShareCardBrand)
        ? (parsed.brand as ShareCardBrand)
        : DEFAULT_SHARE_CARD_PREFS.brand,
    }
  } catch {
    return DEFAULT_SHARE_CARD_PREFS
  }
}

export function saveShareCardPrefs(prefs: ShareCardPrefs): void {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(prefs))
  } catch {
    // Private-mode quota failures are non-fatal: the dialog keeps working
  }
}

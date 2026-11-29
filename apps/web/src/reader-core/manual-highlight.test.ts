import { describe, expect, it } from 'vitest'

import { isLightCssColor } from '../lib/color'
import { manualHighlightOptions } from './manual-highlight'

describe('manual highlight rendering', () => {
  it.each([
    ['#fff', 'horizontal-tb', 0.21, 'multiply', false],
    ['#171717', 'vertical-rl', 0.28, 'screen', true],
    ['rgb(255, 255, 255)', 'vertical-lr', 0.21, 'multiply', true],
    ['rgba(20, 20, 20, 1)', 'horizontal-tb', 0.28, 'screen', false],
  ])('uses the theme and writing mode for %s in %s', (background, writingMode, fillOpacity, blendMode, vertical) => {
    expect(manualHighlightOptions('#eab308', !isLightCssColor(background), writingMode)).toEqual({
      color: '#eab308', fillOpacity, pen: true, blendMode, vertical,
    })
  })
})

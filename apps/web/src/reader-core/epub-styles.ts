import { isLightCssColor } from '../lib/color'

function findCssOpeningBrace(source: string, start: number, end: number): number {
  let quote = ''
  for (let index = start; index < end; index++) {
    const character = source[index]
    if (quote) {
      if (character === '\\') index++
      else if (character === quote) quote = ''
      continue
    }
    if (character === '/' && source[index + 1] === '*') {
      const commentEnd = source.indexOf('*/', index + 2)
      if (commentEnd < 0 || commentEnd >= end) return -1
      index = commentEnd + 1
      continue
    }
    if (character === '"' || character === "'") quote = character
    else if (character === '{') return index
  }
  return -1
}

function findCssClosingBrace(source: string, opening: number, end: number): number {
  let depth = 1
  let quote = ''
  for (let index = opening + 1; index < end; index++) {
    const character = source[index]
    if (quote) {
      if (character === '\\') index++
      else if (character === quote) quote = ''
      continue
    }
    if (character === '/' && source[index + 1] === '*') {
      const commentEnd = source.indexOf('*/', index + 2)
      if (commentEnd < 0 || commentEnd >= end) return -1
      index = commentEnd + 1
      continue
    }
    if (character === '"' || character === "'") quote = character
    else if (character === '{') depth++
    else if (character === '}' && --depth === 0) return index
  }
  return -1
}

function transformCssRules(css: string, transformBlock: (selector: string, block: string) => string): string {
  const visit = (source: string, start: number, end: number): string => {
    let result = ''
    let cursor = start
    while (cursor < end) {
      const opening = findCssOpeningBrace(source, cursor, end)
      if (opening < 0) {
        result += source.slice(cursor, end)
        break
      }
      const closing = findCssClosingBrace(source, opening, end)
      if (closing < 0) {
        result += source.slice(cursor, end)
        break
      }
      const selector = source.slice(cursor, opening)
      const block = source.slice(opening + 1, closing)
      const nestedBlock = selector.trimStart().startsWith('@') && block.includes('{')
        ? visit(block, 0, block.length)
        : block
      result += `${selector}{${transformBlock(selector, nestedBlock)}}`
      cursor = closing + 1
    }
    return result
  }

  return visit(css, 0, css.length)
}

function appendCssDeclarations(block: string, declarations: string[]): string {
  if (declarations.length === 0) return block
  const trailingWhitespace = block.match(/\s*$/)?.[0] ?? ''
  const content = block.slice(0, block.length - trailingWhitespace.length)
  const separator = content.length > 0 && !content.endsWith(';') ? '; ' : ' '
  return `${content}${separator}${declarations.join(' ')}${trailingWhitespace}`
}

export interface EpubStylesheetTransformOptions {
  responsiveWidth?: boolean
  darkTheme?: boolean
  verticalWriting?: boolean
}

function rewriteFixedBackgrounds(css: string): string {
  const urlTokens: string[] = []
  let transformed = css.replace(/url\(\s*(?:"[^"]*"|'[^']*'|[^)]*)\s*\)/gi, (url) => {
    urlTokens.push(url)
    return `__BD_URL_${urlTokens.length - 1}__`
  })
  transformed = transformed.replace(
    /((?:^|[{;\s])background(?:-attachment)?\s*:)([^;{}]*)/gi,
    (match, property: string, value: string) => {
      if (!/\bfixed\b/i.test(value)) return match
      const functionTokens: string[] = []
      const masked = value.replace(/[\w-]*\([^)]*\)/g, (fn) => {
        functionTokens.push(fn)
        return `__BD_FN_${functionTokens.length - 1}__`
      })
      const rewritten = masked.replace(/\bfixed\b/gi, 'scroll')
      return property + rewritten.replace(/__BD_FN_(\d+)__/g, (_match, index: string) => functionTokens[Number(index)]!)
    },
  )
  return transformed.replace(/__BD_URL_(\d+)__/g, (_match, index: string) => urlTokens[Number(index)]!)
}

function rewriteNegativeBackgroundMargins(css: string, verticalWriting: boolean): string {
  if (verticalWriting) return css

  return transformCssRules(css, (_selector, block) => {
    const backgroundValues = [
      ...block.matchAll(/(?:^|[^-a-z])background(?:-color|-image)?\s*:\s*([^;!}]+)/gi),
    ].map((match) => match[1]!.trim())
    const paintsBackground = backgroundValues.some((value) =>
      !/^(?:none|transparent)$/i.test(value)
      && !/^(?:rgba|hsla)\([^)]*[,\s]0(?:\.0+)?\s*\)$/i.test(value),
    )
    if (!paintsBackground) return block

    let left = ''
    let right = ''
    for (const declaration of block.matchAll(/(?:^|[^-a-z])margin(-left|-right)?\s*:\s*([^;!}]+)/gi)) {
      const side = declaration[1]
      const value = declaration[2]!.trim()
      if (side === '-left') {
        left = value
      } else if (side === '-right') {
        right = value
      } else {
        if (value.includes('(')) continue
        const parts = value.split(/\s+/)
        if (parts.length < 1 || parts.length > 4) continue
        const [top, rightValue = top!, , leftValue = rightValue] = parts
        right = rightValue!
        left = leftValue
      }
    }

    const overrides = `${left.startsWith('-') ? ' margin-left: 0 !important;' : ''}${right.startsWith('-') ? ' margin-right: 0 !important;' : ''}`
    return overrides ? `${block.replace(/}$/, '')}${overrides} }` : block
  })
}

function rewriteViewportMediaQueries(css: string, viewportWidth: number, viewportHeight: number): string {
  if (viewportWidth <= 0 || viewportHeight <= 0) return css

  const isLandscape = viewportWidth > viewportHeight
  const always = '(min-width: 0px)'
  const never = '(min-width: 999999px)'
  const quoted: string[] = []
  let transformed = css.replace(/"[^"\n]*"|'[^'\n]*'/g, (value) => {
    quoted.push(value)
    return `__BD_MEDIA_STRING_${quoted.length - 1}__`
  })
  transformed = transformed.replace(/@media[^{]*/gi, (prelude) => prelude
    .replace(/\(\s*orientation\s*:\s*(landscape|portrait)\s*\)/gi, (_match, mode: string) =>
      (mode.toLowerCase() === 'landscape') === isLandscape ? always : never,
    )
    .replace(/\(\s*(min|max)-(width|height)\s*:\s*([^)]+?)\s*\)/gi, (feature, bound: string, axis: string, length: string) => {
      const px = /^(\d*\.?\d+)(?:px)?$/.exec(length)
      if (!px) return feature
      const viewport = axis.toLowerCase() === 'width' ? viewportWidth : viewportHeight
      const bounds = Number.parseFloat(px[1]!)
      const matches = bound.toLowerCase() === 'min' ? viewport >= bounds : viewport <= bounds
      return matches ? always : never
    }))
  return transformed.replace(/__BD_MEDIA_STRING_(\d+)__/g, (_match, index: string) => quoted[Number(index)]!)
}

export function transformEpubStylesheet(
  css: string,
  viewportWidth: number,
  viewportHeight = 0,
  fontScale = 1,
  options: EpubStylesheetTransformOptions = {},
): string {
  const transformBlock = (_selector: string, originalBlock: string) => {
    let block = originalBlock
    const declarations: string[] = []
    const hasTextAlignCenter = /text-align\s*:\s*center\s*[;$]/i.test(block)
    const hasTextIndentZero = /text-indent\s*:\s*0(?:\.0+)?(?:px|em|rem|%)?\s*[;$]/i.test(block)
    if (hasTextAlignCenter && hasTextIndentZero) {
      block = block
        .replace(/(text-align\s*:\s*center)(\s*;|\s*$)/gi, '$1 !important$2')
        .replace(/(text-indent\s*:\s*0(?:\.0+)?(?:px|em|rem|%)?)(\s*;|\s*$)/gi, '$1 !important$2')
    }

    if (/white-space\s*:\s*nowrap\s*[;$]/i.test(block) && !/overflow\s*:/i.test(block)) {
      declarations.push('overflow: clip !important;')
    }
    if (/page-break-after\s*:\s*always\s*[;$]/i.test(block) && !/margin-bottom\s*:/i.test(block)) {
      declarations.push('margin-bottom: var(--bd-page-break-margin, 100vh);')
    }

    const bleedDirections: string[] = []
    for (const direction of ['top', 'bottom', 'left', 'right']) {
      const hasBleed = new RegExp(`duokan-bleed\\s*:\\s*[^;]*${direction}[^;]*;`, 'i').test(block)
      if (hasBleed && !new RegExp(`margin-${direction}\\s*:`, 'i').test(block)) {
        bleedDirections.push(direction)
        declarations.push(`margin-${direction}: calc(-1 * var(--bd-page-margin-${direction}, 0px)) !important;`)
      }
    }
    if (bleedDirections.length > 0) {
      if (!/position\s*:/i.test(block)) declarations.push('position: relative !important;')
      if (!/overflow\s*:/i.test(block)) declarations.push('overflow: hidden !important;')
      if (!/display\s*:/i.test(block)) declarations.push('display: flow-root !important;')
      if (bleedDirections.includes('left') && bleedDirections.includes('right')) {
        declarations.push('width: var(--bd-full-width, 100%) !important; min-width: var(--bd-full-width, 100%) !important; max-width: var(--bd-full-width, 100%) !important;')
      }
      if (bleedDirections.includes('top') && bleedDirections.includes('bottom')) {
        declarations.push('height: var(--bd-full-height, 100%) !important; min-height: var(--bd-full-height, 100%) !important; max-height: var(--bd-full-height, 100%) !important;')
      }
    }

    const widthMatch = /(?:^|[;{])\s*width\s*:\s*(\d+(?:\.\d+)?)px(?:\s*!important)?\s*(?:;|$)/i.exec(block)
    const width = Number(widthMatch?.[1])
    if (options.responsiveWidth && width > 0 && !/max-width\s*:/i.test(block)) {
      declarations.push('max-width: var(--bd-available-width, 100%); box-sizing: border-box;')
    } else if (viewportWidth > 0 && width > viewportWidth && !/max-width\s*:/i.test(block)) {
      declarations.push('width: 100%; max-width: var(--bd-available-width, 100%); box-sizing: border-box;')
    }

    return appendCssDeclarations(block, declarations)
  }

  let transformed = css.includes('{') ? transformCssRules(css, transformBlock) : transformBlock('', css)
  transformed = rewriteFixedBackgrounds(transformed)
  transformed = rewriteNegativeBackgroundMargins(transformed, options.verticalWriting ?? false)
  transformed = rewriteViewportMediaQueries(transformed, viewportWidth, viewportHeight)
  const toRem = (value: string, base: number) => Number((Number(value) / base / fontScale).toFixed(4))
  transformed = transformed
    .replace(/font-size\s*:\s*xx-small/gi, 'font-size: 0.6rem')
    .replace(/font-size\s*:\s*x-small/gi, 'font-size: 0.75rem')
    .replace(/font-size\s*:\s*small/gi, 'font-size: 0.875rem')
    .replace(/font-size\s*:\s*medium/gi, 'font-size: 1rem')
    .replace(/font-size\s*:\s*large/gi, 'font-size: 1.2rem')
    .replace(/font-size\s*:\s*x-large/gi, 'font-size: 1.5rem')
    .replace(/font-size\s*:\s*xx-large/gi, 'font-size: 2rem')
    .replace(/font-size\s*:\s*xxx-large/gi, 'font-size: 3rem')
    .replace(/font-size\s*:\s*(\d+(?:\.\d+)?)px/gi, (_match, value: string) => `font-size: ${toRem(value, 16)}rem`)
    .replace(/font-size\s*:\s*(\d+(?:\.\d+)?)pt/gi, (_match, value: string) => `font-size: ${toRem(value, 12)}rem`)
    .replace(/(font-family\s*:\s*)([^;{}]*)/gi, (_match: string, prefix: string, value: string) => {
      const important = /\s*!\s*important\s*$/i.exec(value)
      const families = important ? value.slice(0, important.index) : value
      const rewritten = families
        .split(',')
        .map((family: string) => {
          const generic = /^(serif|sans-serif|monospace)$/i.exec(family.trim())
          if (!generic) return family
          const name = generic[1]!.toLowerCase()
          return family.replace(generic[1]!, `var(--bd-${name}, ${name})`)
        })
        .join(',')
      return prefix + rewritten + (important ? important[0] : '')
    })
    .replace(/(^|[\s;{])font-weight\s*:\s*normal/gi, '$1font-weight: var(--bd-font-weight, normal)')
    .replace(/(^|[\s;{])color\s*:\s*black/gi, '$1color: var(--bd-theme-text, black)')
    .replace(/(^|[\s;{])color\s*:\s*#000000/gi, '$1color: var(--bd-theme-text, black)')
    .replace(/(^|[\s;{])color\s*:\s*#000/gi, '$1color: var(--bd-theme-text, black)')
    .replace(/(^|[\s;{])color\s*:\s*rgb\(0,\s*0,\s*0\)/gi, '$1color: var(--bd-theme-text, black)')
    .replace(/backdrop-filter\s*:\s*brightness\(100%\)\s*[;]?/gi, '')
    .replace(/(^|[\s;{])-webkit-user-select\s*:\s*none/gi, '$1-webkit-user-select: unset')
    .replace(/(^|[\s;{])-moz-user-select\s*:\s*none/gi, '$1-moz-user-select: unset')
    .replace(/(^|[\s;{])-ms-user-select\s*:\s*none/gi, '$1-ms-user-select: unset')
    .replace(/(^|[\s;{])-o-user-select\s*:\s*none/gi, '$1-o-user-select: unset')
    .replace(/(^|[\s;{])user-select\s*:\s*none/gi, '$1user-select: unset')
    .replace(/(font-size\s*:\s*)(\d*\.?\d+)(px|rem|em|%|)(?=\s*(?:!important\s*)?(?:;|}|$))/gi, '$1max($2$3, var(--bd-min-font-size, 8px))')
  if (viewportWidth > 0) {
    transformed = transformed.replace(/(\d*\.?\d+)vw/gi, (_match, value: string) => `${Number((Number(value) * viewportWidth / 100).toFixed(4))}px`)
  }
  if (viewportHeight > 0) {
    transformed = transformed.replace(/(\d*\.?\d+)vh/gi, (_match, value: string) => `${Number((Number(value) * viewportHeight / 100).toFixed(4))}px`)
  }
  if (options.darkTheme) {
    transformed = transformed.replace(/(background(?:-color)?\s*:\s*)([^;!}]+?)(\s*!important)?(?=\s*(?:;|}|$))/gi, (match, prefix: string, value: string, important = '') => {
      const color = value.trim().split(/\s+/)[0] ?? ''
      return isLightCssColor(color)
        ? `${prefix}var(--bd-theme-bg, ${color})${important}`
        : match
    })
  }
  transformed = transformed.replace(/-epub-/gi, '')
  return transformed
}

export function transformEpubMarkup(
  markup: string,
  viewportWidth: number,
  viewportHeight = 0,
  fontScale = 1,
  options: EpubStylesheetTransformOptions = {},
): string {
  const transformed = markup.replace(
    /(<style\b[^>]*>)([\s\S]*?)(<\/style>)/gi,
    (_match, opening: string, css: string, closing: string) => `${opening}${transformEpubStylesheet(css, viewportWidth, viewportHeight, fontScale, options)}${closing}`,
  )
  return transformed.replace(
    /(\sstyle\s*=\s*)(["'])([\s\S]*?)\2/gi,
    (_match, prefix: string, quote: string, style: string) => `${prefix}${quote}${transformEpubStylesheet(style, viewportWidth, viewportHeight, fontScale, options)}${quote}`,
  )
}

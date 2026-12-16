export const EXPORT_PIXEL_RATIO = 2
const EXPORT_TIMEOUT_MS = 30_000
const CANVAS_DIMENSION_LIMIT = 16_384
const SVG_NS = 'http://www.w3.org/2000/svg'

let cachedStyleProps: string[] | null = null

function getStyleProperties(): string[] {
  if (!cachedStyleProps) {
    cachedStyleProps = Array.from(window.getComputedStyle(document.documentElement))
  }
  return cachedStyleProps
}

function copyComputedStyles(nativeEl: Element, clonedEl: Element): void {
  if (!(clonedEl instanceof HTMLElement)) {
    if (clonedEl instanceof SVGSVGElement && nativeEl instanceof SVGSVGElement) {
      const source = window.getComputedStyle(nativeEl)
      clonedEl.style.color = source.color
      clonedEl.style.display = source.display
    }
    return
  }

  const source = window.getComputedStyle(nativeEl)
  const isParagraph = nativeEl.tagName === 'P'
  const isInline = source.display === 'inline'
  const skipHeight = isParagraph || isInline
  const skipWidth = isInline

  if (source.cssText) {
    clonedEl.style.cssText = source.cssText
    clonedEl.style.transformOrigin = source.transformOrigin
    if (skipHeight) {
      clonedEl.style.removeProperty('height')
      clonedEl.style.removeProperty('block-size')
    }
    if (skipWidth) {
      clonedEl.style.removeProperty('width')
      clonedEl.style.removeProperty('inline-size')
    }
    return
  }

  // Copy computed styles verbatim rather than delegating to html-to-image,
  // which floors and subtracts 0.1px from every px font-size (e.g. 15.5px ->
  // 14.9px) while freezing each <p>'s pre-reflow height, leaving a phantom
  // blank line below paragraphs that wrap onto one fewer line.
  const target = clonedEl.style
  for (const name of getStyleProperties()) {
    if (skipHeight && (name === 'height' || name === 'block-size')) continue
    if (skipWidth && (name === 'width' || name === 'inline-size')) continue
    const value = source.getPropertyValue(name)
    if (!value) continue
    target.setProperty(name, value, source.getPropertyPriority(name))
  }
  if (skipHeight) {
    target.removeProperty('height')
    target.removeProperty('block-size')
  }
  if (skipWidth) {
    target.removeProperty('width')
    target.removeProperty('inline-size')
  }
}

function cloneSubtreeWithStyles(nativeNode: Node): Node {
  if (nativeNode instanceof SVGElement) {
    const clonedSvg = nativeNode.cloneNode(true) as SVGElement
    copyComputedStyles(nativeNode, clonedSvg)
    return clonedSvg
  }
  const clonedNode = nativeNode.cloneNode(false)
  if (nativeNode instanceof Element && clonedNode instanceof Element) {
    copyComputedStyles(nativeNode, clonedNode)
  }
  for (const child of nativeNode.childNodes) {
    clonedNode.appendChild(cloneSubtreeWithStyles(child))
  }
  return clonedNode
}

function readBlobAsDataUrl(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(String(reader.result))
    reader.onerror = () => reject(new Error('card image asset encoding failed'))
    reader.readAsDataURL(blob)
  })
}

async function inlineImages(root: Element): Promise<void> {
  const imgs = Array.from(root.querySelectorAll('img'))
  await Promise.all(imgs.map(async (img) => {
    const src = img.getAttribute('src')
    if (!src || src.startsWith('data:')) return
    try {
      const response = await fetch(src)
      if (!response.ok) return
      const dataUrl = await readBlobAsDataUrl(await response.blob())
      img.setAttribute('src', dataUrl)
      img.removeAttribute('srcset')
    } catch (err) {
      console.warn('[share] failed to inline image asset', err)
    }
  }))
}

/** Builds a self-contained SVG data URL snapshot of the card DOM node. */
export async function buildCardSvgDataUrl(node: HTMLElement, fontEmbedCSS: string): Promise<{ dataUrl: string; width: number; height: number }> {
  const width = node.offsetWidth
  const height = node.offsetHeight
  const clonedRoot = cloneSubtreeWithStyles(node) as HTMLElement
  clonedRoot.style.margin = '0'

  if (fontEmbedCSS) {
    const styleEl = document.createElement('style')
    styleEl.textContent = fontEmbedCSS
    clonedRoot.insertBefore(styleEl, clonedRoot.firstChild)
  }

  await inlineImages(clonedRoot)

  const svg = document.createElementNS(SVG_NS, 'svg')
  svg.setAttribute('width', String(width))
  svg.setAttribute('height', String(height))
  svg.setAttribute('viewBox', `0 0 ${width} ${height}`)

  const foreignObject = document.createElementNS(SVG_NS, 'foreignObject')
  foreignObject.setAttribute('width', '100%')
  foreignObject.setAttribute('height', '100%')
  foreignObject.setAttribute('x', '0')
  foreignObject.setAttribute('y', '0')
  foreignObject.setAttribute('externalResourcesRequired', 'true')
  foreignObject.appendChild(clonedRoot)
  svg.appendChild(foreignObject)

  const serialized = new XMLSerializer().serializeToString(svg)
  return {
    dataUrl: `data:image/svg+xml;charset=utf-8,${encodeURIComponent(serialized)}`,
    width,
    height,
  }
}

function loadSvgImage(url: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image()
    img.onload = () => {
      const finish = () => requestAnimationFrame(() => resolve(img))
      if (typeof img.decode === 'function') {
        img.decode().then(finish, finish)
      } else {
        finish()
      }
    }
    img.onerror = reject
    img.crossOrigin = 'anonymous'
    img.decoding = 'async'
    img.src = url
  })
}

export function withCardExportTimeout<T>(operation: Promise<T>): Promise<T> {
  let timer: ReturnType<typeof setTimeout> | undefined
  return Promise.race([
    operation,
    new Promise<never>((_, reject) => {
      timer = setTimeout(() => reject(new Error('card image export timed out')), EXPORT_TIMEOUT_MS)
    }),
  ]).finally(() => {
    if (timer) clearTimeout(timer)
  })
}

/** The prepared PNG is also the visible preview, so export never re-renders
 * a card that may have changed since the user saw it. */
export async function getCardBlob(node: HTMLElement, fontEmbedCSS: string): Promise<Blob> {
  return await withCardExportTimeout((async () => {
    const { dataUrl, width, height } = await buildCardSvgDataUrl(node, fontEmbedCSS)
    const img = await loadSvgImage(dataUrl)
    const canvas = document.createElement('canvas')
    let canvasWidth = Math.round(width * EXPORT_PIXEL_RATIO)
    let canvasHeight = Math.round(height * EXPORT_PIXEL_RATIO)
    if (canvasWidth > CANVAS_DIMENSION_LIMIT || canvasHeight > CANVAS_DIMENSION_LIMIT) {
      const scale = Math.min(CANVAS_DIMENSION_LIMIT / canvasWidth, CANVAS_DIMENSION_LIMIT / canvasHeight)
      canvasWidth = Math.round(canvasWidth * scale)
      canvasHeight = Math.round(canvasHeight * scale)
    }
    canvas.width = canvasWidth
    canvas.height = canvasHeight
    const ctx = canvas.getContext('2d')
    if (!ctx) throw new Error('card export canvas context unavailable')
    ctx.drawImage(img, 0, 0, canvas.width, canvas.height)
    const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/png', 1))
    if (!blob) throw new Error('card image export returned null')
    return blob
  })())
}

export function downloadCardBlob(blob: Blob, fileName: string): void {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = fileName
  a.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

/** Copies the card PNG to the clipboard. Returns false so the caller can show
 * an error toast (Firefox lacks ClipboardItem; insecure contexts like
 * http://<lan-ip> have no navigator.clipboard at all). */
export async function copyCardBlob(blob: Blob): Promise<boolean> {
  try {
    await navigator.clipboard.write([new ClipboardItem({ 'image/png': blob })])
    return true
  } catch (err) {
    console.warn('[share] clipboard write failed', err)
    return false
  }
}

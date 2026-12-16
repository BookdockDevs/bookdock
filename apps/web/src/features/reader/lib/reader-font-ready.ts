/** Wait briefly for font styles; core reader CSS is independent. */
const DEFAULT_FONT_WAIT_MS = 400
const FALLBACK_SAMPLE_TEXT = '汉Aa'

function visibleFontTargets(doc: Document, viewport?: { top: number; bottom: number }): Element[] {
  const frameTop = doc.defaultView?.frameElement?.getBoundingClientRect().top ?? 0
  const paragraphs = Array.from(doc.querySelectorAll('h1, h2, p, pre, li'))
  const visible = viewport ? paragraphs.filter((element) => {
    const rect = element.getBoundingClientRect()
    return frameTop + rect.bottom > viewport.top && frameTop + rect.top < viewport.bottom
  }) : paragraphs
  return (visible.length ? visible : [doc.body]).filter((element): element is Element => Boolean(element)).slice(0, 8)
}

async function raceWithDeadline(
  work: () => Promise<boolean>,
  signal: AbortSignal,
  timeoutMs: number,
): Promise<boolean> {
  let timer: ReturnType<typeof setTimeout> | undefined
  let stop: () => void = () => {}
  const deadline = new Promise<boolean>((resolve) => {
    stop = () => resolve(false)
    timer = setTimeout(stop, timeoutMs)
    signal.addEventListener('abort', stop, { once: true })
  })
  try {
    return await Promise.race([work().catch(() => false), deadline])
  } finally {
    clearTimeout(timer)
    signal.removeEventListener('abort', stop)
  }
}

export async function waitForReaderFonts(
  doc: Document,
  signal: AbortSignal,
  viewport?: { top: number; bottom: number },
  timeoutMs = DEFAULT_FONT_WAIT_MS,
): Promise<boolean> {
  if (!doc.fonts?.load || signal.aborted) return true
  return raceWithDeadline(async () => {
    const started = performance.now()
    // A frame lets newly injected font rules participate in computed styles.
    await new Promise<void>((resolve) => requestAnimationFrame(() => resolve()))
    if (signal.aborted) return false
    const targets = visibleFontTargets(doc, viewport)
    await Promise.all(targets.map((element) => {
      const style = doc.defaultView!.getComputedStyle(element)
      const text = (element.textContent ?? '').slice(0, 1024)
      return doc.fonts.load(`${style.fontWeight} ${style.fontSize} ${style.fontFamily}`, text)
    }))
    console.debug(`[bd] reader fonts: glyphs ${(performance.now() - started).toFixed(0)}ms`)
    return true
  }, signal, timeoutMs)
}

/** Pre-decode an incoming font stack against visible text while the previous
 *  font remains applied, so runtime font switching avoids an intermediate
 *  fallback flash (FOUT). */
export async function preloadReaderFont(
  doc: Document,
  fontSpec: { stack: string; size: number; weight: number },
  signal: AbortSignal,
  viewport?: { top: number; bottom: number },
  timeoutMs = DEFAULT_FONT_WAIT_MS,
): Promise<boolean> {
  if (!doc.fonts?.load || signal.aborted) return true
  return raceWithDeadline(async () => {
    // A frame lets the newly prepended <style> register its @font-face rules.
    await new Promise<void>((resolve) => requestAnimationFrame(() => resolve()))
    if (signal.aborted) return false
    const targets = visibleFontTargets(doc, viewport)
    const sampleText = targets.map((element) => element.textContent ?? '').join('').slice(0, 1024) || FALLBACK_SAMPLE_TEXT
    await doc.fonts.load(`${fontSpec.weight} ${fontSpec.size}px ${fontSpec.stack}`, sampleText)
    return !signal.aborted
  }, signal, timeoutMs)
}

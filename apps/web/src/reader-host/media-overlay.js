import { parseMediaOverlay, rangeForMediaOverlayCue } from '@/features/reader/lib/media-overlay'

function resolveFallbackAudioHrefs(xml, smilHref) {
  const doc = new DOMParser().parseFromString(xml, 'application/xml')
  if (doc.querySelector('parsererror')) return []
  const root = 'https://book.local'
  const base = `${root}/${smilHref.replace(/^\/+/, '')}`
  const seen = new Set()
  const cues = []
  for (const audioEl of Array.from(doc.querySelectorAll('audio[src]'))) {
    const rawSrc = audioEl.getAttribute('src')?.trim()
    if (!rawSrc) continue
    try {
      const url = new URL(rawSrc, base)
      if (url.origin !== root) continue
      const audioHref = decodeURIComponent(url.pathname.slice(1).replace(/%2f/gi, '%252f'))
      if (!audioHref || seen.has(audioHref)) continue
      seen.add(audioHref)
      cues.push({
        index: cues.length,
        textHref: '',
        textFragment: null,
        audioHref,
        clipBegin: 0,
        clipEnd: null,
      })
    } catch { /* ignore malformed src */ }
  }
  return cues
}

export function createMediaOverlay(reader, book, source, send, beforePlay, isSpeechActive = () => false) {
  const cueCache = new Map()
  let publishToken = 0
  let highlightActive = false

  const currentSectionMediaTitle = idx => {
    const doc = reader.renderer?.getContents?.()?.find(item => item.index === idx)?.doc
    const heading = doc?.querySelector?.('.musicname, h1, h2, h3')?.textContent?.trim()
    return (heading || reader.lastLocation?.tocItem?.label || '').trim()
  }

  const sectionHasMediaOverlay = idx => {
    if (typeof idx !== 'number' || idx < 0 || !book.sections || idx >= book.sections.length) return false
    return Boolean(book.sections[idx]?.mediaOverlay?.href)
  }

  const loadSectionCues = async idx => {
    if (!sectionHasMediaOverlay(idx)) return []
    if (cueCache.has(idx)) return cueCache.get(idx)
    const section = book.sections[idx]
    const smilHref = section?.mediaOverlay?.href
    if (!smilHref) return []
    try {
      const xml = await source.loadText(smilHref)
      if (!xml) {
        cueCache.set(idx, [])
        return []
      }
      let cues = parseMediaOverlay(xml, smilHref)
      if (cues.length === 0) {
        cues = resolveFallbackAudioHrefs(xml, smilHref)
      }
      cueCache.set(idx, cues)
      return cues
    } catch {
      return []
    }
  }

  const serializeCues = cues => cues.map(cue => ({
    index: cue.index,
    audioHref: cue.audioHref,
    clipBegin: cue.clipBegin,
    clipEnd: cue.clipEnd,
  }))

  const clearHighlight = async () => {
    if (!highlightActive) return
    highlightActive = false
    if (!isSpeechActive()) {
      try { await reader.initTTS?.(true) } catch {}
    }
  }

  const highlightCue = async (sectionIndex, cueIndex) => {
    const cues = await loadSectionCues(sectionIndex)
    const cue = cues[cueIndex]
    if (!cue || !cue.textFragment) {
      await clearHighlight()
      return
    }
    const section = book.sections?.[sectionIndex]
    const content = reader.renderer?.getContents?.()?.find(item => item.index === sectionIndex)
    if (!section || !content?.doc) return
    const range = rangeForMediaOverlayCue(cue, section.id ?? '', content.doc)
    if (!range) {
      await clearHighlight()
      return
    }
    try {
      const cfi = reader.getCFI?.(sectionIndex, range)
      if (!cfi) return
      const tts = await reader.initTTS?.(false) ?? reader.tts
      tts?.clearWordHighlight?.()
      tts?.highlightCfi?.(cfi)
      highlightActive = true
    } catch { /* ignore */ }
  }

  const publish = async () => {
    const token = ++publishToken
    const currentIdx = reader.lastLocation?.section?.current
    if (typeof currentIdx !== 'number' || !sectionHasMediaOverlay(currentIdx)) {
      send('media-overlay-state', {
        available: false,
        sectionIndex: typeof currentIdx === 'number' ? currentIdx : -1,
        label: '',
        cues: [],
        hasPrevSection: typeof currentIdx === 'number' ? sectionHasMediaOverlay(currentIdx - 1) : false,
        hasNextSection: typeof currentIdx === 'number' ? sectionHasMediaOverlay(currentIdx + 1) : false,
      })
      return
    }
    const cues = await loadSectionCues(currentIdx)
    if (token !== publishToken) return
    send('media-overlay-state', {
      available: cues.length > 0,
      sectionIndex: currentIdx,
      label: currentSectionMediaTitle(currentIdx),
      cues: serializeCues(cues),
      hasPrevSection: sectionHasMediaOverlay(currentIdx - 1),
      hasNextSection: sectionHasMediaOverlay(currentIdx + 1),
    })
  }

  async function control(action, payload = {}) {
    if (action === 'prepare') {
      await beforePlay()
      return
    }
    if (action === 'highlight') {
      const sectionIndex = Number(payload?.sectionIndex)
      const cueIndex = Number(payload?.cueIndex)
      if (Number.isInteger(sectionIndex) && Number.isInteger(cueIndex) && cueIndex >= 0) {
        await highlightCue(sectionIndex, cueIndex)
      }
      return
    }
    if (action === 'clearHighlight' || action === 'stop' || action === 'pause') {
      await clearHighlight()
      return
    }
    if (action === 'loadSection') {
      const requestId = payload?.requestId
      const sectionIndex = Number(payload?.sectionIndex)
      const cues = Number.isInteger(sectionIndex) ? await loadSectionCues(sectionIndex) : []
      send('media-overlay-section', {
        requestId,
        sectionIndex: Number.isInteger(sectionIndex) ? sectionIndex : -1,
        label: Number.isInteger(sectionIndex) ? currentSectionMediaTitle(sectionIndex) : '',
        cues: serializeCues(cues),
        hasPrevSection: Number.isInteger(sectionIndex) ? sectionHasMediaOverlay(sectionIndex - 1) : false,
        hasNextSection: Number.isInteger(sectionIndex) ? sectionHasMediaOverlay(sectionIndex + 1) : false,
      })
    }
  }

  return { control, publish }
}

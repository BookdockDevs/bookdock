export function createMediaOverlay(reader, book, source, send, beforePlay) {
  let mediaOverlayStatus = 'stopped'
  let mediaOverlayPreparing = false
  let mediaOverlayRequest = 0
  let activeMediaOverlayTitle = ''
  let bgAudio = null
  let bgAudioUrl = null
  const stopBgAudio = () => {
    if (bgAudio) {
      bgAudio.pause()
      bgAudio.src = ''
      bgAudio = null
    }
    if (bgAudioUrl) {
      URL.revokeObjectURL(bgAudioUrl)
      bgAudioUrl = null
    }
    mediaOverlayStatus = 'stopped'
    activeMediaOverlayTitle = ''
  }
  const currentSectionMediaTitle = idx => {
    const doc = reader.renderer?.getContents?.()?.find(item => item.index === idx)?.doc
    const heading = doc?.querySelector?.('.musicname, h1, h2, h3')?.textContent?.trim()
    return (heading || reader.lastLocation?.tocItem?.label || '').trim()
  }
  const resolveSmilAudioHref = async section => {
    const smilHref = section?.mediaOverlay?.href
    if (!smilHref) return null
    const xml = await source.loadText(smilHref)
    if (!xml) return null
    const doc = new DOMParser().parseFromString(xml, 'application/xml')
    const audioEl = doc.querySelector('audio[src]')
    const rawSrc = audioEl?.getAttribute('src')?.trim()
    if (!rawSrc) return null
    const root = 'https://book.local'
    const url = new URL(rawSrc, `${root}/${smilHref.replace(/^\/+/, '')}`)
    if (url.origin !== root) return null
    return decodeURIComponent(url.pathname.slice(1).replace(/%2f/gi, '%252f'))
  }
  const publishMediaOverlayState = () => {
    const currentIdx = reader.lastLocation?.section?.current
    const section = typeof currentIdx === 'number' ? book.sections?.[currentIdx] : null
    const available = Boolean(section?.mediaOverlay)
    const label = mediaOverlayStatus !== 'stopped' && activeMediaOverlayTitle
      ? activeMediaOverlayTitle
      : (available ? currentSectionMediaTitle(currentIdx) : '')
    send('media-overlay-state', {
      available,
      playing: mediaOverlayStatus === 'playing',
      loading: mediaOverlayPreparing,
      paused: mediaOverlayStatus === 'paused',
      label,
    })
  }
  window.addEventListener('pagehide', stopBgAudio, { once: true })

  async function control(action) {
    if (action === 'toggle') {
      if (mediaOverlayStatus === 'playing' && bgAudio) {
        bgAudio.pause()
        mediaOverlayStatus = 'paused'
      } else if (mediaOverlayStatus === 'paused' && bgAudio) {
        await bgAudio.play().catch(() => {
          stopBgAudio()
          send('inline-media-failed')
        })
        if (bgAudio) mediaOverlayStatus = 'playing'
      } else {
        const idx = reader.lastLocation?.section?.current ?? 0
        const section = book.sections?.[idx]
        if (!section?.mediaOverlay) return
        await beforePlay()
        if (mediaOverlayPreparing) return
        const request = ++mediaOverlayRequest
        mediaOverlayPreparing = true
        publishMediaOverlayState()
        let blob
        try {
          const audioHref = await resolveSmilAudioHref(section)
          blob = audioHref ? await source.loadBlob(audioHref) : null
        } catch {
          blob = null
        } finally {
          if (request === mediaOverlayRequest) {
            mediaOverlayPreparing = false
            publishMediaOverlayState()
          }
        }
        if (request !== mediaOverlayRequest) return
        if (!blob) {
          send('inline-media-failed')
          return
        }
        stopBgAudio()
        activeMediaOverlayTitle = currentSectionMediaTitle(idx)
        bgAudioUrl = URL.createObjectURL(blob)
        const audio = new Audio(bgAudioUrl)
        bgAudio = audio
        audio.addEventListener('ended', () => {
          if (bgAudio !== audio) return
          stopBgAudio()
          publishMediaOverlayState()
        })
        audio.addEventListener('error', () => {
          if (bgAudio !== audio) return
          stopBgAudio()
          publishMediaOverlayState()
          send('inline-media-failed')
        })
        mediaOverlayStatus = 'playing'
        publishMediaOverlayState()
        await audio.play().catch(() => {
          if (bgAudio !== audio) return
          stopBgAudio()
          send('inline-media-failed')
        })
      }
    } else if (action === 'pause' || action === 'stop') {
      mediaOverlayRequest++
      mediaOverlayPreparing = false
      if (action === 'stop') stopBgAudio()
      else if (bgAudio && mediaOverlayStatus === 'playing') {
        bgAudio.pause()
        mediaOverlayStatus = 'paused'
      }
    }
    publishMediaOverlayState()
  }
  return { control, publish: publishMediaOverlayState }
}

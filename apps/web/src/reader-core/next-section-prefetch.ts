interface Section {
  id: string
  linear?: string
}

const FOREGROUND_WAIT_MS = 250

export function createNextSectionPrefetch(sections: Section[], loadText: (path: string, signal: AbortSignal) => Promise<unknown>) {
  let timer: ReturnType<typeof setTimeout> | null = null
  let controller: AbortController | null = null
  let target: string | null = null
  let pending: Promise<unknown> | null = null
  let disposed = false

  function cancel() {
    if (timer !== null) clearTimeout(timer)
    timer = null
    controller?.abort()
    controller = null
    target = null
    pending = null
  }

  function schedule(index: unknown) {
    if (disposed || typeof index !== 'number' || !Number.isInteger(index) || index < 0 || index >= sections.length) { cancel(); return }
    const next = sections.slice(index + 1).find(section => section.linear !== 'no')
    if (next?.id === target) return
    cancel()
    if (!next) return
    target = next.id
    timer = setTimeout(start, 200)
  }

  function dispose() { disposed = true; cancel() }
  function start() {
    if (timer !== null) clearTimeout(timer)
    timer = null
    if (!target) return
    const current = new AbortController()
    controller = current
    pending = loadText(target, current.signal).catch(() => null).finally(() => {
      if (controller === current) { controller = null; pending = null; target = null }
    })
  }
  function waitFor(path: string, signal?: AbortSignal) {
    if (target === path && timer !== null) cancel()
    if (target !== path || controller?.signal === signal || !pending) return null
    if (signal?.aborted) return Promise.reject(signal.reason)
    const request = pending
    return new Promise((resolve, reject) => {
      const cleanup = () => {
        clearTimeout(deadline)
        signal?.removeEventListener('abort', abort)
      }
      const abort = () => { cleanup(); reject(signal?.reason) }
      const deadline = setTimeout(() => {
        if (pending === request) cancel()
        cleanup()
        resolve(null)
      }, FOREGROUND_WAIT_MS)
      signal?.addEventListener('abort', abort, { once: true })
      request.then(value => { cleanup(); resolve(value) }, error => { cleanup(); reject(error) })
    })
  }
  return { schedule, cancel, dispose, waitFor }
}

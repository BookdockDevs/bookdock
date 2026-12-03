export type RequestPriority = 'foreground' | 'interactive' | 'background'

export interface ScheduledRequestOptions {
  key?: string
  priority?: RequestPriority
  signal?: AbortSignal
  dedupe?: boolean
  timeoutMs?: number
  retryTransient?: boolean
  sessionRevision?: number
}

interface Consumer {
  signal?: AbortSignal
  resolve: (value: unknown) => void
  reject: (reason: unknown) => void
  settled: boolean
  cleanup: () => void
}

interface ScheduledTask {
  key: string
  priority: RequestPriority
  sequence: number
  dedupe: boolean
  timeoutMs: number
  retryTransient: boolean
  sessionRevision?: number
  controller: AbortController
  consumers: Set<Consumer>
  run: (signal: AbortSignal) => Promise<unknown>
  started: boolean
}

const PRIORITY_RANK: Record<RequestPriority, number> = {
  foreground: 0,
  interactive: 1,
  background: 2,
}

const MAX_CONCURRENT = 6
const MAX_BACKGROUND_CONCURRENT = 2
const DEFAULT_READ_TIMEOUT_MS = 20_000
const TRANSIENT_RETRY_DELAY_MS = 250

function abortError(message = 'Request aborted'): DOMException {
  return new DOMException(message, 'AbortError')
}

function isAbortError(error: unknown): boolean {
  return error instanceof DOMException && error.name === 'AbortError'
}

export class RequestScheduler {
  private sequence = 0
  private activeTotal = 0
  private activeForeground = 0
  private activeBackground = 0
  private externalForegroundGates = 0
  private queue: ScheduledTask[] = []
  private pendingByKey = new Map<string, ScheduledTask>()

  enterForegroundGate(): () => void {
    this.externalForegroundGates += 1
    let released = false
    return () => {
      if (released) return
      released = true
      this.externalForegroundGates = Math.max(0, this.externalForegroundGates - 1)
      this.drain()
    }
  }

  hasForegroundWork(): boolean {
    return this.externalForegroundGates > 0
      || this.activeForeground > 0
      || this.queue.some((task) => task.priority === 'foreground')
  }

  cancelQueuedBackground(): void {
    const kept: ScheduledTask[] = []
    for (const task of this.queue) {
      if (task.priority !== 'background') {
        kept.push(task)
        continue
      }
      if (task.dedupe) this.pendingByKey.delete(task.key)
      task.controller.abort(abortError('Background request cancelled'))
      this.rejectAllConsumers(task, abortError('Background request cancelled'))
    }
    this.queue = kept
  }

  cancelOtherSessions(currentRevision: number): void {
    const kept: ScheduledTask[] = []
    for (const task of this.queue) {
      if (task.sessionRevision === undefined || task.sessionRevision === currentRevision) {
        kept.push(task)
        continue
      }
      if (task.dedupe) this.pendingByKey.delete(task.key)
      const err = abortError('Request session changed')
      task.controller.abort(err)
      this.rejectAllConsumers(task, err)
    }
    this.queue = kept
  }

  schedule<T>(run: (signal: AbortSignal) => Promise<T>, options: ScheduledRequestOptions = {}): Promise<T> {
    const {
      key,
      priority = 'interactive',
      signal,
      dedupe = false,
      timeoutMs = DEFAULT_READ_TIMEOUT_MS,
      retryTransient = false,
      sessionRevision,
    } = options
    if (signal?.aborted) {
      return Promise.reject(signal.reason instanceof Error ? signal.reason : abortError())
    }

    if (dedupe && key) {
      const existing = this.pendingByKey.get(key)
      if (existing) {
        this.promote(existing, priority)
        return this.attachConsumer<T>(existing, signal)
      }
    }

    const task: ScheduledTask = {
      key: key ?? `req:${++this.sequence}`,
      priority,
      sequence: ++this.sequence,
      dedupe: Boolean(dedupe && key),
      timeoutMs,
      retryTransient,
      sessionRevision,
      controller: new AbortController(),
      consumers: new Set(),
      run,
      started: false,
    }
    if (task.dedupe) this.pendingByKey.set(task.key, task)
    const promise = this.attachConsumer<T>(task, signal)
    this.queue.push(task)
    this.drain()
    return promise
  }

  promoteByPrefix(prefix: string, requested: RequestPriority): void {
    for (const task of [...this.queue]) {
      if (task.key.startsWith(prefix)) this.promote(task, requested)
    }
  }

  private promote(task: ScheduledTask, requested: RequestPriority): void {
    if (task.started) return
    if (PRIORITY_RANK[requested] < PRIORITY_RANK[task.priority]) {
      task.priority = requested
      this.drain()
    }
  }

  private attachConsumer<T>(task: ScheduledTask, signal?: AbortSignal): Promise<T> {
    return new Promise<T>((resolve, reject) => {
      const consumer: Consumer = {
        signal,
        resolve: resolve as (value: unknown) => void,
        reject,
        settled: false,
        cleanup: () => {},
      }
      const onAbort = () => {
        if (consumer.settled) return
        consumer.settled = true
        consumer.cleanup()
        task.consumers.delete(consumer)
        reject(signal?.reason instanceof Error ? signal.reason : abortError())
        if (task.consumers.size === 0) {
          this.dropOrAbortTask(task)
        }
      }
      if (signal) {
        signal.addEventListener('abort', onAbort, { once: true })
        consumer.cleanup = () => signal.removeEventListener('abort', onAbort)
      }
      task.consumers.add(consumer)
      if (signal?.aborted) onAbort()
    })
  }

  private dropOrAbortTask(task: ScheduledTask): void {
    if (task.dedupe) this.pendingByKey.delete(task.key)
    if (!task.started) {
      const idx = this.queue.indexOf(task)
      if (idx >= 0) this.queue.splice(idx, 1)
    }
    task.controller.abort(abortError())
  }

  private canStart(task: ScheduledTask): boolean {
    if (this.activeTotal >= MAX_CONCURRENT) return false
    if (task.priority === 'background') {
      if (this.hasForegroundWork()) return false
      if (this.activeBackground >= MAX_BACKGROUND_CONCURRENT) return false
    }
    return true
  }

  private drain(): void {
    if (this.queue.length === 0) return
    this.queue.sort((a, b) => PRIORITY_RANK[a.priority] - PRIORITY_RANK[b.priority] || a.sequence - b.sequence)
    for (let index = 0; index < this.queue.length;) {
      if (this.activeTotal >= MAX_CONCURRENT) break
      const task = this.queue[index]!
      if (!this.canStart(task)) {
        index += 1
        continue
      }
      this.queue.splice(index, 1)
      this.startTask(task)
    }
  }

  private startTask(task: ScheduledTask): void {
    if (task.consumers.size === 0 || task.controller.signal.aborted) {
      if (task.dedupe) this.pendingByKey.delete(task.key)
      return
    }
    task.started = true
    const countedPriority = task.priority
    this.activeTotal += 1
    if (countedPriority === 'foreground') this.activeForeground += 1
    if (countedPriority === 'background') this.activeBackground += 1

    void this.executeWithPolicy(task).then(
      (result) => {
        if (this.pendingByKey.get(task.key) === task) this.pendingByKey.delete(task.key)
        this.resolveAllConsumers(task, result)
      },
      (error) => {
        if (this.pendingByKey.get(task.key) === task) this.pendingByKey.delete(task.key)
        this.rejectAllConsumers(task, error)
      },
    ).finally(() => {
      this.activeTotal -= 1
      if (countedPriority === 'foreground') this.activeForeground -= 1
      if (countedPriority === 'background') this.activeBackground -= 1
      this.drain()
    })
  }

  private async executeWithPolicy(task: ScheduledTask): Promise<unknown> {
    const runOnce = async () => {
      if (task.timeoutMs <= 0) return task.run(task.controller.signal)
      const timeoutController = new AbortController()
      const timer = setTimeout(() => timeoutController.abort(new DOMException('Request timed out', 'TimeoutError')), task.timeoutMs)
      const combined = AbortSignal.any([task.controller.signal, timeoutController.signal])
      try {
        return await task.run(combined)
      } finally {
        clearTimeout(timer)
      }
    }

    try {
      return await runOnce()
    } catch (error) {
      if (
        !task.retryTransient
        || task.controller.signal.aborted
        || isAbortError(error)
        || (typeof error === 'object' && error !== null && 'status' in error && typeof (error as { status?: unknown }).status === 'number')
      ) {
        throw error
      }
      await new Promise<void>((resolve, reject) => {
        const timer = setTimeout(() => {
          task.controller.signal.removeEventListener('abort', onAbort)
          resolve()
        }, TRANSIENT_RETRY_DELAY_MS)
        const onAbort = () => {
          clearTimeout(timer)
          reject(abortError())
        }
        task.controller.signal.addEventListener('abort', onAbort, { once: true })
      })
      return runOnce()
    }
  }

  private resolveAllConsumers(task: ScheduledTask, value: unknown): void {
    for (const consumer of [...task.consumers]) {
      if (consumer.settled) continue
      consumer.settled = true
      consumer.cleanup()
      task.consumers.delete(consumer)
      consumer.resolve(value)
    }
  }

  private rejectAllConsumers(task: ScheduledTask, reason: unknown): void {
    for (const consumer of [...task.consumers]) {
      if (consumer.settled) continue
      consumer.settled = true
      consumer.cleanup()
      task.consumers.delete(consumer)
      consumer.reject(reason)
    }
  }
}

export const requestScheduler = new RequestScheduler()

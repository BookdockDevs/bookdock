/**
 * Transport boundary between the shared native reader shell and each platform host.
 * The shared shell owns reader behavior; platform entries implement this adapter.
 */
export type ReaderHostPlatform = 'ios' | 'android'

export interface ReaderLabels {
  note: string
  footnote: string
  endnote: string
  biblioentry: string
  definition: string
  copy: string
  copied: string
  jump: string
  back: string
  close: string
  playMedia: string
  fullscreenMedia: string
  retryMedia: string
}

export interface ReaderHost {
  readonly platform: ReaderHostPlatform
  /** Fire-and-forget event to native. */
  send(type: string, fields?: Record<string, unknown>): void
  /** Operations requiring native acknowledgement before the shell continues. */
  request?(type: string, fields: Record<string, unknown>): Promise<unknown>
  downloadFallback?: boolean
  acknowledgesSync?: boolean
  /** Registers the native-to-JS push channel used for init and control replies. */
  onMessage(handler: (message: Record<string, unknown>) => void): void
  /** Starts the boot handshake after the shell subscribed to onMessage. Android asks native for the init payload; iOS delivers the injected publicationInput. */
  start(): void
  /** Resolve a publication resource path (for example `publication-range?offset=0&length=1`) against the platform origin. */
  assetUrl(path: string): string
  /**
   * Android registers each `publication-entry` request with the WebView interceptor before fetching,
   * because that handler runs on the network thread and needs the entry pre-resolved. iOS serves
   * scheme-handler requests directly, so it omits this capability.
   */
  requiresEntryPreparation?: boolean
  /**
   * Create the replacement-rules worker. iOS must fetch the script and wrap it in a blob URL because
   * its CSP does not allow `worker-src` from the reader scheme.
   */
  createWorker?: () => Worker
}

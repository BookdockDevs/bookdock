import type { MetadataCandidate } from '../metadata-lookup'

// Built-in metadata sources are first-party pure JS modules: the same code
// runs on the server (Node) and inside the iOS app (JavaScriptCore bundle).
// Modules use standard URL APIs, and all networking goes through the host's
// `context.fetch`. Configuration arrives through `context.variables`.
// Third-party personal sources use the same call shape in the server sandbox.

export interface MetadataSourceFetchInit {
  method?: string
  headers?: Record<string, string>
  body?: string
}

export interface MetadataSourceFetchResult {
  status: number
  /** Response body as decoded text; the host decides the decoding. */
  body: string
}

export interface MetadataSourceContext {
  fetch(url: string, init?: MetadataSourceFetchInit): Promise<MetadataSourceFetchResult>
  /**
   * Host-provided values. Built-in sources read their API key from `key`
   * (WeRead also reads a per-request search `scope`); personal sources
   * receive the user-configured manifest variables.
   */
  variables: Record<string, string>
}

/** A candidate without its provider stamp; the host assigns `provider`. */
export type MetadataSourceCandidate = Omit<MetadataCandidate, 'provider'>

export interface MetadataSourceModule {
  search(query: string, context: MetadataSourceContext): Promise<MetadataSourceCandidate[]>
  /** Full candidate for the selected result; optional when the source has no detail endpoint. */
  getDetail?(id: string, context: MetadataSourceContext): Promise<MetadataSourceCandidate | null>
}

export function sourceText(value: unknown, max = 500): string | undefined {
  return typeof value === 'string' && value.trim() ? value.trim().slice(0, max) : undefined
}

export function parseSourceJson<T>(raw: string, message = 'Invalid metadata source response'): T {
  let value: unknown
  try { value = JSON.parse(raw) } catch { throw new Error(message) }
  if (value === null || typeof value !== 'object' || Array.isArray(value)) throw new Error(message)
  return value as T
}

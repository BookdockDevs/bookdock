import {
  AI_MAX_CHAT_PROMPT_CHARS,
  AI_MAX_CHAPTER_REFERENCES,
} from '@bookdock/shared'

const STORAGE_PREFIX = 'bd-ai-panel-memory'

/** Active thread memory expires after 4 hours of inactivity so returning later starts fresh. */
export const AI_PANEL_RESUME_WINDOW_MS = 4 * 60 * 60 * 1000

export interface AiPanelMemory {
  activeThreadId: string | null
  prompt: string
  chapterReferences: number[]
}

interface StoredAiPanelMemory extends Partial<Record<keyof AiPanelMemory, unknown>> {
  activeThreadUpdatedAt?: unknown
}

function defaultMemory(): AiPanelMemory {
  return {
    activeThreadId: null,
    prompt: '',
    chapterReferences: [],
  }
}

function storageKey(userId: string, bookId: string) {
  return `${STORAGE_PREFIX}:${encodeURIComponent(userId)}:${encodeURIComponent(bookId)}`
}

export function readAiPanelMemory(userId: string, bookId: string, now = Date.now()): AiPanelMemory {
  if (typeof window === 'undefined') return defaultMemory()
  try {
    const raw = window.localStorage.getItem(storageKey(userId, bookId))
    if (!raw) return defaultMemory()
    const value: unknown = JSON.parse(raw)
    if (!value || typeof value !== 'object') return defaultMemory()
    const stored = value as StoredAiPanelMemory
    let activeThreadId = typeof stored.activeThreadId === 'string' && stored.activeThreadId.trim()
      ? stored.activeThreadId.trim().slice(0, 100)
      : null
    if (
      activeThreadId
      && typeof stored.activeThreadUpdatedAt === 'number'
      && Number.isFinite(stored.activeThreadUpdatedAt)
      && now - stored.activeThreadUpdatedAt > AI_PANEL_RESUME_WINDOW_MS
    ) {
      activeThreadId = null
    }
    const prompt = typeof stored.prompt === 'string' ? stored.prompt.slice(0, AI_MAX_CHAT_PROMPT_CHARS) : ''
    const chapterReferences = Array.isArray(stored.chapterReferences)
      ? Array.from(new Set(stored.chapterReferences.filter((index): index is number => Number.isInteger(index) && index >= 0))).slice(0, AI_MAX_CHAPTER_REFERENCES)
      : []
    return { activeThreadId, prompt, chapterReferences }
  } catch {
    return defaultMemory()
  }
}

export function writeAiPanelMemory(userId: string, bookId: string, memory: AiPanelMemory, now = Date.now()) {
  if (typeof window === 'undefined') return
  try {
    const payload = {
      ...memory,
      activeThreadUpdatedAt: memory.activeThreadId ? now : null,
    }
    window.localStorage.setItem(storageKey(userId, bookId), JSON.stringify(payload))
  } catch {
    // Draft memory is optional in private browsing or constrained storage.
  }
}

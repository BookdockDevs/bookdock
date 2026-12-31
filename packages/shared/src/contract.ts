import type { AccessTokenDuration, AccessTokenPermission } from './access-tokens'
import type { ContentFile } from './content-file'
import type { AiReadingScope, AiToolName, BookFormat, CoverPaletteId, ReadStatus, RegistrationMode } from './constants'
import type { ErrorCode } from './errors'
import type { BookSourceInfo, HiddenReason, HiddenVia, LibraryVersionKind } from './library'
import type { AnnotationStyle, AnnotationType, TocRulePattern, ReplacementMatchType, ReplacementScope, ViewSettings } from './domain'
import type { ReplacementTransferFile, TocTransferFile } from './rule-transfer'
import type { ReadingWordState } from './reading-ledger'
import type { AiToolLoopMessage } from './ai-knowledge'

export interface ApiResponse<T> {
  data: T
  undo?: UndoReceipt
}

export interface UndoReceipt {
  token: string
  label: string
  messageKey?: string
  params?: Record<string, string | number>
}

export interface ApiErrorBody {
  error: {
    code: ErrorCode
    message: string
    details?: unknown
  }
}

export interface PaginatedResponse<T> {
  data: T[]
  page: number
  pageSize: number
  total: number
}

/** GET /books response: totalSize sums every matching row (not just the page) */
export interface BookListRes extends PaginatedResponse<BookListItem> {
  totalSize: number
}

export interface LegadoBookSearchItem {
  id: string
  title: string
  author: string
  format: string
  kind: string
  wordCount: string | null
  latestChapterTitle: string | null
  intro: string
  url: string
  coverUrl: string | null
}

export interface LegadoSearchRes {
  items: LegadoBookSearchItem[]
  page: number
  pageSize: number
  total: number
}

export interface LegadoExploreCategory {
  id: string
  name: string
  /** Nesting depth from the category tree; siblings are ordered by sortOrder. */
  depth: number
}

/**
 * One library the reader can browse from the book source. The private library
 * always comes first; joined shared libraries follow in the reader's own order.
 * Taxonomy ids are library-scoped, so a category filter must carry its
 * libraryId — the `none` sentinel exists once per library.
 */
export interface LegadoExploreLibrary {
  id: string
  name: string
  type: 'private' | 'shared'
  /** Libraries with no readable work are omitted entirely. */
  categories: LegadoExploreCategory[]
  shelves: LegadoExploreCategory[]
  tags: LegadoExploreCategory[]
}

export interface LegadoExploreConfigRes {
  libraries: LegadoExploreLibrary[]
}

export interface LegadoBookInfoRes {
  id: string
  title: string
  author: string
  format: string
  kind: string
  description: string
  intro: string
  wordCount: number | null
  coverUrl: string | null
  tocUrl: string
}

export interface LegadoChapterItem {
  id: string
  index: number
  title: string
  level: number
  isVolume: boolean
  url: string
  /** YYYY-MM-DD, the revision this TOC was built from. */
  contentUpdateDate: string
}

export interface LegadoTocRes {
  chapters: LegadoChapterItem[]
}

export interface LegadoChapterContentRes {
  id: string
  index: number
  title: string
  content: string
}

export interface HealthCheckRes {
  ok: true
}

export interface SystemInfoRes {
  version: string
  repositoryUrl: string
  releasesUrl: string
}

export interface SystemUpdateCheckRes {
  status: 'up-to-date' | 'update-available' | 'unavailable'
  currentVersion: string
  /** Safe diagnostic for why release discovery was unavailable; contains no URL or raw transport error. */
  failureReason?: string
  latestVersion?: string
  /** Release tag as published (`v0.4.0`), kept because artifact URLs are keyed by tag. */
  latestTag?: string
  publishedAt?: string
  releaseUrl?: string
}

export interface SnapshotRes {
  /** Snapshot directory name under `DATA_DIR/snapshots`, used as the API id: `<appVersion>-<createdAt ms>` */
  id: string
  appVersion: string
  createdAt: number
  sizeBytes: number
  /** Absent on legacy manifests, which only support whole-database rollback with their original release. */
  formatVersion?: 2
  instance?: {
    id: string
    ownerUserId: string
    allowRegistration: boolean
    allowGuestAccess: boolean
    allowUserCreateLibrary: boolean
    allowUserUpload: boolean
    uploadMaxBytes: number | null
    createdAt: number
    updatedAt: number
  }
}

export interface SnapshotListRes {
  snapshots: SnapshotRes[]
}

/** Reply of the launcher-only version probe; see ADR-25 health gate. */
export interface InternalVersionRes {
  version: string
}

/** Body of `POST /api/v1/system/update`; `targetVersion` is re-validated server-side. */
export interface UpdateStartReq {
  targetVersion: string
  /** Client-generated id: a retried POST with the same id never starts a second update. */
  progressId: string
}

/** Phases of the in-panel update; `restarting` means the launcher owns the outcome. */
export const UPDATE_PHASES = ['idle', 'check', 'snapshot', 'download', 'verify', 'extract', 'promote', 'restarting', 'failed', 'cancelled'] as const
export type UpdatePhase = (typeof UPDATE_PHASES)[number]

export type UpdateOutcome = 'active' | 'succeeded' | 'failed' | 'cancelled' | 'rolled-back'

/**
 * Progress of the single in-flight update. Read from disk wherever possible so
 * one poller survives the restart it is watching: while `releases/pending`
 * exists the answer is `restarting`, and after the launcher commits or reverts
 * the answer is `idle` plus the version the responding process actually is.
 */
export interface UpdateStatusRes {
  phase: UpdatePhase
  /** Version of the process answering; equals `targetVersion` once committed. */
  currentVersion: string
  outcome?: UpdateOutcome
  targetVersion?: string
  progressId?: string
  action?: string
  startedAt?: number
  updatedAt?: number
  phaseStartedAt?: number
  previousPhase?: UpdatePhase
  elapsedMs?: number
  snapshot?: { pages?: number; totalPages?: number }
  download?: { state: 'connecting' | 'receiving'; receivedBytes: number; totalBytes?: number; lastDataAt?: number }
  extraction?: { files: number; bytes: number; totalBytes?: number; totalFiles?: number }
  diagnostic?: { requestId: string; startedAt: number; updatedAt?: number; phaseStartedAt?: number; previousPhase?: UpdatePhase; finishedAt?: number; phase: UpdatePhase; errorCode?: ErrorCode; message?: string }
  /** Release promoted but not yet health-gated, read from `releases/pending`. */
  pendingTarget?: string
  error?: { code: ErrorCode; message: string }
}

export interface LoginReq {
  username: string
  password: string
}

export interface LoginRes {
  user: {
    id: string
    username: string
    role: string
    avatarKey: string | null
    privateLibraryId?: string
  }
}

export interface SetupReq {
  username: string
  password: string
}

export interface SetupRes {
  user: {
    id: string
    username: string
    role: string
    avatarKey: string | null
    privateLibraryId?: string
  }
}

export interface SetupRequiredRes {
  required: boolean
}

export type MeRes = AuthenticatedMeRes | { user: null; guest: true }

export interface AuthenticatedMeRes {
  id: string
  username: string
  role: string
  /** Content-hash addressed avatar blob key; the client builds the file URL as `/api/v1/avatars/<avatarKey>` */
  avatarKey: string | null
  privateLibraryId?: string
  /** False for an authenticated account. */
  guest?: false
  /** Present only when authenticated with an operation-scoped access token. */
  tokenPermissions?: AccessTokenPermission[]
}

export interface UpdateUsernameReq {
  username: string
}

export interface UpdateBioReq {
  bio: string
}

export interface UpdateMeReq {
  username?: string
  bio?: string
  timezone?: string | null
}

/** Account-mutation responses (username change, avatar upload): the fresh self profile */
export interface AccountRes {
  id: string
  username: string
  role: string
  avatarKey: string | null
  privateLibraryId?: string
}

export interface InstanceInfoRes {
  initialized: boolean
  registrationMode: RegistrationMode
  /** Derived from `registrationMode === 'open'` for read compatibility. */
  allowRegistration: boolean
  allowGuestAccess: boolean
  uploadMaxBytes: number
  allowUserCreateLibrary: boolean
  allowUserUpload: boolean
  /** Gates member font uploads and dictionary imports; owner always bypasses. */
  allowUserResourceUpload: boolean
}

export interface UpdateInstanceReq {
  registrationMode?: RegistrationMode
  /** Legacy alias mapped into `registrationMode` (`true` -> `'open'`, `false` -> `'closed'`). */
  allowRegistration?: boolean
  allowGuestAccess?: boolean
  uploadMaxBytes?: number
  allowUserCreateLibrary?: boolean
  allowUserUpload?: boolean
  allowUserResourceUpload?: boolean
}

export interface RegisterReq {
  username: string
  password: string
  inviteCode?: string
}

export interface RegisterRes {
  user: {
    id: string
    username: string
    role: string
    avatarKey: string | null
    privateLibraryId?: string
  }
  joinedLibraries?: {
    id: string
    name: string
  }[]
}

export type InstanceInviteStatus = 'active' | 'exhausted' | 'expired'

export interface InstanceInviteLibraryRef {
  id: string
  name: string
}

export interface InstanceInviteRes {
  id: string
  code: string
  label: string
  autoJoinLibraries: InstanceInviteLibraryRef[]
  maxUses: number | null
  usedCount: number
  expiresAt: number | null
  createdAt: number
  status: InstanceInviteStatus
}

export interface CreateInstanceInviteReq {
  code?: string
  label?: string
  autoJoinLibraryIds?: string[]
  maxUses?: number | null
  expiresAt?: number | null
}

export interface ChangePasswordReq {
  oldPassword: string
  newPassword: string
}

export interface AdminUserRes {
  id: string
  username: string
  role: 'owner' | 'member'
  disabled: boolean
  createdAt: number
  bookCount: number
  avatarKey?: string | null
  /** Shared libraries this user owns; deleting the account is blocked until these are transferred or deleted. */
  ownedLibraries: { id: string; name: string }[]
}

/** Instance ownership no longer moves through PATCH (4.9) — it is a transfer. */
export interface UpdateUserReq {
  disabled?: boolean
  newPassword?: string
}

export interface TrashSettings {
  /** Days a trashed book is kept before auto-purge; 0 disables auto-clean */
  autoCleanDays: 0 | 7 | 30
  /** Soft-delete trash feature master switch; omitted = enabled (pre-toggle stored rows) */
  enabled?: boolean
  maxTrashBytes?: number
}

/** Sidebar list sort modes; 'manual' is one mode of the same enum, not a parallel system. */
export const LIBRARY_SORT_MODES = ['manual', 'name', 'bookCount', 'recentlyAdded', 'recentlyUpdated'] as const
export type LibrarySortMode = (typeof LIBRARY_SORT_MODES)[number]

/**
 * Default sort preference for the shelf/tag sidebars. `dir` is only
 * meaningful for auto modes — manual mode never flips (a mirrored manual
 * view turned into a drag would silently materialize the reversed order).
 */
export interface LibrarySortPreference {
  mode: LibrarySortMode
  dir?: 'asc' | 'desc'
}

/** Fields offered as the book-list default sort (mirrors the ViewMenu options). */
export const BOOK_SORT_PREF_FIELDS = ['createdAt', 'title', 'author', 'size', 'progress', 'lastReadAt'] as const
export type BookSortPrefField = (typeof BOOK_SORT_PREF_FIELDS)[number]
export const CATALOG_BOOK_SORT_PREF_FIELDS = ['createdAt', 'title', 'author', 'size'] as const
export type CatalogBookSortPrefField = (typeof CATALOG_BOOK_SORT_PREF_FIELDS)[number]

/** Fields a grid card can render under the cover, in render order. */
export const GRID_CARD_FIELDS = ['title', 'author', 'progress'] as const
export type GridCardField = (typeof GRID_CARD_FIELDS)[number]

/** Recently-read strip presentation on the library home. */
export const RECENTLY_READ_STYLES = ['off', 'covers', 'cards'] as const
export type RecentlyReadStyle = (typeof RECENTLY_READ_STYLES)[number]

/** Taxonomy modules rendered in the library sidebar tabs. */
export const SIDEBAR_MODULES = ['shelves', 'categories', 'tags'] as const
export type SidebarModule = (typeof SIDEBAR_MODULES)[number]

export interface LibrarySettings {
  normalizeTitle?: boolean
  shelfSort?: LibrarySortPreference
  categorySort?: LibrarySortPreference
  tagSort?: LibrarySortPreference
  sidebarModules?: SidebarModule[]
  bookSort?: { field: BookSortPrefField; dir?: 'asc' | 'desc' }
  catalogBookSort?: { field: CatalogBookSortPrefField; dir?: 'asc' | 'desc' }
  view?: 'grid' | 'list'
  /**
   * Joined shared libraries this user removed from their own sidebar. A view
   * preference, not an ACL: the API keeps listing them (and Settings keeps
   * offering a way back), so a stale or copied id costs nothing. The personal
   * library is never listed here — it stays on the sidebar.
   */
  hiddenLibraryIds?: string[]
  /**
   * The reader's manual sidebar order, by library id. Per-user on purpose: the
   * libraries table is shared, so a global sort column would move the sidebar
   * for everyone. Ids the order does not mention keep the server's join-time
   * order and land at the bottom, and ids it names but the reader no longer
   * belongs to are ignored.
   */
  libraryOrder?: string[]
  /**
   * Which fields a grid card renders under the cover. This is the single source
   * of truth for card text: there is deliberately no separate "card text on/off"
   * flag, because that pair drifted — the boolean synced while the field set did
   * not, so the preference failed to follow the user to another device.
   */
  gridCardFields?: GridCardField[]
  /** Show the reading-goals card on the library home. */
  readingGoalsEnabled?: boolean
  /** Recently-read shelf presentation on the library home. */
  recentlyReadStyle?: RecentlyReadStyle
}

export const READING_GOAL_BOUNDS = {
  dailyMinutes: { min: 5, max: 360, step: 5, default: 30 },
  weeklyMinutes: { min: 30, max: 2520, step: 15, default: 180 },
  yearlyBooks: { min: 1, max: 365, step: 1, default: 12 },
} as const

/** Account-synced reading goal targets shared across clients. */
export interface ReadingGoalsConfig {
  dailyMinutes?: number | null
  weeklyMinutes?: number | null
  yearlyBooks?: number | null
}

/** Profile display preferences and public homepage visibility controls. */
export interface ProfileSettings {
  /** Legacy owner-view preferences retained for stored settings compatibility. */
  showStats?: boolean
  showShowcase?: boolean
  /** Public reading modules; omitted means enabled for existing profiles. */
  showPublicStats?: boolean
  showPublicShowcase?: boolean
  /** Public homepage activity timeline; omitted means hidden and sharing defaults off. */
  showPublicActivity?: boolean
  /** Server-enforced public homepage ACL. Omitted means public. */
  isPublic?: boolean
}

export interface IntegrationsSettings {
  legado?: {
    enabled?: boolean
    authMode?: 'login' | 'accessKey'
    includeEpubMedia?: boolean
  }
}

export type LegadoAccessKeyDuration = '90d' | '1y' | 'permanent'

export interface LegadoAccessKeyInfo {
  active: boolean
  createdAt: number | null
  expiresAt: number | null
  sourceUrl?: string | null
  importUrl?: string | null
}

export interface LegadoAccessKeyCreateRes {
  sourceUrl: string
  importUrl: string
  createdAt: number
  expiresAt: number | null
}

/** An operation-scoped access token (ADR-24) as exposed by the API. Never carries the plaintext. */
export interface AccessToken {
  id: string
  name: string
  permissions: AccessTokenPermission[]
  /** Last four characters of the plaintext, so the list can show `bd_…x7f2` */
  tokenLast4: string
  createdAt: number
  /** null = permanent */
  expiresAt: number | null
  /** true = disabled (the row is kept and the token is rejected); deleting removes the row */
  disabled: boolean
}

export interface AccessTokenListRes {
  tokens: AccessToken[]
}

export interface AccessTokenCreateReq {
  name?: string
  permissions: AccessTokenPermission[]
  /** Defaults to 90 days, counted from creation */
  expiresIn?: AccessTokenDuration
}

/** The only response that ever carries the plaintext, and only once. */
export interface AccessTokenCreateRes {
  token: AccessToken
  plaintext: string
}

export interface AccessTokenUpdateReq {
  name?: string
  permissions?: AccessTokenPermission[]
  /** When present, the new expiry counts from the moment of the edit, not from creation */
  expiresIn?: AccessTokenDuration
}

export const SELECTION_TOOLBAR_ACTION_KEYS = [
  'highlight',
  'note',
  'copy',
  'dictionary',
  'translate',
  'search',
  'ai-chat',
  'ai-commands',
  'tts',
  'share',
  'replace',
] as const

export type SelectionToolbarActionKey = (typeof SELECTION_TOOLBAR_ACTION_KEYS)[number]

export const DEFAULT_SELECTION_TOOLBAR_ORDER: SelectionToolbarActionKey[] = [
  'highlight',
  'note',
  'copy',
  'dictionary',
  'translate',
  'search',
  'ai-chat',
  'ai-commands',
  'tts',
  'share',
  'replace',
]

// Reading preferences (typography, layout, margins, chrome, theme ids) are NOT
// fields here: they travel inside `readingConfig`. The flat duplicates that used
// to sit in this row were accepted, persisted, and then never read back, so the
// row only carries what has a live writer.
export interface SettingsRes {
  /** Per-user font visibility and display-name overrides, keyed by stable font id. */
  fontPreferences?: FontPreferences
  /** Per-user display order of stable system, builtin, and uploaded font ids. */
  fontOrder?: string[]
  /** Per-user display order of text selection toolbar action icons. */
  selectionToolbarOrder?: SelectionToolbarActionKey[]
  /** Per-user hidden action keys in the text selection toolbar. */
  selectionToolbarHidden?: SelectionToolbarActionKey[]
  /** Cover fill mode inside a grid card. */
  coverFit?: 'crop' | 'full'
  /** Cover aspect ratio in grid cards. */
  coverRatio?: '2:3' | '3:4'
  /** Reading-time accounting: automatic heuristics, manual timer pill, or off (no reading data) */
  readingTimerMode?: 'auto' | 'manual' | 'both' | 'off'
  manualTimerGraceMinutes?: 1 | 5 | 10 | 30
  ttsEngine?: 'system' | 'edge' | 'service'
  ttsServiceId?: string | null
  ttsVoiceId?: string
  ttsRate?: number
  ttsAutoNext?: boolean
  ttsFollow?: boolean
  trash?: TrashSettings
  library?: LibrarySettings
  profile?: ProfileSettings
  integrations?: IntegrationsSettings
  readingGoals?: ReadingGoalsConfig
  /**
   * Read-only instance limit (env UPLOAD_MAX_BYTES), injected by GET /settings
   * for client-side display/pre-check. settingsUpdateSchema strips it from PUT
   * bodies, so it is never persisted per user.
   */
  uploadMaxBytes?: number
  /**
   * Named reading-setting profiles (global config + presets + active pointer),
   * serialized as JSON by the web client and passed through by the server.
   * This is the sole carrier of the 45 flat reading preferences — the `ui` row
   * must not grow flat duplicates of them.
   */
  readingConfig?: string
  /** Per-account configurable reader key bindings, serialized by the web client. */
  readerShortcuts?: string
  /**
   * User-created reading themes, serialized as JSON by the web client.
   * Synced because reading configs reference custom themes by id.
   */
  customThemes?: string
}

export type TtsEngine = 'system' | 'edge' | 'service'
export type TtsProvider = 'openai' | 'azure' | 'aliyun' | 'dashscope' | 'minimax' | 'mimo' | 'volcengine' | 'openai-compatible'

export interface TtsProviderRes {
  id: TtsProvider
  kind: 'native' | 'openai-compatible'
  defaultBaseUrl: string | null
  defaultModel: string | null
}

export interface TtsServiceRes {
  id: string
  name: string
  provider: TtsProvider
  baseUrl: string | null
  model: string | null
  defaultVoice: string | null
  options: Record<string, string | number | boolean>
  credentialsConfigured: boolean
  /** The caller's personal switch; disabled services disappear from the reader's engine picker. */
  enabled: boolean
  /** The caller's personal display order; lower comes first in the reader's engine picker. */
  order: number
  availability: ResourceAvailability
  /** Whether the caller owns the definition (edit/delete rights). */
  mine: boolean
  createdAt: number
  updatedAt: number
}

/** Personal TTS service material provisioned to an authenticated native device. */
export interface TtsDeviceCredentialRes {
  serviceId: string
  provider: TtsProvider
  baseUrl: string | null
  model: string | null
  defaultVoice: string | null
  options: Record<string, string | number | boolean>
  secrets: Record<string, string>
}

export interface TtsServiceCreateReq {
  name: string
  provider: TtsProvider
  baseUrl?: string | null
  model?: string | null
  defaultVoice?: string | null
  options?: Record<string, string | number | boolean>
  secrets?: Record<string, string>
  availability?: ResourceAvailability
}

export interface TtsServiceUpdateReq {
  name?: string
  provider?: TtsProvider
  baseUrl?: string | null
  model?: string | null
  defaultVoice?: string | null
  /** The caller's personal switch; never changes who else can see the service. */
  enabled?: boolean
  availability?: ResourceAvailability
  options?: Record<string, string | number | boolean>
  /** Empty/missing preserves existing secrets; null clears one secret. */
  secrets?: Record<string, string | null>
}

export interface TtsVoiceRes {
  id: string
  name: string
  lang: string
  gender?: string
  description?: string
}

export interface TtsSpeechReq {
  serviceId: string
  text: string
  voice?: string
  rate?: number
}

export interface TtsEdgeSpeechReq {
  text: string
  voice?: string
  rate?: number
}

export interface TtsWordBoundary {
  offset: number
  duration: number
  text: string
}

export interface TtsEdgeSpeechRes {
  audioBase64: string
  boundaries: TtsWordBoundary[]
}

export type AiProvider =
  | 'openai'
  | 'anthropic'
  | 'gemini'
  | 'ollama'
  | 'lmstudio'
  | 'deepseek'
  | 'qwen'
  | 'glm'
  | 'moonshot'
   | 'openrouter'
   | 'siliconflow'
   | 'minimax'
   | 'mimo'

export type AiProtocol = 'openai-compatible' | 'anthropic' | 'gemini' | 'ollama'

export interface AiProviderRes {
  id: AiProvider
  name: string
  protocol: AiProtocol
  defaultBaseUrl: string | null
  defaultModel: string | null
  requiresApiKey: boolean
}

export interface AiModelCapabilities {
  vision?: boolean
  tools?: boolean
  reasoning?: boolean
  embedding?: boolean
}

export interface AiModelRes {
  id: string
  name: string
  ownedBy?: string
  capabilities?: AiModelCapabilities
}

/**
 * `user` = visible to its owner only; `instance` = published to every signed-in
 * account. Availability is separate from any personal preference: consumers
 * enable/order a shared definition without ever mutating it.
 */
export type ResourceAvailability = 'user' | 'instance'

export interface AiConnectionRes {
  id: string
  name: string
  provider: AiProvider
  baseUrl: string | null
  availability: ResourceAvailability
  /** True when the caller owns the connection and may edit it. */
  mine: boolean
  apiKeyConfigured: boolean
  createdAt: number
  updatedAt: number
}

/** Personal connection material provisioned to an authenticated native device. */
export interface AiDeviceCredentialRes {
  connectionId: string
  provider: AiProvider
  baseUrl: string | null
  apiKey: string | null
}

export interface AiConnectionCreateReq {
  name: string
  provider: AiProvider
  baseUrl?: string | null
  apiKey?: string | null
}

export interface AiConnectionUpdateReq {
  name?: string
  provider?: AiProvider
  baseUrl?: string | null
  availability?: ResourceAvailability
  /** Missing preserves the saved key; null clears it. */
  apiKey?: string | null
}

export interface AiModelEntryRes {
  /** Opaque identity of the current provider destination, for clients that pin a conversation. */
  destinationId?: string
  /** Internal model id; every executable selection uses this, never the upstream name. */
  id: string
  connectionId: string
  connectionName: string
  provider: AiProvider
  upstreamModelId: string
  name: string
  /** Publisher-controlled exposure. A consumer's hidden choice cannot re-enable it. */
  enabled: boolean
  capabilities?: AiModelCapabilities
  /** True when the caller owns the connection and may edit the entry. */
  mine: boolean
  createdAt: number
  updatedAt: number
}

export interface AiModelEntryCreateReq {
  upstreamModelId: string
  name?: string
  capabilities?: AiModelCapabilities
}

export interface AiModelEntryUpdateReq {
  upstreamModelId?: string
  name?: string
  enabled?: boolean
  /** Manual override; null clears it and falls back to discovery metadata. */
  capabilities?: AiModelCapabilities | null
}

/** Connection-scoped discovery refresh; never persists credentials. */
export interface AiModelDiscoverReq {
  kind?: AiModelKind
}

export interface AiConnectionModelTestRes {
  ok: true
  provider: AiProvider
  upstreamModelId: string
  latencyMs: number
}

export type AiModelKind = 'chat' | 'embedding'

export type AiPromptScope = 'selection' | 'reading' | 'both'

/**
 * A quick-command definition plus the caller's own switch and position. The
 * definition (name/prompt/scope) is publisher-owned; `enabled`/`order` are the
 * account's private choices, so publishing or reordering never rewrites another
 * account's list.
 */
export interface AiPromptTemplate {
  id: string
  name: string
  prompt: string
  scope: AiPromptScope
  /** The caller's personal switch; a shared prompt stays off until enabled. */
  enabled: boolean
  /** The caller's effective position in the quick-command list. */
  order: number
  /** Stable built-in preset identity; restore-defaults resets these rows. */
  builtIn: boolean
  availability: ResourceAvailability
  /** True when the caller owns the definition and may edit or delete it. */
  mine: boolean
  createdAt: number
  updatedAt: number
}

export interface AiPromptCreateReq {
  name: string
  prompt: string
  scope?: AiPromptScope
  enabled?: boolean
  availability?: ResourceAvailability
}

export interface AiPromptUpdateReq {
  name?: string
  prompt?: string
  scope?: AiPromptScope
  /** The caller's personal switch for a shared prompt; the definition default for an own prompt. */
  enabled?: boolean
  availability?: ResourceAvailability
}

export interface AiPromptReorderReq {
  ids: string[]
}

export interface AiAssistantMode {
  id: string
  name: string
  prompt: string
  builtIn: boolean
}

export interface AiAssistantModeInput {
  id: string
  name: string
  prompt: string
}

export interface AiConnectionTestRes {
  ok: true
  provider: AiProvider
  model: string
  latencyMs: number
}

export interface AiContextReq {
  chapterIndex: number
  chapterTitle?: string
  chapterHref?: string
  cfiRange: string
  selection: string
  before?: string
  /** Reader-visible paragraph containing the selection or current reading position. */
  paragraph?: string
  /** Reader transformation fingerprint for explicit visible-text attachments. */
  visibleTextVersion?: string
  /** Explicit Reader-visible chapter text attached by the user to this request. */
  chapterReferences?: AiChapterReference[]
}

export interface AiChapterReference {
  chapterIndex: number
  chapterTitle?: string
  text: string
  chapterHref?: string
}

export interface AiHistoryMessage {
  role: 'user' | 'assistant'
  content: string
  /** Original reader context attached to a user turn, preserved for later turns. */
  context?: AiContextReq
}

export interface AiChatReq {
  destinationId?: string
  bookId: string
  /** Existing persisted conversation; omitted to create one on first send. */
  threadId?: string
  /** Replaces the latest matching user/assistant turn when retrying a response. */
  regenerate?: boolean
  /** Replaces the latest user turn with this new prompt before regenerating. */
  editMessageId?: string
  prompt: string
  context: AiContextReq
  history?: AiHistoryMessage[]
  /**
   * Quick command the caller picked. When present the server resolves the
   * current definition it can see and runs that prompt text; a command that is
   * no longer shared or was deleted fails instead of replaying a cached copy.
   */
  promptId?: string
  /** Optional prompt supplied by the selected assistant mode; the server always adds its invariant core system prompt. */
  assistantModePrompt?: string
  /** User-visible assistant mode label stored in the request receipt. */
  assistantMode?: string
  /** Selected assistant mode id used to snapshot a new or updated thread. */
  assistantModeId?: string
  /** Chapter-level spoiler boundary; omitted to use the thread default. */
  readingScope?: AiReadingScope
  /** Optional per-request allowlist for the server's bounded read-only tools. */
  enabledTools?: AiToolName[]
  /** Per-conversation model; omitted to follow the thread snapshot and then the account default. */
  modelId?: string
}

/**
 * Bounded stateless AI chat input for device-local books that have no server
 * `bookId`, persisted thread, or server-side read tools.
 */
export interface AiLocalChatReq {
  destinationId?: string
  prompt: string
  context: AiContextReq
  history?: AiHistoryMessage[]
  /** Quick command the caller picked; resolved against the server's current definitions. */
  promptId?: string
  assistantModePrompt?: string
  assistantMode?: string
  assistantModeId?: string
  /** Per-conversation model; omitted to follow the account default. */
  modelId?: string
}

export interface AiLocalTurnReq {
  destinationId?: string
  modelId?: string
  messages: AiToolLoopMessage[]
  tools: AiToolName[]
}

export interface AiLocalTurnRes {
  text: string
  toolCalls: Array<{ id: string; name: AiToolName; arguments: string; thoughtSignature?: string }>
  completed: boolean
}

export interface AiRetryRecipe {
  /** The bounded context and selected mode prompt needed to issue the same request again. */
  context: AiChatReq['context']
  readingScope: AiReadingScope
  enabledTools: AiToolName[]
  /** Resolved model identity, so a retry reruns the same selection instead of today's default. */
  modelId?: string
  /** Destination used for this turn. A later turn may choose another destination. */
  destinationId?: string
  assistantMode?: string
  assistantModeId?: string
  assistantModePrompt?: string
}

export type AiGenerationState = 'preparing' | 'requesting' | 'streaming' | 'waiting_tool' | 'completed' | 'failed' | 'cancelled' | 'interrupted'

export type AiGenerationTerminalReason = 'user_cancelled' | 'client_disconnected' | 'stream_disconnected' | 'server_restarted' | 'provider_aborted' | 'timeout' | 'provider_error' | 'persistence_error'

export interface AiToolEvent {
  type: 'tool'
  name: string
  phase: 'start' | 'result'
  chapterIndex?: number
  resultChars?: number
}

export interface AiCitationEvent {
  type: 'citation'
  citationId: string
}

export type AiNormalizedEvent = AiToolEvent | AiCitationEvent
export type AiGenerationEvent = AiNormalizedEvent

export interface AiGenerationUsage {
  inputTokens?: number
  outputTokens?: number
}

export type AiRetrievalSource = 'fts' | 'like' | 'hybrid' | 'none'
export type AiRetrievalCandidateSource = 'lexical' | 'semantic' | 'hybrid'
export type AiRetrievalFallbackReason = 'not_configured' | 'not_ready' | 'provider_mismatch' | 'timeout' | 'error' | 'invalid_response'

export interface AiRetrievalTopResult {
  id: string
  source: AiRetrievalCandidateSource
  score: number
  lexicalRank?: number
  semanticRank?: number
}

export interface AiRetrievalDiagnostics {
  source: AiRetrievalSource
  lexicalCandidateCount: number
  semanticCandidateCount: number
  fusedCandidateCount: number
  selectedCount: number
  embeddingAttempted: boolean
  embeddingUsed: boolean
  embeddingFallbackReason?: AiRetrievalFallbackReason
  topResults: AiRetrievalTopResult[]
}

export interface AiGenerationDiagnostics {
  provider: AiProvider
  model?: string
  providerRequestCount: number
  timeToFirstTokenMs?: number
  totalDurationMs?: number
  contextChars?: number
  sentMessageChars?: number
  droppedHistoryChars?: number
  toolSteps: number
  toolCalls: number
  toolResultChars: number
  retrievalQueries: number
  retrievalLexicalCandidates: number
  retrievalSemanticCandidates: number
  retrievalSelectedResults: number
  retrievalFallbacks: number
  outputChars: number
}

export interface AiGenerationRunRes {
  id: string
  requestId: string
  threadId: string
  targetMessageId: string | null
  state: AiGenerationState
  stateRevision: number
  checkpointSeq: number
  checkpointText: string
  checkpointEvents: AiNormalizedEvent[]
  checkpointUsage: AiGenerationUsage | null
  diagnostics: AiGenerationDiagnostics | null
  errorCode: ErrorCode | null
  reason: AiGenerationTerminalReason | null
  createdAt: number
  updatedAt: number
  terminalAt: number | null
}

export interface AiMessageEventRes {
  id: string
  sequence: number
  event: AiNormalizedEvent
  createdAt: number
}

export interface AiCitation {
  id: string
  chapterIndex: number
  chapterId: string
  chapterTitle: string
  startOffset: number
  endOffset: number
  excerpt: string
  sourceType?: 'book' | 'annotation'
  sourceCfi?: string
  /** Exact bounded source text, verified before resolving a live reader range. */
  quote?: string
  textBasis?: 'source' | 'reader'
  chapterHref?: string
  visibleTextVersion?: string
  revisionId?: string
}

export interface AiMessageRes {
  id: string
  threadId: string
  role: 'user' | 'assistant'
  revisionGroupId: string | null
  revision: number
  content: string
  context: AiContextReceipt | null
  retry: AiRetryRecipe | null
  citations: AiCitation[]
  events: AiMessageEventRes[]
  createdAt: number
  aborted: boolean
}

export interface AiMessageRevisionRes {
  id: string
  revisionGroupId: string
  revision: number
  content: string
  citations: AiCitation[]
  events: AiMessageEventRes[]
  createdAt: number
  aborted: boolean
  selected: boolean
}

export interface AiThreadRes {
  id: string
  bookId: string
  title: string
  createdAt: number
  updatedAt: number
  messageCount: number
  settings: AiThreadSettings
}

export interface AiThreadDetailRes extends AiThreadRes {
  messages: AiMessageRes[]
  generation: AiGenerationRunRes | null
}

export interface AiThreadCreateReq {
  bookId: string
  title?: string
  settings?: AiThreadSettings
}

export interface AiThreadUpdateReq {
  title?: string
  settings?: AiThreadSettings
}

export interface AiThreadSettings {
  readingScope: AiReadingScope
  enabledTools: AiToolName[]
  /** Optional when the built-in assistant mode is selected. */
  assistantModeId?: string
  /** Model chosen for this conversation; omitted to follow the account default. */
  modelId?: string
  /** Current model destination for the next turn. Each turn may update it. */
  destinationId?: string
}

export interface AiConversationSettings {
  readingScope: AiReadingScope
  enabledTools: AiToolName[]
  assistantModeId: string
}

export interface AiThreadListReq {
  bookId: string
  limit?: number
}

export interface AiSearchReq {
  bookId: string
  query?: string
  requiredTerms?: string[]
  anyTerms?: string[]
  limit?: number
  minChapterIndex?: number
  maxChapterIndex?: number
}

export interface AiSearchResultRes extends AiCitation {
  score: number
}

export interface AiSearchRes {
  status: 'ready' | 'empty'
  results: AiSearchResultRes[]
  truncated?: boolean
  diagnostics?: AiRetrievalDiagnostics
}

export interface AiStatusRes {
  enabled: boolean
  /** Last model the caller used in a chat; null seeds the resolver's fallback chain. */
  lastUsedModelId: string | null
  /** Enabled, accessible models; a switched-off model only appears in `/ai/config`. */
  models: AiModelEntryRes[]
  /** Executable quick commands: the caller's enabled list, in their own order. */
  prompts: AiPromptTemplate[]
  modes: AiAssistantMode[]
  lastUsedConversationSettings: AiConversationSettings
}

/** Per-surface last-used models; both null until the surface runs for the first time. */
export interface AiLastUsedModels {
  chat: string | null
  translate: string | null
}

export interface AiConfigRes {
  connections: AiConnectionRes[]
  /** Models the caller can select or manage; disabled models appear only for their owner. */
  models: AiModelEntryRes[]
  lastUsedModels: AiLastUsedModels
  /** Every quick command the caller can see, including shared ones they keep switched off. */
  prompts: AiPromptTemplate[]
  /** True when at least one built-in quick command is missing and restore would add it. */
  promptsRestoreAvailable: boolean
  modes: AiAssistantMode[]
  lastUsedConversationSettings: AiConversationSettings
}

export interface AiConfigUpdateReq {
  /** Replaces the bounded user-authored assistant mode list; null clears custom modes. */
  modes?: AiAssistantModeInput[] | null
  /** Updates the built-in assistant mode; null restores its default name and prompt. */
  defaultAssistantMode?: AiAssistantModeInput | null
  /** Updates the user-level snapshot copied into newly created AI threads. */
  lastUsedConversationSettings?: AiConversationSettings
}

export type AiContextTruncationReason = 'history' | 'tool_results'

export interface AiContextPlan {
  maxChars: number
  modeChars: number
  coreSystemChars: number
  systemChars: number
  currentRequestChars: number
  directContextChars: number
  historyBudgetChars: number
  historyChars: number
  historyMessageCount: number
  droppedHistoryChars: number
  droppedHistoryMessageCount: number
  toolResultChars: number
  toolResultTrimmedChars: number
  providerInputChars: number
  historyTurnCount: number
  droppedHistoryTurnCount: number
  truncationReasons: AiContextTruncationReason[]
  sentMessageChars: number
  historyTruncated: boolean
  readingBoundary?: { minChapterIndex: number; maxChapterIndex: number; readingScope: AiReadingScope }
  visibleTextVersion?: string
}

export interface AiContextReceipt {
  /** Character count of the current user question. */
  questionChars?: number
  selectionChars: number
  beforeChars: number
  /** Character count of the direct Reader-visible paragraph context. */
  paragraphChars?: number
  /** Character count of chapter text returned by a read tool. */
  chapterChars?: number
  /** Character count of explicitly attached chapter context. */
  directChapterChars?: number
  /** Metadata for explicitly attached chapter context; chapter text is never persisted. */
  directChapterReferences?: Array<{ chapterIndex: number; chapterTitle?: string }>
  /** Character count of book-search results returned by a retrieval tool. */
  ragChars?: number
  /** Character count of note-search results returned by a retrieval tool. */
  notesChars?: number
  /** Direct context plus bounded tool results; excludes the question itself. */
  contextChars: number
  chapterTitle: string | null
  sourceCfi: string
  /** Effective chapter-level reading boundary used for this request. */
  readingScope?: AiReadingScope
  /** Effective fixed read-only tools exposed to the provider. */
  enabledTools?: AiToolName[]
  /** Provider model used for this request; never contains credentials or endpoints. */
  model?: string
  /** Provider destination used for this request. A later turn may choose another destination. */
  destinationId?: string
  /** User-visible mode identifier or bounded mode label, not the hidden system prompt. */
  assistantMode?: string
  /** Bounded diagnostics describing how the provider context was assembled. */
  contextPlan?: AiContextPlan
}

export interface SettingsUpdateReq {
  settings: SettingsRes
}

export type FontScope = 'user' | 'instance'

export interface FontPreference {
  enabled?: boolean
  displayName?: string
}

export type FontPreferences = Record<string, FontPreference>

export interface FontListItem {
  id: string
  /** Family name parsed from the sfnt name table, falling back to the file name */
  family: string
  /** Windows LANGID (hex key) → localized display name, extracted at upload
   *  time; null for rows uploaded before localized extraction existed */
  localNames?: Record<string, string> | null
  fileName: string
  format: 'ttf' | 'otf' | 'woff' | 'woff2'
  size: number
  scope: FontScope
  /** True when the requesting user uploaded this font */
  mine: boolean
  createdAt: number
}

export interface ShelfListItem {
  id: string
  userId: string
  name: string
  sortOrder: number
  createdAt: number
  /** Membership-change timestamp, maintained by DB triggers (see N-06). */
  updatedAt: number
  /** Pin-to-top flag; pinned items lead every sort mode. */
  pinned: boolean
  /** Persistent hide: hides every work filed under this shelf. */
  hidden: boolean
  bookCount: number
}

export interface ShelfCreateReq {
  name: string
}

export interface ShelfUpdateReq {
  name?: string
  pinned?: boolean
  hidden?: boolean
}

/** Full ordered shelf id list; the server rewrites each shelf's sortOrder to its index. */
export interface ShelfReorderReq {
  shelfIds: string[]
}

export interface BookMembershipReq {
  /** Single-shelf membership: string = move into shelf, null = remove from shelf, absent = unchanged */
  shelfId?: string | null
  /** Category value: null clears it, absent leaves it unchanged. */
  categoryPath?: string[] | null
  /** Replaces the book's whole tag set. */
  tags?: string[]
}

export interface BookListItem {
  id: string
  revisionId?: string
  title: string
  /** Derived first-author mirror of `authors`; sort/filter/search use this. */
  author: string
  /** Full author list, max 10. */
  authors: string[]
  format: BookFormat
  coverKey: string | null
  size: number
  readStatus: ReadStatus
  progress: number | null
  pinnedAt?: number | null
  lastReadAt?: number | null
  createdAt: number
  updatedAt: number
  deletedAt?: number | null
  /** Single-shelf membership; null = unshelved. Drives drag-to-shelf no-op checks. */
  shelfId: string | null
  /** Category value as its name path (one or two names); null = uncategorized. */
  categoryPath?: string[] | null
  /** Display label for `categoryPath` (`root / leaf`); never an identity. */
  categoryName?: string | null
  /** Private-library entry kind; A is personal, B is shared, C is local. */
  kind?: LibraryVersionKind
  /** Resolved storage name; metadata display uses categoryName instead. */
  shelfName?: string | null
  /** Tag names attached to the book; list view info line only */
  tags?: string[]
  /** Pinned placeholder-cover palette picked by the user; absent = automatic stable-key palette */
  coverPaletteId?: CoverPaletteId | null
  /** Stable key for the automatic placeholder-cover palette. */
  coverPaletteKey?: string | null
  /**
   * 7.7: the shared library this card was collected from. Null for A (own
   * upload) and C (forked). Its presence means the content stays
   * library-owned, so the reader must not offer content-mutating actions.
   */
  source?: BookSourceInfo | null
  /**
   * 7.7: the source library or its pinned version is gone or unpublished, so
   * this card can no longer be read. Does not cover lost library membership —
   * the read path decides that.
   */
  sourceUnavailable?: boolean
  /**
   * 0.4.0: false only for a version read straight from a library without
   * collecting it. Such a book has no private card, so the UI hides shelf/tag
   * and content-editing affordances and offers "add to my library" instead.
   */
  collected?: boolean
  /**
   * Stage 5, detail responses only: true when the version was published from
   * a book the caller still holds privately while the shared library hasn't
   * moved past the publish base. The UI renders it exactly like an already collected
   * version instead of offering a duplicate collect.
   */
  ownsSource?: boolean
  /**
   * The content grew since this account last opened the reader. Appending or
   * re-chaptering moves every holder's pin at once, so the pin cannot say who
   * has caught up — this compares the newest revision against the one the
   * reader last saw. Detail responses only; the list never carries it.
   */
  hasUnreadUpdate?: boolean
  /** Work-level hide; private vault rows surface only with showHidden. */
  hidden?: boolean
  /**
   * Effective hide: direct hide or hidden through a hidden shelf/tag.
   * Badge on this, never on `hidden` alone — otherwise works hidden through
   * taxonomy would surface in reveal mode with no mark.
   */
  effectiveHidden: boolean
  /**
   * Which layer hides the book; null when visible. Same priority as the
   * catalog: direct over shelf/category over tag.
   */
  hiddenReason: HiddenReason | null
  /** Human-readable cause for `hiddenReason`; absent for direct hides. */
  hiddenVia?: HiddenVia
}

export interface BookContributor {
  name: string
  role?: string
  sortAs?: string
}

export interface BookSubject {
  name: string
  term?: string
  authority?: string
}

export interface BookMetadata {
  publisher?: string
  published?: string
  modified?: string
  isbn?: string
  identifier?: string
  language?: string
  languages?: string[]
  subtitle?: string
  sortAs?: string
  authorSortAs?: string
  rights?: string
  source?: string
  subjects?: string[]
  subjectDetails?: BookSubject[]
  contributors?: BookContributor[]
  description?: string
  series?: string
  seriesIndex?: number
}

export interface BookMeta {
  chapters?: Chapter[]
  bookmeta?: BookMetadata
  /** Original uploaded file name (provenance; stored once at upload, survives title edits) */
  fileName?: string
  /** Total word count of the book (sum of chapter word counts) */
  wordCount?: number
  /** TOC rule pinned to this book (id); dangling id falls back to auto-scoring
   * then the built-in default patterns. `tocRuleAuto` records that the pin was
   * chosen by auto-scoring, not by the user. */
  tocRuleId?: string
  tocRuleAuto?: boolean
  /** Book-specific TOC patterns when not using a global preset */
  customTocPatterns?: TocRulePattern[]
  /** Palette pinned by the user for the placeholder cover (decorative; ignored
   * while a real cover image exists). Unset = deterministic hash of book.id. */
  coverPaletteId?: CoverPaletteId
  /** Detected chapter boundaries suppressed for this book only */
  tocExcludedChapterIds?: string[]
  /** Internal source-order preservation for a suppressed synthetic preface */
  tocExcludedLeadingText?: string
}

/** Line styles a highlight rule may draw under a match. */
export type HighlightLineStyle = 'solid' | 'wavy' | 'dashed'

/** Automatic line effect (phase-3 follow-up). `color` absent = text color. */
export interface HighlightRuleLine {
  style: HighlightLineStyle
  color?: string
}

/**
 * One automatic text-highlight effect set (phase 3): any subset of text color,
 * background color, and line. Absent fields leave that effect untouched.
 */
export interface HighlightRuleStyle {
  textColor?: string
  backgroundColor?: string
  /** Legacy phase-3 boolean: true = solid line in the text color, false = an
   *  explicit "no line" (still wins the line effect against later rules). */
  underline?: boolean
  /** Line effect; wins over the legacy `underline` when both are present. */
  line?: HighlightRuleLine
}

/** Style pinned to one capture group of a regex rule (group 1..n). */
export interface HighlightRuleGroup {
  index: number
  style: HighlightRuleStyle
}

/** One ordered text-highlight rule of a reading theme (phase 3). */
export interface HighlightRuleDef {
  /** Stable across reorder/rename so per-book disables stay bound. */
  id: string
  name: string
  /** Literal text, or regex source when `isRegex` */
  pattern: string
  isRegex: boolean
  enabled: boolean
  /** Optional editor sample, omitted from portable packages. */
  sampleText?: string
  /** Whole-match style; unset = no effect on the whole match */
  style?: HighlightRuleStyle
  /** Per-capture-group styles; non-participating groups produce no span */
  groups?: HighlightRuleGroup[]
}

export interface ReadingThemeCards {
  paletteId: string
  cssId: string | null
  highlightIds: string[]
}

export type ReadingThemeSelection =
  | { mode: 'theme'; themeId: string }
  | { mode: 'custom'; themeId?: string; cards: ReadingThemeCards }

/**
 * Per-tone selections for one book. Picking a theme while reading is a
 * day-scheme (or night-scheme) choice, not a global mode switch: a book may pin
 * different schemes for the light and dark slot, and an unpinned side keeps
 * following the global chain (system mode then still tracks the device).
 */
export interface ReadingThemeSelectionSlots {
  mode: 'slots'
  light?: ReadingThemeSelection | null
  dark?: ReadingThemeSelection | null
}

/** Stored book appearance: legacy single selection, or the per-tone pair. */
export type ReadingThemeSelectionState = ReadingThemeSelection | ReadingThemeSelectionSlots

/** One day/night slot's per-book theme state; null = inherit the chain. */
export interface ReaderBookSlotTheme {
  themeId: string | null
  paletteId: string | null
  legacyCards?: { cssId?: string | null; highlightIds: string[] }
}

/** Slot fields override their legacy shared defaults independently. */
export interface ReaderBookThemeSettings {
  lightCss?: ReaderBookThemeSettings['css']
  darkCss?: ReaderBookThemeSettings['css']
  lightHighlights?: ReaderBookThemeSettings['highlights']
  darkHighlights?: ReaderBookThemeSettings['highlights']
  selections?: {
    light?: ReaderBookSlotTheme
    dark?: ReaderBookSlotTheme
  }
  css?: { mode: 'follow' | 'off' | 'card'; cssId?: string | null }
  highlights?: { adds: string[]; removes: string[] }
}

/** Per-book group values; presence of the group is its enablement. */
export interface ReaderBookFontSettings {
  fontFamily?: string
  cjkFontFamily?: string
  fontSize?: number
  fontWeight?: number
  overrideBookFont?: boolean
}

export interface ReaderBookLayoutSettings {
  lineHeight?: number
  paragraphSpacing?: number
  letterSpacing?: number
  indent?: number
  textAlignJustify?: boolean
  chapterTitleAlign?: 'start' | 'center' | 'end'
  chapterTitleSize?: number
  chapterTitleTopSpacing?: number
  chapterTitleBottomSpacing?: number
  pageWidth?: number
  horizontalPadding?: number
  verticalPadding?: number
  scrollPageWidth?: number
  scrollHorizontalPadding?: number
  scrollVerticalPadding?: number
  pagePageWidth?: number
  pageHorizontalPadding?: number
  pageVerticalPadding?: number
  overrideBookLayout?: boolean
}

export type MarginalField = 'none' | 'bookTitle' | 'chapter' | 'chapterProgress' | 'bookProgress' | 'chapterWordCount' | 'chapterRemainingTime' | 'time'

export interface ReaderBookDisplaySettings {
  readingMode?: 'scroll' | 'page'
  pageColumns?: number
  columnGap?: number
  continuousScroll?: 'off' | 'snap' | 'seamless'
  pageAnimation?: boolean
  pageCurlEnabled?: boolean
  chineseConversion?: 'off' | 'simplified' | 'traditional'
  cleanReading?: boolean
  showHeader?: boolean
  headerLeft?: MarginalField
  headerCenter?: MarginalField
  headerRight?: MarginalField
  showFooter?: boolean
  footerLeft?: MarginalField
  footerCenter?: MarginalField
  footerRight?: MarginalField
  marginalFontSize?: number
  showFriendIdeas?: boolean
  ideaDisplayMode?: 'sidebar' | 'modal'
}

/** User-scoped reading preferences for one BookVersion. */
export interface ReaderBookSettings {
  /** Per-book groups (2026-11 model): presence of a group = enabled for this book. */
  font?: ReaderBookFontSettings
  layout?: ReaderBookLayoutSettings
  display?: ReaderBookDisplaySettings
  theme?: ReaderBookThemeSettings
  /** null clears the binding. */
  boundPresetId?: string | null
  /** Legacy fields; migrated into the groups by migrateLegacyReaderBookSettings. */
  themeSelection?: ReadingThemeSelectionState | null
  /** null clears the legacy diff. */
  viewSettings?: ViewSettings | null
  /** Per-book reading-theme override; null means "follow the preset/global chain". */
  readingThemeId?: string | null
}

export interface BookDetailRes extends BookListItem {
  /** Content revision resolved for this read; used for file validation and acknowledgment. */
  revisionId?: string
  filePath: string
  meta: BookMeta
  /**
   * Card-local summary the user wrote for a collected card. Null/absent = the
   * summary is inherited from the revision's `meta.bookmeta.description`.
   * `meta.bookmeta.description` already carries the effective value, so this is
   * only what the editor needs to tell "custom" from "inherited".
   */
  descriptionOverride?: string | null
  /** True when `descriptionOverride` is in effect (non-empty). */
  descriptionOverridden?: boolean
  readerSettings: ReaderBookSettings
  cfi?: string | null
  chapter?: string | null
  readFraction?: number
  /**
   * Stage 5: shared versions published from this private book, for the merged
   * publish dialog. Empty for anything that was never a publish source.
   * Detail-only; lists never carry it.
   */
  publishedTo?: PublishedLinkInfo[]
}

/** One shared listing born from a private book: where it lives and whether it kept up. */
export interface PublishedLinkInfo {
  libraryId: string
  libraryName: string | null
  libraryBookId: string
  versionLinkId: string
  versionName: string
  /** Library bytes equal the source's current bytes. */
  inSync: boolean
  /**
   * The library's own content moved on after the publish snapshot. A push would
   * overwrite it, so the server refuses one and the dialog offers no button.
   */
  cityMoved: boolean
  /**
   * This private book changed after the publish snapshot. With `cityMoved` it
   * means both sides edited and no push can reconcile them, which is a different
   * state to be in than a library that simply moved ahead of an untouched copy.
   */
  sourceMoved: boolean
}

export interface Chapter {
  id: string
  title: string
  level: number
  startOffset: number
  endOffset: number
  contentStartOffset?: number
  contentRanges?: Array<{ startOffset: number; endOffset: number }>
  wordCount?: number
  /**
   * Unix ms of the revision this chapter first appeared in. Absent means "same
   * as the revision it lives in", which is the truth for every chapter of a
   * fresh upload, so the field is only stored once a rewrite would otherwise
   * change the answer.
   */
  addedAt?: number
}

export interface ChapterListRes {
  data: Chapter[]
}

export interface UploadBookRes {
  id: string
  title: string
  format: BookFormat
  size: number
}

/** POST /books response: `duplicated` is true when the upload hit content-hash dedup
 * and the existing book row was returned instead of creating a new one. */
export interface BookUploadRes {
  data: BookListItem
  duplicated: boolean
  /** Verified TXT/export correspondence; no upload was persisted. */
  corresponding?: { id: string; title: string }
}

export interface ReadingProgressUpdateReq {
  /** Last server position observed by this writer. Null means no prior position. */
  expectedUpdatedAt?: number | null
  requestId?: string
  /** Account that created a pending position, to reject writes after an account switch. */
  expectedUserId?: string
  /** Revision that produced this visible reader position. */
  revisionId?: string
  cfi?: string
  /** Visible text location used to map progress when book content changes. */
  contentCfi?: string
  chapter?: string
  /** Zero-based chapter position from the current book TOC, when known */
  chapterIndex?: number
  percent: number
  /** Book-wide position 0-1 reported by the reader engine */
  fraction?: number
  /** Start fraction of the current uninterrupted reading segment */
  segmentStartFraction?: number
}

export interface ReadingProgressRes {
  id: string
  bookId: string
  /** Revision that produced this saved position; separate from read acknowledgment. */
  progressRevisionId?: string | null
  /** Exact text location carried across content revisions. */
  positionAnchor?: {
    revisionId: string
    spineHref: string
    textOffset: number
    cfi?: string
  } | null
  /** Opening target for the active revision when the exact saved position is unavailable. */
  positionFallback?: { revisionId: string; spineHref: string; cfi: string }
  /** Revision represented by the current read-coverage projection. */
  coverageRevisionId?: string | null
  cfi: string | null
  /** Visible EPUB text location when the display position uses a layout coordinate. */
  contentCfi?: string | null
  chapter: string | null
  /** Zero-based chapter position from the current book TOC. */
  chapterIndex?: number | null
  percent: number
  fraction?: number | null
  /** Total union length of read intervals, 0-1. */
  readFraction: number
  /** False when the saved position belongs to older content and cannot be restored here. */
  locationAvailable?: boolean
  /** False when saved intervals have not been projected to the active content revision. */
  coverageAvailable?: boolean
  /** Whether this account has yet to open the active content update. */
  contentUpdateUnseen?: boolean
  updatedAt: number
}

export interface ReadingRecordCreateReq {
  replaceSessionIds?: string[]
  expectedUserId?: string
  requestId?: string
  deviceId?: string
  source?: 'auto' | 'manual' | 'retroactive'
  timezone?: string
  fragments?: import('./reading-ledger').ReadingTimeFragment[]
  coverage?: import('./reading-ledger').ReadingCoverageInterval[]
  revisionId?: string
  wordCount?: number
  continuous?: boolean
  finished?: boolean
  bookId: string
  /** Local calendar day of the session start, 'YYYY-MM-DD' */
  date: string
  durationSeconds: number
  /** Unix ms when the session block started; defaults to server receive time.
   * Explicit null = retroactive entry without a known start time (endedAt then required) */
  startedAt?: number | null
  /** Manual-mode sessions only: exact end time and bounds in every display unit */
  endedAt?: number
  startCfi?: string
  endCfi?: string
  /** Book-wide position 0-1 (percent is derived by ×100 at display time) */
  startFraction?: number
  endFraction?: number
  startChapterIndex?: number
  endChapterIndex?: number
}

/** One row of the per-book session list; auto-mode blocks have null bounds */
export interface ReadingSessionItem {
  id: string
  bookId: string
  /** Client-local calendar day of the session start, 'YYYY-MM-DD' */
  date: string
  startedAt: number
  durationSeconds: number
  endedAt: number | null
  startCfi: string | null
  endCfi: string | null
  startFraction: number | null
  endFraction: number | null
  startChapterIndex: number | null
  endChapterIndex: number | null
}

export interface ReadingRecordConflictDetails {
  conflictingSessionIds: string[]
  hasUnreplaceableConflicts: boolean
}

export interface ReadingSessionUpdateReq {
  continuous?: boolean
  timezone?: string
  durationSeconds?: number
  startedAt?: number | null
  endedAt?: number
  date?: string
  startFraction?: number | null
  endFraction?: number | null
  startChapterIndex?: number
  endChapterIndex?: number
  startCfi?: string
  endCfi?: string
}

export interface ReadingRecordMonthlyComparison {
  currentPeriodSeconds: number
  previousPeriodSeconds: number
  currentPeriodBooks: number
  previousPeriodBooks: number
  currentPeriodDays: number
  previousPeriodDays: number
}

export interface ReadingRecordSummaryRes {
  wordState?: ReadingWordState
  firstRecordedDate?: string
  scope?: {
    longestStreak: number
    totalSeconds: number
    undatedDurationSeconds: number
    referenceDurationSeconds: number
    totalBooks: number
    totalDays: number
    finishedBooks: number
    totalWordsRead: number
    wordsPartial?: boolean
    wordState?: ReadingWordState
  }
  totalSeconds: number
  undatedDurationSeconds: number
  referenceDurationSeconds: number
  totalBooks: number
  totalDays: number
  todaySeconds: number
  currentStreak: number
  longestStreak: number
  /** This calendar week (Mon–today) vs the previous full week, client-local days */
  weekSeconds: number
  prevWeekSeconds: number
  /** This calendar month (1st–today) vs the previous full month, client-local days */
  monthSeconds: number
  prevMonthSeconds: number
  /** Total words read from reading ledger projections (falls back to readFraction × wordCount when no archives exist) */
  totalWordsRead: number
  /** Same-period comparison: month-to-date vs previous month to the same day-of-month */
  monthlyComparison?: ReadingRecordMonthlyComparison
}

export interface ReadingRecordDailyItem {
  date: string
  durationSeconds: number
  totalWordsRead?: number | null
  finishedBookIds?: string[]
}

export interface ReadingRecordHourlyItem {
  /** Client-local hour of day, 0-23 */
  hour: number
  durationSeconds: number
  /** Distinct calendar days in the range that had reading during this hour */
  days?: number
}

export interface ReadingRecordBookItem {
  bookId: string
  lastReadDate?: string
  title: string
  author: string
  coverKey: string | null
  coverPaletteId?: CoverPaletteId | null
  coverPaletteKey?: string | null
  progress: number | null
  durationSeconds: number
  referenceDurationSeconds: number
  /** Distinct days with at least sixty seconds of reading for this book in the range. */
  days: number | null
  readStatus: ReadStatus | null
}

export interface ReadingRecordBookDetailRes {
  totalSeconds: number
  records: ReadingRecordDailyItem[]
}

export interface ReadingRecordTagItem {
  /** A tag value is identified by its name; there is no separate id. */
  name: string
  durationSeconds: number
  /** Distinct book count having this tag in the range */
  bookCount?: number
}

export interface ReadingRecordCategoryItem {
  /** Category value as its name path; null = uncategorized. */
  categoryPath: string[] | null
  name: string | null
  parentName: string | null
  durationSeconds: number
  bookCount: number
}

export type ReplacementCreateReq = {
  deviceRuleId?: string
  /**
   * Pattern rules with a bookId are book-scoped ("all matches in this book");
   * without it they are user-global. Point patches are inherently
   * single-book: bookId is required.
   */
  bookId?: string | null
  matchType?: ReplacementMatchType
  pattern?: string
  /** Null/empty = delete (hide) the matched content */
  replacement?: string | null
  isRegex?: boolean
  applyTo?: 'content' | 'title' | 'both'
  enabled?: boolean
  name?: string
  group?: string
  spineHref?: string
  textOffset?: number
  originalText?: string
  /** Only user-global pattern rules can be published to the instance. */
  availability?: ResourceAvailability
}

export type ReplacementUpdateReq = {
  name?: string | null
  group?: string | null
  pattern?: string
  replacement?: string | null
  isRegex?: boolean
  applyTo?: 'content' | 'title' | 'both'
  enabled?: boolean
  /** Type conversion: point → pattern only (the snapshot becomes the pattern).
   *  pattern → point is rejected — point patches need anchors from a selection. */
  matchType?: ReplacementMatchType
  /** Scope conversion: null = user-global; a value = bind to a book */
  bookId?: string | null
  /** Point-patch snapshot edit (anchor offset is kept where the user selected) */
  originalText?: string
  availability?: ResourceAvailability
}

export interface TextReplacementRes {
  clientVersion?: number
  id: string
  /** Null = user-global pattern rule; set = book-scoped (point patches always carry their book) */
  bookId: string | null
  scope: ReplacementScope
  matchType: ReplacementMatchType
  pattern: string | null
  replacement: string | null
  isRegex: boolean
  applyTo: 'content' | 'title' | 'both'
  /** Global default switch: applies to every book unless overridden per book */
  enabled: boolean
  /** Effective value for the queried book after applying its override; only set on `GET /replacements?bookId=` */
  effectiveEnabled?: boolean | null
  /** Whether a per-book override row exists; only set on `GET /replacements?bookId=` */
  hasOverride?: boolean
  name: string | null
  group: string | null
  spineHref: string | null
  textOffset: number | null
  originalText: string | null
  locationAvailable?: boolean
  /** Execution + display order (ascending); new and imported rules append. */
  sortOrder: number
  availability: ResourceAvailability
  /** Whether the caller owns the definition (edit/delete rights). */
  mine: boolean
  createdAt: number
  updatedAt: number
}

/** Per-book override for a pattern rule: boolean upserts the override, null deletes it (restore inheritance) */
export type ReplacementOverrideReq = {
  bookId: string
  enabled: boolean | null
}

export type TocRuleCreateReq = {
  deviceRuleId?: string
  name: string
  enabled?: boolean
  sortOrder?: number
  patterns: TocRulePattern[]
  availability?: ResourceAvailability
}

export type TocRuleUpdateReq = {
  name?: string
  enabled?: boolean
  sortOrder?: number
  patterns?: TocRulePattern[]
  availability?: ResourceAvailability
}

export type TocRuleReorderReq = {
  tocRuleIds: string[]
}

export type RuleBatchDeleteReq = {
  ruleIds: string[]
}

export type TocRuleImportReq = TocTransferFile

export interface TocRuleImportRes {
  data: TocRuleRes[]
}

export type ReplacementImportReq = ReplacementTransferFile

export interface ReplacementImportRes {
  data: TextReplacementRes[]
}

export interface TocRuleRes {
  id: string
  name: string
  enabled: boolean
  sortOrder: number
  patterns: TocRulePattern[]
  builtIn: boolean
  /** Whether the caller owns the definition (edit/delete rights). */
  mine: boolean
  availability: ResourceAvailability
  createdAt: number
  updatedAt: number
}

export interface TocRuleListRes {
  data: TocRuleRes[]
  /** True when at least one built-in preset is missing and restore would add it. */
  restoreAvailable: boolean
}

export interface TocPreviewReq {
  tocRuleId?: string | null
  customPatterns?: TocRulePattern[]
  excludedChapterIds?: string[]
  limit?: number
  offset?: number
}

export interface TocPreviewChapter {
  id: string
  title: string
  level: number
  wordCount: number
  excluded: boolean
  canExclude: boolean
}

export interface TocPreviewRes {
  ruleId: string | null
  ruleName?: string
  autoScored: boolean
  fallback: boolean
  totalChapters: number
  matchedTotalChapters: number
  currentTotalChapters: number
  levelCounts: Record<number, number>
  excludedChapterIds: string[]
  chapters: TocPreviewChapter[]
}

export interface ReTocReq {
  tocRuleId?: string | null
  customPatterns?: TocRulePattern[]
  excludedChapterIds?: string[]
}

/** JSON form of TXT append requests; file uploads use the same field name in multipart form data. */
export interface AppendContentReq {
  text?: string
  startOffset?: number
}

export interface EditorTxtSaveReq {
  baseRevisionId: string
  chapters: Array<{ id: string; title: string; content: string; level: number; structureOnlyTitle?: boolean }>
  tocRuleSelection?: { ruleId: string | null; patterns: TocRulePattern[] | null; label: string | null; auto: boolean }
}

export interface EditorTxtSparseSaveReq extends Omit<EditorTxtSaveReq, 'chapters'> {
  chapters: Array<Omit<EditorTxtSaveReq['chapters'][number], 'content'> & { content?: string }>
  rechapterSteps?: EditorTxtRechapterStep[]
}

export interface EditorTxtRechapterStep {
  id: string
  chapters: EditorTxtSparseSaveReq['chapters']
  patterns: TocRulePattern[] | null
  singleTitle: string
  excludedIds: string[]
}

export interface EditorTxtRechapterPreviewReq extends EditorTxtSparseSaveReq {
  previewId: string
  selection: NonNullable<EditorTxtSaveReq['tocRuleSelection']>
  singleTitle: string
}

export interface EditorTxtRechapterPreviewRes extends EditorTxtOutlineRes {
  patterns: TocRulePattern[] | null
  selection: NonNullable<EditorTxtSaveReq['tocRuleSelection']>
  fallback: boolean
}

export interface EditorTxtOutlineRes {
  revisionId: string
  units: Array<{ id: string; title: string; level: number; contentLength: number; wordCount: number }>
}

export interface EditorTxtBodiesReq {
  revisionId: string
  unitIds: string[]
  rechapterSteps?: EditorTxtRechapterStep[]
}

export interface EditorTxtBodiesRes {
  revisionId: string
  units: Array<{ id: string; content: string }>
}

export interface EditorEpubSaveReq {
  baseRevisionId: string
  documents: Array<{ href: string; content: string }>
  tocEntries: Array<{ href: string; title: string; level: number }>
  spineOrder: string[]
}

export interface EditorAccessRes {
  revisionId: string
}

export interface EditorEpubLoadRes {
  revisionId: string
  documents: Array<{ href: string; content: string }>
  tocEntries: Array<{ href: string; title: string; level: number }>
  spineOrder: string[]
}

export interface EditorEpubOutlineRes extends Omit<EditorEpubLoadRes, 'documents'> {
  documents: Array<{ href: string }>
}

export interface EditorEpubDocumentRes {
  revisionId: string
  href: string
  content: string
}

export interface EditorTxtSaveRes {
  revisionId: string
  changed: boolean
  chapterIds?: string[]
  unlocated: { progress: number; coverage: number; highlights: number; bookmarks: number; notes: number; pointReplacements: number }
}

export interface EditorTxtDecodeRes {
  text: string
}

export interface AppendContentCandidate {
  title: string
  level: number
  wordCount: number
  startOffset: number
}

export interface AppendContentPreviewRes {
  originalChapterCount: number
  originalWordCount: number
  newChapterCount: number
  newWordCount: number
  addedChapterCount: number
  addedWordCount: number
  candidateTextLength: number
  candidateChapters: AppendContentCandidate[]
  predictedStartIndex: number
  addedChapters: Array<{
    title: string
    level: number
    wordCount: number
  }>
  appendedToLastChapter: boolean
  lastChapterTitle?: string
}

export type AnnotationCreateReq = {
  expectedUserId?: string
  /** Retry identity for an ordinary idea creation. */
  requestId?: string
  draftId?: string
  imageIds?: string[]
  replaceAnnotationIds?: string[]
  visibility?: 'private' | 'shared'
  revisionId?: string | null
  cfiRange: string
  cfiAnchor?: string
  type: AnnotationType
  color?: string
  style?: AnnotationStyle
  text?: string
  contextText?: string
  note?: string
  chapter?: string
  chapterHref?: string
}

export type AnnotationUpdateReq = {
  draftId?: string
  imageIds?: string[]
  visibility?: 'private' | 'shared'
  color?: string
  style?: AnnotationStyle
  note?: string
  text?: string
}

export interface AnnotationQueryScope {
  type?: AnnotationRes['type']
  chapterHrefs: string[]
  chapterTitles: string[]
  limit: number
}

export interface AnnotationRes {
  /** Web local-repository concurrency version; absent on server responses. */
  clientVersion?: number
  images?: ContentFile[]
  locationAvailable?: boolean
  visibility?: 'private' | 'shared'
  revisionId?: string | null
  editedAt?: number | null
  id: string
  bookId: string
  /** Null = position unknown (imported notes without a source-derivable CFI);
   * such rows never offer content jumps. */
  cfiRange: string | null
  cfiAnchor: string | null
  /** Source-native offset inside the chapter for imported rows. Opaque and
   * ordering-only: it never enables a content jump and is not a CFI. */
  importLocator?: string | null
  /** Source-native chapter ordinal for imported rows (WeRead chapterUid /
   * legado chapterIndex). Ordering-only fallback when the book's own TOC is
   * unavailable (import archives, retained archives of deleted books). */
  importChapterIndex?: number | null
  type: AnnotationType
  color: string
  style: AnnotationStyle
  text: string
  contextText?: string | null
  note: string | null
  chapter: string | null
  chapterHref?: string | null
  createdAt: number
  updatedAt: number
  deletedAt?: number | null
  likeCount?: number
  commentCount?: number
  liked?: boolean
}


export interface AiChatJobRes {
  id: string
  kind: 'book' | 'local'
  scopeKey: string
  clientRequestId: string
  threadId: string | null
  runId: string | null
  state: 'running' | 'completed' | 'failed' | 'cancelled' | 'interrupted'
  content: string
  citations: AiCitation[]
  receipt: AiContextReceipt | null
  tool: { name: string; phase: 'start' | 'result'; chapterIndex?: number } | null
  error: { code: string; message: string } | null
  createdAt: number
  updatedAt: number
}

export type AiChatJobCreateReq =
  | { kind: 'book'; clientRequestId: string; request: AiChatReq }
  | { kind: 'local'; clientRequestId: string; scopeKey: string; threadId: string; request: AiLocalChatReq }

export type ThemeAssetScope = 'user' | 'instance'

export interface ThemeAssetRes {
  assetId: string
  fileName: string
  mime: 'image/png' | 'image/jpeg' | 'image/webp'
  size: number
  width: number
  height: number
  contentHash: string
  scope: ThemeAssetScope
  createdAt: number
}

export type InstanceThemeItemKind = 'theme' | 'palette' | 'css' | 'highlight'

export interface InstanceThemePublishReq {
  items: { kind: InstanceThemeItemKind; itemId: string; payload: Record<string, unknown> }[]
  assetIds?: string[]
}

export interface InstanceThemePublishWithLibraryReq extends InstanceThemePublishReq {
  personalLibrary: { expectedCustomThemes: string | null; customThemes: string }
}

export interface InstanceThemeLibraryRes {
  palettes: Record<string, unknown>[]
  css: Record<string, unknown>[]
  highlights: Record<string, unknown>[]
  themes: Record<string, unknown>[]
}

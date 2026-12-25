import { z } from 'zod'

import { categoryPathSchema, tagNameListSchema } from './classification'

import { isOrderedReadingRange, readingRangeShape } from './reading-range'

import { ACCESS_TOKEN_DURATIONS, ACCESS_TOKEN_NAME_MAX_LENGTH, ACCESS_TOKEN_PERMISSIONS } from './access-tokens'
import { BOOK_SORT_PREF_FIELDS, CATALOG_BOOK_SORT_PREF_FIELDS, GRID_CARD_FIELDS, LIBRARY_SORT_MODES, READING_GOAL_BOUNDS, RECENTLY_READ_STYLES, SELECTION_TOOLBAR_ACTION_KEYS, SIDEBAR_MODULES } from './contract'
import {
  ANNOTATION_MAX_TEXT_LENGTH,
  BOOKMARK_CONTEXT_MAX_LENGTH,
  AI_LOCAL_TURN_MAX_MESSAGES,
  AI_TOOL_MAX_CALLS,
  AI_MAX_CHAT_PROMPT_CHARS,
  AI_MAX_CHAPTER_REFERENCES,
  AI_MAX_CONTEXT_CHARS,
  AI_MAX_HISTORY_MESSAGE_CHARS,
  AI_READING_SCOPES,
  AI_TOOL_NAMES,
  AUTH_PASSWORD_MAX_LENGTH,
  AUTH_PASSWORD_MIN_LENGTH,
  AUTH_REGISTER_USERNAME_MAX_LENGTH,
  AUTH_USERNAME_MAX_LENGTH,
  CONTENT_EDITOR_MAX_ITEMS,
  CONTENT_EDITOR_MAX_TEXT_CHARS,
  COVER_PALETTE_IDS,
  INSTANCE_INVITE_CODE_MAX_LENGTH,
  INSTANCE_INVITE_CODE_MIN_LENGTH,
  INSTANCE_INVITE_CODE_PATTERN,
  INSTANCE_INVITE_LABEL_MAX_LENGTH,
  normalizeInstanceInviteCode,
  PAGINATION,
  REGISTRATION_MODES,
  RELEASE_VERSION_PATTERN,
  sanitizeUsername,
} from './constants'
import { compileReplacementRegex } from './text-replacement-engine'
import { isValidTocRegex } from './rule-transfer'
import { authorListSchema } from './library'
import { contentFileAssociationSchema } from './content-file'
import { readingCoverageSchema, readingDateSchema, readingTimeFragmentSchema, readingTimezoneSchema } from './reading-ledger'

export const bookFormatSchema = z.enum(['epub', 'txt'])

// Fields configurable per position on the header/footer info bar (F4).
export const marginalFieldSchema = z.enum(['none', 'bookTitle', 'chapter', 'chapterProgress', 'bookProgress', 'chapterWordCount', 'chapterRemainingTime', 'time'])

// Click-to-turn zones (F3 rework): 'none' = no mode selected = disabled.
export const clickAreaModeSchema = z.enum(['standard', 'fullscreen', 'swap', 'none'])

export const loginSchema = z.object({
  username: z.string().transform(sanitizeUsername).pipe(z.string().min(1).max(AUTH_USERNAME_MAX_LENGTH)),
  password: z.string().min(1).max(AUTH_PASSWORD_MAX_LENGTH),
})

export const paginationSchema = z.object({
  page: z.coerce.number().int().min(1).default(PAGINATION.DEFAULT_PAGE),
  pageSize: z.coerce.number().int().min(1).max(PAGINATION.MAX_PAGE_SIZE).default(PAGINATION.DEFAULT_PAGE_SIZE),
})

export const legadoSearchSchema = z.object({
  keyword: z.string().trim().max(200).default(''),
  page: z.coerce.number().int().min(1).max(1_000).default(PAGINATION.DEFAULT_PAGE),
  /**
   * `joined` (default) searches the private library plus every shared library
   * the reader joined; `private` narrows to their own books. A public library
   * they never joined stays out of the source entirely.
   */
  scope: z.enum(['joined', 'private']).default('joined'),
})

export const legadoExploreSchema = z.object({
  page: z.coerce.number().int().min(1).max(1_000).default(PAGINATION.DEFAULT_PAGE),
  sort: z.enum(['updated', 'added', 'title', 'author', 'size', 'lastReadAt', 'progress']).default('updated'),
  order: z.enum(['asc', 'desc']).optional(),
  scope: z.enum(['joined', 'private']).default('joined'),
})

export const readingProgressUpdateSchema = z.object({
  expectedUpdatedAt: z.number().int().nonnegative().nullable().optional(),
  requestId: z.string().min(1).max(100).optional(),
  expectedUserId: z.string().min(1).max(100).optional(),
  revisionId: z.string().min(1).optional(),
  cfi: z.string().optional(),
  contentCfi: z.string().max(10000).optional(),
  chapter: z.string().optional(),
  chapterIndex: z.number().int().min(-1).max(1_000_000).optional(),
  percent: z.number().min(0).max(100),
  fraction: z.number().min(0).max(1).optional(),
  segmentStartFraction: z.number().min(0).max(1).optional(),
})

export const readingRecordFieldsSchema = z.object({
  replaceSessionIds: z.array(z.string().min(1).max(100)).max(1000).optional(),
  expectedUserId: z.string().min(1).max(100).optional(),
  requestId: z.string().min(1).max(100).optional(),
  deviceId: z.string().min(1).max(100).optional(),
  source: z.enum(['auto', 'manual', 'retroactive']).optional(),
  timezone: readingTimezoneSchema.optional(),
  fragments: z.array(readingTimeFragmentSchema).max(10000).optional(),
  coverage: z.array(readingCoverageSchema).max(10000).optional(),
  revisionId: z.string().min(1).max(100).optional(),
  wordCount: z.number().int().nonnegative().optional(),
  continuous: z.boolean().optional(),
  finished: z.boolean().optional(),
  bookId: z.string().min(1),
  date: readingDateSchema,
  durationSeconds: z.number().int().min(1).max(24 * 3600),
  // Explicit null = retroactive manual entry without a known start time
  // (hour-of-day stats skip it); omitted = server receive time
  startedAt: z.number().int().positive().nullish(),
  // Manual-mode sessions (manual reading timer) only: exact end time and the
  // progress interval boundaries in every display unit — cfi anchor, fraction
  // (0-1; percent is derived) and chapter index; auto-mode blocks leave them
  // unset
  endedAt: z.number().int().positive().optional(),
  startCfi: z.string().min(1).optional(),
  endCfi: z.string().min(1).optional(),
  startFraction: z.number().min(0).max(1).optional(),
  endFraction: z.number().min(0).max(1).optional(),
  startChapterIndex: z.number().int().min(0).optional(),
  endChapterIndex: z.number().int().min(0).optional(),
})

export const readingRecordCreateSchema = readingRecordFieldsSchema.refine((v) => v.source !== 'auto' || (v.startFraction !== undefined && v.endFraction !== undefined), {
  message: 'Automatic captures require both progress bounds', path: ['endFraction'],
}).refine((v) => v.source !== 'retroactive' || ((v.startFraction === undefined) === (v.endFraction === undefined)), {
  message: 'Retroactive progress requires both bounds or neither', path: ['endFraction'],
}).refine((v) => v.source !== 'retroactive' || v.startFraction === undefined || v.endFraction === undefined || v.endFraction >= v.startFraction, {
  message: 'Retroactive end progress must not precede start progress', path: ['endFraction'],
}).refine((v) => !v.continuous || typeof v.startedAt === 'number', {
  message: 'Continuous reading requires a start time', path: ['startedAt'],
}).refine((v) => (!(v.fragments?.length) && !v.continuous) || v.timezone !== undefined, {
  message: 'Timed reading requires a timezone', path: ['timezone'],
}).refine((v) => v.startedAt !== null || v.endedAt !== undefined || v.source === 'retroactive', {
  // A retroactive entry without any time must still be an ended (editable,
  // listed) manual session, not an immutable auto-mode block
  message: 'endedAt is required when startedAt is null',
  path: ['endedAt'],
})

export const readingSessionUpdateFieldsSchema = z.object({
  continuous: z.boolean().optional(),
  timezone: readingTimezoneSchema.optional(),
  durationSeconds: z.number().int().min(1).max(24 * 3600).optional(),
  startedAt: z.number().int().positive().nullable().optional(),
  endedAt: z.number().int().positive().optional(),
  // Client-local calendar day of the (possibly new) session start; required
  // when startedAt changes so the daily aggregate is re-attributed correctly
  date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/).optional(),
  startFraction: z.number().min(0).max(1).nullable().optional(),
  endFraction: z.number().min(0).max(1).nullable().optional(),
  startChapterIndex: z.number().int().min(0).optional(),
  endChapterIndex: z.number().int().min(0).optional(),
  startCfi: z.string().min(1).optional(),
  endCfi: z.string().min(1).optional(),
})
export const isOrderedReadingSessionUpdate = (v: Pick<z.infer<typeof readingSessionUpdateFieldsSchema>, 'startedAt' | 'endedAt'>) => v.startedAt == null || v.endedAt === undefined || v.endedAt >= v.startedAt
export const readingSessionUpdateSchema = readingSessionUpdateFieldsSchema.refine(isOrderedReadingSessionUpdate, {
  message: 'endedAt must be after startedAt',
  path: ['endedAt'],
})

export const readingRecordRangeSchema = z.object(readingRangeShape).refine(isOrderedReadingRange, {
  message: 'Range ends before it starts', path: ['to'],
})

export const readingRecordHourlySchema = z.object({
  ...readingRangeShape,
  // Legacy clients may still supply a fixed offset for records without a zone.
  tzOffset: z.coerce.number().int().min(-840).max(840).default(0),
  bookId: z.string().min(1).optional(),
}).refine(isOrderedReadingRange, { message: 'Range ends before it starts', path: ['to'] })

// Flat reading preferences are deliberately absent: they travel inside
// `readingConfig`. The 40+ flat duplicates that used to be declared here were
// accepted and persisted but never read back, and their bounds/enums had
// already drifted from the client (sidebarWidth capped at 500 while the reader
// allows 640; readingThemeId's enum rejected custom theme ids).
export const settingsUpdateSchema = z.object({
  fontPreferences: z.record(z.object({
    enabled: z.boolean().optional(),
    displayName: z.string().trim().min(1).max(100).optional(),
  })).optional(),
  fontOrder: z.array(z.string().min(1).max(100)).optional(),
  selectionToolbarOrder: z.array(z.enum(SELECTION_TOOLBAR_ACTION_KEYS)).optional(),
  selectionToolbarHidden: z.array(z.enum(SELECTION_TOOLBAR_ACTION_KEYS)).optional(),
  coverFit: z.enum(['crop', 'full']).optional(),
  coverRatio: z.enum(['2:3', '3:4']).optional(),
  readingTimerMode: z.enum(['auto', 'manual', 'both', 'off']).optional(),
  manualTimerGraceMinutes: z.union([z.literal(1), z.literal(5), z.literal(10), z.literal(30)]).optional(),
  ttsEngine: z.enum(['system', 'edge', 'service']).optional(),
  ttsServiceId: z.string().nullable().optional(),
  ttsVoiceId: z.string().max(200).optional(),
  ttsRate: z.number().min(0.5).max(3).optional(),
  ttsAutoNext: z.boolean().optional(),
  ttsFollow: z.boolean().optional(),
  // Named reading-setting profiles; JSON serialized by the web client, server passes it through.
  readingConfig: z.string().optional(),
  expectedReadingConfig: z.string().nullable().optional(),
  readerShortcuts: z.string().max(4096).optional(),
  customThemes: z.string().optional(),
  expectedCustomThemes: z.string().nullable().optional(),
  // Partial updates are allowed; the server merges onto the stored settings.
  trash: z.object({
    autoCleanDays: z.union([z.literal(0), z.literal(7), z.literal(30)]).optional(),
    maxTrashBytes: z.union([z.literal(0), z.literal(1073741824), z.literal(2147483648), z.literal(5368709120)]).optional(),
    enabled: z.boolean().optional(),
  }).optional(),
  library: z.object({
    normalizeTitle: z.boolean().optional(),
    shelfSort: z.object({
      mode: z.enum(LIBRARY_SORT_MODES),
      dir: z.enum(['asc', 'desc']).optional(),
    }).optional(),
    categorySort: z.object({
      mode: z.enum(LIBRARY_SORT_MODES),
      dir: z.enum(['asc', 'desc']).optional(),
    }).optional(),
    tagSort: z.object({
      mode: z.enum(LIBRARY_SORT_MODES),
      dir: z.enum(['asc', 'desc']).optional(),
    }).optional(),
    sidebarModules: z.array(z.enum(SIDEBAR_MODULES)).min(1).max(SIDEBAR_MODULES.length).optional(),
    bookSort: z.object({
      field: z.enum(BOOK_SORT_PREF_FIELDS),
      dir: z.enum(['asc', 'desc']).optional(),
    }).optional(),
    catalogBookSort: z.object({
      field: z.enum(CATALOG_BOOK_SORT_PREF_FIELDS),
      dir: z.enum(['asc', 'desc']).optional(),
    }).optional(),
    view: z.enum(['grid', 'list']).optional(),
    hiddenLibraryIds: z.array(z.string().max(64)).optional(),
    libraryOrder: z.array(z.string().max(64)).optional(),
    gridCardFields: z.array(z.enum(GRID_CARD_FIELDS)).max(GRID_CARD_FIELDS.length).optional(),
    readingGoalsEnabled: z.boolean().optional(),
    recentlyReadStyle: z.enum(RECENTLY_READ_STYLES).optional(),
  }).optional(),
  readingGoals: z.object({
    dailyMinutes: z.number().int().min(READING_GOAL_BOUNDS.dailyMinutes.min).max(READING_GOAL_BOUNDS.dailyMinutes.max).nullable().optional(),
    weeklyMinutes: z.number().int().min(READING_GOAL_BOUNDS.weeklyMinutes.min).max(READING_GOAL_BOUNDS.weeklyMinutes.max).nullable().optional(),
    yearlyBooks: z.number().int().min(READING_GOAL_BOUNDS.yearlyBooks.min).max(READING_GOAL_BOUNDS.yearlyBooks.max).nullable().optional(),
  }).optional(),
  profile: z.object({
    showStats: z.boolean().optional(),
    showShowcase: z.boolean().optional(),
    showPublicStats: z.boolean().optional(),
    showPublicShowcase: z.boolean().optional(),
    showPublicActivity: z.boolean().optional(),
    isPublic: z.boolean().optional(),
  }).optional(),
  integrations: z.object({
    legado: z.object({
      enabled: z.boolean().optional(),
      authMode: z.enum(['login', 'accessKey']).optional(),
      includeEpubMedia: z.boolean().optional(),
    }).optional(),
  }).optional(),
})

export const permanentBookDeleteQuerySchema = z.object({
  expectedDeletedAt: z.coerce.number().int().positive().max(Number.MAX_SAFE_INTEGER).optional(),
})

export const legadoAccessKeySchema = z.object({
  duration: z.enum(['90d', '1y', 'permanent']).optional().default('permanent'),
})

// Access tokens (ADR-24). Permission ids are validated against the registry, so
// an unknown permission is a validation error rather than a silently ignored
// field; an empty list is allowed (such a token can still call `auth/me`).
export const accessTokenCreateSchema = z.object({
  name: z.string().trim().max(ACCESS_TOKEN_NAME_MAX_LENGTH).optional().default(''),
  permissions: z.array(z.enum(ACCESS_TOKEN_PERMISSIONS)).max(ACCESS_TOKEN_PERMISSIONS.length).default([]),
  expiresIn: z.enum(ACCESS_TOKEN_DURATIONS).default('90d'),
})

export const accessTokenUpdateSchema = z
  .object({
    name: z.string().trim().min(1).max(ACCESS_TOKEN_NAME_MAX_LENGTH).optional(),
    permissions: z.array(z.enum(ACCESS_TOKEN_PERMISSIONS)).max(ACCESS_TOKEN_PERMISSIONS.length).optional(),
    expiresIn: z.enum(ACCESS_TOKEN_DURATIONS).optional(),
  })
  .refine((value) => value.name !== undefined || value.permissions !== undefined || value.expiresIn !== undefined, {
    message: 'At least one field is required',
  })

const ttsBaseUrlSchema = z.string().url().max(500).refine((value) => /^https?:\/\//i.test(value), 'Only HTTP(S) URLs are supported')
const ttsProviderSchema = z.enum(['openai', 'azure', 'aliyun', 'dashscope', 'minimax', 'mimo', 'volcengine', 'openai-compatible'])
const ttsOptionsSchema = z.record(z.union([z.string().max(500), z.number().finite(), z.boolean()])).refine((value) => Object.keys(value).length <= 20)
const ttsSecretsSchema = z.record(z.string().max(4096).nullable()).refine((value) => Object.keys(value).length <= 20)

/** Definition visibility: private to its owner, or published to the instance. */
export const resourceAvailabilitySchema = z.enum(['user', 'instance'])

export const ttsServiceCreateSchema = z.object({
  name: z.string().trim().min(1).max(100),
  provider: ttsProviderSchema,
  baseUrl: ttsBaseUrlSchema.nullable().optional(),
  model: z.string().trim().max(200).nullable().optional(),
  defaultVoice: z.string().trim().max(200).nullable().optional(),
  options: ttsOptionsSchema.optional(),
  secrets: z.record(z.string().max(4096)).refine((value) => Object.keys(value).length <= 20).optional(),
  availability: resourceAvailabilitySchema.optional(),
})

export const ttsServiceUpdateSchema = z.object({
  name: z.string().trim().min(1).max(100).optional(),
  provider: ttsProviderSchema.optional(),
  baseUrl: ttsBaseUrlSchema.nullable().optional(),
  model: z.string().trim().max(200).nullable().optional(),
  defaultVoice: z.string().trim().max(200).nullable().optional(),
  enabled: z.boolean().optional(),
  availability: resourceAvailabilitySchema.optional(),
  options: ttsOptionsSchema.optional(),
  secrets: ttsSecretsSchema.optional(),
})

export const ttsServiceOrderSchema = z.object({ ids: z.array(z.string().min(1).max(100)) }).strict()

export const ttsSpeechSchema = z.object({
  serviceId: z.string().min(1),
  text: z.string().trim().min(1).max(20_000),
  voice: z.string().max(200).optional(),
  rate: z.number().min(0.25).max(4).optional(),
})

export const ttsEdgeSpeechSchema = z.object({
  text: z.string().trim().min(1).max(20_000),
  voice: z.string().max(200).optional(),
  rate: z.number().min(0.5).max(2).optional(),
})

const aiContextSchema = z.object({
  chapterIndex: z.number().int().min(-1).max(1_000_000),
  chapterTitle: z.string().max(500).optional(),
  chapterHref: z.string().max(2000).optional(),
  cfiRange: z.string().trim().min(1).max(2000),
  selection: z.string().trim().max(AI_MAX_CONTEXT_CHARS),
  before: z.string().max(2000).optional(),
  paragraph: z.string().max(8_000).optional(),
  visibleTextVersion: z.string().trim().min(1).max(200).optional(),
  chapterReferences: z.array(z.object({
    chapterIndex: z.number().int().min(0).max(1_000_000),
    chapterHref: z.string().max(2000).optional(),
    chapterTitle: z.string().max(500).optional(),
    text: z.string().trim().min(1).max(AI_MAX_CONTEXT_CHARS),
  }).strict()).max(AI_MAX_CHAPTER_REFERENCES).optional(),
}).strict()

const aiHistoryMessageSchema = z.object({
  role: z.enum(['user', 'assistant']),
  content: z.string().trim().min(1).max(AI_MAX_HISTORY_MESSAGE_CHARS),
  context: aiContextSchema.optional(),
}).strict()

const aiToolNameSchema = z.enum(AI_TOOL_NAMES)
const aiReadingScopeSchema = z.enum(AI_READING_SCOPES)
const aiThreadSettingsSchema = z.object({
  readingScope: aiReadingScopeSchema,
  enabledTools: z.array(aiToolNameSchema).max(AI_TOOL_NAMES.length),
  assistantModeId: z.string().trim().min(1).max(100).optional(),
  modelId: z.string().trim().min(1).max(200).optional(),
  destinationId: z.string().regex(/^[a-f0-9]{64}$/).optional(),
}).strict()

export const aiChatSchema = z.object({
  destinationId: z.string().regex(/^[a-f0-9]{64}$/).optional(),
  bookId: z.string().trim().min(1).max(200),
  threadId: z.string().trim().min(1).max(100).optional(),
  regenerate: z.boolean().optional(),
  editMessageId: z.string().trim().min(1).max(100).optional(),
  prompt: z.string().trim().min(1).max(AI_MAX_CHAT_PROMPT_CHARS),
  context: aiContextSchema,
  history: z.array(aiHistoryMessageSchema).optional(),
  promptId: z.string().trim().min(1).max(100).optional(),
  assistantModePrompt: z.string().trim().max(2_000).optional(),
  assistantMode: z.string().trim().max(80).optional(),
  assistantModeId: z.string().trim().min(1).max(100).optional(),
  readingScope: aiReadingScopeSchema.optional(),
  enabledTools: z.array(aiToolNameSchema).max(AI_TOOL_NAMES.length).optional(),
  modelId: z.string().trim().min(1).max(200).optional(),
}).strict()

export const aiLocalChatSchema = z.object({
  destinationId: z.string().regex(/^[a-f0-9]{64}$/).optional(),
  prompt: z.string().trim().min(1).max(AI_MAX_CHAT_PROMPT_CHARS),
  context: aiContextSchema,
  history: z.array(aiHistoryMessageSchema).optional(),
  promptId: z.string().trim().min(1).max(100).optional(),
  assistantModePrompt: z.string().trim().max(2_000).optional(),
  assistantMode: z.string().trim().max(80).optional(),
  assistantModeId: z.string().trim().min(1).max(100).optional(),
  modelId: z.string().trim().min(1).max(200).optional(),
}).strict()

const aiLocalTurnToolCallSchema = z.object({
  id: z.string().trim().min(1).max(200),
  name: aiToolNameSchema,
  arguments: z.string().max(20_000),
  thoughtSignature: z.string().max(100_000).optional(),
}).strict()

export const aiLocalTurnResponseSchema = z.object({
  text: z.string(),
  completed: z.boolean(),
  toolCalls: z.array(aiLocalTurnToolCallSchema),
})

const aiLocalTurnMessageSchema = z.union([
  z.object({ role: z.enum(['system', 'user']), content: z.string().max(AI_MAX_CONTEXT_CHARS) }).strict(),
  z.object({ role: z.literal('assistant'), content: z.string().max(AI_MAX_CONTEXT_CHARS), toolCalls: z.array(aiLocalTurnToolCallSchema).max(AI_TOOL_MAX_CALLS).optional() }).strict(),
  z.object({ role: z.literal('tool'), content: z.string().max(AI_MAX_CONTEXT_CHARS), toolCallId: z.string().trim().min(1).max(200), name: aiToolNameSchema }).strict(),
])

export const aiLocalTurnSchema = z.object({
  destinationId: z.string().regex(/^[a-f0-9]{64}$/).optional(),
  modelId: z.string().trim().min(1).max(200).optional(),
  messages: z.array(aiLocalTurnMessageSchema).min(1).max(AI_LOCAL_TURN_MAX_MESSAGES),
  tools: z.array(aiToolNameSchema).max(AI_TOOL_NAMES.length).default([]),
}).strict()

export const aiChatJobCreateSchema = z.discriminatedUnion('kind', [
  z.object({ kind: z.literal('book'), clientRequestId: z.string().min(1).max(100), request: aiChatSchema }).strict(),
  z.object({ kind: z.literal('local'), clientRequestId: z.string().min(1).max(100), scopeKey: z.string().min(1).max(300), threadId: z.string().min(1).max(100), request: aiLocalChatSchema }).strict(),
])

export const aiChatJobListSchema = z.object({
  kind: z.enum(['book', 'local']), scopeKey: z.string().min(1).max(300),
})

const aiThreadTitleSchema = z.string().trim().min(1).max(100)

export const aiThreadCreateSchema = z.object({
  bookId: z.string().trim().min(1).max(200),
  title: aiThreadTitleSchema.optional(),
  settings: aiThreadSettingsSchema.optional(),
}).strict()

export const aiThreadUpdateSchema = z.object({
  title: aiThreadTitleSchema.optional(),
  settings: aiThreadSettingsSchema.optional(),
}).strict().refine((value) => value.title !== undefined || value.settings !== undefined, 'At least one AI thread field is required')

export const aiThreadListSchema = z.object({
  bookId: z.string().trim().min(1).max(200),
  limit: z.coerce.number().int().min(1).max(100).default(50),
}).strict()

export const aiGenerationRunIdSchema = z.string().trim().min(1).max(100)

export const aiMessageIdSchema = z.string().trim().min(1).max(100)

export const aiSearchSchema = z.object({
  bookId: z.string().trim().min(1).max(200),
  query: z.string().trim().min(1).max(500).optional(),
  requiredTerms: z.array(z.string().trim().min(1).max(100)).max(8).optional(),
  anyTerms: z.array(z.string().trim().min(1).max(100)).max(8).optional(),
  limit: z.coerce.number().int().min(1).max(10).default(5),
  minChapterIndex: z.coerce.number().int().min(0).max(1_000_000).optional(),
  maxChapterIndex: z.coerce.number().int().min(-1).max(1_000_000).optional(),
}).strict().refine((value) => Boolean(value.query || value.requiredTerms?.length || value.anyTerms?.length), {
  message: 'Provide a query or at least one search term',
})

const aiBaseUrlSchema = z.string().trim().min(1).max(2048).url().refine((value) => /^https?:\/\//i.test(value), 'Only HTTP(S) URLs are supported')

const aiModelCapabilitiesSchema = z.object({
  vision: z.boolean().optional(),
  tools: z.boolean().optional(),
  reasoning: z.boolean().optional(),
  embedding: z.boolean().optional(),
}).strict()

const aiModelKindSchema = z.enum(['chat', 'embedding'])

const aiAssistantModeSchema = z.object({
  id: z.string().trim().min(1).max(100),
  name: z.string().trim().min(1).max(80),
  prompt: z.string().trim().min(1).max(20_000),
}).strict()

export const aiProviderSchema = z.enum([
  'openai',
  'anthropic',
  'gemini',
  'ollama',
  'lmstudio',
  'deepseek',
  'qwen',
  'glm',
  'moonshot',
  'openrouter',
  'siliconflow',
  'minimax',
  'mimo',
])

export const aiConfigUpdateSchema = z.object({
  modes: z.array(aiAssistantModeSchema).nullable().optional(),
  defaultAssistantMode: aiAssistantModeSchema.nullable().optional(),
  lastUsedConversationSettings: aiThreadSettingsSchema.required({ assistantModeId: true }).optional(),
}).strict()

const aiPromptScopeSchema = z.enum(['selection', 'reading', 'both'])

export const aiPromptCreateSchema = z.object({
  name: z.string().trim().min(1).max(80),
  prompt: z.string().trim().min(1).max(20_000),
  scope: aiPromptScopeSchema.optional(),
  enabled: z.boolean().optional(),
  availability: resourceAvailabilitySchema.optional(),
}).strict()

export const aiPromptUpdateSchema = z.object({
  name: z.string().trim().min(1).max(80).optional(),
  prompt: z.string().trim().min(1).max(20_000).optional(),
  scope: aiPromptScopeSchema.optional(),
  enabled: z.boolean().optional(),
  availability: resourceAvailabilitySchema.optional(),
}).strict()

export const aiPromptReorderSchema = z.object({
  ids: z.array(z.string().trim().min(1).max(100)),
}).strict().refine((value) => new Set(value.ids).size === value.ids.length, {
  message: 'Duplicate quick command ids',
})

export const aiConnectionCreateSchema = z.object({
  name: z.string().trim().max(100),
  provider: aiProviderSchema,
  baseUrl: aiBaseUrlSchema.nullable().optional(),
  apiKey: z.string().max(4096).nullable().optional(),
}).strict()

export const aiConnectionUpdateSchema = z.object({
  name: z.string().trim().max(100).optional(),
  provider: aiProviderSchema.optional(),
  baseUrl: aiBaseUrlSchema.nullable().optional(),
  availability: resourceAvailabilitySchema.optional(),
  apiKey: z.string().max(4096).nullable().optional(),
}).strict()

/** Discovery refresh on a saved connection: only the model kind is caller-supplied. */
export const aiModelDiscoverSchema = z.object({
  kind: aiModelKindSchema.optional(),
}).strict()

export const aiModelEntryCreateSchema = z.object({
  upstreamModelId: z.string().trim().min(1).max(200),
  name: z.string().trim().max(200).optional(),
  capabilities: aiModelCapabilitiesSchema.optional(),
}).strict()

export const aiModelEntryUpdateSchema = z.object({
  upstreamModelId: z.string().trim().min(1).max(200).optional(),
  name: z.string().trim().max(200).optional(),
  enabled: z.boolean().optional(),
  capabilities: aiModelCapabilitiesSchema.nullable().optional(),
}).strict()

export const annotationCreateSchema = z.object({
  expectedUserId: z.string().min(1).max(100).optional(),
  requestId: z.string().min(1).max(100).optional(),
  ...contentFileAssociationSchema.shape,
  replaceAnnotationIds: z.array(z.string().min(1)).max(100).optional(),
  visibility: z.enum(['private', 'shared']).optional(),
  revisionId: z.string().min(1).nullable().optional(),
  cfiRange: z.string().min(1),
  cfiAnchor: z.string().optional(),
  type: z.enum(['highlight', 'note', 'bookmark']),
  color: z.string().optional().default('yellow'),
  style: z.enum(['underline', 'squiggly', 'highlight']).optional().default('underline'),
  text: z.string().max(ANNOTATION_MAX_TEXT_LENGTH).optional().default(''),
  note: z.string().optional(),
  contextText: z.string().refine((value) => Array.from(value).length <= BOOKMARK_CONTEXT_MAX_LENGTH).optional(),
  chapter: z.string().optional(),
  chapterHref: z.string().max(2000).optional(),
})

export const annotationBatchDeleteSchema = z.object({
  ids: z.array(z.string().min(1).max(128)).min(1).max(2000),
})

export const annotationUpdateSchema = z.object({
  ...contentFileAssociationSchema.shape,
  visibility: z.enum(['private', 'shared']).optional(),
  color: z.string().optional(),
  style: z.enum(['underline', 'squiggly', 'highlight']).optional(),
  note: z.string().optional(),
  text: z.string().max(ANNOTATION_MAX_TEXT_LENGTH).optional(),
})

const replacementFields = {
  // Null = user-global pattern rule; set = book-scoped (pattern "all matches in
  // this book"). Point patches require it.
  bookId: z.string().min(1).nullish(),
  matchType: z.enum(['pattern', 'point']).optional().default('pattern'),
  pattern: z.string().optional(),
  // Null/empty = delete (hide) the matched content
  replacement: z.string().nullish(),
  isRegex: z.boolean().optional().default(false),
  applyTo: z.enum(['content', 'title', 'both']).optional().default('content'),
  enabled: z.boolean().optional().default(true),
  name: z.string().max(200).optional(),
  group: z.string().max(200).optional(),
  // Point-patch anchors (matchType 'point' only)
  spineHref: z.string().min(1).optional(),
  textOffset: z.number().int().min(0).optional(),
  originalText: z.string().optional(),
  availability: resourceAvailabilitySchema.optional(),
}

function isValidRegex(pattern: string): boolean {
  try {
    compileReplacementRegex(pattern)
    return true
  } catch {
    return false
  }
}

export const replacementCreateSchema = z.object({ ...replacementFields, deviceRuleId: z.string().uuid().optional() })
  .refine((v) => !v.deviceRuleId || (v.matchType === 'pattern' && !v.bookId && v.availability !== 'instance'), {
    message: 'device rule transfers require a personal global pattern',
    path: ['deviceRuleId'],
  })
  .refine((v) => v.matchType !== 'pattern' || (v.pattern !== undefined && v.pattern.length > 0), {
    message: 'pattern is required for pattern replacements',
    path: ['pattern'],
  })
  .refine((v) => v.matchType !== 'point' || (v.spineHref !== undefined && v.textOffset !== undefined && v.originalText !== undefined), {
    message: 'spineHref, textOffset and originalText are required for point replacements',
    path: ['spineHref'],
  })
  .refine((v) => v.matchType !== 'point' || (v.bookId !== undefined && v.bookId !== null), {
    message: 'bookId is required for point replacements',
    path: ['bookId'],
  })
  .refine((v) => v.matchType !== 'point' || v.applyTo === 'content', {
    message: 'point replacements only apply to content',
    path: ['applyTo'],
  })
  .refine((v) => !v.isRegex || v.pattern === undefined || isValidRegex(v.pattern), {
    message: 'pattern is not a valid regular expression',
    path: ['pattern'],
  })

export const replacementUpdateSchema = z.object({
  name: z.string().max(200).nullable().optional(),
  group: z.string().max(200).nullable().optional(),
  pattern: z.string().min(1).optional(),
  replacement: z.string().nullable().optional(),
  isRegex: z.boolean().optional(),
  applyTo: z.enum(['content', 'title', 'both']).optional(),
  enabled: z.boolean().optional(),
  // Type conversion: only pattern is reachable via update — point patches need
  // anchors from a text selection and are never created through this path
  matchType: z.enum(['pattern', 'point']).optional(),
  // Scope conversion: null = promote to user-global; a value = bind to a book
  bookId: z.string().min(1).nullable().optional(),
  // Point-patch snapshot edit (the anchor offset stays where the user selected)
  originalText: z.string().min(1).optional(),
  availability: resourceAvailabilitySchema.optional(),
})

export const replacementOverrideSchema = z.object({
  bookId: z.string().min(1),
  // boolean = upsert the per-book override; null = delete it (restore inheritance)
  enabled: z.boolean().nullable(),
})

// Personal execution order for the settings list: every global pattern rule the
// caller can see, in the order they want. The server rejects a partial list.
export const replacementReorderSchema = z.object({
  replacementIds: z.array(z.string().min(1)).refine((ids) => new Set(ids).size === ids.length, {
    message: 'Replacement ids must be unique',
  }),
}).strict()

export const tocRulePatternSchema = z.object({
  level: z.number().int().min(1),
  regex: z.string().min(1),
  replacement: z.string().nullable().default(null),
  enabled: z.boolean().default(true),
})

export const tocRulePatternsSchema = z.array(tocRulePatternSchema).min(1).superRefine((patterns, context) => {
  patterns.forEach((pattern, index) => {
    if (pattern.level !== index + 1) {
      context.addIssue({
        code: z.ZodIssueCode.custom,
        path: [index, 'level'],
        message: 'pattern levels must match their array positions',
      })
    }
  })
})

export const tocRuleCreateSchema = z.object({
  deviceRuleId: z.string().uuid().optional(),
  name: z.string().min(1).max(200),
  enabled: z.boolean().optional(),
  sortOrder: z.number().int().optional(),
  patterns: tocRulePatternsSchema,
  availability: resourceAvailabilitySchema.optional(),
}).refine((v) => !v.deviceRuleId || v.availability !== 'instance', {
  message: 'device rule transfers require a personal rule',
  path: ['deviceRuleId'],
}).refine((v) => v.patterns.every((p) => p.regex === undefined || isValidTocRegex(p.regex)), {
  message: 'pattern is not a valid regular expression',
  path: ['patterns'],
})

export const tocRuleUpdateSchema = z.object({
  name: z.string().min(1).max(200).optional(),
  enabled: z.boolean().optional(),
  sortOrder: z.number().int().optional(),
  patterns: tocRulePatternsSchema.optional(),
  availability: resourceAvailabilitySchema.optional(),
}).refine((v) => v.patterns === undefined || v.patterns.every((p) => p.regex === undefined || isValidTocRegex(p.regex)), {
  message: 'pattern is not a valid regular expression',
  path: ['patterns'],
})

export const tocRuleReorderSchema = z.object({
  tocRuleIds: z.array(z.string().min(1)),
})

export const ruleBatchDeleteSchema = z.object({
  ruleIds: z.array(z.string().min(1)).min(1).refine((ids) => new Set(ids).size === ids.length, {
    message: 'Rule ids must be unique',
  }),
}).strict()

export const tocPreviewSchema = z.object({
  tocRuleId: z.string().nullable().optional(),
  customPatterns: tocRulePatternsSchema.optional(),
  excludedChapterIds: z.array(z.string().min(1)).max(5000).optional(),
  limit: z.number().int().min(1).max(5000).optional(),
  offset: z.number().int().min(0).optional(),
}).refine((v) => v.customPatterns === undefined || v.customPatterns.every((p) => isValidTocRegex(p.regex)), {
  message: 'pattern is not a valid regular expression',
  path: ['customPatterns'],
})

export const reTocSchema = z.object({
  tocRuleId: z.string().nullable().optional(),
  customPatterns: tocRulePatternsSchema.optional(),
  excludedChapterIds: z.array(z.string().min(1)).max(5000).optional(),
}).refine((v) => v.customPatterns === undefined || v.customPatterns.every((p) => isValidTocRegex(p.regex)), {
  message: 'pattern is not a valid regular expression',
  path: ['customPatterns'],
})

export const appendContentSchema = z.object({
  text: z.string().min(1).refine((value) => value.trim().length > 0, 'text is required'),
  startOffset: z.coerce.number().int().min(0).optional(),
})

const editorTxtChapterSchema = z.object({
  id: z.string().min(1).max(128),
  title: z.string().max(2000),
  content: z.string(),
  level: z.number().int().min(0).max(20),
  structureOnlyTitle: z.boolean().optional(),
})

const editorTxtRuleSelectionSchema = z.object({
  ruleId: z.string().max(128).nullable(),
  patterns: tocRulePatternsSchema.nullable(),
  label: z.string().max(200).nullable(),
  auto: z.boolean(),
})

const editorTxtSaveBaseSchema = z.object({
  baseRevisionId: z.string().min(1).max(128),
  tocRuleSelection: editorTxtRuleSelectionSchema.optional(),
})

export const editorTxtSaveSchema = editorTxtSaveBaseSchema.extend({
  chapters: z.array(editorTxtChapterSchema).min(1).max(CONTENT_EDITOR_MAX_ITEMS),
}).refine((value) => value.chapters.reduce((sum, chapter) => sum + chapter.title.length + chapter.content.length, 0) <= CONTENT_EDITOR_MAX_TEXT_CHARS, {
  message: 'editor content is too large',
  path: ['chapters'],
})

const sparseEditorTxtChaptersSchema = z.array(editorTxtChapterSchema.partial({ content: true })).min(1).max(CONTENT_EDITOR_MAX_ITEMS)
  .refine((chapters) => chapters.reduce((sum, chapter) => sum + chapter.title.length + (chapter.content?.length ?? 0), 0) <= CONTENT_EDITOR_MAX_TEXT_CHARS, {
    message: 'editor content is too large',
  })

const rechapterIdSchema = z.string().uuid()
export const editorTxtRechapterStepsSchema = z.array(z.object({
  id: rechapterIdSchema,
  chapters: sparseEditorTxtChaptersSchema,
  patterns: tocRulePatternsSchema.nullable(),
  singleTitle: z.string().max(2000),
  excludedIds: z.array(z.string().max(128)).max(CONTENT_EDITOR_MAX_ITEMS),
})).max(100).refine((steps) => new Set(steps.map(({ id }) => id)).size === steps.length)

export const editorTxtSparseSaveSchema = editorTxtSaveBaseSchema.extend({
  chapters: sparseEditorTxtChaptersSchema,
  rechapterSteps: editorTxtRechapterStepsSchema.optional(),
})

export const editorTxtRechapterPreviewSchema = editorTxtSparseSaveSchema.extend({
  previewId: rechapterIdSchema,
  selection: editorTxtRuleSelectionSchema,
  singleTitle: z.string().max(2000),
})

export const editorEpubSaveSchema = z.object({
  baseRevisionId: z.string().min(1).max(128),
  documents: z.array(z.object({
    href: z.string().min(1).max(2000),
    content: z.string(),
  })).max(CONTENT_EDITOR_MAX_ITEMS),
  tocEntries: z.array(z.object({
    href: z.string().min(1).max(2000),
    title: z.string().max(2000),
    level: z.number().int().min(1).max(20),
  })).max(CONTENT_EDITOR_MAX_ITEMS),
  spineOrder: z.array(z.string().min(1).max(2000)).max(CONTENT_EDITOR_MAX_ITEMS),
}).refine((value) => value.documents.reduce((sum, document) => sum + document.content.length, 0) <= CONTENT_EDITOR_MAX_TEXT_CHARS, {
  message: 'editor EPUB content is too large',
  path: ['documents'],
})

export const setupSchema = z.object({
  username: z.string().transform(sanitizeUsername).pipe(z.string().min(1).max(AUTH_USERNAME_MAX_LENGTH)),
  password: z.string().min(AUTH_PASSWORD_MIN_LENGTH).max(AUTH_PASSWORD_MAX_LENGTH),
})

export const setupRequiredSchema = z.object({
  required: z.boolean(),
})

export const registrationModeSchema = z.enum(REGISTRATION_MODES)

export const instanceInviteCodeSchema = z.string()
  .transform(normalizeInstanceInviteCode)
  .pipe(
    z.string()
      .min(INSTANCE_INVITE_CODE_MIN_LENGTH)
      .max(INSTANCE_INVITE_CODE_MAX_LENGTH)
      .regex(INSTANCE_INVITE_CODE_PATTERN, 'Invalid invite code format'),
  )

export const registerSchema = z.object({
  username: z.string().transform(sanitizeUsername).pipe(z.string().min(1).max(AUTH_REGISTER_USERNAME_MAX_LENGTH)),
  password: z.string().min(AUTH_PASSWORD_MIN_LENGTH).max(AUTH_PASSWORD_MAX_LENGTH),
  inviteCode: z.string().max(128).optional().transform((value) => {
    if (typeof value !== 'string') return undefined
    const normalized = normalizeInstanceInviteCode(value)
    return normalized.length > 0 ? normalized : undefined
  }),
})

export const createInstanceInviteSchema = z.object({
  code: z.string().optional().transform((value) => {
    if (typeof value !== 'string') return undefined
    const normalized = normalizeInstanceInviteCode(value)
    return normalized.length > 0 ? normalized : undefined
  }).pipe(instanceInviteCodeSchema.optional()),
  label: z.string().trim().max(INSTANCE_INVITE_LABEL_MAX_LENGTH).optional(),
  autoJoinLibraryIds: z.array(z.string().trim().min(1).max(128)).max(50).optional(),
  maxUses: z.number().int().min(1).max(1_000_000).nullable().optional(),
  expiresAt: z.number().int().positive().nullable().optional(),
})

export const changePasswordSchema = z.object({
  oldPassword: z.string().min(1).max(AUTH_PASSWORD_MAX_LENGTH),
  newPassword: z.string().min(AUTH_PASSWORD_MIN_LENGTH).max(AUTH_PASSWORD_MAX_LENGTH),
})

export const updateUsernameSchema = z.object({
  username: z.string().transform(sanitizeUsername).pipe(z.string().min(1).max(AUTH_REGISTER_USERNAME_MAX_LENGTH)),
})

export const updateBioSchema = z.object({
  bio: z.string().trim().max(2_000),
})

/**
 * Ask the runtime instead of keeping a zone list: `Intl` throws RangeError on an
 * unknown zone, and this value is handed straight to a formatter on every
 * server-rendered date, so one unvalidated string would break the response for
 * that user rather than just being ignored.
 */
function isSupportedTimeZone(value: string): boolean {
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: value })
    return true
  } catch {
    return false
  }
}

/** Empty clears the stored zone, which reads as UTC. */
export const updateTimezoneSchema = z.object({
  timezone: z.string().trim().max(64)
    .refine((value) => value === '' || isSupportedTimeZone(value), { message: 'Unknown time zone' })
    .transform((value) => (value === '' ? null : value))
    .nullable(),
})

/** Unified profile update schema for PATCH /api/v1/users/me */
export const updateMeSchema = z.object({
  username: z.string().transform(sanitizeUsername).pipe(z.string().min(1).max(AUTH_REGISTER_USERNAME_MAX_LENGTH)).optional(),
  bio: z.string().trim().max(500).optional(),
  timezone: z.string().trim().max(64)
    .refine((value) => value === '' || isSupportedTimeZone(value), { message: 'Unknown time zone' })
    .transform((value) => (value === '' ? null : value))
    .nullable()
    .optional(),
}).refine(
  (data) => data.username !== undefined || data.bio !== undefined || data.timezone !== undefined,
  { message: 'At least one profile field is required' },
)

export const updateInstanceSchema = z.object({
  registrationMode: registrationModeSchema.optional(),
  allowRegistration: z.boolean().optional(),
  allowGuestAccess: z.boolean().optional(),
  // Effective book-upload cap in bytes. Range keeps the value sane (below 5MB
  // nothing uploads, above 10GB the disk watermark question reopens).
  uploadMaxBytes: z.number().int().min(5 * 1024 * 1024).max(10 * 1024 * 1024 * 1024).optional(),
  allowUserCreateLibrary: z.boolean().optional(),
  allowUserUpload: z.boolean().optional(),
  allowUserResourceUpload: z.boolean().optional(),
}).refine(
  (value) => !(
    value.registrationMode !== undefined
    && value.allowRegistration !== undefined
    && (value.registrationMode === 'open') !== value.allowRegistration
  ),
  { message: 'registrationMode and allowRegistration conflict' },
)

export const updateUserSchema = z.object({
  disabled: z.boolean().optional(),
  newPassword: z.string().min(AUTH_PASSWORD_MIN_LENGTH).max(AUTH_PASSWORD_MAX_LENGTH).optional(),
})

export const createUserSchema = z.object({
  username: z.string().transform(sanitizeUsername).pipe(z.string().min(1).max(AUTH_REGISTER_USERNAME_MAX_LENGTH)),
  password: z.string().min(AUTH_PASSWORD_MIN_LENGTH).max(AUTH_PASSWORD_MAX_LENGTH),
})

export const ownershipTransferSchema = z.object({
  userId: z.string().min(1).max(128),
})

export const deleteAccountSchema = z.object({
  password: z.string().min(1).max(AUTH_PASSWORD_MAX_LENGTH),
})

export const shelfCreateSchema = z.object({ name: z.string().trim().min(1).max(100) })
// PUT /shelves/:id accepts a rename, a pin toggle, or both; the route rejects
// an empty patch.
export const shelfUpdateSchema = z.object({
  name: z.string().trim().min(1).max(100).optional(),
  pinned: z.boolean().optional(),
  hidden: z.boolean().optional(),
})
export const shelfReorderSchema = z.object({ shelfIds: z.array(z.string().min(1)) })
export const bookMembershipSchema = z.object({
  shelfId: z.string().min(1).nullable().optional(),
  /** Null clears the category; absent leaves it unchanged. */
  categoryPath: categoryPathSchema.nullable().optional(),
  /** Replaces the book's whole tag set with these values. */
  tags: tagNameListSchema.optional(),
})

export const bookUploadOptionsSchema = z.object({
  allowCorresponding: z.enum(['true', 'false']).optional().transform((value) => value === 'true'),
})

export const bookMetadataSchema = z.object({
  publisher: z.string().max(200).optional(),
  published: z.string().max(50).optional(),
  modified: z.string().max(50).optional(),
  isbn: z.string().max(20).optional(),
  identifier: z.string().max(100).optional(),
  language: z.string().max(20).optional(),
  languages: z.array(z.string().max(20)).max(20).optional(),
  subtitle: z.string().max(500).optional(),
  sortAs: z.string().max(500).optional(),
  authorSortAs: z.string().max(500).optional(),
  rights: z.string().max(1000).optional(),
  source: z.string().max(500).optional(),
  subjects: z.array(z.string().max(100)).max(20).optional(),
  subjectDetails: z.array(z.object({
    name: z.string().max(100),
    term: z.string().max(100).optional(),
    authority: z.string().max(100).optional(),
  })).max(20).optional(),
  contributors: z.array(z.object({
    name: z.string().max(500),
    role: z.string().max(100).optional(),
    sortAs: z.string().max(500).optional(),
  })).max(50).optional(),
  description: z.string().max(5000).optional(),
  series: z.string().max(200).optional(),
  seriesIndex: z.number().optional(),
})

export const viewSettingsSchema = z.object({
  cleanReading: z.boolean().optional(),
  fontSize: z.number().min(12).max(64).optional(),
  lineHeight: z.number().min(1.2).max(2.5).optional(),
  pageWidth: z.number().min(0).max(1800).optional(),
  horizontalPadding: z.number().min(0).max(120).optional(),
  verticalPadding: z.number().min(0).max(120).optional(),
  pageColumns: z.number().int().min(1).max(3).optional(),
  columnGap: z.number().min(0).max(15).optional(),
  scrollPageWidth: z.number().min(0).max(1800).optional(),
  scrollHorizontalPadding: z.number().min(0).max(120).optional(),
  scrollVerticalPadding: z.number().min(0).max(120).optional(),
  pagePageWidth: z.number().min(0).max(1800).optional(),
  pageHorizontalPadding: z.number().min(0).max(120).optional(),
  pageVerticalPadding: z.number().min(0).max(120).optional(),
})

// Phase-3 text highlight rules (theme definitions). Colors are hex; group
// indexes target capture groups 1..32 of the rule's regex.
// `underline` is the legacy phase-3 boolean (solid line in the text color);
// `line` is the current effect and wins when both are present.
export const highlightRuleStyleSchema = z.object({
  textColor: z.string().regex(/^#[0-9a-fA-F]{3,8}$/).optional(),
  backgroundColor: z.string().regex(/^#[0-9a-fA-F]{3,8}$/).optional(),
  underline: z.boolean().optional(),
  line: z.object({
    style: z.enum(['solid', 'wavy', 'dashed']),
    color: z.string().regex(/^#[0-9a-fA-F]{3,8}$/).optional(),
  }).optional(),
})

/** Kept as a named export so the rules panel and ingest share one shape. */
export const highlightRuleLineSchema = highlightRuleStyleSchema.shape.line

export const highlightRuleGroupSchema = z.object({
  index: z.number().int().min(1),
  style: highlightRuleStyleSchema,
})

function isValidHighlightRegex(pattern: string): boolean {
  try {
    new RegExp(pattern, 'gu')
    return true
  } catch {
    return false
  }
}

export const highlightRuleSchema = z.object({
  id: z.string().min(1).max(100),
  name: z.string().min(1).max(50),
  pattern: z.string().min(1).max(2_000),
  isRegex: z.boolean(),
  enabled: z.boolean(),
  style: highlightRuleStyleSchema.optional(),
  groups: z.array(highlightRuleGroupSchema).optional(),
}).refine((v) => !v.isRegex || isValidHighlightRegex(v.pattern), {
  message: 'pattern is not a valid regular expression',
  path: ['pattern'],
})

export const readingThemeCardsSchema = z.object({
  paletteId: z.string().min(1).max(100),
  cssId: z.string().min(1).max(100).nullable(),
  // No count cap: every enabled rule must survive persistence and sync.
  highlightIds: z.array(z.string().min(1).max(100)),
})

export const readingThemeSelectionSchema = z.discriminatedUnion('mode', [
  z.object({ mode: z.literal('theme'), themeId: z.string().min(1).max(100) }),
  z.object({ mode: z.literal('custom'), themeId: z.string().min(1).max(100).optional(), cards: readingThemeCardsSchema }),
])

// Per-tone pair: the light and dark slot each hold their own selection, so a
// system-mode reader keeps following the device instead of pinning both tones
// to whatever was picked first.
export const readingThemeSelectionSlotsSchema = z.object({
  mode: z.literal('slots'),
  light: readingThemeSelectionSchema.nullable().optional(),
  dark: readingThemeSelectionSchema.nullable().optional(),
})

export const readingThemeSelectionStateSchema = z.union([
  readingThemeSelectionSlotsSchema,
  readingThemeSelectionSchema,
])

// Per-book reader settings are four independent groups (font, layout, display,
// theme) plus the preset binding. A group's presence IS its enablement: an
// empty object means "enabled for this book, no explicit differences yet", and
// a group absent from the payload is untouched. Within a group every field is
// optional — present = this book's explicit value, which is kept even when it
// happens to equal the shared value (inherit vs explicit-off are distinct).
// The legacy flat fields below are still accepted and migrated on read.
export const readerBookFontSettingsSchema = z.object({
  fontFamily: z.string().max(100).optional(),
  cjkFontFamily: z.string().max(100).optional(),
  fontSize: z.number().min(12).max(64).optional(),
  fontWeight: z.number().min(100).max(900).optional(),
  overrideBookFont: z.boolean().optional(),
})

export const readerBookLayoutSettingsSchema = z.object({
  lineHeight: z.number().min(1.2).max(2.5).optional(),
  paragraphSpacing: z.number().min(0).max(3).optional(),
  letterSpacing: z.number().min(-1).max(3).optional(),
  indent: z.number().min(0).max(4).optional(),
  textAlignJustify: z.boolean().optional(),
  chapterTitleAlign: z.enum(['start', 'center', 'end']).optional(),
  chapterTitleSize: z.number().min(1).max(2).optional(),
  chapterTitleTopSpacing: z.number().min(0).max(6).optional(),
  chapterTitleBottomSpacing: z.number().min(0).max(6).optional(),
  // Dual-backed page geometry mirrors the global store: the flat value reflects
  // the mode it was saved under, the mode-specific backing keeps both modes.
  pageWidth: z.number().min(0).max(1800).optional(),
  horizontalPadding: z.number().min(0).max(120).optional(),
  verticalPadding: z.number().min(0).max(120).optional(),
  scrollPageWidth: z.number().min(0).max(1800).optional(),
  scrollHorizontalPadding: z.number().min(0).max(120).optional(),
  scrollVerticalPadding: z.number().min(0).max(120).optional(),
  pagePageWidth: z.number().min(0).max(1800).optional(),
  pageHorizontalPadding: z.number().min(0).max(120).optional(),
  pageVerticalPadding: z.number().min(0).max(120).optional(),
  overrideBookLayout: z.boolean().optional(),
})

export const readerBookDisplaySettingsSchema = z.object({
  readingMode: z.enum(['scroll', 'page']).optional(),
  pageColumns: z.number().int().min(1).max(3).optional(),
  columnGap: z.number().min(0).max(15).optional(),
  continuousScroll: z.enum(['off', 'snap', 'seamless']).optional(),
  pageAnimation: z.boolean().optional(),
  pageCurlEnabled: z.boolean().optional(),
  chineseConversion: z.enum(['off', 'simplified', 'traditional']).optional(),
  cleanReading: z.boolean().optional(),
  showHeader: z.boolean().optional(),
  headerLeft: marginalFieldSchema.optional(),
  headerCenter: marginalFieldSchema.optional(),
  headerRight: marginalFieldSchema.optional(),
  showFooter: z.boolean().optional(),
  footerLeft: marginalFieldSchema.optional(),
  footerCenter: marginalFieldSchema.optional(),
  footerRight: marginalFieldSchema.optional(),
  marginalFontSize: z.number().min(0).max(24).optional(),
  showFriendIdeas: z.boolean().optional(),
  ideaDisplayMode: z.enum(['sidebar', 'modal']).optional(),
})

/** One day/night slot's per-book theme state; null = inherit the chain. */
export const readerBookSlotThemeSchema = z.object({
  themeId: z.string().max(100).nullable(),
  paletteId: z.string().max(100).nullable(),
  legacyCards: readingThemeCardsSchema.pick({ cssId: true, highlightIds: true }).partial({ cssId: true }).optional(),
})

/**
 * Per-book appearance layer. `selections` are slot-scoped (theme chip + palette);
 * `css` and `highlights` are shared across day/night. css absent = inherit the
 * global mode; highlights absent = inherit the global list untouched.
 */
export const readerBookThemeSettingsSchema = z.object({
  selections: z.object({
    light: readerBookSlotThemeSchema.optional(),
    dark: readerBookSlotThemeSchema.optional(),
  }).optional(),
  css: z.object({
    mode: z.enum(['follow', 'off', 'card']),
    cssId: z.string().max(100).nullable().optional(),
  }).optional(),
  highlights: z.object({
    // Saved choices span both tones and are uncapped, like every rule list.
    adds: z.array(z.string().max(100)),
    removes: z.array(z.string().max(100)),
  }).optional(),
})

export const readerBookSettingsSchema = z.object({
  font: readerBookFontSettingsSchema.optional(),
  layout: readerBookLayoutSettingsSchema.optional(),
  display: readerBookDisplaySettingsSchema.optional(),
  theme: readerBookThemeSettingsSchema.optional(),
  boundPresetId: z.string().nullable().optional(),
  // Legacy fields (pre four-group model). Accepted for old clients and stored
  // rows; migrated into the groups by migrateLegacyReaderBookSettings.
  viewSettings: viewSettingsSchema.nullable().optional(),
  themeSelection: readingThemeSelectionStateSchema.nullable().optional(),
  // Per-book reading-theme override (仅本书). Merge semantics like boundPresetId:
  // absent leaves the stored value, a string writes it, null clears it.
  readingThemeId: z.string().max(100).nullable().optional(),
})

export const readerBookSettingsPatchSchema = readerBookSettingsSchema.extend({
  font: readerBookFontSettingsSchema.nullish(),
  layout: readerBookLayoutSettingsSchema.nullish(),
  display: readerBookDisplaySettingsSchema.nullish(),
  theme: readerBookThemeSettingsSchema.extend({
    css: readerBookThemeSettingsSchema.shape.css.unwrap().nullish(),
    highlights: readerBookThemeSettingsSchema.shape.highlights.unwrap().nullish(),
  }).nullish(),
})

export const systemUpdateStartSchema = z.object({
  // Must equal what the server's own update check reported; the client cannot
  // pick an arbitrary version to download.
  targetVersion: z.string().regex(RELEASE_VERSION_PATTERN),
  progressId: z.string().trim().min(1).max(100),
})

export const bookUpdateSchema = z.object({
  readStatus: z.enum(['wishlist', 'reading', 'idle', 'finished', 'abandoned']).optional(),
  progress: z.number().int().min(0).max(100).optional(),
  pinned: z.boolean().optional(),
  title: z.string().min(1).max(500).optional(),
  author: z.string().max(500).optional(),
  authors: authorListSchema.optional(),
  hidden: z.boolean().optional(),
  bookmeta: bookMetadataSchema.optional(),
  /**
   * Card-local summary that wins over `bookmeta.description` on read, so a
   * collected card can carry its own intro without rewriting the shared
   * revision (the immutable-content boundary forbids that). Null clears back to
   * inheriting the revision's description; an empty string does the same,
   * because an empty summary and no custom summary mean the same thing.
   */
  descriptionOverride: z.string().max(4000).nullable().optional(),
  // null removes the pinned TOC rule and restores automatic selection
  tocRuleId: z.string().nullable().optional(),
  // null clears the pinned placeholder-cover palette (falls back to the id hash)
  coverPaletteId: z.enum(COVER_PALETTE_IDS).nullable().optional(),
})

/**
 * One dialog save = one request = one undo receipt. The private book editor
 * used to fan out into metadata + organization + cover calls, which the undo
 * log could not describe as a single action (and whose parallel receipts
 * cancelled each other out, since only the user's newest one survives).
 */
export const bookSaveSchema = z.object({
  book: bookUpdateSchema.omit({ readStatus: true, progress: true }).optional(),
  organization: bookMembershipSchema.optional(),
  /** `replace` requires the multipart `cover` file; `remove` clears the card cover. */
  cover: z.enum(['replace', 'remove']).optional(),
})

export type BookSaveReq = z.infer<typeof bookSaveSchema>

export const readRevisionSchema = z.object({ revisionId: z.string().min(1).max(128) })

export const readEditorEpubSchema = readRevisionSchema.partial().extend({ href: z.string().min(1).max(2000).optional() })
  .refine(({ revisionId, href }) => href === undefined || revisionId !== undefined)

export const readEditorTxtBodiesSchema = readRevisionSchema.extend({
  unitIds: z.array(z.string().min(1).max(128)).min(1).max(CONTENT_EDITOR_MAX_ITEMS),
  rechapterSteps: editorTxtRechapterStepsSchema.optional(),
})

export const fontExportSchema = z.object({
  ids: z.array(z.string().min(1).max(100)).min(1),
})

export const dictionaryExportSchema = z.object({
  ids: z.array(z.string().min(1).max(100)).min(1),
})

export const instanceThemeItemKindSchema = z.enum(['theme', 'palette', 'css', 'highlight'])

export const instanceThemePublishSchema = z.object({
  items: z.array(z.object({
    kind: instanceThemeItemKindSchema,
    itemId: z.string().min(1).max(120),
    payload: z.record(z.unknown()),
  })).min(1),
  assetIds: z.array(z.string().min(1).max(120)).optional(),
})

export const instanceThemePublishWithLibrarySchema = instanceThemePublishSchema.extend({
  personalLibrary: z.object({
    expectedCustomThemes: z.string().nullable(),
    customThemes: z.string().min(1),
  }),
})

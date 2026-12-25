import { Hono } from 'hono'
import { settingsUpdateSchema } from '@bookdock/shared'
import {
  getIntegrationsSettings,
  getLibrarySettings,
  getProfileSettings,
  getReadingGoalsSettings,
  getSettings,
  getSettingsProjection,
  getTrashSettings,
  updateIntegrationsSettings,
  updateLibrarySettings,
  updateProfileSettings,
  updateReadingGoalsSettings,
  updateSettings,
  updateTrashSettings,
} from './settings.service'
import { revokeLegadoAccessKey } from '../books/legado-access.service'
import { effectiveUploadMaxBytes } from '../auth/auth.service'
import { AppError } from '../../middleware/error'
import type { IntegrationsSettings, ProfileSettings, ReadingGoalsConfig, SettingsRes, TrashSettings } from '@bookdock/shared'

const settingsRoutes = new Hono()

settingsRoutes.get('/', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  // uploadMaxBytes is the effective instance-level limit (owner-editable, env
  // fallback); settingsUpdateSchema strips it from PUT bodies, so it is never
  // persisted per user.
  return c.json({
    data: getSettingsProjection(user.id, effectiveUploadMaxBytes()),
  })
})

settingsRoutes.put('/', async (c) => {
  const user = c.get('user')
  if (!user) return c.json({ error: { code: 'UNAUTHORIZED', message: 'Login required' } }, 401)
  const expectedUserId = c.req.query('expectedUserId')
  if (expectedUserId !== undefined && expectedUserId !== user.id) {
    throw new AppError('FORBIDDEN', 'Settings update belongs to another account')
  }
  const body = await c.req.json()
  const parsed = settingsUpdateSchema.safeParse(body)
  if (!parsed.success) {
    return c.json({ error: { code: 'VALIDATION_ERROR', message: 'Invalid input', details: parsed.error.flatten() } }, 400)
  }
  const { trash, library, profile, integrations, readingGoals, expectedReadingConfig, expectedCustomThemes, ...ui } = parsed.data
  const current = getSettings(user.id)
  if (expectedReadingConfig !== undefined && expectedReadingConfig !== (current?.readingConfig ?? null)) {
    throw new AppError('READING_CONFIG_CONFLICT', 'Reading settings changed on another client')
  }
  if (expectedCustomThemes !== undefined && expectedCustomThemes !== (current?.customThemes ?? null)) {
    throw new AppError('READING_CONFIG_CONFLICT', 'Reading theme library changed on another client')
  }
  // Merge instead of replace so partial clients (e.g. a trash-only update)
  // never wipe the reader preferences stored under the ui key
  if (Object.keys(ui).length > 0) {
    updateSettings(user.id, { ...(current ?? {}), ...ui } as SettingsRes)
  }
  if (library) {
    // Spread the whole object rather than re-listing every field: a hand-written
    // merge silently drops any field added to the contract but forgotten here.
    updateLibrarySettings(user.id, { ...getLibrarySettings(user.id), ...library })
  }
  if (profile) {
    const mergedProfile: ProfileSettings = { ...getProfileSettings(user.id), ...profile }
    updateProfileSettings(user.id, mergedProfile)
  }
  if (integrations) {
    const current = getIntegrationsSettings(user.id)
    const merged: IntegrationsSettings = {
      legado: {
        enabled: integrations.legado?.enabled ?? current.legado?.enabled,
        authMode: integrations.legado?.authMode ?? current.legado?.authMode,
        includeEpubMedia: integrations.legado?.includeEpubMedia ?? current.legado?.includeEpubMedia,
      },
    }
    updateIntegrationsSettings(user.id, merged)
    if (merged.legado?.enabled !== true || merged.legado.authMode !== 'accessKey') {
      revokeLegadoAccessKey(user.id)
    }
  }
  if (readingGoals) {
    const merged = { ...getReadingGoalsSettings(user.id), ...readingGoals }
    const normalized: ReadingGoalsConfig = {}
    if (typeof merged.dailyMinutes === 'number') normalized.dailyMinutes = merged.dailyMinutes
    if (typeof merged.weeklyMinutes === 'number') normalized.weeklyMinutes = merged.weeklyMinutes
    if (typeof merged.yearlyBooks === 'number') normalized.yearlyBooks = merged.yearlyBooks
    updateReadingGoalsSettings(user.id, normalized)
  }
  if (trash) {
    const current = getTrashSettings(user.id)
    const merged: TrashSettings = {
      autoCleanDays: trash.autoCleanDays ?? current.autoCleanDays,
      maxTrashBytes: trash.maxTrashBytes ?? current.maxTrashBytes,
      enabled: trash.enabled ?? current.enabled,
    }
    updateTrashSettings(user.id, merged)
  }
  // Echo the merged result, not the request patch: the patch is missing every
  // sibling the merge preserved, so echoing it tells the client less than it
  // already knew.
  return c.json({
    data: {
      ...(getSettings(user.id) ?? {}),
      trash: getTrashSettings(user.id),
      library: getLibrarySettings(user.id),
      profile: getProfileSettings(user.id),
      integrations: getIntegrationsSettings(user.id),
      readingGoals: getReadingGoalsSettings(user.id),
    },
  })
})

export default settingsRoutes

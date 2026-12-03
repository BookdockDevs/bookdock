import { existsSync } from 'node:fs'
import { readFile } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'

import { serveStatic } from '@hono/node-server/serve-static'
import { Hono } from 'hono'
import { compress } from 'hono/compress'

import { READING_SYNC_PROTOCOL_VERSION } from '@bookdock/shared'
import { errorHandler } from './middleware/error'
import { requestContext } from './middleware/request-context'
import { authGuard } from './middleware/auth.guard'
import { tokenCors } from './middleware/token-cors'
import { registerParser } from './formats/registry'
import { EpubParser } from './formats/epub'
import { TxtParser } from './formats/txt'
import authRoutes from './modules/auth/auth.routes'
import usersRoutes from './modules/users/users.routes'
import avatarsRoutes from './modules/avatars/avatars.routes'
import booksRoutes from './modules/books/books.routes'
import bookShareRoutes from './modules/books/book-shares.routes'
import undoRoutes from './modules/undo/undo.routes'
import readerContentRoutes from './modules/books/reader-content.routes'
import legadoRoutes from './modules/books/legado.routes'
import extRoutes from './modules/ext/ext.routes'
import progressRoutes from './modules/progress/progress.routes'
import readingRecordsRoutes from './modules/reading-records/reading-records.routes'
import settingsRoutes from './modules/settings/settings.routes'
import tokensRoutes from './modules/tokens/tokens.routes'
import annotationRoutes from './modules/annotations/annotations.routes'
import activityRoutes from './modules/activity/activity.routes'
import archiveRoutes from './modules/archive/archive.routes'
import readingImportsRoutes from './modules/reading-imports/reading-imports.routes'
import ideaRoutes from './modules/annotations/idea-discussion.routes'
import reviewRoutes from './modules/reviews/reviews.routes'
import notificationRoutes from './modules/notifications/notifications.routes'
import contentFileRoutes from './modules/content-files/content-files.routes'
import librariesRoutes from './modules/libraries/libraries.routes'
import catalogHomeRoutes from './modules/libraries/catalog-home.routes'
import shelvesRoutes from './modules/shelves/shelves.routes'
import tagsRoutes from './modules/tags/tags.routes'
import fontsRoutes from './modules/fonts/fonts.routes'
import readingThemeRoutes from './modules/reading-themes/reading-themes.routes'
import builtinFontsRoutes from './modules/fonts/builtin-fonts.routes'
import replacementRoutes from './modules/replacements/replacements.routes'
import tocRuleRoutes from './modules/toc-rules/toc-rules.routes'
import ttsRoutes from './modules/tts/tts.routes'
import aiRoutes from './modules/ai/ai.routes'
import translationRoutes from './modules/ai/translation.routes'
import dictionariesRoutes from './modules/dictionaries/dictionaries.routes'
import storageConnectionRoutes from './modules/integrations/storage-connection.routes'
import metadataLookupRoutes from './modules/integrations/metadata-lookup.routes'
import personalSourceRoutes from './modules/integrations/personal-source.routes'
import storageBackendRoutes from './modules/integrations/storage-backend.routes'
import webdavRoutes from './modules/integrations/webdav.routes'
import systemRoutes from './modules/system/system.routes'
import internalRoutes from './modules/system/internal.routes'

registerParser(new EpubParser())
registerParser(new TxtParser())

const app = new Hono()

app.onError(errorHandler)

// gzip/br for JSON APIs and static assets. Hono's defaults keep this safe for
// the reader: 206 Range responses, HEAD, and non-compressible types
// (application/epub+zip, images) pass through untouched.
app.use('*', compress())

app.use('/api/v1/*', requestContext())
// Before the guard: a CORS preflight carries no credential and must be answered
// without one. Emits nothing unless the request is a token request.
app.use('/api/v1/*', tokenCors())
app.get('/api/v1/health', (c) => c.json({ data: { ok: true, readingSyncVersion: READING_SYNC_PROTOCOL_VERSION } }))
// Launcher health gate; must stay above the guard, see modules/system/internal.routes.ts
app.route('/api/v1/internal', internalRoutes)

app.use('/api/v1/*', authGuard())

app.route('/api/v1/system', systemRoutes)

app.route('/api/v1/auth', authRoutes)
app.route('/api/v1/users', usersRoutes)
app.route('/api/v1/avatars', avatarsRoutes)
app.route('/api/v1/books', readerContentRoutes)
app.route('/api/v1/books', booksRoutes)
app.route('/api/v1/book-shares', bookShareRoutes)
app.route('/api/v1/undo', undoRoutes)
app.route('/api/v1/legado', legadoRoutes)
app.route('/api/v1/ext', extRoutes)
app.route('/api/v1/progress', progressRoutes)
app.route('/api/v1/reading-records', readingRecordsRoutes)
app.route('/api/v1/settings', settingsRoutes)
app.route('/api/v1/tokens', tokensRoutes)
app.route('/api/v1/annotations', annotationRoutes)
app.route('/api/v1/activity', activityRoutes)
app.route('/api/v1/archive', archiveRoutes)
app.route('/api/v1/reading-imports', readingImportsRoutes)
app.route('/api/v1/ideas', ideaRoutes)
app.route('/api/v1/reviews', reviewRoutes)
app.route('/api/v1/notifications', notificationRoutes)
app.route('/api/v1/content-files', contentFileRoutes)
app.route('/api/v1/libraries', librariesRoutes)
app.route('/api/v1/catalog', catalogHomeRoutes)
app.route('/api/v1/shelves', shelvesRoutes)
app.route('/api/v1/tags', tagsRoutes)
app.route('/api/v1/fonts', fontsRoutes)
app.route('/api/v1/fonts/builtin', builtinFontsRoutes)
app.route('/api/v1/reading-themes', readingThemeRoutes)
app.route('/api/v1/replacements', replacementRoutes)
app.route('/api/v1/toc-rules', tocRuleRoutes)
app.route('/api/v1/tts', ttsRoutes)
app.route('/api/v1/ai', aiRoutes)
app.route('/api/v1/translation', translationRoutes)
app.route('/api/v1/dictionaries', dictionariesRoutes)
app.route('/api/v1/integrations/storage-connections', storageConnectionRoutes)
app.route('/api/v1/integrations/metadata-lookup', metadataLookupRoutes)
app.route('/api/v1/integrations/personal-sources', personalSourceRoutes)
app.route('/api/v1/integrations/storage-backend', storageBackendRoutes)
app.route('/api/v1/integrations/webdav', webdavRoutes)

// Serve the built web client (apps/web/dist) in production. Skipped in dev,
// where the dist directory may not exist and Vite serves the client instead.
// Resolves to the same relative location from both src/ (tsx) and dist/ (node).
// Auto-redirect Kindle devices from root to the dedicated lightweight e-ink reader
app.get('/', async (c, next) => {
  const ua = c.req.header('user-agent') || ''
  if (/Kindle\//i.test(ua) && !c.req.query('desktop')) {
    return c.redirect('/eink')
  }
  return next()
})

const webDist = fileURLToPath(new URL('../../web/dist', import.meta.url))
const webPublic = fileURLToPath(new URL('../../web/public', import.meta.url))

async function getEinkHtml(): Promise<string | null> {
  const distFile = fileURLToPath(new URL('../../web/dist/eink.html', import.meta.url))
  if (existsSync(distFile)) return readFile(distFile, 'utf8')
  const publicFile = fileURLToPath(new URL('../../web/public/eink.html', import.meta.url))
  if (existsSync(publicFile)) return readFile(publicFile, 'utf8')
  return null
}

app.get('/eink', async (c) => {
  const html = await getEinkHtml()
  if (!html) return c.text('E-ink reader asset not found', 404)
  c.header('Cache-Control', 'no-cache')
  return c.html(html)
})

if (!existsSync(webDist) && existsSync(webPublic)) {
  app.use('/eink/*', serveStatic({ root: webPublic }))
  app.use('/foliate-js/*', serveStatic({ root: webPublic }))
}
if (existsSync(webDist)) {
  app.use('/*', async (c, next) => {
    if (c.req.path.startsWith('/api/')) return next()
    if (c.req.path === '/sw.js') {
      c.header('Cache-Control', 'no-cache')
    }
    return serveStatic({ root: webDist })(c, next)
  })
  // SPA fallback: client-side routes (/setup, /books/:id, ...) get index.html;
  // unmatched /api/* keeps Hono's default 404.
  app.get('*', async (c, next) => {
    if (c.req.path.startsWith('/api/')) return next()
    c.header('Cache-Control', 'no-cache')
    return c.html(await readFile(new URL('../../web/dist/index.html', import.meta.url), 'utf8'))
  })
}

export default app

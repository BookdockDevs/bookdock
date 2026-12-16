import { promises as fs } from 'node:fs'
import os from 'node:os'
import path from 'node:path'

import Database from 'better-sqlite3'
import { drizzle } from 'drizzle-orm/better-sqlite3'
import { Hono } from 'hono'
import JSZip from 'jszip'
import { afterAll, beforeAll, describe, expect, it, vi } from 'vitest'

import { dictionaryLookupSchema, dictionaryRulePresets, type DictionaryRulePreset } from '@bookdock/shared'

const state = vi.hoisted(() => ({ directory: '' }))
vi.mock('../../config', () => ({ config: { get dataDir() { return state.directory } } }))
vi.mock('../../db/client', () => ({ getDb: () => db }))

import { errorHandler } from '../../middleware/error'
import { releaseDictionaryReader } from '../../lib/mdict-reader'
import { resetInstanceCache } from '../auth/auth.service'
import routes from './dictionaries.routes'
import { deleteDictionary, dictionaryCandidates, dictionaryResource, importDictionary, listDictionaries, lookupDictionary, reorderDictionaries, restoreDictionaryPresets, updateDictionary } from './dictionaries.service'
import * as transport from './dictionary-request'
import { dictionaryFixture } from './dictionary-fixture'

const sqlite = new Database(':memory:')
const db = drizzle(sqlite)
const mdx = dictionaryFixture({ alias: '@@@LINK=hello', child: '<p>孩子</p>', 'hell-o': '<p>Not the exact word</p>', hello: '<p>你好 <a href="entry://child">child</a><img src="image.png"/><a href="sound://hello.wav">Listen</a></p>', run: '<p>跑</p>', zebra: '<p>斑马</p>' })
const mdd = dictionaryFixture({ '\\hello.wav': Buffer.from('RIFF sample audio'), '\\image.png': Buffer.from([137, 80, 78, 71]), '\\style.css': 'p {color: blue}' }, true)
const files = () => [new File([mdx], 'sample.mdx'), new File([mdd], 'sample.mdd')]
let id: string

beforeAll(async () => {
  state.directory = await fs.mkdtemp(path.join(os.tmpdir(), 'bookdock-dictionary-'))
  sqlite.exec('PRAGMA foreign_keys=ON; CREATE TABLE users(id TEXT PRIMARY KEY); INSERT INTO users VALUES (\'reader\'),(\'other\'),(\'owner\'),(\'member\'); CREATE TABLE settings(id TEXT PRIMARY KEY,user_id TEXT NOT NULL REFERENCES users(id),key TEXT NOT NULL,value TEXT NOT NULL); CREATE UNIQUE INDEX settings_user_key_idx ON settings(user_id,key); CREATE TABLE instance(id TEXT PRIMARY KEY, owner_user_id TEXT, registration_mode TEXT, allow_registration INTEGER NOT NULL DEFAULT 0, allow_guest_access INTEGER NOT NULL DEFAULT 0, upload_max_bytes INTEGER, allow_user_create_library INTEGER NOT NULL DEFAULT 1, allow_user_upload INTEGER NOT NULL DEFAULT 1, allow_user_resource_upload INTEGER NOT NULL DEFAULT 1, storage_backend_enabled INTEGER NOT NULL DEFAULT 0, storage_backend_connection_id TEXT, storage_backend_base_path TEXT NOT NULL DEFAULT \'/Bookdock/storage\', storage_backend_cache_max_mb INTEGER NOT NULL DEFAULT 2048, storage_backend_status TEXT NOT NULL DEFAULT \'disabled\', storage_backend_last_tested_at INTEGER, storage_backend_latency_ms INTEGER, created_at INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL DEFAULT 0);')
})
afterAll(async () => { await releaseDictionaryReader(); sqlite.close(); await fs.rm(state.directory, { recursive: true, force: true }) })

describe('personal dictionaries', () => {
  it('imports and validates a real MDX/MDD binary bundle and deduplicates it', async () => {
    const result = await importDictionary('reader', files())
    id = result.id
    expect(result.name).toBe('Bookdock Test Dictionary')
    expect(result.fileNames).toEqual(['sample.mdx', 'sample.mdd'])
    expect((await importDictionary('reader', files())).id).toBe(id)
    expect(listDictionaries('reader').items.filter((item) => item.kind === 'mdx')).toHaveLength(1)
    expect(listDictionaries('reader').items.filter((item) => item.kind !== 'mdx')).toHaveLength(dictionaryRulePresets.length)
    expect(listDictionaries('reader').items.filter((item) => item.kind !== 'mdx').every((item) => !item.enabled)).toBe(true)
  })
  it('prefers exact headwords over stripped punctuation and follows entry redirects', async () => {
    const found = await lookupDictionary('reader', id, 'hello')
    expect(found.headword).toBe('hello')
    expect(found.html).toContain('你好')
    expect((await lookupDictionary('reader', id, 'alias')).headword).toBe('hello')
    expect((await lookupDictionary('reader', id, 'running')).headword).toBe('run')
    expect((await lookupDictionary('reader', id, 'children')).headword).toBe('child')
    expect((await lookupDictionary('reader', id, 'unmatched')).headword).toBeNull()
    expect(listDictionaries('reader').lastUsedId).toBe(id)
  })
  it('expands embedded MDX style markers and preserves unrecognized markers', async () => {
    const styled = dictionaryFixture({ alias: '@@@LINK=styled', styled: '`1`Word`2``2`definition`3`label`99`literal' }, false, '1\n<b>\n</b>\n2\n<br>\n\n3\n<i>\n</i>\n')
    const imported = await importDictionary('other', [new File([styled], 'styled.mdx')])
    const found = await lookupDictionary('other', imported.id, 'alias')
    expect(found.html).toBe('<b>Word</b><br><br>definition<i>label</i>`99`literal')
    await deleteDictionary('other', imported.id)
  })
  it('reads resource bytes without exposing filesystem paths', async () => {
    expect((await dictionaryResource('reader', id, 'image.png')).bytes).toEqual(Buffer.from([137, 80, 78, 71]))
    expect((await dictionaryResource('reader', id, 'hello.wav')).type).toBe('audio/wav')
    await expect(dictionaryResource('reader', id, '../image.png')).rejects.toMatchObject({ code: 'DICTIONARY_NOT_FOUND' })
    await expect(dictionaryResource('reader', id, 'file:///etc/passwd')).rejects.toMatchObject({ code: 'DICTIONARY_NOT_FOUND' })
  })
  it('imports and serves companion loose CSS files alongside MDX', async () => {
    const cssBundle = [
      new File([mdx], 'styled_dict.mdx'),
      new File(['body { color: red; }'], 'custom.css'),
    ]
    const imported = await importDictionary('reader', cssBundle)
    expect(imported.fileNames).toEqual(['styled_dict.mdx', 'custom.css'])
    const res = await dictionaryResource('reader', imported.id, 'custom.css')
    expect(res.type).toBe('text/css')
    expect(res.bytes.toString('utf8')).toBe('body { color: red; }')
    const lookup = await lookupDictionary('reader', imported.id, 'hello')
    expect(lookup.html).toContain('<link rel="stylesheet" href="custom.css">')
    await deleteDictionary('reader', imported.id)
  })
  it('accepts multipart bundles and serves authenticated lookup and resource responses', async () => {
    const app = new Hono()
    app.onError(errorHandler)
    app.use('*', async (c, next) => { c.set('user', { id: 'reader', username: 'Reader', role: 'member', avatarKey: null }); c.set('guest', false); await next() })
    app.route('/api/v1/dictionaries', routes)
    const form = new FormData()
    files().forEach((file) => form.append('files', file))
    const imported = await app.request('/api/v1/dictionaries', { method: 'POST', body: form })
    expect(imported.status).toBe(201)
    expect((await imported.json()).data.id).toBe(id)
    const found = await app.request(`/api/v1/dictionaries/${id}/lookup?word=hello`)
    expect((await found.json()).data.headword).toBe('hello')
    const resource = await app.request(`/api/v1/dictionaries/${id}/resource?key=image.png`)
    expect(resource.status).toBe(200)
    expect(resource.headers.get('Content-Type')).toBe('image/png')
    expect(resource.headers.get('Content-Security-Policy')).toContain('sandbox')
    expect(new Uint8Array(await resource.arrayBuffer())).toEqual(new Uint8Array([137, 80, 78, 71]))
  })
  it('enforces ownership on all paths and respects disabled dictionaries', async () => {
    expect(listDictionaries('other').items.filter((item) => item.kind === 'mdx')).toEqual([])
    await expect(lookupDictionary('other', id, 'hello')).rejects.toMatchObject({ code: 'DICTIONARY_NOT_FOUND' })
    await expect(dictionaryResource('other', id, 'image.png')).rejects.toMatchObject({ code: 'DICTIONARY_NOT_FOUND' })
    await expect(deleteDictionary('other', id)).rejects.toMatchObject({ code: 'DICTIONARY_NOT_FOUND' })
    expect(() => updateDictionary('other', id, false)).toThrow()
    expect(() => reorderDictionaries('reader', [id, id])).toThrow()
    updateDictionary('reader', id, false)
    await expect(lookupDictionary('reader', id, 'hello')).rejects.toMatchObject({ code: 'DICTIONARY_NOT_FOUND' })
    await expect(dictionaryResource('reader', id, 'image.png')).rejects.toMatchObject({ code: 'DICTIONARY_NOT_FOUND' })
    updateDictionary('reader', id, true)
  })
  it('rejects malformed bundles and leaves no published records', async () => {
    await expect(importDictionary('other', [new File(['not an mdx'], 'bad.mdx')])).rejects.toMatchObject({ code: 'DICTIONARY_INVALID' })
    await expect(importDictionary('other', [new File([mdx], 'sample.mdx'), new File([mdd], 'different.mdd')])).rejects.toMatchObject({ code: 'DICTIONARY_INVALID' })
    expect(listDictionaries('other').items.filter((item) => item.kind === 'mdx')).toEqual([])
    expect(dictionaryLookupSchema.safeParse({ word: 'x'.repeat(501) }).success).toBe(false)
    expect(dictionaryCandidates('“running”')).toContain('run')
  })
  it('rejects guests at the route boundary', async () => {
    const app = new Hono()
    app.onError(errorHandler)
    app.use('*', async (c, next) => { c.set('user', null); c.set('guest', true); await next() })
    app.route('/api/v1/dictionaries', routes)
    for (const endpoint of ['', '/rules/presets', `/${id}/lookup?word=hello`, `/${id}/resource?key=image.png`]) expect((await app.request('/api/v1/dictionaries' + endpoint)).status).toBe(401)
  })
  it('supports renaming and instance-scope sharing', async () => {
    const imported = await importDictionary('owner', files())
    expect(imported.scope).toBe('user')
    expect(imported.mine).toBe(true)

    // Member cannot change scope
    expect(() => updateDictionary('member', 'member', imported.id, { scope: 'instance' })).toThrow()

    // Owner renames and sets scope to instance
    const updated = updateDictionary('owner', 'owner', imported.id, { name: 'Shared Oxford', scope: 'instance' })
    const ownerItem = updated.items.find((item) => item.id === imported.id)!
    expect(ownerItem.name).toBe('Shared Oxford')
    expect(ownerItem.scope).toBe('instance')

    // Member now sees the instance dictionary
    const memberList = listDictionaries('member')
    const memberShared = memberList.items.find((item) => item.id === imported.id)!
    expect(memberShared).toBeDefined()
    expect(memberShared.name).toBe('Shared Oxford')
    expect(memberShared.scope).toBe('instance')
    expect(memberShared.mine).toBe(false)

    // Member can look up word from instance dictionary
    const lookupResult = await lookupDictionary('member', imported.id, 'hello')
    expect(lookupResult.headword).toBe('hello')

    // Member can rename it locally (even if scope: 'instance' is passed unchanged)
    const memberRenamed = updateDictionary('member', 'member', imported.id, { name: 'Member Local Name', scope: 'instance' })
    expect(memberRenamed.items.find((item) => item.id === imported.id)!.name).toBe('Member Local Name')
    expect(listDictionaries('owner').items.find((item) => item.id === imported.id)!.name).toBe('Shared Oxford')

    // Member cannot change scope of instance dictionary
    expect(() => updateDictionary('member', 'member', imported.id, { scope: 'user' })).toThrow()

    // Member can disable it independently without disabling it for owner
    updateDictionary('member', 'member', imported.id, { enabled: false })
    expect(listDictionaries('member').items.find((item) => item.id === imported.id)!.enabled).toBe(false)
    expect(listDictionaries('owner').items.find((item) => item.id === imported.id)!.enabled).toBe(true)

    // Member cannot delete instance dictionary
    await expect(deleteDictionary('member', 'member', imported.id)).rejects.toMatchObject({ code: 'FORBIDDEN' })

    // Owner can delete instance dictionary
    await deleteDictionary('owner', 'owner', imported.id)
    expect(listDictionaries('member').items.find((item) => item.id === imported.id)).toBeUndefined()
  })
  it('deletes the bundle and clears its remembered selection', async () => {
    await deleteDictionary('reader', id)
    const remaining = listDictionaries('reader')
    expect(remaining.items.find((item) => item.id === id)).toBeUndefined()
    expect(remaining.lastUsedId).toBeNull()
    await expect(fs.stat(path.join(state.directory, 'dictionaries', 'reader', id))).rejects.toMatchObject({ code: 'ENOENT' })
    await expect(lookupDictionary('reader', id, 'hello')).rejects.toMatchObject({ code: 'DICTIONARY_NOT_FOUND' })
  })
  it('keeps deleted built-in presets absent until explicit restore', async () => {
    const initial = listDictionaries('member')
    expect(initial.restoreAvailable).toBe(false)
    const firstPreset = initial.items.find((item) => 'presetId' in item && item.presetId)!
    await deleteDictionary('member', 'member', firstPreset.id)
    const afterDelete = listDictionaries('member')
    expect(afterDelete.restoreAvailable).toBe(true)
    expect(afterDelete.items).toHaveLength(initial.items.length - 1)
    const restored = restoreDictionaryPresets('member')
    expect(restored.restoreAvailable).toBe(false)
    expect(restored.items).toHaveLength(initial.items.length)
  })
  it('imports more dictionaries than the retired count limit allowed', async () => {
    for (let index = 0; index < 21; index++) {
      const bytes = dictionaryFixture({ [`word${index}`]: `<p>释义 ${index}</p>` })
      const imported = await importDictionary('other', [new File([bytes], `dict${index}.mdx`)])
      expect(imported.id).toBeDefined()
    }
    expect(listDictionaries('other').items.length).toBeGreaterThanOrEqual(21)
    const items = listDictionaries('other').items.filter((item) => item.mine)
    await Promise.all(items.map((item) => deleteDictionary('other', item.id)))
    expect(listDictionaries('other').items.filter((item) => item.mine)).toEqual([])
  }, 120_000)
  it('gates member imports behind allowUserResourceUpload while the owner stays exempt', async () => {
    sqlite.exec("INSERT INTO instance(id, owner_user_id, allow_user_resource_upload) VALUES ('instance', 'owner', 0)")
    resetInstanceCache()

    const memberApp = new Hono()
    memberApp.onError(errorHandler)
    memberApp.use('*', async (c, next) => { c.set('user', { id: 'reader', username: 'Reader', role: 'member', avatarKey: null }); c.set('guest', false); await next() })
    memberApp.route('/api/v1/dictionaries', routes)
    const memberForm = new FormData()
    files().forEach((file) => memberForm.append('files', file))
    const denied = await memberApp.request('/api/v1/dictionaries', { method: 'POST', body: memberForm })
    expect(denied.status).toBe(403)
    expect(((await denied.json()) as { error: { code: string } }).error.code).toBe('FORBIDDEN')

    const ownerApp = new Hono()
    ownerApp.onError(errorHandler)
    ownerApp.use('*', async (c, next) => { c.set('user', { id: 'owner', username: 'Owner', role: 'owner', avatarKey: null }); c.set('guest', false); await next() })
    ownerApp.route('/api/v1/dictionaries', routes)
    const ownerForm = new FormData()
    files().forEach((file) => ownerForm.append('files', file))
    const allowed = await ownerApp.request('/api/v1/dictionaries', { method: 'POST', body: ownerForm })
    expect(allowed.status).toBe(201)

    sqlite.exec("DELETE FROM instance")
    resetInstanceCache()
    await deleteDictionary('owner', 'owner', ((await allowed.json()) as { data: { id: string } }).data.id)
  })
  it('exports single-file dictionary directly and multi-file or batch dictionaries as zip', async () => {
    const singleMdx = dictionaryFixture({ alpha: '<p>A</p>' })
    const single = await importDictionary('reader', [new File([singleMdx], 'single.mdx')])
    const multiMdx = dictionaryFixture({ beta: '<p>B</p>' })
    const multi = await importDictionary('reader', [
      new File([multiMdx], 'multi.mdx'),
      new File(['body { color: red; }'], 'multi.css'),
    ])

    const app = new Hono()
    app.onError(errorHandler)
    app.use('*', async (c, next) => { c.set('user', { id: 'reader', username: 'Reader', role: 'member', avatarKey: null }); c.set('guest', false); await next() })
    app.route('/api/v1/dictionaries', routes)

    // Single-file dictionary downloads directly without wrapping in a zip
    const singleRes = await app.request(`/api/v1/dictionaries/${single.id}/export`)
    expect(singleRes.status).toBe(200)
    expect(singleRes.headers.get('Content-Disposition')).toContain('single.mdx')
    expect(Buffer.from(await singleRes.arrayBuffer()).equals(singleMdx)).toBe(true)

    // Multi-file dictionary packs into <name>.zip
    const multiRes = await app.request(`/api/v1/dictionaries/${multi.id}/export`)
    expect(multiRes.status).toBe(200)
    expect(multiRes.headers.get('Content-Type')).toBe('application/zip')
    expect(multiRes.headers.get('Content-Disposition')).toContain(`${multi.name}.zip`)
    const multiZip = await JSZip.loadAsync(Buffer.from(await multiRes.arrayBuffer()))
    expect(Object.keys(multiZip.files).sort()).toEqual(['multi.css', 'multi.mdx'])

    // Batch export packs each dictionary in its own folder
    const batchRes = await app.request('/api/v1/dictionaries/export', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ ids: [single.id, multi.id] }),
    })
    expect(batchRes.status).toBe(200)
    expect(batchRes.headers.get('Content-Type')).toBe('application/zip')
    expect(batchRes.headers.get('Content-Disposition')).toContain('bookdock-dictionaries.zip')
    const batchZip = await JSZip.loadAsync(Buffer.from(await batchRes.arrayBuffer()))
    expect(Object.keys(batchZip.files).filter((n) => !n.endsWith('/')).sort()).toEqual([
      `${multi.name} (2)/multi.css`,
      `${multi.name} (2)/multi.mdx`,
      `${single.name}/single.mdx`,
    ])

    await deleteDictionary('reader', single.id)
    await deleteDictionary('reader', multi.id)
  })
  it.runIf(Boolean(process.env.BOOKDOCK_TEST_MDX))('imports and queries an explicitly supplied real MDX using disposable data', async () => {
    const filePath = process.env.BOOKDOCK_TEST_MDX!
    const bytes = await fs.readFile(filePath)
    const imported = await importDictionary('other', [new File([bytes], path.basename(filePath))])
    expect((await lookupDictionary('other', imported.id, 'hello')).headword).toBe('hello')
    expect((await lookupDictionary('other', imported.id, 'running')).headword).toBe('running')
    const dkny = await lookupDictionary('other', imported.id, 'DKNY')
    expect(dkny.html).toContain('Donna Karan New York')
    expect(dkny.html).toContain('<b style="font-size:180%;">dkny</b>')
    expect(dkny.html).not.toMatch(/`[1-4]`/)
    await deleteDictionary('other', imported.id)
  })
})

describe('dictionary rules', () => {
  function client(userId: string) {
    const app = new Hono()
    app.onError(errorHandler)
    app.use('*', async (c, next) => {
      c.set('user', { id: userId, username: userId, role: userId === 'owner' ? 'owner' : 'member', avatarKey: null })
      c.set('guest', false)
      await next()
    })
    app.route('/', routes)
    return (path: string, body?: unknown, method = body === undefined ? 'GET' : 'POST') =>
      app.request(path, { method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })
  }
  const owner = client('owner')
  const member = client('member')
  const rule = {
    kind: 'online',
    request: { method: 'GET', url: 'https://example.org/word/{{word}}' },
    extract: { mode: 'css', sections: [{ selector: '.def', remove: ['.ad'] }, { selector: 'aside', title: '<Examples>', limit: 1 }] },
  }
  const file = { version: 1, name: 'Example', rule }

  it('browses presets without installing them and imports independent editable copies', async () => {
    const before = listDictionaries('member')
    const catalog = async (): Promise<DictionaryRulePreset[]> => (await (await member('/rules/presets')).json()).data
    const presets = await catalog()
    expect(new Set(presets.map((preset) => preset.id)).size).toBe(presets.length)
    expect(listDictionaries('member')).toEqual(before)
    const files = presets.map((preset) => preset.file)
    const imported = await member('/rules/import', files)
    expect(imported.status).toBe(201)
    const { data: items } = await imported.json()
    expect(items).toHaveLength(files.length)
    for (const item of items) {
      expect(item).toMatchObject({ enabled: false, mine: true, scope: 'user' })
    }
    const copy = items.find((item: { kind: string }) => item.kind === 'online')
    expect((await member('/' + copy.id, { rule, revision: copy.revision, name: 'Personal' }, 'PATCH')).status).toBe(200)
    expect(await (await member('/' + copy.id + '/export')).json()).toEqual({ ...file, name: 'Personal' })
    for (const item of items) await deleteDictionary('member', item.id)
    expect(await catalog()).toEqual(presets)
    expect(listDictionaries('member')).toEqual(before)
  })

  it('pins sharing consent to the displayed revision and never exposes shared configuration', async () => {
    const fetch = vi.spyOn(transport, 'requestDictionary').mockResolvedValue(
      '<div class="def" onclick="evil()"><script>evil()</script><b>hello</b><a href="/evil">world</a><img src="evil"><div class="ad">ad</div></div><aside>test</aside><aside>skip</aside>',
    )
    try {
      const created = await (await owner('/rules', file)).json()
      const { id, revision } = created.data
      expect(created.data).toMatchObject({ enabled: false, domain: 'example.org', kind: 'online' })
      expect(created.data).not.toHaveProperty('rule')
      expect((await (await owner('/library')).json()).data.rules[id]).toEqual({ ...file, revision })
      expect((await member('/' + id + '/rule')).status).toBe(404)
      expect((await owner('/' + id, { scope: 'instance', enabled: true, revision }, 'PATCH')).status).toBe(200)
      expect(listDictionaries('member').items.find((item) => item.id === id)?.enabled).toBe(false)
      expect((await (await member('/library')).json()).data.rules[id]).toBeUndefined()
      expect((await member('/' + id + '/rule')).status).toBe(404)
      expect((await member('/' + id + '/export')).status).toBe(403)
      expect((await member('/export', { ids: [id] })).status).toBe(403)
      expect((await member('/' + id, { rule, revision }, 'PATCH')).status).toBe(403)
      expect((await member('/' + id, { enabled: true }, 'PATCH')).status).toBe(409)
      const lookup = () => member('/' + id + '/lookup', { word: 'a/b?', revision })
      expect((await lookup()).status).toBe(404)
      expect((await member('/' + id, { enabled: true, revision }, 'PATCH')).status).toBe(200)
      expect((await member('/' + id + '/lookup?word=hello')).status).toBe(404)
      expect((await member('/' + id + '/resource?key=image.png')).status).toBe(404)
      expect(fetch).not.toHaveBeenCalled()
      const response = await (await lookup()).json()
      expect(response.data).toMatchObject({
        status: 'matched', mode: 'inline', externalUrl: 'https://example.org/word/a%2Fb%3F',
        html: '<div><b>hello</b>world</div><h3>&lt;Examples&gt;</h3>test',
      })
      expect(fetch).toHaveBeenCalledTimes(1)
      expect(listDictionaries('member').lastUsedId).toBe(id)
      const changed = { ...rule, request: { method: 'GET', url: 'https://other.example/?q={{word}}' } }
      expect((await owner('/' + id, { rule: changed, revision }, 'PATCH')).status).toBe(200)
      expect((await lookup()).status).toBe(404)
      expect((await member('/' + id, { enabled: true, revision }, 'PATCH')).status).toBe(409)
      expect(fetch).toHaveBeenCalledTimes(1)
      await deleteDictionary('owner', id)
    } finally { fetch.mockRestore() }
  })

  it('previews encoded form requests, JSON arrays, empty results and malformed responses without saving preferences', async () => {
    const fetch = vi.spyOn(transport, 'requestDictionary').mockResolvedValueOnce('{"data":[{"text":"<img>"},{"text":"two"},{"text":"skip"}]}')
      .mockResolvedValueOnce('{}').mockResolvedValueOnce('invalid')
    const before = listDictionaries('member')
    const preview = () => member('/rules/test', {
      word: 'a & b', rule: {
        kind: 'online', request: { method: 'POST', url: 'https://example.org/search', body: 'q={{word}}' },
        extract: { mode: 'json', sections: [{ path: 'data.*.text', limit: 2 }] },
      },
    })
    try {
      expect((await (await preview()).json()).data).toMatchObject({ html: '<p>&lt;img&gt;</p><p>two</p>', elapsedMs: expect.any(Number) })
      expect(fetch.mock.calls[0]?.[2]).toBe('q=a%20%26%20b')
      expect((await (await preview()).json()).data.status).toBe('unmatched')
      expect((await preview()).status).toBe(422)
      expect(listDictionaries('member')).toEqual(before)
    } finally { fetch.mockRestore() }
  })

  it('round-trips an external rule and supports mixed archives without requesting the destination', async () => {
    const reader = client('reader')
    const external = { ...file, rule: { kind: 'external', url: 'https://example.org/?q={{word}}' } }
    const before = listDictionaries('reader')
    expect((await reader('/rules/import', [external, { ...file, version: 2 }])).status).toBe(400)
    expect(listDictionaries('reader')).toEqual(before)
    const [item] = (await (await reader('/rules/import', [external])).json()).data
    expect((await reader('/' + item.id, { scope: 'instance' }, 'PATCH')).status).toBe(403)
    expect((await reader('/' + item.id, { enabled: true }, 'PATCH')).status).toBe(200)
    const result = await reader('/' + item.id + '/lookup', { word: 'a&b', revision: item.revision })
    expect((await result.json()).data).toEqual({ mode: 'external', query: 'a&b', externalUrl: 'https://example.org/?q=a%26b' })
    expect(await (await reader('/' + item.id + '/export')).json()).toEqual(external)
    const mdxItem = await importDictionary('reader', files())
    const batch = await reader('/export', { ids: [mdxItem.id, item.id] })
    const archive = await JSZip.loadAsync(await batch.arrayBuffer())
    expect(JSON.parse(await archive.file('Example/rule.json')!.async('string'))).toEqual(external)
    expect(archive.file(/\.mdx$/)).toHaveLength(1)
    await deleteDictionary('reader', item.id)
  })

  it('rejects unsafe templates, headers and non-public destinations', async () => {
    for (const url of ['http://example.org/', 'https://127.0.0.1/', 'https://user@example.org/', 'https://example.org:8080/', 'https://{{word}}.example.org/']) {
      expect((await member('/rules', { ...file, rule: { kind: 'external', url: url + '{{word}}' } })).status).toBe(400)
    }
    const request = { ...rule.request, headers: { cookie: 'secret' } }
    expect((await member('/rules', { ...file, rule: { ...rule, request } })).status).toBe(400)
    for (const ip of ['127.0.0.1', '10.0.0.1', '169.254.169.254', '100.64.0.1', '192.168.1.1', '224.0.0.1']) {
      expect(transport.isPublicDictionaryAddress(ip, 4)).toBe(false)
    }
    for (const ip of ['::ffff:7f00:1', '::1', 'fc00::1', 'fe80::1', '2002:7f00:1::']) {
      expect(transport.isPublicDictionaryAddress(ip, 6)).toBe(false)
    }
    expect(transport.isPublicDictionaryAddress('8.8.8.8', 4)).toBe(true)
  })
})

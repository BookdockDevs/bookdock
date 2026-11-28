import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

import Database from 'better-sqlite3'
import { drizzle } from 'drizzle-orm/better-sqlite3'
import { migrateBeforeBookRetirement as migrate, migrateBeforeBookRetirementIncluding } from './migration-stage'
import { readMigrationFiles } from 'drizzle-orm/migrator'
import { migrate as migrateAll } from 'drizzle-orm/better-sqlite3/migrator'
import { describe, expect, it } from 'vitest'

import * as schema from './legacy-test-schema'
import { repairBookmarkFields, repairIdeaStyle } from './legacy-book-repairs'
import { reconcileConsolidatedMigrationLedger, repairBookmarkContextSchema, repairLegacyTextReplacementSchema, repairLibraryBooksDeletedAt, repairLibraryInvitesSchema, retargetBookIdReferences } from './client'

const migrationsDir = path.join(path.dirname(fileURLToPath(import.meta.url)), 'migrations')
const baselineFile = path.join(migrationsDir, '0000_baseline.sql')
const releaseMigrationFile = path.join(migrationsDir, '0001_release_0_2_1.sql')
const replacementMigrationFile = path.join(migrationsDir, '0002_text_replacements.sql')
const replacementScopeMigrationFile = path.join(migrationsDir, '0003_text_replacement_scope.sql')
const legadoAccessKeyMigrationFile = path.join(migrationsDir, '0004_legado_access_keys.sql')
const accessTokenMigrationFile = path.join(migrationsDir, '0005_access_tokens.sql')
const annotationChapterHrefMigrationFile = path.join(migrationsDir, '0006_annotation_chapter_href.sql')
const librarySortTimestampsMigrationFile = path.join(migrationsDir, '0007_library_sort_timestamps.sql')
const libraryFoundationMigrationFile = path.join(migrationsDir, '0008_library_foundation.sql')
const readingEntitiesMigrationFile = path.join(migrationsDir, '0009_reading_entities.sql')
const listingGuestReadableMigrationFile = path.join(migrationsDir, '0020_listing_guest_readable.sql')
const sharedWorkPinMigrationFile = path.join(migrationsDir, '0028_shared_work_pin.sql')

function applyBaseline(sqlite: Database.Database) {
  const sql = fs.readFileSync(baselineFile, 'utf8')
  for (const statement of sql.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
    sqlite.exec(statement)
  }
}

function applyReleaseMigration(sqlite: Database.Database) {
  const sql = fs.readFileSync(releaseMigrationFile, 'utf8')
  for (const statement of sql.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
    sqlite.exec(statement)
  }
}

function applyReplacementMigration(sqlite: Database.Database) {
  const sql = fs.readFileSync(replacementMigrationFile, 'utf8')
  for (const statement of sql.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
    sqlite.exec(statement)
  }
}

function applyReplacementScopeMigration(sqlite: Database.Database) {
  const sql = fs.readFileSync(replacementScopeMigrationFile, 'utf8')
  for (const statement of sql.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
    sqlite.exec(statement)
  }
}

/**
 * Apply the whole chain except the migration named by `before`, so a test can
 * stand up a database in the exact state an instance was on before that
 * release. `readMigrationFiles` is the same source `migrate` uses, so the
 * order and the statements cannot drift apart.
 */
/**
 * Migrate a database only as far as `before`, using drizzle's own migrator on a
 * trimmed copy of the journal. Hand-applying the .sql files would re-implement
 * statement splitting (trigger bodies contain their own semicolons) and could
 * quietly diverge from what actually runs on boot.
 */
function migrateUpTo(db: ReturnType<typeof drizzle<typeof schema>>, before: string) {
  const scratch = fs.mkdtempSync(path.join(os.tmpdir(), 'bd-migrations-'))
  try {
    // meta/ carries drizzle's snapshots, which the migrator only needs for
    // hashing new files; only the .sql files and the journal have to be real.
    fs.mkdirSync(path.join(scratch, 'meta'), { recursive: true })
    for (const name of fs.readdirSync(migrationsDir).filter((n) => n.endsWith('.sql'))) {
      fs.copyFileSync(path.join(migrationsDir, name), path.join(scratch, name))
    }
    fs.copyFileSync(path.join(migrationsDir, 'meta', '_journal.json'), path.join(scratch, 'meta', '_journal.json'))
    const journalPath = path.join(scratch, 'meta', '_journal.json')
    const journal = JSON.parse(fs.readFileSync(journalPath, 'utf8')) as { entries: Array<{ tag: string }> }
    const cutoff = journal.entries.findIndex((entry) => entry.tag === before)
    if (cutoff < 0) throw new Error(`migration not found: ${before}`)
    journal.entries = journal.entries.slice(0, cutoff)
    fs.writeFileSync(journalPath, JSON.stringify(journal, null, 2))
    migrate(db, { migrationsFolder: scratch })
  } finally {
    fs.rmSync(scratch, { recursive: true, force: true })
  }
}

function migrateAllUpTo(db: ReturnType<typeof drizzle<typeof schema>>, before: string) {
  const scratch = fs.mkdtempSync(path.join(os.tmpdir(), 'bd-migrations-all-'))
  try {
    fs.mkdirSync(path.join(scratch, 'meta'), { recursive: true })
    for (const name of fs.readdirSync(migrationsDir).filter((n) => n.endsWith('.sql'))) {
      fs.copyFileSync(path.join(migrationsDir, name), path.join(scratch, name))
    }
    fs.copyFileSync(path.join(migrationsDir, 'meta', '_journal.json'), path.join(scratch, 'meta', '_journal.json'))
    const journalPath = path.join(scratch, 'meta', '_journal.json')
    const journal = JSON.parse(fs.readFileSync(journalPath, 'utf8')) as { entries: Array<{ tag: string }> }
    const cutoff = journal.entries.findIndex((entry) => entry.tag === before)
    if (cutoff < 0) throw new Error(`migration not found: ${before}`)
    journal.entries = journal.entries.slice(0, cutoff)
    fs.writeFileSync(journalPath, JSON.stringify(journal, null, 2))
    migrateAll(db, { migrationsFolder: scratch })
  } finally {
    fs.rmSync(scratch, { recursive: true, force: true })
  }
}

function applyLegadoAccessKeyMigration(sqlite: Database.Database) {
  const sql = fs.readFileSync(legadoAccessKeyMigrationFile, 'utf8')
  for (const statement of sql.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
    sqlite.exec(statement)
  }
}

it('adds book download links to a pre-sharing database without changing existing content', () => {
  const sqlite = new Database(':memory:')
  try {
    sqlite.pragma('foreign_keys = ON')
    const db = drizzle(sqlite, { schema })
    migrate(db, { migrationsFolder: migrationsDir })
    retargetBookIdReferences(db)
    migrateAllUpTo(db, '0070_book_share_links')
    sqlite.exec(`
      INSERT INTO users (id, username, created_at) VALUES ('u', 'reader', 1);
      INSERT INTO libraries (id, user_id, type, name, created_at, updated_at)
        VALUES ('l', 'u', 'private', 'Books', 1, 1);
      INSERT INTO library_books (id, library_id, user_id, title, created_at, updated_at)
        VALUES ('w', 'l', 'u', 'My book', 1, 1);
      INSERT INTO book_versions (id, format, size, created_at, updated_at) VALUES ('v', 'txt', 1, 1, 1);
      INSERT INTO content_revisions (id, book_version_id, revision_no, blob_key, size, created_at)
        VALUES ('r', 'v', 1, 'file.epub', 1, 1);
      INSERT INTO library_book_versions (id, library_id, library_book_id, book_version_id, kind, created_at, updated_at)
        VALUES ('s', 'l', 'w', 'v', 'personal', 1, 1);
    `)
    migrateAll(db, { migrationsFolder: migrationsDir })
    expect(sqlite.prepare('SELECT title FROM library_books WHERE id = ?').get('w')).toEqual({ title: 'My book' })
    expect(sqlite.prepare('SELECT blob_key FROM content_revisions WHERE id = ?').get('r')).toEqual({ blob_key: 'file.epub' })
    expect(sqlite.prepare('SELECT * FROM book_share_links').all()).toEqual([])
    expect(sqlite.prepare('PRAGMA foreign_key_check').all()).toEqual([])
  } finally {
    sqlite.close()
  }
})

it.each(['fresh', 'replay'])('preserves idea creation receipts on %s migration', (mode) => {
  const sqlite = new Database(':memory:')
  try {
    sqlite.pragma('foreign_keys = ON')
    const db = drizzle(sqlite, { schema })
    migrate(db, { migrationsFolder: migrationsDir })
    retargetBookIdReferences(db)
    if (mode === 'replay') {
      migrateAllUpTo(db, '0072_idea_create_receipts')
      sqlite.exec(fs.readFileSync(path.join(migrationsDir, '0072_idea_create_receipts.sql'), 'utf8'))
      sqlite.exec(`
        INSERT INTO users (id, username, created_at) VALUES ('receipt-user', 'reader', 1);
        INSERT INTO book_versions (id, format, size, created_at, updated_at) VALUES ('receipt-book', 'txt', 1, 1, 1);
        INSERT INTO idea_create_receipts VALUES ('receipt-user', 'request', 'receipt-book', 'digest', 'idea');
      `)
    }
    migrateAll(db, { migrationsFolder: migrationsDir })
    expect(sqlite.prepare('SELECT idea_id FROM idea_create_receipts').all()).toEqual(mode === 'replay' ? [{ idea_id: 'idea' }] : [])
    expect(sqlite.prepare('PRAGMA index_info(idea_create_receipts_book_idx)').all()).toMatchObject([{ name: 'book_version_id' }])
    expect(sqlite.prepare('PRAGMA foreign_key_check').all()).toEqual([])
  } finally {
    sqlite.close()
  }
})

it.each(['fresh', 'upgrade'])('scopes annotation CFIs to the revision on a %s database', (mode) => {
  const sqlite = new Database(':memory:')
  try {
    sqlite.pragma('foreign_keys = ON')
    const db = drizzle(sqlite, { schema })
    migrate(db, { migrationsFolder: migrationsDir })
    retargetBookIdReferences(db)
    if (mode === 'upgrade') migrateAllUpTo(db, '0071_annotation_revision_cfi')
    else migrateAll(db, { migrationsFolder: migrationsDir })
    sqlite.exec(`
      INSERT INTO users (id, username, created_at) VALUES ('u', 'reader', 1);
      INSERT INTO book_versions (id, format, size, created_at, updated_at) VALUES ('v', 'txt', 1, 1, 1);
    `)
    const names = [['bookmarks', 'cfi'], ['highlights', 'cfi_range']] as const
    for (const [table, cfi] of names) {
      const insert = sqlite.prepare(`INSERT INTO ${table} (id, user_id, book_version_id, revision_id, ${cfi}, created_at, updated_at)
        VALUES (?, 'u', 'v', ?, ?, 1, 1)`)
      insert.run('first', 'r1', 'same-cfi')
      insert.run('legacy', null, 'legacy-cfi')
    }
    if (mode === 'upgrade') migrateAll(db, { migrationsFolder: migrationsDir })
    for (const [table, cfi] of names) {
      const insert = sqlite.prepare(`INSERT INTO ${table} (id, user_id, book_version_id, revision_id, ${cfi}, created_at, updated_at)
        VALUES (?, 'u', 'v', ?, ?, 1, 1)`)
      insert.run('second', 'r2', 'same-cfi')
      expect(() => insert.run('duplicate', 'r2', 'same-cfi')).toThrow(/UNIQUE/)
      expect(() => insert.run('legacy-duplicate', null, 'legacy-cfi')).toThrow(/UNIQUE/)
      expect(sqlite.prepare(`SELECT id FROM ${table} ORDER BY id`).all()).toEqual([
        { id: 'first' }, { id: 'legacy' }, { id: 'second' },
      ])
    }
    expect(sqlite.prepare('PRAGMA foreign_key_check').all()).toEqual([])
  } finally {
    sqlite.close()
  }
})

function applyAccessTokenMigration(sqlite: Database.Database) {
  const sql = fs.readFileSync(accessTokenMigrationFile, 'utf8')
  for (const statement of sql.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
    sqlite.exec(statement)
  }
}

function applyAnnotationChapterHrefMigration(sqlite: Database.Database) {
  const sql = fs.readFileSync(annotationChapterHrefMigrationFile, 'utf8')
  for (const statement of sql.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
    sqlite.exec(statement)
  }
}

function applyLibrarySortTimestampsMigration(sqlite: Database.Database) {
  const sql = fs.readFileSync(librarySortTimestampsMigrationFile, 'utf8')
  for (const statement of sql.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
    sqlite.exec(statement)
  }
}

function applyLibraryFoundationMigration(sqlite: Database.Database) {
  const sql = fs.readFileSync(libraryFoundationMigrationFile, 'utf8')
  for (const statement of sql.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
    sqlite.exec(statement)
  }
}

function applyReadingEntitiesMigration(sqlite: Database.Database) {
  const sql = fs.readFileSync(readingEntitiesMigrationFile, 'utf8')
  for (const statement of sql.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
    sqlite.exec(statement)
  }
}

const bookVersionRefsMigrationFile = path.join(migrationsDir, '0010_book_version_refs.sql')
const revisionMetaMigrationFile = path.join(migrationsDir, '0011_revision_meta.sql')
const versionPinMigrationFile = path.join(migrationsDir, '0012_version_pin.sql')
const categoryPinMigrationFile = path.join(migrationsDir, '0013_category_pin.sql')
const annotationDedupMigrationFile = path.join(migrationsDir, '0015_annotation_dedup.sql')

function applyBookVersionRefsMigration(sqlite: Database.Database) {
  const sql = fs.readFileSync(bookVersionRefsMigrationFile, 'utf8')
  for (const statement of sql.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
    sqlite.exec(statement)
  }
}

function applyRevisionMetaMigration(sqlite: Database.Database) {
  const sql = fs.readFileSync(revisionMetaMigrationFile, 'utf8')
  for (const statement of sql.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
    sqlite.exec(statement)
  }
}

function applyVersionPinMigration(sqlite: Database.Database) {
  const sql = fs.readFileSync(versionPinMigrationFile, 'utf8')
  for (const statement of sql.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
    sqlite.exec(statement)
  }
}

function applyCategoryPinMigration(sqlite: Database.Database) {
  const sql = fs.readFileSync(categoryPinMigrationFile, 'utf8')
  for (const statement of sql.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
    sqlite.exec(statement)
  }
}

function applyAnnotationDedupMigration(sqlite: Database.Database) {
  const sql = fs.readFileSync(annotationDedupMigrationFile, 'utf8')
  for (const statement of sql.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
    sqlite.exec(statement)
  }
}

describe('database baseline', () => {
  it('creates the current schema without removed tables', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')

    applyBaseline(sqlite)

    const tables = sqlite
      .prepare("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'")
      .all() as { name: string }[]
    const tableNames = tables.map((table) => table.name)

    expect(tableNames).toEqual(expect.arrayContaining([
      'users',
      'books',
      'settings',
      'annotations',
      'tts_services',
      'ai_threads',
      'ai_messages',
      'ai_chunks',
      'ai_chunks_fts',
    ]))
    expect(tableNames).not.toEqual(expect.arrayContaining(['book_shelves', 'reading_progress', 'tts_configs']))

    sqlite.close()
  })

  it('keeps the lexical index synchronized through its triggers', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    applyBaseline(sqlite)

    sqlite.exec(`
      INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1);
      INSERT INTO books (id, user_id, title, format, file_path, size, created_at, updated_at)
        VALUES ('b1', 'u1', 'B1', 'txt', 'k1', 1, 1, 1);
      INSERT INTO ai_book_indexes (id, user_id, book_id, source_version, status, created_at, updated_at)
        VALUES ('i1', 'u1', 'b1', 'v1', 'ready', 1, 1);
      INSERT INTO ai_chunks (id, user_id, index_id, book_id, chapter_index, chapter_id, chapter_title, start_offset, end_offset, text, created_at)
        VALUES ('c1', 'u1', 'i1', 'b1', 0, 'ch1', 'Chapter 1', 0, 10, 'first text', 1);
    `)
    expect(sqlite.prepare('SELECT text FROM ai_chunks_fts WHERE chunk_id = ?').get('c1')).toEqual({ text: 'first text' })

    sqlite.exec("UPDATE ai_chunks SET text = 'updated text' WHERE id = 'c1'")
    expect(sqlite.prepare('SELECT text FROM ai_chunks_fts WHERE chunk_id = ?').get('c1')).toEqual({ text: 'updated text' })

    sqlite.exec("DELETE FROM ai_chunks WHERE id = 'c1'")
    expect(sqlite.prepare('SELECT text FROM ai_chunks_fts WHERE chunk_id = ?').all('c1')).toHaveLength(0)

    sqlite.close()
  })
})

describe('content revision map retention', () => {
  it('keeps source provenance after source pruning and cascades maps with the target or version', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    const db = drizzle(sqlite, { schema })
    migrateBeforeBookRetirementIncluding(db, { migrationsFolder: migrationsDir }, ['0057_content_editor'])
    sqlite.prepare("INSERT INTO book_versions (id, format, size, created_at, updated_at) VALUES (?, 'txt', 1, 1, 1)").run('version')
    sqlite.prepare("INSERT INTO content_revisions (id, book_version_id, revision_no, blob_key, size, chapter_count, meta, created_at) VALUES (?, 'version', 1, 'one', 1, 0, '{}', 1), (?, 'version', 2, 'two', 1, 0, '{}', 2)").run('source', 'target')
    sqlite.prepare("INSERT INTO content_revision_maps (id, book_version_id, source_revision_id, target_revision_id, segments, created_at) VALUES ('map-source', 'version', 'source', 'target', '[]', 2)").run()

    sqlite.prepare("DELETE FROM content_revisions WHERE id = 'source'").run()
    expect(sqlite.prepare("SELECT source_revision_id FROM content_revision_maps WHERE id = 'map-source'").get()).toEqual({ source_revision_id: 'source' })
    sqlite.prepare("DELETE FROM content_revisions WHERE id = 'target'").run()
    expect(sqlite.prepare("SELECT id FROM content_revision_maps").all()).toEqual([])

    sqlite.prepare("INSERT INTO content_revisions (id, book_version_id, revision_no, blob_key, size, chapter_count, meta, created_at) VALUES ('target-2', 'version', 3, 'three', 1, 0, '{}', 3)").run()
    sqlite.prepare("INSERT INTO content_revision_maps (id, book_version_id, source_revision_id, target_revision_id, segments, created_at) VALUES ('map-version', 'version', 'source', 'target-2', '[]', 3)").run()
    sqlite.prepare("DELETE FROM book_versions WHERE id = 'version'").run()
    expect(sqlite.prepare("SELECT id FROM content_revision_maps").all()).toEqual([])
    sqlite.close()
  })
})

describe('content editor schema migration', () => {
  it('adds all editor fields to fresh databases and preserves existing 0056 data', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    const db = drizzle(sqlite, { schema })
    migrate(db, { migrationsFolder: migrationsDir })
    retargetBookIdReferences(db)
    migrateAllUpTo(db, '0057_content_editor')
    sqlite.exec(`
      INSERT INTO book_versions (id, format, size, created_at, updated_at) VALUES ('bv-old', 'txt', 1, 1, 1);
      INSERT INTO content_revisions (id, book_version_id, revision_no, blob_key, size, created_at) VALUES ('rev-old', 'bv-old', 1, 'blob', 1, 1);
    `)
    migrateAll(db, { migrationsFolder: migrationsDir })
    migrateAll(db, { migrationsFolder: migrationsDir })
    expect(sqlite.prepare('SELECT id FROM content_revisions').all()).toEqual([{ id: 'rev-old' }])
    const columns = sqlite.prepare('PRAGMA table_info(content_revision_maps)').all() as Array<{ name: string }>
    expect(columns.map((column) => column.name)).toEqual(expect.arrayContaining(['target_sections', 'source_sections', 'structural_ranges']))
    sqlite.close()

    const fresh = new Database(':memory:')
    const freshDb = drizzle(fresh, { schema })
    migrate(freshDb, { migrationsFolder: migrationsDir })
    retargetBookIdReferences(freshDb)
    migrateAll(freshDb, { migrationsFolder: migrationsDir })
    expect(fresh.prepare('PRAGMA table_info(content_revision_maps)').all()).toEqual(columns)
    fresh.close()
  })
})

describe('database release migration', () => {
  it('upgrades the v0.2.0 baseline in one forward migration', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')

    applyBaseline(sqlite)
    applyReleaseMigration(sqlite)

    const tagColumns = sqlite.prepare('PRAGMA table_info(tags)').all() as { name: string }[]
    const tocRuleColumns = sqlite.prepare('PRAGMA table_info(toc_rules)').all() as { name: string }[]
    const tocRuleIndexes = sqlite.prepare('PRAGMA index_list(toc_rules)').all() as { name: string }[]

    expect(tagColumns.map((column) => column.name)).toContain('sort_order')
    expect(tocRuleColumns.map((column) => column.name)).toContain('seed_key')
    expect(tocRuleIndexes.map((index) => index.name)).toContain('toc_rules_user_seed_key_unique')

    sqlite.close()
  })
})

describe('annotation chapter identity migration', () => {
  it('adds the TOC href column without changing existing annotations', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')

    applyBaseline(sqlite)
    applyAnnotationChapterHrefMigration(sqlite)

    expect(sqlite.prepare('PRAGMA table_info(annotations)').all())
      .toEqual(expect.arrayContaining([expect.objectContaining({ name: 'chapter_href' })]))

    sqlite.close()
  })
})

describe('library membership timestamps migration', () => {
  function seed(sqlite: Database.Database) {
    sqlite.exec(`
      INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1);
      INSERT INTO shelves (id, user_id, name, sort_order, created_at)
        VALUES ('s1', 'u1', 'S1', 0, 1), ('s2', 'u1', 'S2', 1, 1);
      INSERT INTO tags (id, user_id, name, sort_order) VALUES ('t1', 'u1', 'T1', 0), ('t2', 'u1', 'T2', 1);
      INSERT INTO books (id, user_id, title, format, file_path, size, created_at, updated_at, shelf_id)
        VALUES ('b1', 'u1', 'B1', 'txt', 'k1', 1, 1, 1, 's1');
      INSERT INTO book_tags (book_id, tag_id) VALUES ('b1', 't1');
    `)
  }

  function touchTimestamp(sqlite: Database.Database, table: 'shelves' | 'tags', id: string): number {
    return (sqlite.prepare(`SELECT updated_at AS ts FROM ${table} WHERE id = ?`).get(id) as { ts: number }).ts
  }

  it('adds the columns and backfills existing rows with the migration moment', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    applyBaseline(sqlite)
    applyReleaseMigration(sqlite)
    seed(sqlite)

    applyLibrarySortTimestampsMigration(sqlite)

    expect(sqlite.prepare('PRAGMA table_info(shelves)').all())
      .toEqual(expect.arrayContaining([expect.objectContaining({ name: 'updated_at' })]))
    expect(sqlite.prepare('PRAGMA table_info(tags)').all())
      .toEqual(expect.arrayContaining([
        expect.objectContaining({ name: 'created_at' }),
        expect.objectContaining({ name: 'updated_at' }),
      ]))
    expect((sqlite.prepare('SELECT created_at AS ts FROM tags WHERE id = ?').get('t1') as { ts: number }).ts).toBeGreaterThan(1)
    for (const id of ['s1', 's2']) expect(touchTimestamp(sqlite, 'shelves', id)).toBeGreaterThan(1)
    for (const id of ['t1', 't2']) expect(touchTimestamp(sqlite, 'tags', id)).toBeGreaterThan(1)

    sqlite.close()
  })

  it('touches membership timestamps on shelf moves and tag attach/detach only', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    applyBaseline(sqlite)
    applyReleaseMigration(sqlite)
    applyLibrarySortTimestampsMigration(sqlite)
    seed(sqlite)
    sqlite.exec('UPDATE shelves SET updated_at = 100; UPDATE tags SET updated_at = 100;')

    // Shelf move touches both the old and the new shelf
    sqlite.exec("UPDATE books SET shelf_id = 's2' WHERE id = 'b1'")
    expect(touchTimestamp(sqlite, 'shelves', 's1')).toBeGreaterThan(100)
    expect(touchTimestamp(sqlite, 'shelves', 's2')).toBeGreaterThan(100)

    // A same-value rewrite of shelf_id is not a membership change
    sqlite.exec("UPDATE shelves SET updated_at = 100 WHERE id = 's2'")
    sqlite.exec("UPDATE books SET shelf_id = 's2' WHERE id = 'b1'")
    expect(touchTimestamp(sqlite, 'shelves', 's2')).toBe(100)

    // Renaming a shelf does not count as a membership change
    sqlite.exec("UPDATE shelves SET name = 'renamed' WHERE id = 's2'")
    expect(touchTimestamp(sqlite, 'shelves', 's2')).toBe(100)

    // Tag detach and attach touch the affected tag only
    sqlite.exec("DELETE FROM book_tags WHERE book_id = 'b1' AND tag_id = 't1'")
    expect(touchTimestamp(sqlite, 'tags', 't1')).toBeGreaterThan(100)
    expect(touchTimestamp(sqlite, 'tags', 't2')).toBe(100)
    sqlite.exec("INSERT INTO book_tags (book_id, tag_id) VALUES ('b1', 't2')")
    expect(touchTimestamp(sqlite, 'tags', 't2')).toBeGreaterThan(100)

    // New books touch their shelf; trashing and restoring touch shelf and tags
    sqlite.exec("UPDATE shelves SET updated_at = 100 WHERE id = 's2'; UPDATE tags SET updated_at = 100")
    sqlite.exec(`
      INSERT INTO books (id, user_id, title, format, file_path, size, created_at, updated_at, shelf_id)
        VALUES ('b2', 'u1', 'B2', 'txt', 'k2', 1, 1, 1, 's2');
    `)
    expect(touchTimestamp(sqlite, 'shelves', 's2')).toBeGreaterThan(100)
    sqlite.exec("UPDATE shelves SET updated_at = 100; UPDATE tags SET updated_at = 100")
    sqlite.exec("UPDATE books SET deleted_at = 500 WHERE id = 'b1'")
    expect(touchTimestamp(sqlite, 'shelves', 's2')).toBeGreaterThan(100)
    expect(touchTimestamp(sqlite, 'tags', 't2')).toBeGreaterThan(100)
    sqlite.exec("UPDATE shelves SET updated_at = 100; UPDATE tags SET updated_at = 100")
    sqlite.exec("UPDATE books SET deleted_at = NULL WHERE id = 'b1'")
    expect(touchTimestamp(sqlite, 'shelves', 's2')).toBeGreaterThan(100)
    expect(touchTimestamp(sqlite, 'tags', 't2')).toBeGreaterThan(100)

    // Hard-deleting a trashed book leaves shelf timestamps alone (it was
    // already out of the visible count); deleting a visible book touches it
    sqlite.exec("UPDATE books SET deleted_at = 500 WHERE id = 'b1'")
    sqlite.exec("UPDATE shelves SET updated_at = 100 WHERE id = 's2'")
    sqlite.exec("DELETE FROM books WHERE id = 'b1'")
    expect(touchTimestamp(sqlite, 'shelves', 's2')).toBe(100)
    sqlite.exec("DELETE FROM books WHERE id = 'b2'")
    expect(touchTimestamp(sqlite, 'shelves', 's2')).toBeGreaterThan(100)

    sqlite.close()
  })
})

describe('library foundation migration', () => {
  function fullChain(sqlite: Database.Database) {
    applyBaseline(sqlite)
    applyReleaseMigration(sqlite)
    applyReplacementMigration(sqlite)
    applyReplacementScopeMigration(sqlite)
    applyLegadoAccessKeyMigration(sqlite)
    applyAccessTokenMigration(sqlite)
    applyAnnotationChapterHrefMigration(sqlite)
    applyLibrarySortTimestampsMigration(sqlite)
    applyLibraryFoundationMigration(sqlite)
    applyReadingEntitiesMigration(sqlite)
  }

  it('creates the new tables and user columns without touching legacy rows', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    fullChain(sqlite)

    const tables = new Set(
      (sqlite.prepare("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'").all() as { name: string }[]).map((t) => t.name),
    )
    for (const name of ['libraries', 'library_memberships', 'library_books', 'library_book_versions', 'book_versions', 'content_revisions', 'blobs', 'library_categories', 'library_tags', 'library_book_tags', 'instance', 'sessions', 'library_migration_log', 'book_states', 'highlights', 'bookmarks', 'ideas']) {
      expect(tables.has(name)).toBe(true)
    }

    const userColumns = (sqlite.prepare('PRAGMA table_info(users)').all() as { name: string }[]).map((c) => c.name)
    expect(userColumns).toContain('username_normalized')
    expect(userColumns).toContain('bio')
    const libraryBookColumns = (sqlite.prepare('PRAGMA table_info(library_books)').all() as { name: string }[]).map((c) => c.name)
    expect(libraryBookColumns).toContain('deleted_at')

    sqlite.exec(`INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1), ('u2', 'U2', 1)`)
    // Compat window: multiple NULL normalized values coexist.
    expect(sqlite.prepare('SELECT COUNT(*) AS c FROM users').get()).toEqual({ c: 2 })
    sqlite.exec(`UPDATE users SET username_normalized = 'u1', bio = 'hello' WHERE id = 'u1'`)
    expect(sqlite.prepare('SELECT bio AS b FROM users WHERE id = ?').get('u2')).toEqual({ b: '' })
    // Exact-duplicate normalized values are rejected; case rules stay app-side.
    expect(() => sqlite.exec(`UPDATE users SET username_normalized = 'u1' WHERE id = 'u2'`)).toThrow()

    sqlite.close()
  })

  it('enforces membership uniqueness, version restrict, and idea survival', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    fullChain(sqlite)
    sqlite.exec(`INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1)`)

    sqlite.exec(`INSERT INTO libraries (id, user_id, type, name, created_at, updated_at) VALUES ('l1', 'u1', 'shared', 'City', 1, 1)`)
    sqlite.exec(`INSERT INTO library_memberships (id, library_id, user_id, role, created_at, updated_at) VALUES ('m1', 'l1', 'u1', 'admin', 1, 1)`)
    expect(() => sqlite.exec(`INSERT INTO library_memberships (id, library_id, user_id, role, created_at, updated_at) VALUES ('m2', 'l1', 'u1', 'member', 1, 1)`)).toThrow()

    sqlite.exec(`INSERT INTO sessions (id, user_id, token_hash, created_at, expires_at) VALUES ('s1', 'u1', 'h1', 1, 2)`)
    expect(() => sqlite.exec(`INSERT INTO sessions (id, user_id, token_hash, created_at, expires_at) VALUES ('s2', 'u1', 'h1', 1, 2)`)).toThrow()

    sqlite.exec(`
      INSERT INTO book_versions (id, format, size, created_at, updated_at) VALUES ('v1', 'epub', 10, 1, 1);
      INSERT INTO content_revisions (id, book_version_id, revision_no, blob_key, size, created_at) VALUES ('r1', 'v1', 1, 'k1', 10, 1);
      INSERT INTO library_books (id, library_id, user_id, title, created_at, updated_at) VALUES ('b1', 'l1', 'u1', 'Work', 1, 1);
      INSERT INTO library_book_versions (id, library_id, library_book_id, book_version_id, kind, created_at, updated_at)
        VALUES ('lbv1', 'l1', 'b1', 'v1', 'personal', 1, 1);
    `)
    expect(() => sqlite.exec(`INSERT INTO content_revisions (id, book_version_id, revision_no, blob_key, size, created_at) VALUES ('r2', 'v1', 1, 'k2', 10, 1)`)).toThrow()
    // A version with library entries cannot be deleted (restrict, no cascade).
    expect(() => sqlite.exec(`DELETE FROM book_versions WHERE id = 'v1'`)).toThrow()

    // Deleting the library cascades memberships but never user-owned ideas.
    sqlite.exec(`INSERT INTO ideas (id, user_id, book_version_id, text, visibility, shared_library_id, created_at, updated_at)
      VALUES ('i1', 'u1', 'v1', 't', 'shared', 'l1', 1, 1)`)
    sqlite.exec(`DELETE FROM libraries WHERE id = 'l1'`)
    expect(sqlite.prepare('SELECT COUNT(*) AS c FROM library_memberships').get()).toEqual({ c: 0 })
    expect(sqlite.prepare('SELECT shared_library_id AS s FROM ideas WHERE id = ?').get('i1')).toEqual({ s: 'l1' })

    sqlite.close()
  })

  it('rejects duplicate book states for one user and version', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    fullChain(sqlite)
    sqlite.exec(`
      INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1);
      INSERT INTO book_versions (id, format, size, created_at, updated_at) VALUES ('v1', 'txt', 10, 1, 1);
      INSERT INTO book_states (user_id, book_version_id, percent, updated_at) VALUES ('u1', 'v1', 10, 1);
    `)
    expect(() => sqlite.exec(`INSERT INTO book_states (user_id, book_version_id, percent, updated_at) VALUES ('u1', 'v1', 20, 2)`)).toThrow()

    sqlite.close()
  })
})

describe('book version reference migration', () => {
  it('adds nullable version references without touching legacy columns', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    applyBaseline(sqlite)
    applyReleaseMigration(sqlite)
    applyReplacementMigration(sqlite)
    applyReplacementScopeMigration(sqlite)
    applyLibraryFoundationMigration(sqlite)
    applyReadingEntitiesMigration(sqlite)
    sqlite.exec(`
      INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1);
      INSERT INTO books (id, user_id, title, format, file_path, size, created_at, updated_at)
        VALUES ('b1', 'u1', 'B1', 'txt', 'k1', 1, 1, 1);
      INSERT INTO reading_records (id, user_id, book_id, date, duration_seconds)
        VALUES ('r1', 'u1', 'b1', '2026-09-26', 60);
    `)
    applyBookVersionRefsMigration(sqlite)

    for (const table of ['reading_records', 'reading_sessions', 'ai_threads', 'ai_book_indexes', 'ai_chunks', 'ai_chunk_embeddings', 'text_replacements', 'text_replacement_overrides']) {
      expect(sqlite.prepare(`PRAGMA table_info(${table})`).all())
        .toEqual(expect.arrayContaining([expect.objectContaining({ name: 'book_version_id' })]))
    }
    expect(sqlite.prepare('PRAGMA table_info(book_states)').all())
      .toEqual(expect.arrayContaining([expect.objectContaining({ name: 'last_read_at' })]))
    // Legacy rows keep working with NULL references until the service backfills.
    expect(sqlite.prepare('SELECT book_version_id AS v FROM reading_records WHERE id = ?').get('r1')).toEqual({ v: null })

    applyRevisionMetaMigration(sqlite)
    expect(sqlite.prepare('PRAGMA table_info(content_revisions)').all())
      .toEqual(expect.arrayContaining([expect.objectContaining({ name: 'meta' })]))

    applyVersionPinMigration(sqlite)
    expect(sqlite.prepare('PRAGMA table_info(library_book_versions)').all())
      .toEqual(expect.arrayContaining([expect.objectContaining({ name: 'pinned_at' })]))

    sqlite.close()
  })
})

describe('book id retarget repair', () => {
  it('retargets book FKs to versions preserving rows, indexes and FTS triggers', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    applyBaseline(sqlite)
    applyReleaseMigration(sqlite)
    applyReplacementMigration(sqlite)
    applyReplacementScopeMigration(sqlite)
    applyLegadoAccessKeyMigration(sqlite)
    applyAccessTokenMigration(sqlite)
    applyAnnotationChapterHrefMigration(sqlite)
    applyLibrarySortTimestampsMigration(sqlite)
    applyLibraryFoundationMigration(sqlite)
    applyReadingEntitiesMigration(sqlite)
    applyBookVersionRefsMigration(sqlite)
    applyRevisionMetaMigration(sqlite)
    applyVersionPinMigration(sqlite)
    applyCategoryPinMigration(sqlite)
    applyAnnotationDedupMigration(sqlite)
    sqlite.exec(`
      INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1);
      INSERT INTO books (id, user_id, title, format, file_path, size, created_at, updated_at)
        VALUES ('b1', 'u1', 'B1', 'txt', 'k1', 1, 1, 1);
      INSERT INTO book_versions (id, format, size, created_at, updated_at)
        VALUES ('b1', 'txt', 1, 1, 1);
      INSERT INTO reading_records (id, user_id, book_id, date, duration_seconds)
        VALUES ('r1', 'u1', 'b1', '2026-09-26', 60);
      INSERT INTO text_replacements (id, user_id, match_type, created_at, updated_at)
        VALUES ('t1', 'u1', 'pattern', 1, 1);
      INSERT INTO text_replacement_overrides (id, user_id, book_id, replacement_id, enabled, created_at, updated_at)
        VALUES ('o1', 'u1', 'b1', 't1', 0, 1, 1);
      INSERT INTO ai_book_indexes (id, user_id, book_id, source_version, status, created_at, updated_at)
        VALUES ('i1', 'u1', 'b1', 'v1', 'ready', 1, 1);
      INSERT INTO ai_chunks (id, user_id, index_id, book_id, chapter_index, chapter_id, chapter_title, start_offset, end_offset, text, created_at)
        VALUES ('c1', 'u1', 'i1', 'b1', 0, 'ch1', 'Chapter 1', 0, 10, 'first text', 1);
    `)

    retargetBookIdReferences(drizzle(sqlite, { schema }))

    // All rows survive with identical values.
    expect(sqlite.prepare('SELECT duration_seconds AS d FROM reading_records WHERE id = ?').get('r1')).toEqual({ d: 60 })
    expect(sqlite.prepare('SELECT enabled AS e FROM text_replacement_overrides WHERE id = ?').get('o1')).toEqual({ e: 0 })
    expect(sqlite.prepare('SELECT sort_order AS s FROM text_replacements WHERE id = ?').get('t1')).toEqual({ s: 0 })
    expect(sqlite.prepare('PRAGMA table_info(text_replacements)').all())
      .not.toEqual(expect.arrayContaining([expect.objectContaining({ name: 'relocation' })]))
    expect(sqlite.prepare('SELECT text AS t FROM ai_chunks WHERE id = ?').get('c1')).toEqual({ t: 'first text' })
    // book_id now points at versions, not legacy rows.
    const refs = sqlite.prepare('PRAGMA foreign_key_list(reading_records)').all() as { from: string; table: string }[]
    expect(refs.find((r) => r.from === 'book_id')?.table).toBe('book_versions')
    // Indexes and the FTS sync triggers are back in place.
    expect(sqlite.prepare('PRAGMA index_list(reading_records)').all())
      .toEqual(expect.arrayContaining([expect.objectContaining({ name: 'reading_records_user_book_date_idx' })]))
    const triggers = (sqlite.prepare("SELECT name FROM sqlite_master WHERE type = 'trigger' AND tbl_name = 'ai_chunks'").all() as { name: string }[])
      .map((t) => t.name)
    expect(triggers).toEqual(expect.arrayContaining(['ai_chunks_fts_insert', 'ai_chunks_fts_update', 'ai_chunks_fts_delete']))
    // FTS sync still works through the rebuilt table and triggers.
    expect(sqlite.prepare('SELECT text AS t FROM ai_chunks_fts WHERE chunk_id = ?').get('c1')).toEqual({ t: 'first text' })
    sqlite.exec(`INSERT INTO ai_chunks (id, user_id, index_id, book_id, chapter_index, chapter_id, chapter_title, start_offset, end_offset, text, created_at)
      VALUES ('c2', 'u1', 'i1', 'b1', 1, 'ch2', 'Chapter 2', 11, 20, 'second text', 2)`)
    expect(sqlite.prepare('SELECT text AS t FROM ai_chunks_fts WHERE chunk_id = ?').get('c2')).toEqual({ t: 'second text' })
    // Version-native writes validate; dangling book ids are rejected.
    sqlite.exec(`INSERT INTO reading_records (id, user_id, book_id, date, duration_seconds) VALUES ('r2', 'u1', 'b1', '2026-09-27', 5)`)
    expect(() => sqlite.exec(`INSERT INTO reading_records (id, user_id, book_id, date, duration_seconds) VALUES ('r3', 'u1', 'nope', '2026-09-27', 5)`)).toThrow()
    // Annotation dedup backstops exist for the retargeted annotation tables.
    expect(sqlite.prepare('PRAGMA index_list(highlights)').all())
      .toEqual(expect.arrayContaining([expect.objectContaining({ name: 'highlights_user_version_cfi_unique' })]))
    expect(sqlite.prepare('PRAGMA index_list(bookmarks)').all())
      .toEqual(expect.arrayContaining([expect.objectContaining({ name: 'bookmarks_user_version_cfi_unique' })]))
    // Reruns are no-ops once every table points at versions.
    retargetBookIdReferences(drizzle(sqlite, { schema }))

    sqlite.close()
  })

  it('preserves unresolved point replacement state while retargeting a migrated table', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    applyBaseline(sqlite)
    applyReleaseMigration(sqlite)
    applyReplacementMigration(sqlite)
    applyReplacementScopeMigration(sqlite)
    applyLegadoAccessKeyMigration(sqlite)
    applyAccessTokenMigration(sqlite)
    applyAnnotationChapterHrefMigration(sqlite)
    applyLibrarySortTimestampsMigration(sqlite)
    applyLibraryFoundationMigration(sqlite)
    applyReadingEntitiesMigration(sqlite)
    applyBookVersionRefsMigration(sqlite)
    applyRevisionMetaMigration(sqlite)
    applyVersionPinMigration(sqlite)
    applyCategoryPinMigration(sqlite)
    applyAnnotationDedupMigration(sqlite)
    sqlite.exec(`
      INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1);
      INSERT INTO books (id, user_id, title, format, file_path, size, created_at, updated_at)
        VALUES ('b1', 'u1', 'B1', 'txt', 'k1', 1, 1, 1);
      INSERT INTO book_versions (id, format, size, created_at, updated_at)
        VALUES ('b1', 'txt', 1, 1, 1);
      INSERT INTO text_replacements (id, user_id, match_type, created_at, updated_at)
        VALUES ('t1', 'u1', 'point', 1, 1);
      ALTER TABLE text_replacements ADD COLUMN relocation TEXT NOT NULL DEFAULT 'ok';
      UPDATE text_replacements SET relocation = 'unresolved' WHERE id = 't1';
    `)

    retargetBookIdReferences(drizzle(sqlite, { schema }))

    expect(sqlite.prepare('SELECT relocation AS r FROM text_replacements WHERE id = ?').get('t1')).toEqual({ r: 'unresolved' })
    sqlite.close()
  })

  it('refuses to boot with rows that never migrated instead of dropping history', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    applyBaseline(sqlite)
    applyReleaseMigration(sqlite)
    applyLibraryFoundationMigration(sqlite)
    sqlite.exec(`
      INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1);
      INSERT INTO books (id, user_id, title, format, file_path, size, created_at, updated_at)
        VALUES ('b1', 'u1', 'B1', 'txt', 'k1', 1, 1, 1);
      INSERT INTO reading_records (id, user_id, book_id, date, duration_seconds)
        VALUES ('r1', 'u1', 'b1', '2026-09-26', 60);
    `)
    expect(() => retargetBookIdReferences(drizzle(sqlite, { schema }))).toThrow('Phase 2 data migration')
    sqlite.close()
  })
})

describe('library book trash column repair', () => {
  it('adds deleted_at to a library_books table created before the column existed', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    sqlite.exec(`
      CREATE TABLE users (id TEXT PRIMARY KEY NOT NULL, username TEXT NOT NULL);
      CREATE TABLE library_books (
        id TEXT PRIMARY KEY NOT NULL,
        library_id TEXT NOT NULL,
        user_id TEXT NOT NULL,
        title TEXT NOT NULL,
        created_at INTEGER NOT NULL,
        updated_at INTEGER NOT NULL
      );
    `)
    const db = drizzle(sqlite, { schema })
    const columns = () => (sqlite.prepare('PRAGMA table_info(library_books)').all() as { name: string }[]).map((c) => c.name)

    expect(columns()).not.toContain('deleted_at')
    repairLibraryBooksDeletedAt(db)
    expect(columns()).toContain('deleted_at')
    // Idempotent: a healed database repairs to a no-op.
    repairLibraryBooksDeletedAt(db)
    expect(columns()).toContain('deleted_at')

    sqlite.close()
  })
})

describe('library invite schema repair', () => {
  function legacyDb() {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    sqlite.exec(`
      CREATE TABLE users (id TEXT PRIMARY KEY NOT NULL, username TEXT NOT NULL);
      CREATE TABLE libraries (
        id TEXT PRIMARY KEY NOT NULL,
        user_id TEXT NOT NULL,
        type TEXT NOT NULL,
        name TEXT NOT NULL,
        description TEXT NOT NULL,
        visibility TEXT,
        created_at INTEGER NOT NULL,
        updated_at INTEGER NOT NULL
      );
      CREATE TABLE library_invites (
        id TEXT PRIMARY KEY NOT NULL,
        library_id TEXT NOT NULL,
        user_id TEXT NOT NULL,
        token_hash TEXT NOT NULL,
        created_at INTEGER NOT NULL
      );
      CREATE UNIQUE INDEX library_invites_token_hash_unique ON library_invites (token_hash);
      INSERT INTO users VALUES ('u1', 'alice');
      INSERT INTO libraries VALUES ('lib_priv', 'u1', 'shared', 'Secret', '', 'private', 1, 1);
      INSERT INTO libraries VALUES ('lib_open', 'u1', 'shared', 'Open', '', 'public', 1, 1);
      INSERT INTO libraries VALUES ('lib_personal', 'u1', 'private', '', '', NULL, 1, 1);
      INSERT INTO library_invites VALUES ('lbi_old', 'lib_open', 'u1', 'deadbeef', 1);
    `)
    return sqlite
  }

  it('adopts the pre-rename token_hash column and re-issues unusable codes', () => {
    const sqlite = legacyDb()
    const db = drizzle(sqlite, { schema })
    const columns = () => (sqlite.prepare('PRAGMA table_info(library_invites)').all() as { name: string }[]).map((c) => c.name)
    const rows = () => sqlite.prepare('SELECT library_id, token, revoked_at FROM library_invites ORDER BY library_id').all() as
      { library_id: string; token: string; revoked_at: number | null }[]

    expect(columns()).toContain('token_hash')
    repairLibraryInvitesSchema(db)

    // The pre-rename column becomes `token` and gains the revocation marker.
    expect(columns()).toContain('token')
    expect(columns()).not.toContain('token_hash')
    expect(columns()).toContain('revoked_at')

    const after = rows()
    // The private shared library gains a code; the public one keeps its row.
    expect(after.map((r) => r.library_id)).toEqual(['lib_open', 'lib_priv'])
    // The pre-rename hash could never be handed out, so it is replaced.
    expect(after.every((r) => /^[0-9ABCDEFGHJKMNPQRSTVWXYZ]{16}$/.test(r.token))).toBe(true)
    // A personal library never gets one.
    expect(sqlite.prepare('SELECT COUNT(*) AS count FROM library_invites WHERE library_id = ?').get('lib_personal')).toEqual({ count: 0 })

    // Idempotent: a healed database keeps exactly the same codes.
    const settled = JSON.stringify(rows())
    repairLibraryInvitesSchema(db)
    expect(JSON.stringify(rows())).toBe(settled)

    sqlite.close()
  })

  it('leaves an already current code untouched', () => {
    const sqlite = legacyDb()
    const db = drizzle(sqlite, { schema })
    repairLibraryInvitesSchema(db)
    const first = sqlite.prepare('SELECT token FROM library_invites WHERE library_id = ?').get('lib_priv') as { token: string }

    repairLibraryInvitesSchema(db)
    const second = sqlite.prepare('SELECT token FROM library_invites WHERE library_id = ?').get('lib_priv') as { token: string }
    expect(second.token).toBe(first.token)

    sqlite.close()
  })
})

describe('text replacement migration', () => {
  it('renames replacement tables and preserves existing rules and overrides', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')

    applyBaseline(sqlite)
    applyReleaseMigration(sqlite)
    sqlite.exec(`
      INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1);
      INSERT INTO books (id, user_id, title, format, file_path, size, created_at, updated_at)
        VALUES ('b1', 'u1', 'B1', 'txt', 'k1', 1, 1, 1);
      INSERT INTO text_transforms (id, user_id, pattern, replacement, created_at, updated_at)
        VALUES ('r1', 'u1', 'old', 'new', 1, 1);
      INSERT INTO text_transform_overrides (id, user_id, book_id, transform_id, enabled, created_at, updated_at)
        VALUES ('o1', 'u1', 'b1', 'r1', 0, 1, 1);
    `)

    applyReplacementMigration(sqlite)
    applyReplacementScopeMigration(sqlite)

    expect(sqlite.prepare('SELECT pattern, replacement FROM text_replacements WHERE id = ?').get('r1'))
      .toEqual({ pattern: 'old', replacement: 'new' })
    expect(sqlite.prepare('PRAGMA table_info(text_replacements)').all())
      .toEqual(expect.arrayContaining([
        expect.objectContaining({ name: 'apply_to' }),
      ]))
    expect(sqlite.prepare('SELECT replacement_id, enabled FROM text_replacement_overrides WHERE id = ?').get('o1'))
      .toEqual({ replacement_id: 'r1', enabled: 0 })
    expect(sqlite.prepare('PRAGMA index_list(text_replacement_overrides)').all())
      .toEqual(expect.arrayContaining([
        expect.objectContaining({ name: 'text_replacement_overrides_book_replacement_unique' }),
        expect.objectContaining({ name: 'text_replacement_overrides_user_book_idx' }),
      ]))

    sqlite.close()
  })

  it('refuses downgrade boots instead of rewriting the ledger down', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    const db = drizzle(sqlite, { schema })
    migrate(db, { migrationsFolder: migrationsDir })
    retargetBookIdReferences(db)
    migrateAll(db, { migrationsFolder: migrationsDir })
    const before = sqlite.prepare('SELECT COUNT(*) AS count FROM __drizzle_migrations').get()
    // Simulate a newer release having migrated further: an unknown record on
    // top makes the ledger longer than this code's journal.
    sqlite.exec(`INSERT INTO __drizzle_migrations (hash, created_at) VALUES ('newer-release-migration', 9999999999999)`)
    expect(() => reconcileConsolidatedMigrationLedger(db, migrationsDir)).toThrow(/newer release/)
    // The ledger is untouched, so the next boot with matching code still works.
    expect(sqlite.prepare('SELECT COUNT(*) AS count FROM __drizzle_migrations').get())
      .toEqual({ count: (before as { count: number }).count + 1 })
    // 4.3 access control columns ride the same chain; the guest switch has
    // since moved from the shared version row onto each library listing.
    expect(sqlite.prepare('PRAGMA table_info(libraries)').all())
      .toEqual(expect.arrayContaining([expect.objectContaining({ name: 'access_password_hash' })]))
    expect(sqlite.prepare('PRAGMA table_info(book_versions)').all())
      .not.toEqual(expect.arrayContaining([expect.objectContaining({ name: 'guest_readable' })]))
    expect(sqlite.prepare('PRAGMA table_info(library_book_versions)').all())
      .toEqual(expect.arrayContaining([expect.objectContaining({ name: 'guest_readable' })]))
    sqlite.close()
  })

  it('repairs legacy replacement tables when the migration ledger is ahead', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')

    applyBaseline(sqlite)
    applyReleaseMigration(sqlite)
    sqlite.exec(`
      INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1);
      INSERT INTO books (id, user_id, title, format, file_path, size, created_at, updated_at)
        VALUES ('b1', 'u1', 'B1', 'txt', 'k1', 1, 1, 1);
      INSERT INTO text_transforms (id, user_id, pattern, replacement, created_at, updated_at)
        VALUES ('r1', 'u1', 'old', 'new', 1, 1);
      INSERT INTO text_transform_overrides (id, user_id, book_id, transform_id, enabled, created_at, updated_at)
        VALUES ('o1', 'u1', 'b1', 'r1', 0, 1, 1);
    `)

    applyReplacementMigration(sqlite)
    applyReplacementScopeMigration(sqlite)
    applyLegadoAccessKeyMigration(sqlite)
    applyAccessTokenMigration(sqlite)
    applyAnnotationChapterHrefMigration(sqlite)
    applyLibrarySortTimestampsMigration(sqlite)
    sqlite.exec(`
      CREATE TABLE __drizzle_migrations (id INTEGER PRIMARY KEY AUTOINCREMENT, hash TEXT NOT NULL, created_at NUMERIC);
      INSERT INTO __drizzle_migrations (hash, created_at) VALUES ('future-development-migration', 9999999999999);
    `)

    const db = drizzle(sqlite, { schema })
    repairLegacyTextReplacementSchema(db)
    reconcileConsolidatedMigrationLedger(db, migrationsDir)

    expect(sqlite.prepare('SELECT pattern, replacement FROM text_replacements WHERE id = ?').get('r1'))
      .toEqual({ pattern: 'old', replacement: 'new' })
    expect(sqlite.prepare('SELECT replacement_id, enabled FROM text_replacement_overrides WHERE id = ?').get('o1'))
      .toEqual({ replacement_id: 'r1', enabled: 0 })
    expect(sqlite.prepare('SELECT COUNT(*) AS count FROM __drizzle_migrations').get())
      .toEqual({ count: readMigrationFiles({ migrationsFolder: migrationsDir }).length })

    sqlite.close()
  })

  it('backfills bookmark titles and hrefs dropped by the early annotation split', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    const db = drizzle(sqlite, { schema })
    migrate(db, { migrationsFolder: migrationsDir })
    sqlite.exec(`
      INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1);
      INSERT INTO books (id, user_id, title, format, file_path, size, created_at, updated_at)
        VALUES ('b1', 'u1', 'B1', 'txt', 'k1', 1, 1, 1);
      INSERT INTO book_versions (id, format, size, created_at, updated_at)
        VALUES ('b1', 'txt', 1, 1, 1);
      INSERT INTO annotations (id, user_id, book_id, cfi_range, type, text, chapter, chapter_href, created_at, updated_at)
        VALUES ('bm-old', 'u1', 'b1', 'cfi-1', 'bookmark', 'snippet', 'Ch1', 'ch:1', 1, 1);
      INSERT INTO bookmarks (id, user_id, book_version_id, cfi, created_at, updated_at)
        VALUES ('bm-old', 'u1', 'b1', 'cfi-1', 1, 1);
      INSERT INTO bookmarks (id, user_id, book_version_id, cfi, title, created_at, updated_at)
        VALUES ('bm-renamed', 'u1', 'b1', 'cfi-2', 'mine', 1, 1);
      INSERT INTO bookmarks (id, user_id, book_version_id, cfi, created_at, updated_at)
        VALUES ('bm-new', 'u1', 'b1', 'cfi-3', 1, 1);
    `)

    repairBookmarkFields(db)

    // Legacy text/href land on the migrated row; user-set and post-migration
    // rows are never touched.
    expect(sqlite.prepare('SELECT title, chapter_href AS href FROM bookmarks WHERE id = ?').get('bm-old'))
      .toEqual({ title: 'snippet', href: 'ch:1' })
    expect(sqlite.prepare('SELECT title FROM bookmarks WHERE id = ?').get('bm-renamed'))
      .toEqual({ title: 'mine' })
    expect(sqlite.prepare('SELECT title FROM bookmarks WHERE id = ?').get('bm-new'))
      .toEqual({ title: null })
    // Reruns are no-ops.
    repairBookmarkFields(db)
    expect(sqlite.prepare('SELECT title FROM bookmarks WHERE id = ?').get('bm-old'))
      .toEqual({ title: 'snippet' })

    sqlite.close()
  })

  it('adds a nullable timezone to users and stores nothing for an existing row', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    const db = drizzle(sqlite, { schema })
    migrate(db, { migrationsFolder: migrationsDir })
    // Nullable on purpose: an unidentified reader renders in UTC, which is what
    // they saw before the zone existed, so the column must not carry a default
    // that silently contradicts a stored value.
    const column = (sqlite.prepare('PRAGMA table_info(users)').all() as { name: string; notnull: number; dflt_value: string | null }[])
      .find((c) => c.name === 'timezone')
    expect(column).toBeDefined()
    expect(column?.notnull).toBe(0)
    expect(column?.dflt_value).toBeNull()

    sqlite.exec(`INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1)`)
    expect(sqlite.prepare('SELECT timezone FROM users WHERE id = ?').get('u1')).toEqual({ timezone: null })
    sqlite.close()
  })

  it('backfills idea colors, styles and anchors dropped by the early annotation split', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    const db = drizzle(sqlite, { schema })
    migrate(db, { migrationsFolder: migrationsDir })
    sqlite.exec(`
      INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1);
      INSERT INTO books (id, user_id, title, format, file_path, size, created_at, updated_at)
        VALUES ('b1', 'u1', 'B1', 'txt', 'k1', 1, 1, 1);
      INSERT INTO book_versions (id, format, size, created_at, updated_at)
        VALUES ('b1', 'txt', 1, 1, 1);
      INSERT INTO annotations (id, user_id, book_id, cfi_range, cfi_anchor, type, color, style, text, created_at, updated_at)
        VALUES ('idea-old', 'u1', 'b1', 'cfi-1', 'anchor-1', 'note', 'red', 'highlight', 'quoted', 1, 1);
      INSERT INTO ideas (id, user_id, book_version_id, cfi_range, text, created_at, updated_at)
        VALUES ('idea-old', 'u1', 'b1', 'cfi-1', 'quoted', 1, 1);
      INSERT INTO ideas (id, user_id, book_version_id, cfi_range, text, color, style, created_at, updated_at)
        VALUES ('idea-new', 'u1', 'b1', 'cfi-2', 'fresh', 'green', 'squiggly', 1, 1);
    `)

    repairIdeaStyle(db)

    // Legacy looks land on the migrated row; rows without a legacy
    // counterpart keep the values their own writes carried.
    expect(sqlite.prepare('SELECT color, style, cfi_anchor AS anchor FROM ideas WHERE id = ?').get('idea-old'))
      .toEqual({ color: 'red', style: 'highlight', anchor: 'anchor-1' })
    expect(sqlite.prepare('SELECT color, style FROM ideas WHERE id = ?').get('idea-new'))
      .toEqual({ color: 'green', style: 'squiggly' })

    sqlite.close()
  })
})

describe('listing guest readability migration', () => {
  function applyListingGuestReadableMigration(sqlite: Database.Database) {
    const sql = fs.readFileSync(listingGuestReadableMigrationFile, 'utf8')
    for (const statement of sql.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
      sqlite.exec(statement)
    }
  }

  it('propagates open versions to every listing and drops the version column', () => {
    const sqlite = new Database(':memory:')
    sqlite.exec(`
      CREATE TABLE book_versions (id TEXT PRIMARY KEY, format TEXT NOT NULL, size INTEGER NOT NULL, guest_readable INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL);
      CREATE TABLE library_book_versions (id TEXT PRIMARY KEY, library_id TEXT NOT NULL, library_book_id TEXT NOT NULL, book_version_id TEXT NOT NULL, kind TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'published', created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL);
      INSERT INTO book_versions (id, format, size, guest_readable, created_at, updated_at)
        VALUES ('v-open', 'txt', 1, 1, 1, 1), ('v-closed', 'txt', 1, 0, 1, 1);
      INSERT INTO library_book_versions (id, library_id, library_book_id, book_version_id, kind, created_at, updated_at)
        VALUES ('l1', 'lib-a', 'w1', 'v-open', 'personal', 1, 1),
               ('l2', 'lib-b', 'w2', 'v-open', 'personal', 1, 1),
               ('l3', 'lib-a', 'w3', 'v-closed', 'personal', 1, 1);
    `)

    applyListingGuestReadableMigration(sqlite)

    // One library opening its copy never touches another library's copy.
    expect(sqlite.prepare('SELECT guest_readable AS flag FROM library_book_versions WHERE id = ?').get('l1'))
      .toEqual({ flag: 1 })
    expect(sqlite.prepare('SELECT guest_readable AS flag FROM library_book_versions WHERE id = ?').get('l2'))
      .toEqual({ flag: 1 })
    expect(sqlite.prepare('SELECT guest_readable AS flag FROM library_book_versions WHERE id = ?').get('l3'))
      .toEqual({ flag: 0 })
    const columns = sqlite.prepare("PRAGMA table_info('book_versions')").all() as { name: string }[]
    expect(columns.map((column) => column.name)).not.toContain('guest_readable')

    sqlite.close()
  })
})

describe('shared work pin migration', () => {
  it('copies any shared version pin to its work and leaves private work pins empty', () => {
    const sqlite = new Database(':memory:')
    sqlite.exec(`
      CREATE TABLE libraries (id TEXT PRIMARY KEY, type TEXT NOT NULL);
      CREATE TABLE library_books (id TEXT PRIMARY KEY, library_id TEXT NOT NULL);
      CREATE TABLE library_book_versions (id TEXT PRIMARY KEY, library_book_id TEXT NOT NULL, pinned_at INTEGER);
      INSERT INTO libraries VALUES ('shared', 'shared'), ('private', 'private');
      INSERT INTO library_books VALUES ('shared-work', 'shared'), ('private-work', 'private');
      INSERT INTO library_book_versions VALUES
        ('shared-v1', 'shared-work', 10), ('shared-v2', 'shared-work', 20),
        ('private-v1', 'private-work', 30);
    `)
    const migration = fs.readFileSync(sharedWorkPinMigrationFile, 'utf8')
    for (const statement of migration.split('--> statement-breakpoint').map((part) => part.trim()).filter(Boolean)) {
      sqlite.exec(statement)
    }
    expect(sqlite.prepare('SELECT pinned_at AS pinnedAt FROM library_books WHERE id = ?').get('shared-work'))
      .toEqual({ pinnedAt: 20 })
    expect(sqlite.prepare('SELECT pinned_at AS pinnedAt FROM library_books WHERE id = ?').get('private-work'))
      .toEqual({ pinnedAt: null })
    sqlite.close()
  })
})

describe('version source base migration', () => {
  it('adds nullable base columns through the full chain', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    migrate(drizzle(sqlite, { schema }), { migrationsFolder: migrationsDir })
    const cols = sqlite.prepare('PRAGMA table_info("library_book_versions")').all() as Array<{ name: string }>
    const names = new Set(cols.map((c) => c.name))
    expect(names.has('source_base_version_id')).toBe(true)
    expect(names.has('source_base_revision_id')).toBe(true)
    // The publish dialog resolves its targets on every private-book detail, so
    // that lookup is indexed rather than scanning the whole versions table.
    const indexes = sqlite.prepare("SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'library_book_versions'").all() as Array<{ name: string }>
    expect(indexes.map((i) => i.name)).toContain('library_book_versions_source_base_idx')
    sqlite.close()
  })
})

describe('category and shelf separation migration', () => {
  it('adds shelves without rebuilding the category tree or losing its parent index', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    const db = drizzle(sqlite, { schema })
    migrate(db, { migrationsFolder: migrationsDir })
    retargetBookIdReferences(db)
    migrateAllUpTo(db, '0054_category_shelf_separation')
    sqlite.exec(`
      INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1);
      INSERT INTO libraries (id, user_id, type, name, description, created_at, updated_at)
        VALUES ('lib1', 'u1', 'private', '', '', 1, 1);
      INSERT INTO library_categories (id, library_id, user_id, name, parent_id, sort_order, created_at, updated_at)
        VALUES ('root', 'lib1', 'u1', 'Root', NULL, 1, 1, 1), ('child', 'lib1', 'u1', 'Child', 'root', 2, 1, 1);
    `)
    migrateAll(db, { migrationsFolder: migrationsDir })

    expect(sqlite.prepare('SELECT id, name, parent_id FROM library_categories ORDER BY id').all())
      .toEqual([{ id: 'child', name: 'Child', parent_id: 'root' }, { id: 'root', name: 'Root', parent_id: null }])
    expect(sqlite.prepare('PRAGMA foreign_key_list(library_categories)').all())
      .toEqual(expect.arrayContaining([expect.objectContaining({ table: 'library_categories', from: 'parent_id', to: 'id', on_delete: 'SET NULL' })]))
    expect(sqlite.prepare("SELECT name FROM sqlite_master WHERE type = 'index' AND name = 'library_categories_parent_idx'").get())
      .toEqual({ name: 'library_categories_parent_idx' })
    expect((sqlite.prepare('PRAGMA table_info(library_books)').all() as Array<{ name: string }>).map((column) => column.name))
      .toContain('shelf_id')
    expect(sqlite.prepare("SELECT name FROM sqlite_master WHERE type = 'index' AND name = 'library_books_shelf_idx'").get())
      .toEqual({ name: 'library_books_shelf_idx' })
    sqlite.close()
  })
})

describe('coverage revision basis migration', () => {
  it('backfills coverage provenance from the prior progress basis', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    const db = drizzle(sqlite, { schema })
    migrate(db, { migrationsFolder: migrationsDir })
    retargetBookIdReferences(db)
    migrateAllUpTo(db, '0057_content_editor')
    sqlite.exec(`
      INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1);
      INSERT INTO book_versions (id, format, size, created_at, updated_at) VALUES ('bv1', 'txt', 1, 1, 1);
      INSERT INTO content_revisions (id, book_version_id, revision_no, blob_key, size, created_at) VALUES ('rev1', 'bv1', 1, 'blob', 1, 1);
      INSERT INTO book_states (user_id, book_version_id, read_status, percent, progress_data, read_fraction, updated_at)
        VALUES ('u1', 'bv1', 'reading', 25, '{"progressRevisionId":"rev1","intervals":[[0,0.25]]}', 0.25, 2);
    `)
    migrateAll(db, { migrationsFolder: migrationsDir })

    expect(sqlite.prepare('SELECT coverage_revision_id FROM book_states WHERE user_id = ?').get('u1'))
      .toEqual({ coverage_revision_id: 'rev1' })
    sqlite.close()
  })
})

describe('member upload migration', () => {
  it('adds the library switch and link uploader columns through the full chain', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    migrate(drizzle(sqlite, { schema }), { migrationsFolder: migrationsDir })
    const libraries = sqlite.prepare('PRAGMA table_info("libraries")').all() as Array<{ name: string; notnull: number; dflt_value: unknown }>
    const flags = libraries.find((c) => c.name === 'allow_member_upload')!
    expect(flags).toBeDefined()
    expect(flags.notnull).toBe(1)
    const links = sqlite.prepare('PRAGMA table_info("library_book_versions")').all() as Array<{ name: string; notnull: number }>
    const uploader = links.find((c) => c.name === 'user_id')!
    expect(uploader).toBeDefined()
    expect(uploader.notnull).toBe(0)
    sqlite.close()
  })

  it('upgrades a populated pre-0032 database without losing rows', () => {
    // The other migration tests only ever assert the columns exist on a fresh
    // database. This is the path an existing instance actually takes, and the
    // one whose failure locks the owner out of their own library.
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    const db = drizzle(sqlite, { schema })
    migrateUpTo(db, '0032_version_source_base')
    sqlite.exec(`
      INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1);
      INSERT INTO libraries (id, user_id, type, name, description, created_at, updated_at)
        VALUES ('lib1', 'u1', 'shared', 'City', '', 1, 1);
      INSERT INTO library_books (id, library_id, user_id, title, author, authors, description, meta, created_at, updated_at)
        VALUES ('lb1', 'lib1', 'u1', 'Work', '', '[]', '', '{}', 1, 1);
      INSERT INTO book_versions (id, format, size, created_at, updated_at) VALUES ('bv1', 'epub', 1, 1, 1);
      INSERT INTO content_revisions (id, book_version_id, revision_no, blob_key, size, chapter_count, meta, created_at)
        VALUES ('rev1', 'bv1', 1, 'k1', 1, 1, '{}', 1);
      INSERT INTO library_book_versions
        (id, library_id, library_book_id, book_version_id, kind, status, name, authors, meta, created_at, updated_at)
        VALUES ('lbv1', 'lib1', 'lb1', 'bv1', 'personal', 'published', '', '[]', '{}', 1, 1);
    `)

    migrate(db, { migrationsFolder: migrationsDir })

    // Existing content survives, and the new columns read as their documented
    // defaults: no publish base, no uploader, member uploads closed.
    expect(sqlite.prepare('SELECT COUNT(*) AS count FROM library_book_versions').get())
      .toEqual({ count: 1 })
    expect(sqlite.prepare('SELECT source_base_version_id, source_base_revision_id, user_id FROM library_book_versions WHERE id = ?').get('lbv1'))
      .toEqual({ source_base_version_id: null, source_base_revision_id: null, user_id: null })
    expect(sqlite.prepare('SELECT allow_member_upload FROM libraries WHERE id = ?').get('lib1'))
      .toEqual({ allow_member_upload: 0 })
    expect(sqlite.prepare('PRAGMA foreign_key_check').all()).toEqual([])
    sqlite.close()
  })
})

describe('bookmark context compatibility', () => {
  it('upgrades existing bookmarks without changing titles and repairs skipped migrations idempotently', () => {
    const sqlite = new Database(':memory:')
    try {
      const db = drizzle(sqlite, { schema })
      migrateUpTo(db, '0036_bookmark_context')
      expect(sqlite.prepare('PRAGMA table_info(bookmarks)').all()).not.toEqual(expect.arrayContaining([expect.objectContaining({ name: 'context_text' })]))
      repairBookmarkContextSchema(db)
      repairBookmarkContextSchema(db)
      expect(sqlite.prepare('PRAGMA table_info(bookmarks)').all()).toEqual(expect.arrayContaining([expect.objectContaining({ name: 'context_text' })]))
    } finally { sqlite.close() }
  })

  it('adds nullable context to a fresh database', () => {
    const sqlite = new Database(':memory:')
    try {
      const db = drizzle(sqlite, { schema })
      migrate(db, { migrationsFolder: migrationsDir })
      expect(sqlite.prepare('PRAGMA table_info(bookmarks)').all()).toEqual(expect.arrayContaining([expect.objectContaining({ name: 'context_text', notnull: 0 })]))
    } finally { sqlite.close() }
  })
})

describe('shared pin follow migration', () => {
  it('moves lagging collected pins to the newest revision and leaves the rest alone', () => {
    const sqlite = new Database(':memory:')
    sqlite.pragma('foreign_keys = ON')
    try {
      const db = drizzle(sqlite, { schema })
      migrateUpTo(db, '0037_shared_pin_follow')
      sqlite.exec(`
        INSERT INTO users (id, username, created_at) VALUES ('u1', 'u1', 1);
        INSERT INTO libraries (id, user_id, type, name, description, created_at, updated_at)
          VALUES ('priv', 'u1', 'private', '', '', 1, 1), ('city', 'u1', 'shared', 'City', '', 1, 1);
        INSERT INTO library_books (id, library_id, user_id, title, author, authors, description, meta, created_at, updated_at)
          VALUES ('w1', 'priv', 'u1', 'B', '', '[]', '', '{}', 1, 1);
        INSERT INTO book_versions (id, format, size, created_at, updated_at)
          VALUES ('v-stale', 'txt', 1, 1, 1), ('v-current', 'txt', 1, 1, 1), ('v-null', 'txt', 1, 1, 1);
        INSERT INTO content_revisions (id, book_version_id, revision_no, blob_key, size, chapter_count, meta, created_at)
          VALUES ('r1-old', 'v-stale', 1, 'k1', 1, 1, '{}', 1),
                 ('r1-new', 'v-stale', 2, 'k2', 1, 1, '{}', 2),
                 ('r2-only', 'v-current', 1, 'k3', 1, 1, '{}', 1),
                 ('r3-only', 'v-null', 1, 'k4', 1, 1, '{}', 1);
        INSERT INTO library_book_versions
          (id, library_id, library_book_id, book_version_id, kind, pinned_revision_id, created_at, updated_at)
          VALUES ('b-stale', 'priv', 'w1', 'v-stale', 'shared', 'r1-old', 1, 1),
                 ('b-current', 'priv', 'w1', 'v-current', 'shared', 'r2-only', 1, 1),
                 ('b-null', 'priv', 'w1', 'v-null', 'shared', NULL, 1, 1),
                 ('b-personal', 'city', 'w1', 'v-stale', 'personal', NULL, 1, 1);
      `)

      migrate(db, { migrationsFolder: migrationsDir })

      const pin = (id: string) =>
        sqlite.prepare('SELECT pinned_revision_id AS pin FROM library_book_versions WHERE id = ?').get(id)
      expect(pin('b-stale')).toEqual({ pin: 'r1-new' })
      expect(pin('b-current')).toEqual({ pin: 'r2-only' })
      expect(pin('b-null')).toEqual({ pin: null })
      expect(pin('b-personal')).toEqual({ pin: null })
      expect(sqlite.prepare('PRAGMA foreign_key_check').all()).toEqual([])
    } finally { sqlite.close() }
  })
})

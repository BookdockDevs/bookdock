# Storage and migrations

Follow the [schema](../../apps/server/src/db/schema.ts) for current columns and the [migration history](../../apps/server/src/db/migrations) for upgrade order. [Backup and restore](../deployment.md#backup-and-restore) covers operational recovery.

[Architecture](../architecture.md) · [Developer guide](../README.md)

## Storage drivers

Implement [StorageDriver](../../apps/server/src/storage/driver.ts) and register the driver at the [selection boundary](../../apps/server/src/storage/index.ts). HTTP byte ranges use inclusive ends.

The local driver uses `DATA_DIR/files/`. With tiering enabled, book blobs can move from local to synced to remote on WebDAV or S3-compatible storage. Covers remain local. Do not equate metadata presence or a cached file with a durable remote backup.

File response lengths and range bounds come from the actual local file, or verified remote
metadata on a cache miss, never a historical revision length. Remote range reads are used
only after validating status, Content-Range and payload length; unsupported ranges fall back
to a single shared atomic cache fill. Partial reads never mark a whole blob cached. Whole-file
responses remain buffered to preserve the Node adapter's abort safety. Failed fills leave no
published file. Failed remote metadata probes use a one-minute connection-local backoff
and fall back to downloading actual bytes. Tiny range probes slower than 1.5 seconds
fall back to full caching only for files up to 32 MiB; larger files retain bounded reads.
No automatic repair of historical revision metadata occurs on reads.

TXT uploads address the generated EPUB by its own byte hash. The original upload hash is
stored as revision provenance (`sourceContentHash`) for library-scoped, same-format duplicate detection,
including compatibility with legacy source-hash blob keys. Different generated artifacts
must never overwrite one shared source-hash key or inherit an older blob size.

Treat a remote presence flag as metadata, not proof of readable bytes. Publish a complete cache file only after a successful transfer through a temporary file.

## Format registry

Register a parser in the [format registry](../../apps/server/src/formats/registry.ts) instead of branching on the format throughout services.

**Word counting** (`lib/word-count.ts`): one counter for all formats — each CJK char (incl. full-width punctuation, excluding ideographic spaces) counts 1, each run of latin letters/digits counts 1. EpubParser counts per chapter by reading the chapter XHTML from the zip and taking `textContent` via xmldom (never regex tag-stripping), deduplicated per file so TOC entries sharing one file count it once; TxtParser chapters are counted on the normalized text slices. Upload stores per-chapter `wordCount` in `meta.chapters` and the sum as `meta.wordCount`; uploads persist chapter metadata and word counts before the book becomes readable.

## Book-model retirement (0039)

The active book model is LibraryBook/LibraryBookVersion → BookVersion → ContentRevision → Blob. Migration 0039 removes the frozen `books`, `shelves`, `tags`, `book_tags` and `annotations` tables and their triggers. Existing `/books` APIs and version-bound `book_id` columns remain supported. Migration 0040 retires Guest database identities, `users.role` and `instance_settings`.

Startup applies the historical schema through 0038, completes the one-time data bridge only while legacy tables exist, retargets dependent foreign keys, then applies 0039. Retired databases never run the bridge again. The bridge does not overwrite newer metadata, organization, annotations or reading state. Complete progress JSON files move to `progress/<user>/<version>.json`; an existing newer per-user file wins, and unassignable/invalid old files are retained outside the active progress namespace. Missing physical content and orphaned legacy-only records may be discarded with counts recorded in `library_migration_log`; migration never deletes physical book or cover files. Downgrade requires restoring the complete pre-upgrade database and file snapshot with the previous application; running old code on a retired database is unsupported.

SQLite + Drizzle. User-private rows enforce user ownership; shared content and library relationships follow the documented read and mutation permissions. Shared-content and instance-level tables do not require a userId column. Anonymous requests carry `user = null` and never own persisted user data.

## Private library names

Private-library names are owner-editable. An empty stored name means the localized
default ("My library" / "个人书库"); a nonempty name is shown in both the library
switcher and the unfiltered private-library heading. Migration 0023 blanks every
private name unconditionally; this is safe because per-row renaming did not exist
yet, so every pre-existing value is an initialization default, never user data.
Renaming changes only `libraries.name`; private
visibility and membership remain unavailable.

## Schema conventions

`meta` is a JSON column for "may grow" metadata; frequently-queried stable fields are promoted to dedicated columns.

- Development instance-invite changes are consolidated into `0061_instance_invites.sql`, which creates the registration mode, invite records, and multi-library bindings directly. Local test databases that already applied the former 0061/0062 pair require a backed-up, schema-verified ledger adjustment before booting this consolidated history; startup does not rewrite those development records automatically.
- Use opaque nanoid strings for entity IDs and composite keys for relationships.
- Timestamps uniform INTEGER unix ms.
- Single `db/client.ts` (WAL + foreign_keys ON); migrations via drizzle-kit (committed). The 0.2.0 release intentionally starts a new database baseline and does not support upgrading 0.1.0 data. The 0.2.1 release keeps that baseline and adds one forward migration for the tag order and TOC seed metadata. The 0.3.3 release adds the additive `0007_library_sort_timestamps.sql` migration for shelf/tag membership timestamps, pin flags, tag creation timestamps, and membership-touch triggers.
- Keep released migrations append-only. A staged backfill must use columns that exist **at that stage**, not the latest Drizzle schema. Keep journal timestamps in index order: the migration watermark uses `MAX(created_at)`. Test fresh installs and upgrades through the [stage runner](../../apps/server/src/db/migration-stage.ts) with disposable databases. Startup must fail on an inconsistent ledger rather than silently skipping a required upgrade.
- Development content-editor migrations 0057–0062 are consolidated into `0057_content_editor.sql`. Startup recognizes only the exact historical hashes and contiguous journal prefix of those six development migrations, completes their remaining statements transactionally, and replaces only those ledger entries with the consolidated entry. Unknown or inconsistent development histories fail without ledger rewriting; released migrations remain unchanged.
- **Migrations are additive-first** (ADR-25): schema changes prefer `ADD COLUMN … DEFAULT NULL`, new tables, and new indexes so an older app version can still run against a migrated database. A destructive transform requires a documented reason and is exactly the case the pre-update snapshot ([release recovery](releases.md)) protects. Additive is the guardrail; the snapshot is the seatbelt.

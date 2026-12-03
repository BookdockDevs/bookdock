# Bookdock

A self-hosted web e-book library. pnpm monorepo — `@bookdock/shared` (contracts/types/zod), `@bookdock/server` (Hono), `@bookdock/web` (React), and `@bookdock/extension` (MV3 browser extension). Single-container Docker deployment with persistent data volume.

## Documentation

| Doc | Purpose |
|---|---|
| [`../CHANGELOG.md`](../CHANGELOG.md) | User-facing release history and version-specific upgrade notes |
| [`architecture.md`](./architecture.md) | Authoritative architecture blueprint (design principles, module layout, schema, API, ADRs) |
| [`../apps/extension/README.md`](../apps/extension/README.md) | Companion browser extension installation, workflow, i18n, and packaging |
| [Reading themes](./architecture.md#62-reader) | Day and night appearance, per-book overrides, automatic highlights, image sync, instance sharing, and portable theme packages |
| [Reader navigation](./architecture.md#page-back-navigation-v1) | In-book link history, EPUB note return links, and page back behavior |
| [Personal metadata sources](./architecture.md#metadata-lookup-and-editing) | Source installation, configuration variables, and metadata lookup |
| [Content editing](./architecture.md#content-editing-and-revision-mapping) | TXT chapter tools, EPUB file browsing and XHTML editing, local drafts, and revision mapping |
| [Dictionaries](./architecture.md#personal-dictionaries) | MDict imports, personal and instance scope, resource isolation and file ownership |
| [Selection toolbar](./architecture.md#selection-toolbar-preferences) | Action ordering, visibility and account preference synchronization |
| [Selection translation](./architecture.md#selection-translation) | AI service selection, streamed results and preference ownership |
| [Book download links](./architecture.md#book-download-links) | Public downloads, source and revision binding, expiry and revocation |
| [External API](./architecture.md#5-api-design) | Scoped tokens, catalog filtering, updates and incremental refresh, and personal reading archive access |
| [Reading data](./architecture.md#reading-ledger-maturity-2026-10-18) | Current reading-history ownership, timing, correction, statistics, transfer, personal-archive retention boundaries, and `all` / `time` / `notes` scoped archive deletion (v0.8.1) |
| [Device books and the unified shelf](./architecture.md#dual-library-client-foundation) | Device vault storage, source-scoped references, the unified bookshelf direction (v0.8.0), and connected-service boundaries |
| [Companion extension](./architecture.md#63-companion-browser-extension) | Independently versioned uploader, scoped access tokens, drop/upload workflow, and separation from the shelved local-reader prototype |
| [Native iOS development](../apps/ios/README.md) | Build, source entry points, and workflow verification |
| [Book transfer and offline cache](./architecture.md#explicit-local-server-upload-migration-and-browser-full-book-caching) | Explicit device-to-server upload migration (v0.8.1), removable server-book full-book cache, offline write replay, and offline app-shell boot for the device library (v0.8.13) |
| [Catalog home and request scheduling](./architecture.md#global-request-scheduling-view-projections-write-receipts-and-dual-source-repositories) | The one-request default shelf projection, priority tiers, request dedupe and cancellation, write receipts, and the dual-source repositories |
| [Architecture decisions](./architecture.md#10-architecture-decision-records-adr) | The ADR index, including ADR-30 for the offline app-shell Service Worker |

## Quick start

```bash
pnpm install
pnpm dev                 # server on :18423, web on :5173
pnpm build:extension     # build and pack Chrome/Firefox extension ZIPs
pnpm lint
pnpm typecheck
pnpm test
```

See the [iOS development guide](../apps/ios/README.md#build-and-run) for the Xcode setup.

See [`docs/architecture.md`](./architecture.md) for the full blueprint.

## Developer entry points

| Area | Start here |
| --- | --- |
| API contracts | [Shared contracts](../packages/shared/src) and [server modules](../apps/server/src/modules) |
| Account identity and library permissions | [Auth guard](../apps/server/src/middleware/auth.guard.ts), [library access](../apps/server/src/modules/libraries/library-access.ts), and [API design](./architecture.md#5-api-design) |
| Persistence and file handling | [Database schema](../apps/server/src/db/schema.ts), [migrations](../apps/server/src/db/migrations), [storage driver](../apps/server/src/storage/driver.ts), and [format registry](../apps/server/src/formats/registry.ts) |
| Web | [Routes](../apps/web/src/routes), [features](../apps/web/src/features), [reader core](../apps/web/src/reader-core), [request scheduler](../apps/web/src/api/request-scheduler.ts), and [reading-data repositories](../apps/web/src/features/reading-data) |
| iOS and browser extension | [iOS development guide](../apps/ios/README.md) and [extension guide](../apps/extension/README.md) |

## Documentation maintenance

- Keep the instructions and decisions needed to build, change, and verify Bookdock in Git. Update the relevant architecture section or ADR with the implementation, and link to that source from agent guidance and code comments as needed.
- Maintainers may keep drafts, research comparisons, and detailed test notes in the ignored `docs/local/` directory. When a decision becomes a project rule, record the agreed behavior and its rationale in the relevant tracked document. Local notes can link to that document.
- Check that new or changed required links resolve in a clean checkout. Preserve released migration files, including their historical comments.

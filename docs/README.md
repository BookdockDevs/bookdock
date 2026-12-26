# Bookdock developer guide

| I need to… | Start here |
|---|---|
| Install, configure, back up or restore an instance | [Deployment](deployment.md) · [Release notes](../CHANGELOG.md) |
| Understand a product term or ownership rule | [Product vocabulary](../CONTEXT.md) · [Follow a book](architecture.md#follow-a-book-through-the-system) |
| Compare supported workflows and prerequisites across clients | [Capability matrix](capabilities.md) |
| Change behavior across clients | [Architecture by domain](architecture.md#architecture-by-domain) · [Decision records](architecture/decisions.md) |
| Work on a particular client | [iOS](../apps/ios/README.md) · [Android](../apps/android/README.md) · [Extension](../apps/extension/README.md) · [Foliate patches](../apps/web/public/foliate-js/PATCHES.md) |
| Add a feature or port a workflow | [Cross-client interaction and verification](architecture/client-patterns.md) · [Native ownership and host boundaries](architecture/native.md) |
| Check contribution requirements | [Project rules](../AGENTS.md) · [iOS rules](../apps/ios/AGENTS.md) |

## Local development

Use a supported Node.js version and the pnpm release in [package.json](../package.json). Run from the repository root. Use disposable storage for tests and migration rehearsals, never an existing library.

```sh
pnpm install --frozen-lockfile
pnpm dev
```

Open the Web dev server on port 5173. It proxies API calls to port 18423. The server defaults to the repository’s `data/` directory; point `DATA_DIR` at an isolated directory and check for a `DB_PATH` override before experimenting. Use `pnpm build` for Server and Web, and `pnpm build:extension` for extension packages. Lint, type checks and tests are separate commands: `pnpm lint`, `pnpm typecheck` and `pnpm test`. They do not build Swift.

## Developer entry points

| Area | Start here |
| --- | --- |
| API contracts | [Shared contracts](../packages/shared/src) and [server modules](../apps/server/src/modules) |
| Account identity and library permissions | [Auth guard](../apps/server/src/middleware/auth.guard.ts), [library access](../apps/server/src/modules/libraries/library-access.ts), and [API design](./architecture.md#api-design) |
| Persistence and file handling | [Database schema](../apps/server/src/db/schema.ts), [migrations](../apps/server/src/db/migrations), [storage driver](../apps/server/src/storage/driver.ts), and [format registry](../apps/server/src/formats/registry.ts) |
| Web | [Routes](../apps/web/src/routes), [features](../apps/web/src/features), [reader core](../apps/web/src/reader-core), [request scheduler](../apps/web/src/api/request-scheduler.ts), and [reading-data repositories](../apps/web/src/features/reading-data) |
| iOS, Android and browser extension | [iOS development guide](../apps/ios/README.md), [Android development guide](../apps/android/README.md) and [extension guide](../apps/extension/README.md) |
| Local books and offline replay | [Vault](../apps/web/src/features/local-library/repository.ts), [reader opening](../apps/web/src/features/reading-data/remote-reader-opening.ts) and [offline boundaries](architecture/device.md) |
| Reading and editing | [Reader](../apps/web/src/features/reader), [content editor](../apps/web/src/features/content-editor), [revision mapping](architecture/editor.md#revision-maps-and-relocation) |
| External clients | [Scoped API](architecture/integrations.md#external-api), [external routes](../apps/server/src/modules/ext/ext.routes.ts) and [Legado adapter](../apps/server/src/modules/books/legado.routes.ts) |

### Exemplar workflows

| Scenario | Trace and reuse | Avoid |
| --- | --- | --- |
| Server authorization and mutation | [Books routes](../apps/server/src/modules/books/books.routes.ts) apply the [library access helpers](../apps/server/src/modules/libraries/library-access.ts). [Settings routes](../apps/server/src/modules/settings/settings.routes.ts) show raw-value preconditions and account-scoped preference updates. | Treating a readable version as writable or checking a settings precondition after mutation. |
| Server file-backed resources | [Fonts service](../apps/server/src/modules/fonts/fonts.service.ts), [theme service](../apps/server/src/modules/reading-themes/reading-themes.service.ts), [dictionary routes](../apps/server/src/modules/dictionaries/dictionaries.routes.ts) and [storage driver](../apps/server/src/storage/driver.ts) show scope, validation and file lifecycle. | Applying the same access or deletion rule to instance definitions, personal metadata and shared bytes. |
| Web request and navigation lifecycle | [API client](../apps/web/src/api/client.ts), [scheduler](../apps/web/src/api/request-scheduler.ts), [library](../apps/web/src/features/library/Library.tsx), and [back hook](../apps/web/src/hooks/useBackNavigation.ts). Use [interface families](architecture/client-patterns.md#interface-families) for view and component siblings. | Copying server state into a second store, inheriting a guest preference, or treating browser history as page hierarchy. |
| Web offline publication and replay | [Reader open](../apps/web/src/features/reading-data/remote-reader-opening.ts), [reading outbox](../apps/web/src/features/local-library/reading-outbox.ts) and [Shared sync semantics](../packages/shared/src/reading-sync.ts). | Replaying against a new account or revision, or conflating selected content, downloaded bytes and sync receipts. |
| Browser extension upload | [Connection probe](../apps/extension/src/connection.ts), [message handler](../apps/extension/src/background.ts), [job store](../apps/extension/src/store.ts) and [file upload](../apps/extension/src/upload-file.ts). Keep tab/frame ownership, account binding, job leases and server acceptance distinct. | Taking the Web cookie as extension auth, transferring jobs across a connection change, or treating progress at 100% as a receipt. |
| iOS feature work and Android ports | [iOS source map](../apps/ios/README.md#source-entry-points), [Android porting and verification](../apps/android/README.md#porting-and-verification), [native boundaries](architecture/native.md#cross-client-parity-and-host-boundaries) and [portable reading fixtures](../packages/shared/src/client-reading.fixtures.json). | Copying a Web presentation verbatim or duplicating portable rules without checking parity. |

## Documentation maintenance

- Keep the [capability matrix](capabilities.md) current by user task. Split a row when sources, clients or permissions give different outcomes. Check the UI, data destination and service path, including disconnected behavior where relevant. Mark uncertain cases explicitly. Keep implementation details in the owning chapter and release availability in the changelog. Public summaries should link here and describe only verified releases.
- Keep required build, maintenance and verification guidance in version control. Check relative paths and GFM anchors from a clean checkout. Public guides must stand on tracked sources and published references.
- Update the owning domain chapter for a changed rule, the glossary for a changed term and the deployment guide for an operator action. Link to the authoritative definition rather than duplicating it.
- Describe current behavior and the reason a constraint matters. Replace obsolete statements instead of adding dated corrections. Keep release history in the changelog and preserve released migration files, including historical comments.
- Point to executable schemas, route registrations and package scripts rather than transcribing inventories. Retain decision IDs when superseding a decision and check inbound links when moving sections.

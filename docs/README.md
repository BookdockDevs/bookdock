# Bookdock developer guide

| I need to… | Start here |
|---|---|
| Install, configure, back up or restore an instance | [Deployment](deployment.md) · [Release notes](../CHANGELOG.md) |
| Understand a product term or ownership rule | [Product vocabulary](../CONTEXT.md) · [Follow a book](architecture.md#follow-a-book-through-the-system) |
| Compare supported workflows and prerequisites across clients | [Capability matrix](capabilities.md) |
| Change behavior across clients | [Architecture by domain](architecture.md#architecture-by-domain) · [Decision records](architecture/decisions.md) |
| Work on a particular client | [iOS](../apps/ios/README.md) · [Extension](../apps/extension/README.md) · [Foliate patches](../apps/web/public/foliate-js/PATCHES.md) |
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
| iOS and browser extension | [iOS development guide](../apps/ios/README.md) and [extension guide](../apps/extension/README.md) |
| Local books and offline replay | [Vault](../apps/web/src/features/local-library/repository.ts), [reader opening](../apps/web/src/features/reading-data/remote-reader-opening.ts) and [offline boundaries](architecture/device.md) |
| Reading and editing | [Reader](../apps/web/src/features/reader), [content editor](../apps/web/src/features/content-editor), [revision mapping](architecture/editor.md#revision-maps-and-relocation) |
| External clients | [Scoped API](architecture/integrations.md#external-api), [external routes](../apps/server/src/modules/ext/ext.routes.ts) and [Legado adapter](../apps/server/src/modules/books/legado.routes.ts) |

## Documentation maintenance

- Keep the [capability matrix](capabilities.md) current by user task. Split a row when sources, clients or permissions give different outcomes. Check the UI, data destination and service path, including disconnected behavior where relevant. Mark uncertain cases explicitly. Keep implementation details in the owning chapter and release availability in the changelog. Public summaries should link here and describe only verified releases.
- Keep everything required to build, maintain and verify the project in version control. Check required links and instructions from a clean checkout.
- Update the owning domain chapter for a changed rule, the glossary for a changed term and the deployment guide for an operator action. Link to the authoritative definition rather than duplicating it.
- Describe current behavior and the reason a constraint matters. Replace obsolete statements instead of adding dated corrections. Keep release history in the changelog and preserve released migration files, including historical comments.
- Point to executable schemas, route registrations and package scripts rather than transcribing inventories. Retain decision IDs when superseding a decision and check inbound links when moving sections.

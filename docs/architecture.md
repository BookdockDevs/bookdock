# Bookdock architecture

Bookdock is a reading client with an optional self-hosted library. iOS supports standalone reading. Web can open device books without a live server once its [offline shell and access conditions](architecture/device.md#offline-startup) are satisfied. Connecting an instance adds authorized libraries and services; it does not transfer ownership of existing device data. Use the [product vocabulary](../CONTEXT.md) for precise terms and the [developer guide](README.md) to locate code.

## System boundaries

| Component | Owns | Does not own |
|---|---|---|
| [Shared](../packages/shared/src) | Portable domain semantics, wire types, validation and error codes | Server persistence or browser objects |
| [Server](../apps/server/src) | Hono routes, authorization, SQLite transactions, files and remote service calls | A device vault or its pending changes |
| [Web](../apps/web/src) | React views, local storage, request lifetimes and publication host | Server authorization decisions |
| [iOS](../apps/ios/README.md) | Native storage, credentials, lifecycle and the embedded reader | A separate server API or Web UI state |
| [Android development app](../apps/android) | Compose navigation, the WebView host, device books and progress, and account-scoped caches and pending writes | A separate publication engine or server API |
| [Extension](../apps/extension/README.md) | Independently released upload client and temporary job state | A permanent library or a Web login session |

Server and Web ship in [one container](deployment.md). The extension builds independently in the pnpm workspace. The Swift application and share extension build outside it. The Android Gradle project also builds outside the workspace and invokes the shared reader bundle build. Keep storage and format implementations inside the server behind their interfaces until another consumer actually requires extraction.

## Follow a book through the system

1. **Resolve the source.** A device reference identifies its vault. A server reference identifies the instance, account or guest context and version. Two copies of the same file remain independent. A cached server book is not a third source.
2. **Authorize the operation.** A library entry links a work to a book version. Reading a shared version does not require collecting it. Reading, writing personal records and mutating shared content are separate checks. Hiding, trashing and permanently deleting are distinct operations.
3. **Open a revision.** A book version points to a content revision backed by a blob. Readers, editor drafts and caches must agree on the content basis. A save creates a revision; map reliable positions and retain unmatched evidence rather than guessing. Check remaining references before removing physical bytes.
4. **Record personal activity.** Notes, position, timed sessions and completions belong to the reader. A projection is rebuildable, not an independent fact. Retaining an archive after source removal does not grant access to the publication.
5. **Reconcile writes.** Bind retries, receipts, pending writes and late results to the initiating context. A logout, network failure or cache eviction must not discard unsynced data or replay it as another account. Uploading a device book is an explicit migration.

## Architecture by domain

Each chapter owns the rules for its topic. For a cross-client change, start with the domain and then check host-specific constraints.

| Chapter | Decisions and behavior |
|---|---|
| [Identity and authorization](architecture/identity.md) | Sessions, setup, instance settings, guest access, tokens and origins |
| [Library ownership and lifecycle](architecture/library.md) | Publishing, collected copies, hidden content, trash, undo and revision retention |
| [Catalog and discovery](architecture/catalog.md) | Library selection, classification, filters, search expressions and metadata providers |
| [Device books and offline access](architecture/device.md) | Vault isolation, unified shelf, explicit upload, removable cache and offline boot |
| [Reading history and archives](architecture/reading-data.md) | Timing, completions, projections, correction, imported history and scoped deletion |
| [Reader interaction and appearance](architecture/reader.md) | Selection, notes, themes, typography, search, auto-reading and keyboard input |
| [Publication delivery](architecture/publication.md) | Startup, content windows, EPUB resources, media and book styles |
| [Content editing](architecture/editor.md) | TXT and EPUB workbenches, draft undo, sparse saves and revision maps |
| [Reading resources](architecture/resources.md) | Dictionaries, rule transfer, speech and selection translation |
| [AI conversations](architecture/ai.md) | Connections, models, context, tools, evidence, retries and background jobs |
| [Activity and discussion](architecture/community.md) | Profiles, ideas, reviews, managed files and notifications |
| [Web navigation and data flow](architecture/clients.md) | Home projection, scheduling, receipts, page back navigation and UI state |
| [Cross-client interaction and verification](architecture/client-patterns.md) | Interface families, state lifetimes, localized errors, and high-risk verification |
| [Native clients](architecture/native.md) | Cross-client parity, host boundaries, settings ownership, daily reading, offline data and write replay |
| [External clients and downloads](architecture/integrations.md) | External API, download links, extension, Legado and e-ink clients |
| [Storage and migrations](architecture/persistence.md) | Drivers, format registry, schema evolution and book-model retirement |
| [Release construction and recovery](architecture/releases.md) | Build artifacts, launcher selection, health gate and rollback |

## API design

Use `/api/v1/` for application endpoints. The [route composition](../apps/server/src/app.ts) and [domain modules](../apps/server/src/modules) define the available routes. The [shared contracts](../packages/shared/src/contract.ts) and corresponding schemas define payloads. Independently shipped clients can lag the server; verify Swift encoding and decoding and affected external consumers before changing a contract. Follow [independent client compatibility](architecture/native.md#independently-released-clients).

- Routes parse and validate requests, apply [identity checks](architecture/identity.md) and delegate to domain services. Services enforce ownership and transaction boundaries. Reuse the [library permission helpers](../apps/server/src/modules/libraries/library-access.ts) instead of replicating access rules in each surface.
- Ordinary responses use `{ data: T }` or `{ error: { code, message, details? } }`. Map errors through [shared codes](../packages/shared/src/errors.ts) and [error middleware](../apps/server/src/middleware/error.ts). Preserve documented metadata, file streams and incremental protocols.
- **Request diagnostics**: `request-context` runs before `authGuard` on `/api/v1/*`, accepts a validated `X-Request-ID` or generates `req_<nanoid>`, echoes it on every API response, and writes one `http.request.completed` JSON record per non-successful-health request. `errorHandler` writes the single `app.unhandled_error` record for unexpected exceptions; logs never include query strings, bodies, credentials, usernames, or book content.

## Frequently referenced contracts

- [Imported reading history](architecture/reading-data.md#imported-reading-history-导入阅读历史) and [personal archive ownership](architecture/reading-data.md#archive-ownership-and-cleanup)
- [Hidden boundary](architecture/library.md#hidden-visibility-boundary) and [revision retention](architecture/library.md#collected-versions-and-revision-retention)
- [Page back navigation v1](architecture/clients.md#page-back-navigation-v1) and [reader themes and CSS](architecture/reader.md#themes-and-typography)
- [Architecture decision records](architecture/decisions.md) — stable identifiers and reasons for constraints

## 9.1 In-app self-update (ADR-25)

The container launcher selects and health-checks the managed application. The child prepares an update but cannot replace the launcher. See the [launcher contract](architecture/releases.md#in-app-self-update-adr-25) and [operator recovery procedure](deployment.md#backup-and-restore).

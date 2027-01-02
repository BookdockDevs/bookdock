# Bookdock Project Rules

## Scope and entry points

- Bookdock supports self-hosted libraries and device-local reading. The server and Web app deploy in one Docker container with a persistent data volume.
- Four workspace packages: `@bookdock/shared` (contracts/types/zod), `@bookdock/server` (Hono), `@bookdock/web` (React), and `@bookdock/extension` (MV3 browser extension, independently versioned, built and released).
- For the native iOS app and share extension, also follow [iOS project rules](apps/ios/AGENTS.md). Swift code is outside the pnpm workspace.

Start with the [architecture overview](docs/architecture.md) and [product vocabulary](CONTEXT.md). For changes to architecture, domain semantics, data models, or interface boundaries, update the owning architecture chapter before implementation. Small fixes that preserve the existing design do not require architecture edits.

Use the [developer entry points](docs/README.md#developer-entry-points) to find the relevant source and architecture. Record durable constraints in the architecture or beside the code they protect. Check historical plans against current architecture and code. Follow the [documentation maintenance rules](docs/README.md#documentation-maintenance) when updating guidance.

## Workflow and authorization

- For plans and reviews, deliver the requested analysis without implementing changes unless authorized.
- Read files, edit task-related files, and run local checks with disposable data autonomously. Use the user's existing authorization for subsequent steps; ask only when a consequential decision remains unresolved, such as expanding scope, modifying real persistent data, or deploying.
- Preserve unrelated working-tree changes. Do not commit, push, open PRs, or deploy unless explicitly authorized; authorization for one action does not imply the others.
- For implementation tasks, continue through relevant checks, inspect results, and fix failures caused by the change. Report existing or blocked failures separately.
- Do not create report or summary files unless explicitly requested.

## Fix strategy and implementation scope

- Before implementing a feature or port, inspect the closest sibling in the target client for ownership, data flow, UI and recovery. Trace the source feature for ports. Start with the [exemplar map](docs/README.md#developer-entry-points) and apply the relevant [interaction and verification rules](docs/architecture/client-patterns.md).
- Confirm the actual cause and required behavior before making the smallest useful fix. Trace the failure to the layer that owns the behavior and check other entry points that share the cause.
- Choose the smallest change that fully resolves the cause across affected paths. A shared fix can be preferable to several smaller patches at call sites. Verify the original failure and relevant related paths.
- For dependency issues, check the installed version and supported APIs. Prefer a documented, compatible fix. Upgrade only when the change addresses a demonstrated need and verify affected consumers.
- Validate at trust boundaries. Avoid fallbacks that hide invalid internal state or turn failed writes into apparent success.
- Keep straightforward logic inline. Extract helpers for meaningful reuse, complexity, or an independently testable boundary. Avoid arbitrary line or repetition thresholds.
- Add abstractions, dependencies, configuration, or compatibility layers only for demonstrated needs. Explain non-obvious restructuring.
- Remove superseded code and unused imports in the affected scope. Preserve paths required by supported clients, migrations, or recovery. Avoid unrelated cleanup.

## Architecture and data ownership

### Server

- Server organized by domain modules, with thin routes and service orchestration. Avoid adding cross-module service dependencies; use established permission helpers and interfaces. Existing cross-module imports are not a reason for unrelated refactoring.
- Key interfaces first: `StorageDriver` (storage/), `FormatRegistry` (formats/). New storage/format = implement interface + register, no service changes.
- Don't extract `@bookdock/db` or `@bookdock/storage` yet. Cohesive modules + interfaces suffice. Extract when a second consumer (CLI/Tauri) appears.
- Server-side user-private records require a `userId` FK and ownership checks in queries. Distinguish read access, personal-data writes, and shared-content changes.
- Authorize shared content through library relationships, visibility, and the helpers in `apps/server/src/modules/libraries/library-access.ts`. Reading does not require personal ownership or collection.
- Every new table must have an explicit ownership and authorization model. Shared content tables (such as `book_versions`, `content_revisions`, and `blobs`), relationship tables, and instance-level tables do not automatically require `userId`; follow the documented domain model (see [ADR-12](docs/architecture/decisions.md) for instance ownership and its successor). Shared content-hash blobs must be reference-checked before physical deletion.

### Device data and offline behavior

- Identify the source and owner of each operation. Keep device-local import and reading available without sign-in or connectivity. Never invent server IDs for local books.
- Cached server books retain their instance, account, book version, and revision. Scope pending writes, retries, and late responses to their original context.
- Preserve unsynced user data across failures and account changes. Upload local content or reading records only through an explicit user action or configured sync flow.

### Cross-client compatibility

- Check the [capability matrix](docs/capabilities.md) when changing user-visible support, prerequisites, or platform scope. Update affected rows and evidence links in the same change, including removals. Verify the client entry point and the operation it invokes. Distinguish book ownership from service requirements and record only agreed product decisions. See [documentation maintenance](docs/README.md#documentation-maintenance).
- When changing a domain rule or contract, trace affected consumers across Web, the browser extension, iOS, future native clients, Kindle, and external integrations. Check only the paths involved.
- When porting a Web feature to a native client or syncing behavior across clients, follow the [cross-client parity and host boundaries](docs/architecture/native.md#cross-client-parity-and-host-boundaries) (including copy alignment with Web locales, state/cache memory, and explicit reporting of any intentional differences—never silently drop workflows or error paths).
- Preserve compatibility with independently released clients unless a breaking change is explicitly intended. Inspect Swift encoding and decoding when relevant. TypeScript checks do not cover native clients.
- Follow the [shared logic delivery matrix](docs/architecture/native.md#shared-logic-delivery-matrix) for native clients: wire new `packages/shared` / `build-native-reader.mjs` exports and bundled JSON policy files (such as `reading-sync-failures.json`) into both iOS and Android rather than leaving one client on a hand-coded duplicate; host DOM-free Android JS bundles on the shared `NativeJsHost` instead of spawning new offscreen WebViews; use declarative codecs (`Codable` on iOS, `@Serializable` + `BookdockJson` on Android — avoid adding new hand-written `org.json` DTO codecs); and keep native logic split by domain (`Data/Device/`, `Server/`, `Reader/` on iOS; `model/`, `data/device/`, `data/server/`, `reader/` on Android) rather than growing monolithic files.

## Coding conventions

Follow the affected module's conventions for style choices. Keep changes local and preserve documented invariants.

### General

- Write code, comments, logs, commit messages, and PR titles and descriptions in English. Save source and configuration as UTF-8 without BOM, including when using PowerShell.
- Support Windows development and Linux Docker deployments. Use `node:path` and Drizzle/SQLite abstractions instead of platform-specific shell fragments.
- Use kebab-case for new TypeScript directories and module filenames, with role suffixes such as `books.routes.ts`. Use PascalCase for components, types, and interfaces, and camelCase for functions and variables.
- Group imports with blank lines in this order — standard library, third-party, workspace packages, internal paths. Sort alphabetically within groups.
- Comment on non-obvious reasons, invariants, and trade-offs in present tense; avoid historical phase/plan numbers, mockup references, or competitor name-drops (keep external product names only for actual integrations or format compatibility). Include an issue number or owner with every TODO.

### Server and API

- Use nanoid strings from `apps/server/src/lib/id.ts` for new entity IDs. Use composite keys where the relationship defines identity. Avoid auto-increment IDs.
- Store timestamps as INTEGER Unix milliseconds. Give stable, frequently queried fields dedicated columns and keep rarely queried, evolving metadata in JSON.
- Auth: Follow the [session, setup, and identity rules](docs/architecture/identity.md). Use the existing auth guard and owner middleware for account and instance authorization. Guest access is anonymous and limited to allowed reads.
- Validate server configuration with Zod and enforce upload size limits. Never commit secrets. Use the existing environment configuration and preserve the generated `JWT_SECRET` fallback under `DATA_DIR`.
- Use `/api/v1/...` for API routes. Define shared domain types and validation in `@bookdock/shared`. Update contracts and schemas with route or payload changes.
- Ordinary JSON responses use `{ data: T }` on success and `{ error: { code: string, message: string, details?: unknown } }` on failure. Preserve documented response metadata, file downloads, and streaming protocols.
- Keep error codes and HTTP status mappings in `packages/shared/src/errors.ts`. Services throw `AppError(code, message?, details?)`. Routes and centralized error middleware produce HTTP responses. Catch locally only for recovery or translation.

### Web

- Keep pages in `pages/`, feature components in `features/<name>/components/`, and shared UI in `components/ui/`. Name files after their primary component. Small private components may stay alongside it.
- Prefer a `ComponentNameProps` interface near the top of the file. Use type aliases when they express the shape more clearly, such as a discriminated union.
- Fetch server state through TanStack Query hooks in `api/hooks/`. Reserve effects for lifecycle and external integrations. Handle errors through mutation callbacks or global QueryClient defaults.
- Keep the Query cache authoritative for server state. Use Zustand in `stores/` for client preferences and UI state. Give editable drafts and snapshots an explicit lifecycle. Keep authentication tokens out of client state and use the HttpOnly cookie.
- Use TanStack Router search parameter schemas for URL state. Compute derived values directly and memoize expensive calculations or references that need stability.
- Default UI text to Chinese. Add Chinese and English strings to `apps/web/src/i18n/locales/`. Reuse existing UI and notification patterns.
- Use Tailwind CSS 4 utilities and semantic palette colors for app UI. Use custom CSS only when utilities cannot express the behavior. Follow existing rendering and theme mechanisms for publication content.
- Class order: layout → sizing → spacing → background/border → typography → interaction (hover/focus/active).
- Avoid unnecessary secondary labels and descriptions. Prefer clear labels, layout, and interaction; keep help text only for non-obvious constraints or consequences, and preserve accessible names.

### Android UI

- When porting an existing feature to Android, follow the [Android porting completion criteria](apps/android/README.md#porting-and-verification).
- Treat Bookdock's design language as the primary visual requirement. Use the equivalent iOS Bookdock screen as the benchmark for visual quality, hierarchy, density, typography, and interaction feedback. Implement Android UI natively in Jetpack Compose. Use Material 3 components where their behavior or styling supports the design. Visual conformance to Material 3 is optional. Follow the [native design and parity rules](docs/architecture/native.md#cross-client-porting-ui-philosophy-and-parity-rules).
- Preserve platform integration, accessibility and existing workflows. Compare the same implemented screen and representative states side by side before calling a visual redesign aligned. Use Compose Preview for static comparisons and the existing device workflow for interaction acceptance.

## Testing and verification

### Coverage

- Start with checks relevant to the changed behavior. Before adding a test, identify the concrete regression it would catch and check whether an existing case can cover it. Prioritize authorization, data integrity, migrations, format compatibility, important error paths, and core workflows. Routine styling changes, native prop forwarding, and duplicate coverage do not need new tests. Documentation-only edits do not require application tests.
- Test server services and routes with Vitest and Hono testing utilities. Use Testing Library for Web components and hooks. Build fixtures from shared domain types.
- Prefer observable behavior and accessible state in component tests. When an intentional change makes a test fail, check whether the old assertion protects a requirement worth keeping. Remove checks for obsolete or incidental details. Use semantic assertions for the behavior worth retaining and use browser checks for layout.
- During implementation or test cleanup, remove confirmed obsolete or redundant tests within the current scope and run the affected checks in the same change. Before removing duplicate coverage, identify the retained test that guards the meaningful behavior.

### Behavior checks

- Verify interaction changes on the actual page when supported. Report any behavior left unverified.
- For permission changes, check relevant roles and rejected paths. For schema/migration changes, verify fresh databases and upgrades from representative existing structures using disposable data.

### Check selection

- During development and before local commits, run relevant tests and affected type checks; run lint as appropriate. Broaden checks when the impact is unclear.
- After moving files or changing imports, run affected type checks and root `pnpm lint`. After shared type changes, run root `pnpm typecheck` across all workspace packages.
- For extension changes and shared inputs covered by [extension CI](.github/workflows/extension.yml), include `pnpm build:extension` when verifying packaging.
- Before pushing or merging, run `pnpm lint`, `pnpm typecheck`, and `pnpm test`. Reuse passing results for the same revision if the relevant environment is unchanged. Documentation-only changes do not require application checks.
- If a check is blocked, report what ran, what did not, and why. Never present an unrun check as passed.

## Development commands

- Use `rg` and `rg --files` to locate code. Reuse installed dependencies. Run `pnpm install` only when needed.
- Confirm scripts in the relevant `package.json`. Put pnpm filters before the script name.

| Task | Command |
| --- | --- |
| Server on port 18423 | `pnpm --filter @bookdock/server dev` |
| Web on port 5173 with API proxy | `pnpm --filter @bookdock/web dev` |
| Server and Web | `pnpm dev` |
| Package suite or type check | `pnpm --filter <package-name> test` or `pnpm --filter <package-name> typecheck` |
| Focused test from the package directory | `pnpm exec vitest run <test-file> -t "<test name>"` |
| Repository OxLint | `pnpm lint` |
| Workspace type checks | `pnpm typecheck` |
| Shared, Server, Web, and Extension Vitest suites | `pnpm test` |

Root lint, type checks, and tests are separate [CI checks](.github/workflows/ci.yml). Server and Web package `lint` scripts run TypeScript checks.

## Git and PRs

- Keep `main` deployable. Use lowercase kebab-case branch names under `feature/`, `fix/`, or `chore/`. Squash merge through PRs into `main`.
- **Commit messages**: conventional commits — `feat:`, `fix:`, `refactor:`, `docs:`, `chore:`, `test:`, `perf:`. Example: `feat(server): add book upload endpoint`.
- **PR title format**: `[<project_name>] <Title>` (e.g. `[server] support book upload`).

## Communication

- Report findings/risks first, then change summary.
- Keep the handoff concise: what changed, what was checked, and any remaining limitation. Distinguish static review, automated checks, and runtime/browser evidence; state whether work remains local, was committed, or was pushed.

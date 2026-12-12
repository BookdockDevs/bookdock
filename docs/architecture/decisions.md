# Architecture decision records

Identifiers are permanent. Follow each ID to the owning chapter for current behavior. A retired mechanism is not a requirement to restore it.

| ID | Decision | Reason or consequence |
|---|---|---|
| [ADR-01](clients.md) | TanStack Router over react-router-dom | Keep navigation, validated URL filters and history restoration on the same router. |
| [ADR-02](persistence.md) | Don't extract @bookdock/db / storage packages yet | Keep persistence cohesive until a second consumer needs an independent package. |
| [ADR-03](identity.md) | Multi-user schema pre-wired | Enforce account ownership in queries, including on single-user installations. |
| [ADR-04](persistence.md) | StorageDriver / FormatRegistry interfaces first | Add backends and parsers without branching in domain services. |
| [ADR-05](integrations.md) | Unified `/api/v1` version prefix | Preserve contracts for independently updated clients. |
| [ADR-06](persistence.md) | nanoid string primary keys | Use portable opaque IDs; relationship keys can instead be composite. |
| [ADR-07](clients.md) | shadcn/ui code ownership, on-demand generation | Allow local accessibility and interaction changes without a separate component fork. |
| [ADR-08](persistence.md) | JSON columns for unstable fields, columns for stable ones | Promote stable query keys to indexed columns rather than scanning JSON. |
| [ADR-09](publication.md) | Vendored Foliate engine | Keep one publication engine across hosts; record intentional patches next to the vendor copy. |
| [ADR-10](reading-data.md) | Personal notes and bookmarks | Keep personal notes independent from shared bytes. Migration 0039 supersedes the original table layout. |
| [ADR-11](identity.md) | HttpOnly session and fresh account checks | Keep credentials out of UI state and recheck the account. Opaque server sessions replace JWT cookies. |
| [ADR-12](identity.md) | Instance settings ownership (original model superseded) | Instance policy is not personal data. Migration 0040 replaces the legacy settings table with the instance row. |
| [ADR-13](resources.md) | fonts table two-scope ownership (user/instance) | Distinguish resource ownership from permission to consume a published font. |
| [ADR-14](resources.md) | TTS visible-DOM segments and user-owned online configuration | Speak rendered text so highlighting follows visible transformations. |
| [ADR-15](resources.md) | unified reader TTS engines and multiple user AI services | Separate playback state from the selected local or remote speech service. |
| [ADR-16](ai.md) | AI chat gateway and explicit reader context | Keep provider credentials server-side and limit text sent to the requested context. |
| [ADR-17](ai.md) | Historical AI lexical index (retired); bounded book retrieval | Use bounded on-demand retrieval rather than maintaining a permanent lexical index. |
| [ADR-18](ai.md) | Historical optional AI embeddings and hybrid retrieval (retired) | Do not require a persistent vector store or an embedding provider to read a book. |
| [ADR-19](ai.md) | persisted AI citations and source navigation | Navigate only to source locations backed by recorded evidence. |
| [ADR-20](ai.md) | bounded AI search over user-owned book annotations | Restrict retrieval to the caller’s accessible personal records. |
| [ADR-21](ai.md) | bounded recipe for historical AI retry | Retry with the recorded context boundary, not a silently widened scope. |
| [ADR-22](integrations.md) | companion browser extension as an isolated app in the monorepo; connected uploader active, local reader shelved | Isolate extension permissions and release cadence from the Web application. |
| [ADR-23](publication.md) | Readest foliate-js as the EPUB compatibility baseline | Preserve upstream compatibility while tracking host-specific differences explicitly. |
| [ADR-24](identity.md) | operation-scoped access tokens for external clients | Grant integrations individual operations without handing them an ambient session. |
| [ADR-25](releases.md) | in-container self-update via launcher and volume-held releases | Keep activation and rollback outside the application being replaced. |
| [ADR-26](persistence.md) | Tiered WebDAV or S3 storage with bounded cache | Allow remote book storage without treating an evictable cache as the only copy. |
| [ADR-27](catalog.md) | per-user personal metadata sources in a bounded QuickJS sandbox | Constrain source execution and keep each account’s variables private. |
| [ADR-28](device.md) | device vault and unified bookshelf as the shipped client model | Share presentation, never credentials or implicit ownership, across sources. |
| [ADR-29](device.md) | explicit one-way device-book upload migration and removable server-book full-book cache with offline write replay | Migration transfers authority; a removable download must retain its original authority. |
| [ADR-30](device.md) | Web offline device-library boot via versioned static Service Worker and decoupled auth/font gates | Allow offline startup without caching authenticated API responses as shell assets. |

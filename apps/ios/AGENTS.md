# BookDock iOS Development Rules

These rules supplement the repository root [AGENTS.md](../../AGENTS.md) for the iOS app and share extension. Read the [architecture](../../docs/architecture.md) and [iOS development guide](../../docs/local/ios/README.md) before changing library ownership, API contracts, or sync behavior.

## Product and Data Ownership

- Support local import and reading without signing in. Local and instance books share the bookshelf, book details, and reader. Route reads and writes by book identity and permissions. An offline download retains its original instance, account, book version, and content revision.
- Follow the [settings design](../../docs/local/ios/data-and-settings.md) when adding or changing a preference. Device preferences persist across account changes. Shared controls such as title cleanup and trash retention use standalone device values when signed out and the current account's values when signed in. Use one control for a preference that applies to the same task across libraries.
- Reuse instance configuration for instance services. Keep account caches scoped to the original instance and account. Present settings by task and identify the destination in actions that transfer data. Confirm the current resource design before changing resource storage or sharing.
- Choose services independently of book ownership. A local book can use instance services, and an instance book can use iOS system speech. Keep existing AI conversations bound to their original connection and model. Make the destination clear when switching where book text or conversation history is sent.
- For future iCloud work, scope sync to the personal library. A book and its reading records use one sync path. Moving a local book to an instance requires an explicit migration through the existing flow. Treat future LAN sharing as a user-initiated, temporary transfer.

## Cross-Platform Behavior and API Contracts

- Before changing a feature, trace the equivalent Web workflow, the shared contract, and the server implementation. Reuse Foliate, `reader-core`, shared domain rules, and existing `/api/v1` endpoints where applicable. SwiftUI handles native interaction. The native host handles files, credentials, lifecycle, and system integrations. Verify any Swift implementation of shared behavior against common fixtures.
- For API work, trace server validation, shared schemas, Web calls, Swift encoding and decoding, and the resulting UI or persistence. Check filters, sorting, pagination, permissions, revisions, and write receipts as applicable. Preserve distinctions among omitted fields, explicit nulls, empty values, and false.
- During feature reviews, record Web and iOS differences in the [iOS verification guide](../../docs/local/ios/verification.md). Mark each reviewed item as a native equivalent, out of iOS scope, deferred, or a gap in a supported workflow. Include the Web and iOS entry points, user impact, the reason for the decision, and the verification status. Record undecided items as pending a decision. Update the same entry when the implementation or verification changes.
- Scope requests, caches, and offline operations to the relevant instance, account, book, and revision. A late response can update only its original scope. Retry writes with the original operation ID and use the matching receipt to confirm the result.

## SwiftUI and Feedback

- Prefer system navigation, menus, sheets, file pickers, sharing, and undo. Reuse existing screens and components. Check layouts on compact iPhone widths and iPad, as well as light and dark appearance, Dynamic Type, and VoiceOver where relevant. Provide availability handling for APIs newer than the deployment target, currently iOS 17.0.
- Use the system blue accent for primary actions and selection indicators that need emphasis. Use semantic foreground styles for labels and ordinary icons, and keep the main tab bar and everyday reader controls monochromatic. Scope `.tint` to the controls it is meant to affect, and keep the native green switch for settings toggles.
- Keep reading theme colors in the publication and theme samples. Pair selection color with a checkmark or another visible cue, and expose selection to accessibility. Verify both light and dark appearances, including contrast on theme samples.
- Give each value one state owner. Keep transient interaction state in views and use existing models and services for data access and mutations. Keep expensive file processing off the main actor. Cancel view-owned work when the view leaves. Let the original data scope finish operations it already owns.
- Show feedback where the action happened. Update controls after success, and show progress or actionable failures near the affected item. Reserve transient banners for significant outcomes that are otherwise hard to see in the current screen. Use system confirmations for decisions that need immediate attention. Make recovery discoverable through system undo, Recently Deleted, or an appropriate control in context.

## Previews and Acceptance

- Add or update a named Xcode `#Preview` when adding or substantially changing a user-facing screen. Use isolated sample data and cover the affected states, such as empty, failed, offline, or restricted access. Keep previews independent of personal data, real accounts, and live instances.
- Record the screen, Swift file, Preview name, and review status in the iOS verification guide. Mark user-requested visual changes as implemented when ready for review. Mark user acceptance after the user has reviewed them.
- Run checks proportionate to the change. Report build, Canvas, simulator, instance integration, and signed device results separately. For persistence or sync changes, verify affected upgrade, disconnect, retry, and conflict paths. For API changes, verify the relevant permissions and rejection paths.

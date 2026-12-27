<div align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./apps/web/public/favicon-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="./apps/web/public/favicon.svg" />
    <img src="./apps/web/public/favicon.svg" alt="Bookdock" width="72" height="72" />
  </picture>
  <h1>Bookdock</h1>
  <p>A self-hosted online e-book library</p>
  <p><a href="./README.md">中文</a> · English</p>
  <p>
    <a href="https://github.com/BookdockDevs/bookdock/releases"><img src="https://img.shields.io/github/v/release/BookdockDevs/bookdock?style=flat-square&amp;label=release" alt="Latest release"></a>
    <a href="https://hub.docker.com/r/loofffff/bookdock"><img src="https://img.shields.io/badge/Docker-loofffff%2Fbookdock-2496ED?style=flat-square&amp;logo=docker&amp;logoColor=white" alt="Docker image"></a>
    <a href="./LICENSE"><img src="https://img.shields.io/github/license/BookdockDevs/bookdock?style=flat-square&amp;label=license" alt="License"></a>
  </p>
</div>

Organize EPUB and TXT books, read them in the browser or on iOS, and keep your highlights, notes, and reading progress. Maintain a personal library or create shared libraries to share books and discuss what you read with others.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./docs/assets/screenshots/library-dark.jpg" />
  <img src="./docs/assets/screenshots/library-light.jpg" alt="Bookdock library home with shelves and categories on the left and book covers on the right" />
</picture>

## Highlights

- **Dual-library offline reading**: Read local device books directly without uploading, or cache server books locally to keep reading and taking notes offline with automatic sync on reconnect.
- **Deep reader customization**: Build shareable day/night themes with custom fonts, wallpapers, and book CSS, paired with MDict and online dictionaries, AI selection translation, and an AI reading assistant.
- **Built-in e-book editor**: Organize and update TXT chapters with rule previews, and edit EPUB navigation or XHTML side by side, complete with diff review and local draft recovery.
- **Multi-device ecosystem**: Includes a native iOS app, a lightweight e-ink interface, Legado book sources, a drag-and-drop browser extension, WeChat Read / Legado archive imports, and WebDAV / S3 external storage.

## Platforms

![Web](https://img.shields.io/badge/Web-4285F4?style=flat-square&logo=googlechrome&logoColor=white) ![Browser Extension](https://img.shields.io/badge/Extension-Chrome%20%7C%20Edge%20%7C%20Firefox-FF7139?style=flat-square&logo=firefox&logoColor=white) ![Android](https://img.shields.io/badge/Android-3DDC84?style=flat-square&logo=android&logoColor=white) ![iOS](https://img.shields.io/badge/iOS-000000?style=flat-square&logo=apple&logoColor=white) ![Kindle](https://img.shields.io/badge/Kindle-555555?style=flat-square)

- **Web**: Use Bookdock in a browser on a computer, phone, or tablet, with offline device books and removable full-book caches of server books for offline reading and writing.
- **Browser extension**: Install the standalone Chrome, Edge, or Firefox extension to drag and drop or pick EPUB/TXT files from any web page straight into your self-hosted library (see [the extension guide](./apps/extension/README.md)).
- **Android**: The native app is in development. See the [Android development guide](./apps/android/README.md). You can access your library today with a reader that supports Legado book sources.
- **iOS**: Native app for iPhone and iPad (iOS 17+), usable offline or with a self-hosted library. Download the unsigned IPA from [iOS Releases](https://github.com/BookdockDevs/bookdock/releases?q=%22BookDock+iOS%22&expanded=true); Legado book sources are also supported.
- **Kindle and other e-ink devices**: Use a lightweight reading interface designed for e-ink screens.

## Preview

### Web

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./docs/assets/screenshots/reader-layout-dark.jpg" />
  <img src="./docs/assets/screenshots/reader-layout-light.jpg" alt="Dream of the Red Chamber in the Bookdock reader, flanked by the table of contents and typography settings" />
</picture>

<details>
  <summary>Two-column reading and text selection</summary>

  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./docs/assets/screenshots/reader-selection-dark.jpg" />
    <img src="./docs/assets/screenshots/reader-selection-light.jpg" alt="Two-column reading view with the selection toolbar above a highlighted passage" />
  </picture>
</details>

### iOS

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./docs/assets/screenshots/ios-library-dark.jpg" />
    <img src="./docs/assets/screenshots/ios-library-light.jpg" alt="Bookdock iOS library cover view" width="31%" />
  </picture>
  &nbsp;
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./docs/assets/screenshots/ios-reader-dark.jpg" />
    <img src="./docs/assets/screenshots/ios-reader-light.jpg" alt="Bookdock iOS reader with selection toolbar" width="31%" />
  </picture>
  &nbsp;
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./docs/assets/screenshots/ios-appearance-dark.jpg" />
    <img src="./docs/assets/screenshots/ios-appearance-light.jpg" alt="Bookdock iOS typography and theme settings" width="31%" />
  </picture>
</p>

## Features

### Library & Devices

| Feature | Description |
| :--- | :--- |
| **Library management** | Upload EPUB and TXT books, organize them with shelves, categories, and tags, filter by source, search your collection, and manage books in batches. |
| **Device books** | Save and read EPUB and TXT books locally without uploading to the server. On Web, access the device library while signed in or when guest access is enabled and read offline once cached; on iOS, use it standalone without a server. Inspect device storage or choose **Upload** to migrate a book to your private server library. |
| **Offline full-book cache** | Cache a readable server book locally to keep reading and recording progress, annotations and reading time offline; queued writes sync on reconnect, with explicit cache update and clear actions. |
| **Browser extension** | Deliver EPUB and TXT files from any ordinary web page or upload tab via standalone Chrome/Edge and Firefox release packages. |
| **Book metadata** | Search built-in or personally installed sources to update book information and covers. Configure source settings in Settings, or build your own with the [metadata source template](https://github.com/BookdockDevs/metadata-source-template). |
| **Legado book source** | Generate a book source to browse, search, and read your library in readers that support it. |

### Reading & Tools

| Feature | Description |
| :--- | :--- |
| **Reading** | Customize fonts, layout, and page turns. Build day and night themes with palettes, wallpapers, book CSS, and automatic highlights. Apply them per book, share them as packages, or publish them on your instance. Use reading presets, the table of contents, bookmarks, full-book search, and Simplified/Traditional Chinese conversion. |
| **Fonts and media** | Use built-in fonts or upload your own, and play audio and video embedded in EPUB books. |
| **EPUB notes** | Read and copy notes in a popup, and return to your reading position after following a link within the book. |
| **E-ink reading** | Use a lightweight bookshelf and paginated reader, adjust display and tap zones, apply text replacements, and synchronize reading progress. |
| **Reading tools** | Look up words with custom MDict dictionaries and online/external dictionary rules, translate selections with AI, and use text-to-speech, automatic reading, and an AI reading assistant; configure services and customize the selection toolbar. |
| **Reading records** | Save progress, highlights, bookmarks, thoughts, and reviews; track reading time with customizable modules, multi-mode visualization charts, and an archive overview dashboard; clear a book's archive by All / Time / Notes scope. |
| **Excerpt sharing** | Create share cards for excerpts or ideas, customize templates and fonts, and copy or save the images. |

### Editing & Data

| Feature | Description |
| :--- | :--- |
| **Content editing** | Organize and update TXT chapters and preview chapter rules. Edit EPUB navigation and XHTML with a side-by-side source preview. Review changes before saving and recover local drafts. |
| **Text and table-of-contents rules** | Apply global or per-book text replacements, make individual corrections, and use TXT table-of-contents rules, with offline local rules and rule import/export. |
| **External storage** | Connect WebDAV or S3-compatible storage to browse and import books; store book files remotely with a local cache. |
| **Import and export** | Import books from external storage, download books individually or in batches; import reading history from WeChat Read and Legado, and export reading archives to structured JSON, Markdown, and CSV. |

### Sharing & Administration

| Feature | Description |
| :--- | :--- |
| **Sharing and discussion** | Create shared libraries, manage membership and access, share managed server books with download links, write reviews, and join discussions. |
| **External API** | Use scoped access tokens to query and update libraries, read personal reading archives, or connect an AI assistant via the [Agent Skill](https://github.com/BookdockDevs/bookdock-skill). |
| **Deployment and administration** | Self-host with Docker, manage accounts, registration, and guest access, and update from within the app. |

## Quick start

**1. Save the configuration**

With Docker installed, save the following as `docker-compose.yml`:

```yaml
services:
  bookdock:
    image: loofffff/bookdock:latest
    ports:
      - "18423:18423"
    volumes:
      - ./data:/data
    restart: unless-stopped
```

**2. Start Bookdock**

Run this command from the directory containing the file:

```bash
docker compose up -d
```

**3. Open your library**

Open [http://localhost:18423](http://localhost:18423) and follow the setup screen to create the owner account. For a remote deployment, replace `localhost` with your server address. The owner can enable registration or guest access in Settings.

### Updating & Backup

- **Updating**: Update from within the app, or run `docker compose pull && docker compose up -d` in the directory containing `docker-compose.yml`.
- **Backups**: For the default deployment, stop the container and copy all of `./data`, including hidden files. Include any external databases, externally supplied secrets and remote WebDAV/S3 files in the backup. Server backups exclude device books and unsynced records.
- **Deployment and recovery**: See the [deployment guide](./docs/deployment.md) for environment variables, proxy settings, backup scope and rollback.

## Ecosystem

- **[Browser extension](./apps/extension/README.md)**: Standalone Chrome, Edge, and Firefox extension for dragging or batch-pushing books from web pages.
- **[Bookdock Agent Skill](https://github.com/BookdockDevs/bookdock-skill)**: Connect an AI agent to search, upload, organize, and share books or inspect reading records in chat.
- **[Metadata source template](https://github.com/BookdockDevs/metadata-source-template)**: GitHub template repository for building custom personal book metadata sources.

## Documentation & Development

- [Docs index](./docs/README.md) · [Architecture](./docs/architecture.md) · [Capability matrix](./docs/capabilities.md) · [Changelog](./CHANGELOG.md)

Use the Node.js and pnpm versions specified in [package.json](./package.json):

```bash
pnpm install
pnpm dev # server on :18423, web dev server on :5173
```

### Client builds

- **iOS**: The published unsigned IPA contains the main app only. For a full build with the share extension, widgets, and Live Activities, run `pnpm install` on macOS and archive a signed Release build in Xcode; see the [iOS build guide](./apps/ios/README.md).

## License

Licensed under the [MIT License](./LICENSE).

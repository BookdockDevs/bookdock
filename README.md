<div align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./apps/web/public/favicon-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="./apps/web/public/favicon.svg" />
    <img src="./apps/web/public/favicon.svg" alt="Bookdock" width="72" height="72" />
  </picture>
  <h1>Bookdock · 书坞</h1>
  <p>自托管的在线电子书库</p>
  <p>中文 · <a href="./README.en.md">English</a></p>
  <p>
    <a href="https://github.com/BookdockDevs/bookdock/releases"><img src="https://img.shields.io/github/v/release/BookdockDevs/bookdock?style=flat-square&label=release" alt="最新版本"></a>
    <a href="https://hub.docker.com/r/loofffff/bookdock"><img src="https://img.shields.io/badge/Docker-loofffff%2Fbookdock-2496ED?style=flat-square&logo=docker&logoColor=white" alt="Docker 镜像"></a>
    <a href="./LICENSE"><img src="https://img.shields.io/github/license/BookdockDevs/bookdock?style=flat-square&label=license" alt="开源协议"></a>
  </p>
</div>

整理 EPUB 和 TXT 电子书，在浏览器或 iOS 客户端中阅读，保存划线、想法和阅读进度。你可以维护自己的个人书库，也可以创建共享书库，与其他读者分享书籍、交流阅读感受。

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./docs/assets/screenshots/library-dark.jpg" />
  <img src="./docs/assets/screenshots/library-light.jpg" alt="书坞书库首页，左侧是书架和分类，右侧展示藏书封面" />
</picture>

## 核心亮点

- **双书库与真离线**：本机书籍免上传即开即读；服务端书籍支持全本离线缓存，离线也能继续阅读并记录进度与笔记，重连后自动同步。
- **深度阅读定制**：支持自定义字体、正文 CSS、壁纸与可分享的日夜主题包，集成 MDict 与在线词典、划词 AI 翻译与 AI 阅读助手。
- **内置电子书编辑**：支持整理与更新 TXT 章节、预览分章规则，以及 EPUB 目录与 XHTML 源码分栏编辑，保存前可查看差异并恢复本地草稿。
- **多端与生态打通**：提供 iOS 原生客户端、墨水屏轻量界面、「阅读」书源与浏览器拖拽扩展，支持微信读书/「阅读」历史档案导入与 WebDAV / S3 外部存储。

## 支持平台

![Web](https://img.shields.io/badge/Web-4285F4?style=flat-square&logo=googlechrome&logoColor=white) ![Browser Extension](https://img.shields.io/badge/Extension-Chrome%20%7C%20Edge%20%7C%20Firefox-FF7139?style=flat-square&logo=firefox&logoColor=white) ![Android](https://img.shields.io/badge/Android-3DDC84?style=flat-square&logo=android&logoColor=white) ![iOS](https://img.shields.io/badge/iOS-000000?style=flat-square&logo=apple&logoColor=white) ![Kindle](https://img.shields.io/badge/Kindle-555555?style=flat-square)

- **Web**：在电脑、手机和平板的浏览器中使用，支持离线阅读本机书籍，也可缓存服务端书籍后离线阅读与记录。
- **浏览器扩展**：在 Chrome、Edge 和 Firefox 中安装后，可从任意网页拖拽或选取 EPUB / TXT 一键推送到自建书坞（详见 [扩展说明](./apps/extension/README.md)）。
- **Android**：原生 App 开发中，详见 [Android 开发说明](./apps/android/README.md)。目前可通过支持「阅读」书源的阅读器访问书库。
- **iOS**：支持 iPhone 与 iPad（iOS 17+），可离线使用或连接自托管书库。前往 [iOS Releases](https://github.com/BookdockDevs/bookdock/releases?q=%22BookDock+iOS%22&expanded=true) 下载无签名 IPA 自签安装，也支持「阅读」书源。
- **Kindle 等墨水屏设备**：使用专为墨水屏优化的轻量阅读界面。

## 界面预览

### Web

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./docs/assets/screenshots/reader-layout-dark.jpg" />
  <img src="./docs/assets/screenshots/reader-layout-light.jpg" alt="书坞阅读器打开《红楼梦》，正文两侧分别展开目录和排版设置" />
</picture>

<details>
  <summary>双栏阅读与划词工具</summary>

  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./docs/assets/screenshots/reader-selection-dark.jpg" />
    <img src="./docs/assets/screenshots/reader-selection-light.jpg" alt="书坞双栏阅读《红楼梦》，选中的文字上方显示划词工具栏" />
  </picture>
</details>

### iOS

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./docs/assets/screenshots/ios-library-dark.jpg" />
    <img src="./docs/assets/screenshots/ios-library-light.jpg" alt="书坞 iOS 书库封面视图" width="31%" />
  </picture>
  &nbsp;
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./docs/assets/screenshots/ios-reader-dark.jpg" />
    <img src="./docs/assets/screenshots/ios-reader-light.jpg" alt="书坞 iOS 阅读器与划词工具栏" width="31%" />
  </picture>
  &nbsp;
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="./docs/assets/screenshots/ios-appearance-dark.jpg" />
    <img src="./docs/assets/screenshots/ios-appearance-light.jpg" alt="书坞 iOS 排版与主题设置" width="31%" />
  </picture>
</p>

## 主要功能

### 书库与多端

| 功能 | 说明 |
| :--- | :--- |
| **书库管理** | 上传 EPUB 和 TXT，通过书架、分类和标签整理藏书，按来源筛选，搜索书籍并批量管理。 |
| **本机书籍** | 在本地保存和阅读 EPUB / TXT 而不上传服务器。Web 端在已登录或允许游客访问时可进入设备库，首次加载后可离线阅读；iOS 端无需服务端即可直接使用。支持统一书架、存储空间查看，以及一键「上传」迁移到服务端私人书库。 |
| **离线全本缓存** | 为可读的服务端书籍建立本地全本缓存，离线继续阅读并记录进度、笔记与阅读时长，重连后自动同步；支持更新缓存与清除缓存。 |
| **浏览器扩展** | 通过独立发布的 Chrome / Edge / Firefox 扩展，在网页上拖拽投送或批量上传书籍到私人书库。 |
| **书籍信息** | 从内置或个人安装的元数据来源搜索并更新书籍信息和封面，支持在设置中配置来源参数，或基于 [元数据来源模板](https://github.com/BookdockDevs/metadata-source-template) 自行扩展。 |
| **阅读书源** | 生成「阅读」书源，在支持书源的阅读器中浏览、搜索和阅读书库。 |

### 阅读与辅助

| 功能 | 说明 |
| :--- | :--- |
| **阅读体验** | 自定义字体、排版和翻页方式，用配色、壁纸、正文 CSS 和自动高亮组合日夜主题，可按书设置、打包分享或在实例内共享。支持阅读预设、目录、书签、全书搜索和简繁转换。 |
| **字体与媒体** | 使用内置字体或上传自定义字体，播放 EPUB 中的音频和视频。 |
| **EPUB 注释** | 在浮层中查看和复制注释，跳转到书内链接后可返回原来的阅读位置。 |
| **墨水屏阅读** | 使用轻量书架和分页阅读，调整显示及翻页区域，应用文本替换并同步阅读进度。 |
| **辅助阅读** | 使用自定义 MDict 词典与在线/外链词典规则、划词 AI 翻译、语音朗读、自动阅读和 AI 阅读助手；可配置相关服务并自定义划词工具栏。 |
| **阅读记录** | 保存阅读进度、划线、书签、想法与书评，自动记录阅读时长，提供支持自由排序与多维图表的可视化统计和归档看板；可按「全部 / 时长 / 笔记」范围清理单本档案数据。 |
| **书摘分享** | 将书摘或想法制作成分享卡片，自定义模板和字体，复制或保存图片。 |

### 编辑与数据

| 功能 | 说明 |
| :--- | :--- |
| **编辑书籍** | 整理和更新 TXT 章节、预览分章规则，编辑 EPUB 目录和 XHTML 正文，支持源码与分栏预览。保存前可查看差异，也可恢复本地草稿。 |
| **文本与目录规则** | 使用全局或单书文本替换规则、单处修正和 TXT 目录规则，支持离线本地规则与导入导出。 |
| **外部存储** | 连接 WebDAV 或 S3 兼容存储，浏览并导入书籍；支持将书籍文件存放在远端并使用本地缓存。 |
| **导入与导出** | 从外部存储导入书籍，批量下载与导出藏书；支持导入微信读书和「阅读」APP 历史阅读档案，并将个人划线、笔记与阅读数据导出为 JSON、Markdown、CSV 等结构化文件。 |

### 共享与运维

| 功能 | 说明 |
| :--- | :--- |
| **共享与交流** | 创建共享书库，管理成员和访问权限，为有权管理的服务端书籍创建免登录下载链接，发表书评并参与讨论。 |
| **外部 API** | 使用带操作权限的访问令牌查询和更新书库、读取个人阅读档案，并可配合 [Agent Skill](https://github.com/BookdockDevs/bookdock-skill) 接入 AI 助手。 |
| **部署与管理** | 使用 Docker 自托管，管理账户、注册和游客访问，并在应用内更新。 |

## 快速部署

**1. 保存配置**

安装 Docker 后，将以下内容保存为 `docker-compose.yml`：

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

**2. 启动服务**

在该文件所在目录运行：

```bash
docker compose up -d
```

**3. 开始使用**

打开 [http://localhost:18423](http://localhost:18423)，按页面提示创建书库所有者账户。远程部署时，将 `localhost` 替换为服务器地址。所有者可以在设置中开启注册或游客访问。

### 更新与备份

- **更新版本**：可以直接在应用内检查并更新，或在 `docker-compose.yml` 所在目录运行 `docker compose pull && docker compose up -d`。
- **数据备份**：默认部署请先停止容器，再完整备份 `./data`（含隐藏文件）。外置数据库、单独配置的密钥和 WebDAV / S3 远端文件需要另行备份。服务器备份不包含设备上的本机书和未同步记录。
- **部署与恢复**：参见[部署指南](./docs/deployment.md)，包括环境变量、反向代理、备份范围和更新回滚。

## 生态与扩展

- **[浏览器扩展](./apps/extension/README.md)**：Chrome / Edge / Firefox 独立扩展，支持网页拖拽与批量推送书籍。
- **[书坞 Agent Skill](https://github.com/BookdockDevs/bookdock-skill)**：接入 AI Agent，通过对话检索、上传、整理书籍及查看阅读记录。
- **[元数据来源模板](https://github.com/BookdockDevs/metadata-source-template)**：用于编写自定义个人书籍元数据来源的 GitHub 模板仓库。

## 文档与本地开发

- [文档索引](./docs/README.md) · [架构设计](./docs/architecture.md) · [功能矩阵](./docs/capabilities.md) · [更新日志](./CHANGELOG.md)

本地开发请使用 [package.json](./package.json) 指定的 Node.js 和 pnpm 版本：

```bash
pnpm install
pnpm dev # 服务端运行在 :18423，前端开发服务器运行在 :5173
```

### 客户端构建

- **iOS**：公开发布的无签名 IPA 仅含主 App；如需包含分享扩展、小组件和实时活动的完整版本，可在 macOS 上执行 `pnpm install` 后通过 Xcode 以 Release 配置签名归档，详见 [iOS 构建说明](./apps/ios/README.md)。

## 开源协议

本项目基于 [MIT License](./LICENSE) 开源。

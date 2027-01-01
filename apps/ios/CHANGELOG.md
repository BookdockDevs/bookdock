# BookDock iOS Changelog

## [Unreleased]

### English

- Manual timers now survive leaving the reader and reopening the app. Choose a 1, 5, 10 or 30 minute grace period in More Settings. Return in time to resume without counting time away, or let the record save automatically. Dismissing the save sheet keeps the timer paused until you resume. Active Live Activities still count background time.

- Reopened AI conversations keep their original model. Signing out or deleting a personal connection keeps its chat history private to that account.
- AI chat now sends the text of every selected chapter, including chapters other than the one on screen. Added missing English translations for model switching, chapter reading and citations.
- The library now reuses filtered and sorted books when switching tabs or updating unrelated settings.
- Opening a partially cached server book now decodes its resource list off the main thread to keep the interface responsive.
- Selecting the exact range of an existing highlight now opens its editing controls, so you can change its style or color, or delete it.
- Moved the reader's theme and layout code into the shared native reader module used by iOS and Android.
- Removed trailing full stops from selected Simplified Chinese empty-state descriptions and short notices.
- The reader keeps your view steady when synced progress points to text already on screen or arrives after you have continued reading.
- Full-text search no longer repeats the keyboard search prompt in the header when there are no results yet.
- Selecting a full-text search match now checks the target location before moving the page, reports a failure without jumping to the start of the chapter when it cannot be matched, and handles fixed-layout EPUB pages without false errors.
- Fixed continuous scroll keeping disconnected chapters after jumping to another chapter, which could scroll into a previously loaded chapter or skip intermediate chapters, and ensured preloading resumes for the new chapter.

### 中文

- 手动计时支持退出阅读器和重启后恢复。在「排版 → 更多设置」可选 1、5、10 或 30 分钟宽限期。期限内返回继续累计，离开期间不计时，超时自动保存。下滑关闭保存面板后保留暂停状态，可从计时胶囊继续。实时活动运行时仍支持后台计时。

- 重新打开 AI 对话时沿用原模型。退出登录或删除个人连接后，只有原账号能查看关联的对话历史。
- AI 对话会发送所有选中章节的正文，修复引用非当前章节失败或混选时遗漏章节的问题。补齐了切换模型、读取章节和引用提示的英文翻译。
- 切换标签页或修改与书库无关的设置时，复用已有的筛选和排序结果，减少书库重复计算。
- 打开已缓存部分内容的服务器书籍时，改在后台解析资源清单，减少界面卡顿。
- 重新选中一条已有划线的完整范围时，会直接打开划线编辑气泡，可以改样式、换颜色或删除划线。
- 阅读器的主题与排版改用 iOS 和 Android 共用的原生阅读器模块。
- 去掉了部分简体中文空态说明和短提示末尾的句号。
- 同步多端阅读进度时，如果目标正文已在屏幕内，或你已继续滚动或翻页，阅读器会保留当前位置。
- 全书搜索尚无结果时，不再在顶栏和空态区域重复显示「按键盘搜索键开始搜索」。
- 点击全书搜索结果时，流式书籍会先校验目标位置再跳转，无法匹配时保留当前位置并提示失败；固定版式 EPUB 也会按页正常跳转而不再误报失败。
- 修复滚动模式下跳转章节后仍保留不连续旧章节的问题，避免继续滚动时误入先前加载的章节或跳过中间章节，并确保新章节正常触发预加载。

## [1.0.0]

### English

BookDock for iPhone and iPad can be used as a standalone offline reader or connected to a self-hosted BookDock library.

#### Device library and reading

- Start reading without an account or server. Import EPUB and TXT from Files, organize books with shelves, categories, and tags, edit covers and metadata, and recover books from Recently Deleted.
- Resume where you left off, jump through the table of contents, search the full text, and follow EPUB footnotes. Read by page or in continuous scroll, with optional automatic page turning and a paper curl effect on supported devices.
- Set fonts, margins, line spacing, and day and night themes. Save reusable presets or customize an individual book. The reader also supports Simplified and Traditional Chinese conversion, system read-aloud voices, and local MDX dictionaries.

#### Reading archive and migration

- Keep bookmarks, highlights, and notes with each book. Track reading time automatically or add it manually, and review reading statistics and finished books in the archive.
- Import reading history from a Legado backup and highlights and thoughts from WeRead. Link imported records to books in the library and export reading records as structured files.

#### Self-hosted libraries

- Connect to your BookDock server to browse libraries you can access, collect books, and download complete copies for offline reading. On compatible servers, progress and supported reading records made offline can sync back to the original account after reconnecting.
- Device books stay on the device when you connect. Use the book's transfer action when you want to move a device book and its reading records into your private server library.

#### Installation

The unsigned IPA contains the main app for self-signing on iOS 17 or later. Import books from within the app. The share extension, widgets, and Live Activities require the corresponding signed Xcode build.

### 中文

书坞 iPhone 和 iPad 客户端首次公开发布。可以把它当作独立的离线阅读器，也可以连接自托管的书坞服务端。

#### 本机书库与阅读

- 无需账号或服务端即可开始阅读。在 App 内从「文件」导入 EPUB 和 TXT，按书架、分类和标签整理书籍，编辑封面与书籍信息，也可以从「最近删除」找回误删的书。
- 打开书籍接着上次的位置读，用目录和全文搜索跳转，查看 EPUB 脚注。可选分页或连续滚动，支持自动翻页，兼容设备上还可以使用仿真翻页。
- 调整字体、边距、行距和日夜主题，可保存排版预设，也可只调整某一本书。阅读器支持简繁转换、系统语音朗读和本机 MDX 词典。

#### 阅读档案与迁移

- 按书保存书签、划线和笔记，自动记录或手动补记阅读时长，在档案里查看阅读统计和读完的书。
- 从「阅读」备份导入阅读档案，从微信读书导入划线和想法。导入的记录可以关联到书库里的书，阅读记录也可以导出为结构化文件。

#### 连接自托管书库

- 连接书坞服务端后，可以浏览有权访问的书库、收藏书籍，并下载整本书供离线阅读。在兼容实例上，离线产生的进度和受支持的阅读记录会在恢复连接后回传到原账号。
- 连接服务端后，设备书籍仍保存在本机。想把书籍和阅读记录一并移入服务端的私人书库时，可以从书籍操作中主动发起迁移。

#### 安装

首发提供适用于 iOS 17 或更新版本的无签名主 App IPA，由用户自行签名安装。书籍从 App 内导入。分享扩展、小组件和实时活动需要具备相应签名配置的 Xcode 构建。

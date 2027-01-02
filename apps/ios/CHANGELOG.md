# BookDock iOS Changelog

## [Unreleased]

### English

- Library cards show `<1%` for early progress and cap rounded percentages at 99% until you reach the end. Book details offer Continue Reading even when the last recorded progress is zero.
- Book details can show a cached cover while the higher-resolution image loads.
- When you open a book from a compatible server, the reader receives text replacement rules with the book so it can apply them before displaying the first page.
- The review editor now shows a character count when the title exceeds the limit and blocks saving until you shorten it.
- Tap an illustration in a reflowable book to zoom in, copy, save or share it. The same viewer is available for images in ideas and reviews.
- Open the book from a discussion or tap a quoted passage to return to the original text when available. You can also edit, share and delete your own ideas from discussion details.
- The font editor now previews each available typeface. Long-press a font card to see actions for that font.
- Tap the selected Library or Archive tab to scroll back to the top. If you're already at the top, tap it to refresh.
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
- Closing a large EPUB keeps its reader ready for five minutes, so reopening the same book resumes immediately instead of reloading it; memory pressure, account changes, or opening a different publication release the saved session.
- Automatic reading keeps the screen awake while it runs and restores the system sleep setting when it stops or the app leaves the foreground.
- Reversing direction during a page-curl drag now cancels the turn instead of completing it.
- The auto-reading speed slider and read-aloud rate slider now expose their setting names to VoiceOver.
- While AI capabilities are loading, the assistant waits for the instance model list instead of briefly showing a device model or an unavailable-model notice.
- When an AI reply finishes, its loading indicator and stop button disappear before the message is saved, and replies that finish after switching accounts no longer appear in the other account's conversation.
- Dictionaries settings now show loading errors, let you manage a single custom dictionary, and show a delete button on deletable rows while editing.
- Reading statistics that combine server and device history now count reading days and streaks from the merged daily records, and the all-time view calculates the current streak through today.
- Editing a review now saves image additions and removals from the editor without reloading the review first, and reviews accept titles up to 200 characters and bodies up to 100,000 characters.
- Book covers in the profile reading card now use a soft shadow.
- Qidian metadata lookup now fills tags from reader tags and uses larger 600px cover images.
- Collected books from shared libraries now show their source library in the More Info section of book details.
- Reader contents now show up to two lines for long chapter titles before truncating, so the distinguishing part of a title stays visible on iPhone.
- Manual reading records now support selecting start and end chapters (in addition to percentage progress) for books with chapter offsets or word counts, converting selections into compatible progress ranges, supporting single-chapter logging, and remembering your preferred input mode and start-time toggle on the device.
- EPUB Media Overlay audiobooks now highlight the current sentence as they play for both device and server books. The half-sheet player offers scrubbing, previous and next cue or chapter, and 0.5× to 2× speed, and Media Overlay supports Lock Screen and Control Center play, pause, skipping, and seeking. Starting read-aloud or Media Overlay now stops the other.
- Read-aloud and Media Overlay now share a sleep timer with fixed durations (10, 15, 30, 60, or 90 minutes), a custom duration, or 1, 2, or 3 chapters. The active timer or remaining chapter count stays visible in the speech and Media Overlay sheets, and playback pauses when the timer ends or the selected chapters finish. When the reading controls are hidden, a compact playback capsule shows the active playback and timer.
- While read-aloud is active, the speech sheet now offers previous chapter, next chapter, return to the narrated position, and read from the current page. Browsing another part of the book no longer stops narration or pulls the page back to the spoken text until you return to the narrated position or skip chapters.
- Lock Screen and Control Center playback info now shows the chapter or track as the title and "Author - Book Title" as the subtitle for both read-aloud and Media Overlay, and no longer puts sentence text in the album field.
- Tapping or selecting text covered by read-aloud highlights now selects or acts on the text normally instead of treating it as an annotation.

### 中文

- 书库卡片将不足 1% 的阅读进度显示为 `<1%`，未读到结尾时最高显示 99%。有阅读时间记录的书，即使进度为零，详情页也会显示「继续阅读」。
- 书籍详情加载高清封面时，可先显示已缓存的封面。
- 从兼容的服务端打开书籍时，阅读器会同时收到文本替换规则，可在显示第一页前应用替换。
- 书评标题超出字数限制时，编辑器会显示当前字数和上限，缩短标题后即可保存。
- 轻点流式排版书籍中的插图，即可放大、复制、保存或分享。想法和书评中的图片也支持这些操作。
- 在讨论详情中可查看书籍，轻点能定位的引文即可跳回原文。也可以直接编辑、分享或删除自己的想法。
- 字体编辑列表支持预览可用字体的字形，长按字体卡片即可查看该字体的操作菜单。
- 再次轻点当前选中的「书库」或「档案」标签可回到顶部。已在顶部时，轻点即可刷新。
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
- 关闭较大的 EPUB 后，阅读器会在五分钟内保持就绪，再次打开同一本书可直接恢复而无需重新加载；遇到内存压力、切换账号或打开其他书籍时会释放保留的会话。
- 自动翻页运行期间屏幕会保持常亮；停止自动翻页或 App 离开前台时恢复系统休眠设置。
- 仿真翻页拖动过程中反向回拉现在会取消翻页，而不是在松手后完成翻页。
- 自动翻页和朗读面板中的速度、语速滑块现在会向 VoiceOver 提供对应名称。
- AI 能力加载期间，助手会等待实例模型列表，不再短暂显示设备模型或「模型暂不可用」提示。
- AI 回复即将完成时，加载指示和停止按钮会在保存消息前隐藏；切换账号后才完成的回复不会再出现在另一个账号的对话中。
- 词典设置现在会显示加载错误，可以管理单个自定义词典，并在编辑状态下为可删除条目提供删除按钮。
- 合并服务端与本机历史的阅读统计现在会基于合并后的每日记录计算阅读天数和连续阅读天数，全部时间视图会计算截至今天的当前连续天数。
- 编辑书评时现在会按编辑器中的增删直接保存图片引用，无需先重新加载原书评；书评支持最长 200 字符的标题和 100,000 字符的正文。
- 档案个人页阅读卡片中的书籍封面改用柔和阴影。
- 起点元数据查询现在会从读者标签填充标签，并使用更清晰的 600px 封面。
- 从共享书库收藏的书籍现在会在书籍详情的「更多信息」中显示来源书库。
- 阅读目录中的长章节标题最多显示两行再省略，iPhone 上也能看清标题后半段的区分信息。
- 补录阅读时长现在除了按百分比填写外，还支持按起止章节选择（适用于具备章节偏移或字数的书籍），自动换算为兼容的进度区间、支持单章记录，并会在本机记住偏好的录入模式与「记录开始时间」开关。
- EPUB 随书音频（Media Overlay）现在会在播放时高亮当前句子，支持本机书籍和服务端书籍。半屏播放器支持拖动进度、上一段/下一段和上一章/下一章，以及 0.5×–2× 倍速；锁屏和「控制中心」支持播放、暂停、切换和拖动进度。开始朗读或随书音频时，现在会停止另一方。
- 朗读和随书音频共用定时关闭，可选 10、15、30、60、90 分钟、自定义时长，或播完 1、2、3 章后停止。朗读与随书音频面板会显示当前定时或剩余章数，到点或播完所选章数后自动暂停。隐藏阅读控件时，紧凑播放胶囊会显示当前播放状态和定时信息。
- 朗读播放期间，朗读面板新增「上一章」「下一章」「回到朗读位置」和「从当前页朗读」。手动翻到书籍的其他位置不再中断朗读，也不会把页面拉回正在朗读的正文，直到你点「回到朗读位置」或切换章节。
- 朗读和随书音频的锁屏与「控制中心」播放信息现在都以章节或曲目名为标题、以「作者 - 书名」为副标题，不再把句子片段放进专辑一栏。
- 轻点或划选朗读高亮覆盖的正文现在会正常选中或响应正文操作，不再被当作打开批注。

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

import SwiftUI
import UIKit

struct LibraryGalleryView: View {
    let model: AppModel
    let books: [LibraryBookItem]
    let hasFilterChips: Bool
    let filterChips: () -> AnyView
    var onShowDetail: ((LibraryBookItem) -> Void)? = nil
    var onMoveToShelf: ((LibraryBookItem) -> Void)? = nil
    var onUploadToServer: ((LibraryBookItem) -> Void)? = nil
    var onDelete: ((LibraryBookItem) -> Void)? = nil
    var onPurgeFromTrash: ((LibraryBookItem) -> Void)? = nil
    var onRefresh: (() async -> Void)? = nil

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.readerTransitionNamespace) private var readerTransitionNamespace
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private enum StageDragAxis {
        case none
        case horizontal
        case verticalUp
    }

    private enum DrawerDragAxis {
        case none
        case horizontal
        case verticalDown
    }

    private struct DrawerRequest: Equatable {
        let cacheKey: String
        let archiveRevision: Int
        let retry: Int
    }

    @State private var scrolledBookID: String?
    @State private var horizontalDragOffset: CGFloat = 0
    @State private var stageDragAxis: StageDragAxis = .none
    @State private var drawerDragAxis: DrawerDragAxis = .none
    @State private var drawerExpanded = false
    @State private var drawerDragOffset: CGFloat = 0
    @State private var isScrubbing = false
    @State private var scrubBookID: String?

    @State private var accentColors: [String: UIColor] = [:]
    @State private var drawerLoadResult: (request: DrawerRequest, errorMessage: String?)?
    @State private var drawerRetry = 0
    @State private var drawerArchiveEntry: ArchiveBookEntry?
    @State private var stableStageSize: CGSize = .zero
    @State private var stableBottomInset: CGFloat = 0

    @State private var haptics = GalleryHapticsController()

    private var activeBookID: String? {
        let candidate = scrubBookID ?? scrolledBookID
        if let candidate, books.contains(where: { $0.id == candidate }) {
            return candidate
        }
        return books.first?.id
    }

    private var activeIndex: Int {
        guard let activeBookID,
              let idx = books.firstIndex(where: { $0.id == activeBookID }) else {
            return 0
        }
        return idx
    }

    private var activeBook: LibraryBookItem? {
        guard !books.isEmpty else { return nil }
        return books[activeIndex]
    }

    private func accentColor(for book: LibraryBookItem) -> Color {
        if let uiColor = accentColors[book.id] {
            return CoverDominantColorExtractor.ambientColor(from: uiColor, colorScheme: colorScheme)
        }
        let palette = MorandiPalette.palette(for: book.paletteSeed, customID: book.customPaletteId)
        return palette.background(for: colorScheme)
    }

    private func primaryButtonColors(for book: LibraryBookItem) -> (background: Color, foreground: Color) {
        if let uiColor = accentColors[book.id] {
            return CoverDominantColorExtractor.buttonAccent(from: uiColor, colorScheme: colorScheme)
        }
        return (Color.primary, Color(.systemBackground))
    }

    var body: some View {
        GeometryReader { geo in
            let layoutSize = effectiveStageSize(for: geo.size)
            let bottomPadding = effectiveBottomInset(for: geo.safeAreaInsets.bottom)
            ZStack {
                ambientBackground(availableWidth: layoutSize.width)

                VStack(spacing: 0) {
                    if hasFilterChips && !drawerExpanded {
                        filterChips()
                            .padding(.top, 2)
                            .padding(.bottom, 6)
                            .transition(.opacity)
                    }

                    if let book = activeBook {
                        deckStage(availableSize: layoutSize, activeBook: book)
                            .scaleEffect(drawerExpanded ? 0.84 : 1.0, anchor: .top)
                            .offset(y: drawerExpanded ? -18 : min(0, drawerDragOffset * 0.14))
                            .opacity(drawerExpanded ? 0.92 : 1.0)
                            .allowsHitTesting(!drawerExpanded)
                    }
                }
                .padding(.bottom, bottomPadding)
                .frame(maxWidth: .infinity, maxHeight: .infinity)

                if let book = activeBook {
                    drawerOverlay(availableSize: layoutSize, bottomPadding: bottomPadding, book: book)
                }
            }
            .ignoresSafeArea(edges: .bottom)
            .animation(reduceMotion ? nil : .easeInOut(duration: 0.42), value: activeBook?.id)
            .onAppear {
                if stableStageSize == .zero, geo.size.width > 0, geo.size.height > 0 {
                    stableStageSize = geo.size
                }
                if geo.safeAreaInsets.bottom > stableBottomInset {
                    stableBottomInset = geo.safeAreaInsets.bottom
                }
            }
            .onChange(of: geo.size) { _, newSize in
                guard newSize.width > 0, newSize.height > 0 else { return }
                // Ignore transient ~49–83pt TabBar safe-area swings when popping back from detail view.
                let widthChanged = abs(newSize.width - stableStageSize.width) > 4
                let largeHeightChange = abs(newSize.height - stableStageSize.height) > 120
                if stableStageSize == .zero || widthChanged || largeHeightChange {
                    stableStageSize = newSize
                }
            }
            .onChange(of: geo.safeAreaInsets.bottom) { _, newInset in
                // Latch the TabBar-visible inset so popping from detail view never drops content to the home indicator.
                if newInset > stableBottomInset || abs(newInset - stableBottomInset) > 120 {
                    stableBottomInset = newInset
                }
            }
        }
        .onAppear {
            if scrolledBookID == nil || !books.contains(where: { $0.id == scrolledBookID }) {
                scrolledBookID = books.first?.id
            }
            haptics.prepare()
        }
        .onChange(of: books.map(\.id)) { _, newIDs in
            if let current = scrolledBookID, newIDs.contains(current) {
                return
            }
            scrolledBookID = newIDs.first
            scrubBookID = nil
            if newIDs.isEmpty {
                drawerExpanded = false
            }
        }
        .onChange(of: scrolledBookID) { oldID, newID in
            guard !isScrubbing, oldID != newID, newID != nil else { return }
            haptics.selectionChanged()
        }
        .sheet(item: $drawerArchiveEntry) { entry in
            NavigationStack {
                BookArchiveView(model: model, entry: entry)
                    .toolbar {
                        ToolbarItem(placement: .topBarLeading) {
                            Button(bookDockText("关闭")) {
                                drawerArchiveEntry = nil
                            }
                        }
                    }
            }
        }
    }

    private func effectiveStageSize(for measured: CGSize) -> CGSize {
        if stableStageSize.width > 0 && stableStageSize.height > 0 {
            let widthChanged = abs(measured.width - stableStageSize.width) > 4
            let largeHeightChange = abs(measured.height - stableStageSize.height) > 120
            if !widthChanged && !largeHeightChange {
                return stableStageSize
            }
        }
        return measured
    }

    private func effectiveBottomInset(for measured: CGFloat) -> CGFloat {
        return max(stableBottomInset, measured)
    }

    // MARK: - Ambient Background

    private func resolvedAmbientUIColor(for book: LibraryBookItem) -> UIColor {
        if let uiColor = accentColors[book.id] {
            return UIColor(CoverDominantColorExtractor.ambientColor(from: uiColor, colorScheme: colorScheme))
        }
        let palette = MorandiPalette.palette(for: book.paletteSeed, customID: book.customPaletteId)
        return UIColor(palette.background(for: colorScheme))
    }

    private func blendedColor(from: UIColor, to: UIColor, progress: CGFloat) -> Color {
        let t = max(0, min(1, progress))
        var r1: CGFloat = 0, g1: CGFloat = 0, b1: CGFloat = 0, a1: CGFloat = 0
        var r2: CGFloat = 0, g2: CGFloat = 0, b2: CGFloat = 0, a2: CGFloat = 0
        from.getRed(&r1, green: &g1, blue: &b1, alpha: &a1)
        to.getRed(&r2, green: &g2, blue: &b2, alpha: &a2)
        return Color(
            red: Double(r1 + (r2 - r1) * t),
            green: Double(g1 + (g2 - g1) * t),
            blue: Double(b1 + (b2 - b1) * t),
            opacity: Double(a1 + (a2 - a1) * t)
        )
    }

    private func ambientBackground(availableWidth: CGFloat) -> some View {
        let base: Color = {
            guard let book = activeBook else { return Color(.systemBackground) }
            let currentColor = resolvedAmbientUIColor(for: book)
            guard !isScrubbing, horizontalDragOffset != 0, availableWidth > 0 else {
                return Color(currentColor)
            }
            let pageStride = availableWidth + 24
            let progress = min(1, abs(horizontalDragOffset) / pageStride)
            let targetIndex = horizontalDragOffset < 0 ? activeIndex + 1 : activeIndex - 1
            guard books.indices.contains(targetIndex) else {
                return Color(currentColor)
            }
            let targetColor = resolvedAmbientUIColor(for: books[targetIndex])
            return blendedColor(from: currentColor, to: targetColor, progress: progress)
        }()

        return ZStack {
            Color(.systemBackground)
            LinearGradient(
                colors: [
                    base.opacity(colorScheme == .dark ? 0.42 : 0.50),
                    base.opacity(colorScheme == .dark ? 0.14 : 0.18),
                    Color(.systemBackground).opacity(0.0),
                ],
                startPoint: .top,
                endPoint: .bottom
            )
            RadialGradient(
                colors: [
                    base.opacity(colorScheme == .dark ? 0.30 : 0.36),
                    .clear,
                ],
                center: .init(x: 0.5, y: 0.32),
                startRadius: 20,
                endRadius: 360
            )
        }
        .animation(reduceMotion || isScrubbing ? nil : .easeInOut(duration: 0.38), value: activeBook?.id)
        .ignoresSafeArea()
    }

    // MARK: - Default Focused Deck

    private func deckStage(availableSize: CGSize, activeBook: LibraryBookItem) -> some View {
        let horizontalPadding: CGFloat = availableSize.width > 560 ? 72 : 30
        let cardWidth = min(max(240, availableSize.width - horizontalPadding * 2), 380)
        let coverHeight = min(max(300, availableSize.height * 0.58), 520)
        let pageStride = availableSize.width + 24
        let currentIndex = activeIndex
        let firstIndex = isScrubbing ? currentIndex : max(0, currentIndex - 1)
        let lastIndex = isScrubbing ? currentIndex : min(books.count - 1, currentIndex + 1)
        let visibleBooks = books[firstIndex...lastIndex]

        return VStack(spacing: 0) {
            Spacer(minLength: 10)

            ZStack {
                // Keep the loaded cover state when a neighboring card moves into focus.
                ForEach(Array(visibleBooks.enumerated()), id: \.element.id) { index, book in
                    let position = firstIndex + index - currentIndex
                    let isFocused = position == 0
                    let dragOffset = isScrubbing ? 0 : horizontalDragOffset
                    let dragProgress = dragOffset / pageStride
                    let proximity = isFocused
                        ? 1 - min(1, abs(dragProgress))
                        : min(1, max(0, -CGFloat(position) * dragProgress))

                    GalleryCoverCard(
                        book: book,
                        model: model,
                        cardWidth: cardWidth,
                        coverHeight: coverHeight,
                        onResolvedImage: { extractAccentIfNeeded(for: book, image: $0) },
                        onTap: {
                            guard isFocused, stageDragAxis == .none, horizontalDragOffset == 0, drawerDragOffset == 0 else { return }
                            openBook(book)
                        },
                        onShowDetail: onShowDetail,
                        onMoveToShelf: onMoveToShelf,
                        onUploadToServer: onUploadToServer,
                        onDelete: onDelete,
                        onPurgeFromTrash: onPurgeFromTrash
                    )
                    .offset(x: CGFloat(position) * pageStride + dragOffset)
                    .scaleEffect(0.91 + 0.09 * proximity)
                    .opacity(0.66 + 0.34 * proximity)
                    .allowsHitTesting(isFocused)
                }
            }
            .frame(maxWidth: .infinity)
            .frame(height: coverHeight)
            .padding(.vertical, 12)
            .contentShape(Rectangle())

            // Title & Author (frame 0)
            VStack(spacing: 5) {
                Text(activeBook.title)
                    .font(.system(size: 21, weight: .semibold, design: .serif))
                    .tracking(0.3)
                    .foregroundStyle(.primary)
                    .multilineTextAlignment(.center)
                    .lineLimit(2)
                    .frame(minHeight: 28)

                subtitleLine(for: activeBook)
            }
            .padding(.horizontal, 28)
            .padding(.top, 16)
            .contentShape(Rectangle())
            .onTapGesture {
                guard stageDragAxis == .none, horizontalDragOffset == 0, drawerDragOffset == 0 else { return }
                onShowDetail?(activeBook)
            }

            Spacer(minLength: 24)

            // Compact dial-style book scrubber (always visible across 1..N books)
            GalleryScrubberTrack(
                count: books.count,
                currentIndex: activeIndex,
                accent: primaryButtonColors(for: activeBook).background,
                onScrubIndex: { index, isEdge in
                    guard books.indices.contains(index) else { return }
                    let targetID = books[index].id
                    let changed = targetID != activeBookID
                    if !isScrubbing {
                        isScrubbing = true
                        stageDragAxis = .none
                        horizontalDragOffset = 0
                        drawerDragOffset = 0
                        haptics.prepare()
                    }
                    scrubBookID = targetID
                    if changed {
                        haptics.scrubberTick()
                    } else if isEdge {
                        haptics.boundaryBump()
                    }
                },
                onScrubEnd: {
                    let settledID = scrubBookID ?? scrolledBookID
                    isScrubbing = false
                    if let settledID {
                        var transaction = Transaction()
                        transaction.disablesAnimations = true
                        withTransaction(transaction) {
                            scrolledBookID = settledID
                        }
                        scrubBookID = nil
                    } else {
                        scrubBookID = nil
                    }
                }
            )
            .padding(.bottom, 18)
        }
        .contentShape(Rectangle())
        .simultaneousGesture(
            DragGesture(minimumDistance: 10, coordinateSpace: .local)
                .onChanged { value in
                    guard !isScrubbing else { return }
                    let dx = value.translation.width
                    let dy = value.translation.height

                    // Lock axis once per drag so horizontal paging and upward drawer never compete.
                    if stageDragAxis == .none {
                        guard abs(dx) > 10 || abs(dy) > 10 else { return }
                        if abs(dx) >= abs(dy) {
                            stageDragAxis = .horizontal
                        } else if dy < 0 {
                            stageDragAxis = .verticalUp
                        }
                    }

                    switch stageDragAxis {
                    case .horizontal:
                        applyHorizontalDragChanged(dx: dx)
                    case .verticalUp:
                        drawerDragOffset = min(0, dy)
                    case .none:
                        break
                    }
                }
                .onEnded { value in
                    let finishedAxis = stageDragAxis
                    stageDragAxis = .none

                    switch finishedAxis {
                    case .horizontal:
                        finishHorizontalDrag(
                            dx: value.translation.width,
                            predicted: value.predictedEndTranslation.width,
                            availableWidth: availableSize.width
                        )
                    case .verticalUp:
                        let predicted = value.predictedEndTranslation.height
                        if value.translation.height < -68 || predicted < -150 {
                            expandDrawer()
                        } else {
                            withAnimation(reduceMotion ? nil : .spring(response: 0.30, dampingFraction: 0.88)) {
                                drawerDragOffset = 0
                            }
                        }
                    case .none:
                        break
                    }
                }
        )
    }

    @ViewBuilder
    private func subtitleLine(for book: LibraryBookItem) -> some View {
        if let author = book.author?.trimmingCharacters(in: .whitespacesAndNewlines), !author.isEmpty {
            Text(author)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .lineLimit(1)
        } else {
            Text(" ")
                .font(.subheadline)
                .opacity(0)
        }
    }

    // MARK: - Expanded Book Drawer

    @ViewBuilder
    private func drawerOverlay(availableSize: CGSize, bottomPadding: CGFloat, book: LibraryBookItem) -> some View {
        let dragProgress = max(0, min(1, -drawerDragOffset / 240))
        let isVisible = drawerExpanded || dragProgress > 0.01

        if isVisible {
            let cacheKey = model.archiveBookCacheKey(for: book)
            let request = drawerExpanded
                ? DrawerRequest(cacheKey: cacheKey, archiveRevision: model.archiveRevision, retry: drawerRetry)
                : nil
            let result = drawerLoadResult.flatMap { $0.request == request ? $0 : nil }
            ZStack(alignment: .bottom) {
                // Dimming tap target over the visible cover area to dismiss cleanly.
                Color.black.opacity(drawerExpanded ? (colorScheme == .dark ? 0.24 : 0.08) : 0)
                    .ignoresSafeArea()
                    .contentShape(Rectangle())
                    .onTapGesture {
                        collapseDrawer()
                    }
                    .allowsHitTesting(drawerExpanded)

                let offsetY: CGFloat = drawerExpanded
                    ? max(0, drawerDragOffset)
                    : max(0, 320 + drawerDragOffset)

                GalleryBookDrawer(
                    book: book,
                    model: model,
                    detail: model.archiveBookDetailCache.cachedValue(for: cacheKey),
                    isLoading: request != nil && result == nil,
                    errorMessage: result?.errorMessage,
                    accentColor: primaryButtonColors(for: book).background,
                    ambientColor: accentColor(for: book),
                    onOpenArchive: {
                        drawerArchiveEntry = model.archiveEntryOrPlaceholder(for: book)
                    },
                    onShowDetail: { onShowDetail?(book) },
                    onRetry: {
                        drawerRetry += 1
                    },
                    onMoveToShelf: onMoveToShelf,
                    onUploadToServer: onUploadToServer,
                    onDelete: onDelete,
                    onPurgeFromTrash: onPurgeFromTrash,
                    onDragChanged: { dx, dy in
                        if drawerDragAxis == .none {
                            guard abs(dx) > 8 || abs(dy) > 8 else { return }
                            if abs(dx) >= abs(dy) {
                                drawerDragAxis = .horizontal
                            } else if dy > 0 {
                                drawerDragAxis = .verticalDown
                            }
                        }
                        switch drawerDragAxis {
                        case .horizontal:
                            applyHorizontalDragChanged(dx: dx)
                        case .verticalDown:
                            drawerDragOffset = max(0, dy)
                        case .none:
                            break
                        }
                    },
                    onDragEnded: { dx, predictedX, dy, predictedY in
                        let finishedAxis = drawerDragAxis
                        drawerDragAxis = .none
                        switch finishedAxis {
                        case .horizontal:
                            finishHorizontalDrag(
                                dx: dx,
                                predicted: predictedX,
                                availableWidth: availableSize.width
                            )
                        case .verticalDown:
                            if dy > 72 || predictedY > 160 {
                                collapseDrawer()
                            } else {
                                withAnimation(reduceMotion ? nil : .spring(response: 0.30, dampingFraction: 0.88)) {
                                    drawerDragOffset = 0
                                }
                            }
                        case .none:
                            break
                        }
                    }
                )
                .frame(maxWidth: min(availableSize.width - 28, 480))
                .padding(.horizontal, 14)
                .padding(.bottom, bottomPadding + 12)
                .offset(y: offsetY)
                .transition(reduceMotion ? .opacity : .move(edge: .bottom).combined(with: .opacity))
                .accessibilityAction(.escape, collapseDrawer)
            }
            .simultaneousGesture(
                DragGesture(minimumDistance: 12, coordinateSpace: .local)
                    .onChanged { value in
                        guard drawerExpanded, drawerDragAxis == .none else { return }
                        let dx = value.translation.width
                        let dy = value.translation.height
                        guard abs(dx) > abs(dy) * 1.15 else { return }
                        drawerDragAxis = .horizontal
                        applyHorizontalDragChanged(dx: dx)
                    }
                    .onEnded { value in
                        guard drawerDragAxis == .horizontal else { return }
                        drawerDragAxis = .none
                        finishHorizontalDrag(
                            dx: value.translation.width,
                            predicted: value.predictedEndTranslation.width,
                            availableWidth: availableSize.width
                        )
                    }
            )
            .task(id: request) {
                guard let request else { return }
                await loadDrawerData(for: book, request: request)
            }
        }
    }

    private func applyHorizontalDragChanged(dx: CGFloat) {
        let atStart = activeIndex == 0 && dx > 0
        let atEnd = activeIndex == books.count - 1 && dx < 0
        horizontalDragOffset = (atStart || atEnd) ? dx * 0.25 : dx
    }

    private func finishHorizontalDrag(dx: CGFloat, predicted: CGFloat, availableWidth: CGFloat) {
        let threshold = min(90, availableWidth * 0.22)
        let shouldGoNext = (dx < -threshold || predicted < -180) && activeIndex + 1 < books.count
        let shouldGoPrev = (dx > threshold || predicted > 180) && activeIndex > 0

        if shouldGoNext || shouldGoPrev {
            let targetIndex = shouldGoNext ? activeIndex + 1 : activeIndex - 1
            withAnimation(reduceMotion ? nil : .spring(response: 0.28, dampingFraction: 0.88)) {
                scrolledBookID = books[targetIndex].id
                horizontalDragOffset = 0
            }
        } else {
            withAnimation(reduceMotion ? nil : .spring(response: 0.30, dampingFraction: 0.84)) {
                horizontalDragOffset = 0
            }
        }
    }

    // MARK: - Actions & Data Loading

    private func openBook(_ book: LibraryBookItem) {
        if !model.searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            model.recordSearch(model.searchText)
        }
        model.openBook(book, transitionSourceID: "gallery-\(book.id)")
    }

    private func expandDrawer() {
        haptics.drawerSnap()
        drawerLoadResult = nil
        withAnimation(reduceMotion ? nil : .spring(response: 0.36, dampingFraction: 0.86)) {
            drawerExpanded = true
            drawerDragOffset = 0
        }
    }

    private func collapseDrawer() {
        haptics.drawerSnap()
        withAnimation(reduceMotion ? nil : .spring(response: 0.34, dampingFraction: 0.88)) {
            drawerExpanded = false
            drawerDragOffset = 0
        }
    }

    private func extractAccentIfNeeded(for book: LibraryBookItem, image: UIImage?) {
        guard accentColors[book.id] == nil, let image else { return }
        let key = "gallery-accent:\(book.id)"
        if let cached = CoverDominantColorExtractor.shared.cachedColor(for: key) {
            accentColors[book.id] = cached
            return
        }
        Task {
            if let extracted = await CoverDominantColorExtractor.shared.extract(from: image, cacheKey: key) {
                accentColors[book.id] = extracted
            }
        }
    }

    private func loadDrawerData(for book: LibraryBookItem, request: DrawerRequest) async {
        guard !Task.isCancelled else { return }
        drawerLoadResult = nil
        var errorMessage: String?
        do {
            try await Task.sleep(for: .milliseconds(220))
            guard model.archiveBookCacheKey(for: book) == request.cacheKey else { return }
            let entry = model.archiveEntryOrPlaceholder(for: book)
            _ = try await model.loadArchiveDetail(for: entry, force: true)
        } catch {
            if !BookDockServer.isCancellation(error) {
                errorMessage = BookDockServer.userFacingMessage(for: error)
            }
        }
        guard !Task.isCancelled, model.archiveBookCacheKey(for: book) == request.cacheKey else { return }
        drawerLoadResult = (request, errorMessage)
    }
}

// MARK: - Gallery Cover Card

private struct GalleryCoverCard: View {
    let book: LibraryBookItem
    let model: AppModel
    let cardWidth: CGFloat
    let coverHeight: CGFloat
    let onResolvedImage: (UIImage?) -> Void
    let onTap: () -> Void
    var onShowDetail: ((LibraryBookItem) -> Void)? = nil
    var onMoveToShelf: ((LibraryBookItem) -> Void)? = nil
    var onUploadToServer: ((LibraryBookItem) -> Void)? = nil
    var onDelete: ((LibraryBookItem) -> Void)? = nil
    var onPurgeFromTrash: ((LibraryBookItem) -> Void)? = nil

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.readerTransitionNamespace) private var readerTransitionNamespace
    @Environment(\.undoManager) private var undoManager
    @State private var resolvedImageSize: CGSize?

    private let cornerRadius: CGFloat = 8

    private var hidden: Bool {
        book.isHidden || (book.serverBook.map(model.isServerBookHidden) ?? false)
    }

    var body: some View {
        GalleryCoverMenuHost(
            cornerRadius: cornerRadius,
            coverOpacity: hidden ? 0.65 : 1,
            fittedImageSize: model.appPreferences.coverDisplayMode.cropsToFill ? nil : resolvedImageSize,
            menuItems: {
                BookContextMenuContent(
                    book: book,
                    model: model,
                    onShowDetail: onShowDetail,
                    onMoveToShelf: onMoveToShelf,
                    onUploadToServer: onUploadToServer,
                    onDelete: onDelete,
                    onPurgeFromTrash: onPurgeFromTrash
                ).items(undoManager: undoManager)
            }
        ) {
            BookCoverView(
                book: book,
                server: model.server,
                heroPlaceholder: true,
                naturalAspectInFullMode: true,
                displayMode: model.appPreferences.coverDisplayMode,
                cornerRadius: cornerRadius,
                contentAlignment: .center,
                onResolvedImage: { image in
                    if resolvedImageSize != image?.size {
                        resolvedImageSize = image?.size
                    }
                    onResolvedImage(image)
                }
            )
            .environment(\.colorScheme, colorScheme)
            .opacity(hidden ? 0.65 : 1)
            .overlay {
                if let upload = model.activeUpload(for: book), upload.isVisible {
                    UploadCoverOverlay(progress: upload.progress)
                        .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
                        .transition(.opacity)
                }
            }
            .overlay {
                if model.highlightedBookID == book.id {
                    RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                        .strokeBorder(Color.primary.opacity(0.42), lineWidth: 2)
                        .transition(.opacity)
                }
            }
            .overlay(alignment: .topTrailing) {
                if book.isPinned {
                    Image(systemName: "pin.fill")
                        .font(.caption2)
                        .foregroundStyle(.white)
                        .padding(6)
                        .background(.black.opacity(0.38), in: Circle())
                        .padding(10)
                        .accessibilityLabel(bookDockText("置顶"))
                }
            }
        }
        .readerTransitionSource(id: "gallery-\(book.id)", in: readerTransitionNamespace)
        // Use onTapGesture instead of Button so drags starting on the cover cleanly yield to stage swipes.
        .onTapGesture(perform: onTap)
        .accessibilityAddTraits(.isButton)
        .accessibilityLabel(book.title)
        .accessibilityAction(named: bookDockText("开始阅读"), onTap)
        .frame(width: cardWidth, height: coverHeight, alignment: .center)
    }
}

private struct GalleryCoverMenuHost<Content: View>: UIViewControllerRepresentable {
    let cornerRadius: CGFloat
    let coverOpacity: Float
    let fittedImageSize: CGSize?
    let menuItems: () -> [LibraryBookMenuItem]
    @ViewBuilder let content: Content

    func makeUIViewController(context: Context) -> Controller {
        Controller(host: self)
    }

    func updateUIViewController(_ controller: Controller, context: Context) {
        controller.update(from: self)
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiViewController controller: Controller, context: Context) -> CGSize? {
        guard let width = proposal.width, let height = proposal.height else { return nil }
        return controller.cover.sizeThatFits(in: CGSize(width: width, height: height))
    }

    final class Controller: UIViewController, UIContextMenuInteractionDelegate {
        let cover: UIHostingController<Content>
        private let shadowView = UIView()
        private let shadows: [(layer: CALayer, opacity: Float, radius: CGFloat, y: CGFloat)] = [
            (CALayer(), 0.08, 6, 3),
            (CALayer(), 0.20, 22, 12),
        ]
        private let cornerRadius: CGFloat
        private var coverOpacity: Float
        private var fittedImageSize: CGSize?
        private var menuItems: () -> [LibraryBookMenuItem]

        init(host: GalleryCoverMenuHost) {
            cover = UIHostingController(rootView: host.content)
            cover.safeAreaRegions = []
            cornerRadius = host.cornerRadius
            coverOpacity = host.coverOpacity
            fittedImageSize = host.fittedImageSize
            menuItems = host.menuItems
            super.init(nibName: nil, bundle: nil)
        }

        @available(*, unavailable)
        required init?(coder: NSCoder) {
            fatalError("init(coder:) has not been implemented")
        }

        override func viewDidLoad() {
            super.viewDidLoad()
            view.backgroundColor = .clear
            shadowView.isUserInteractionEnabled = false
            shadowView.frame = view.bounds
            shadowView.autoresizingMask = [.flexibleWidth, .flexibleHeight]
            view.addSubview(shadowView)

            for shadow in shadows {
                shadow.layer.shadowColor = UIColor.black.cgColor
                shadow.layer.shadowRadius = shadow.radius
                shadow.layer.shadowOffset = CGSize(width: 0, height: shadow.y)
                shadow.layer.shadowOpacity = shadow.opacity * coverOpacity
                shadowView.layer.addSublayer(shadow.layer)
            }

            addChild(cover)
            cover.view.backgroundColor = .clear
            cover.view.frame = view.bounds
            cover.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
            view.addSubview(cover.view)
            cover.didMove(toParent: self)
            cover.view.addInteraction(UIContextMenuInteraction(delegate: self))
        }

        override func viewDidLayoutSubviews() {
            super.viewDidLayoutSubviews()
            let bounds = shadowView.bounds
            let path = coverPath(in: shadowBounds(in: bounds)).cgPath
            CATransaction.begin()
            CATransaction.setDisableActions(true)
            for shadow in shadows {
                shadow.layer.frame = bounds
                shadow.layer.shadowPath = path
            }
            CATransaction.commit()
        }

        func update(from host: GalleryCoverMenuHost) {
            cover.rootView = host.content
            menuItems = host.menuItems
            if fittedImageSize != host.fittedImageSize {
                fittedImageSize = host.fittedImageSize
                viewIfLoaded?.invalidateIntrinsicContentSize()
                viewIfLoaded?.setNeedsLayout()
            }
            guard coverOpacity != host.coverOpacity else { return }
            coverOpacity = host.coverOpacity
            for shadow in shadows {
                shadow.layer.shadowOpacity = shadow.opacity * coverOpacity
            }
        }

        func contextMenuInteraction(
            _ interaction: UIContextMenuInteraction,
            configurationForMenuAtLocation location: CGPoint
        ) -> UIContextMenuConfiguration? {
            let items = menuItems()
            guard !items.isEmpty else { return nil }
            return UIContextMenuConfiguration(identifier: nil, previewProvider: nil) { _ in
                UIMenu(children: Self.menuElements(items))
            }
        }

        func contextMenuInteraction(
            _ interaction: UIContextMenuInteraction,
            configuration: UIContextMenuConfiguration,
            highlightPreviewForItemWithIdentifier identifier: any NSCopying
        ) -> UITargetedPreview? {
            targetedPreview()
        }

        func contextMenuInteraction(
            _ interaction: UIContextMenuInteraction,
            configuration: UIContextMenuConfiguration,
            dismissalPreviewForItemWithIdentifier identifier: any NSCopying
        ) -> UITargetedPreview? {
            targetedPreview()
        }

        func contextMenuInteraction(
            _ interaction: UIContextMenuInteraction,
            willDisplayMenuFor configuration: UIContextMenuConfiguration,
            animator: (any UIContextMenuInteractionAnimating)?
        ) {
            animateShadow(to: 0, with: animator)
        }

        func contextMenuInteraction(
            _ interaction: UIContextMenuInteraction,
            willEndFor configuration: UIContextMenuConfiguration,
            animator: (any UIContextMenuInteractionAnimating)?
        ) {
            animateShadow(to: 1, with: animator)
        }

        private func animateShadow(to alpha: CGFloat, with animator: (any UIContextMenuInteractionAnimating)?) {
            // The shelf shadow stays outside the lifted view so it can fade in before UIKit reveals the cover.
            guard let animator else {
                shadowView.alpha = alpha
                return
            }
            animator.addAnimations { [weak shadowView] in
                shadowView?.alpha = alpha
            }
        }

        private func coverPath(in bounds: CGRect) -> Path {
            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous).path(in: bounds)
        }

        private func shadowBounds(in bounds: CGRect) -> CGRect {
            guard let size = fittedImageSize, size.width > 0, size.height > 0 else { return bounds }
            let scale = min(bounds.width / size.width, bounds.height / size.height)
            let width = size.width * scale
            let height = size.height * scale
            return CGRect(x: bounds.midX - width / 2, y: bounds.midY - height / 2, width: width, height: height)
        }

        private func targetedPreview() -> UITargetedPreview? {
            guard let view = cover.viewIfLoaded, view.window != nil else { return nil }
            let parameters = UIPreviewParameters()
            parameters.backgroundColor = .clear
            parameters.visiblePath = UIBezierPath(cgPath: coverPath(in: view.bounds).cgPath)
            return UITargetedPreview(view: view, parameters: parameters)
        }

        private static func menuElements(_ items: [LibraryBookMenuItem]) -> [UIMenuElement] {
            var sections: [[UIMenuElement]] = [[]]
            for item in items {
                switch item {
                case let .action(title, icon, destructive, handler):
                    sections[sections.count - 1].append(UIAction(
                        title: title,
                        image: UIImage(systemName: icon),
                        attributes: destructive ? .destructive : []
                    ) { _ in handler() })
                case let .submenu(title, icon, children):
                    sections[sections.count - 1].append(UIMenu(
                        title: title,
                        image: UIImage(systemName: icon),
                        children: menuElements(children)
                    ))
                case .divider:
                    sections.append([])
                }
            }
            let populatedSections = sections.filter { !$0.isEmpty }
            if populatedSections.count == 1 { return populatedSections[0] }
            return populatedSections.map { UIMenu(options: .displayInline, children: $0) }
        }
    }
}

// MARK: - Progress-Bar-Style Scrubber Track

private struct GalleryScrubberTrack: View {
    let count: Int
    let currentIndex: Int
    let accent: Color
    let onScrubIndex: (_ index: Int, _ isEdge: Bool) -> Void
    let onScrubEnd: () -> Void

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isDragging = false

    private let trackWidth: CGFloat = 220

    private var maxVisibleTicks: Int {
        min(max(count, 1), 29)
    }

    private var fraction: CGFloat {
        guard count > 1 else { return 0.5 }
        return CGFloat(currentIndex) / CGFloat(count - 1)
    }

    private var counterText: String {
        "\(min(currentIndex + 1, max(count, 1))) / \(max(count, 1))"
    }

    var body: some View {
        GeometryReader { geo in
            let width = max(geo.size.width, 1)
            let knobSize: CGFloat = isDragging ? 14 : 9
            let usableWidth = max(width - knobSize, 1)
            let thumbX = count > 1 ? knobSize / 2 + usableWidth * fraction : width * 0.5
            let clearance = knobSize / 2 + 5
            let bubbleHalfWidth: CGFloat = 44
            let bubbleX = min(max(bubbleHalfWidth, thumbX), width - bubbleHalfWidth)

            ZStack(alignment: .leading) {
                // Hairline dial ticks with soft outer fade and clean clearance around the knob
                ForEach(0..<maxVisibleTicks, id: \.self) { idx in
                    let tickFraction = maxVisibleTicks > 1 ? CGFloat(idx) / CGFloat(maxVisibleTicks - 1) : 0.5
                    let tickX = knobSize / 2 + usableWidth * tickFraction
                    let distance = abs(tickX - thumbX)
                    if distance >= clearance {
                        let edgeFade = max(0.35, 1.0 - abs(tickFraction - 0.5) * 1.1)
                        let baseOpacity: Double = isDragging
                            ? (colorScheme == .dark ? 0.28 : 0.20)
                            : (colorScheme == .dark ? 0.16 : 0.12)
                        Capsule()
                            .fill(Color.primary.opacity(baseOpacity * edgeFade))
                            .frame(width: 1.5, height: distance < clearance + 14 ? 9 : 5.5)
                            .position(x: tickX, y: geo.size.height / 2)
                    }
                }

                // Active indicator knob (quiet at rest, vibrant accent while scrubbing)
                Capsule()
                    .fill(isDragging ? accent : Color.primary.opacity(colorScheme == .dark ? 0.36 : 0.28))
                    .frame(width: isDragging ? 4 : 7, height: isDragging ? 18 : 7)
                    .shadow(color: .black.opacity(isDragging ? 0.20 : 0.0), radius: isDragging ? 5 : 0, y: isDragging ? 1 : 0)
                    .position(x: thumbX, y: geo.size.height / 2)

                // Floating X / N badge shown only while actively scrubbing
                if isDragging {
                    Text(counterText)
                        .font(.subheadline.weight(.semibold).monospacedDigit())
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 7)
                        .background(.ultraThinMaterial, in: Capsule())
                        .overlay {
                            Capsule()
                                .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
                        }
                        .shadow(color: .black.opacity(0.12), radius: 10, y: 4)
                        .position(x: bubbleX, y: -44)
                        .transition(reduceMotion ? .opacity : .scale(scale: 0.85, anchor: .bottom).combined(with: .opacity))
                        .allowsHitTesting(false)
                }
            }
            .frame(height: geo.size.height)
            .contentShape(Rectangle().inset(by: -10))
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { value in
                        if !isDragging {
                            withAnimation(reduceMotion ? nil : .spring(response: 0.24, dampingFraction: 0.82)) {
                                isDragging = true
                            }
                        }
                        guard count > 1 else {
                            onScrubIndex(0, true)
                            return
                        }
                        let clamped = min(max(0, value.location.x - knobSize / 2), usableWidth)
                        let ratio = clamped / usableWidth
                        let rawIndex = Int((ratio * CGFloat(count - 1)).rounded())
                        let targetIndex = min(max(0, rawIndex), count - 1)
                        let isEdge = (value.location.x <= knobSize / 2 && currentIndex == 0)
                            || (value.location.x >= width - knobSize / 2 && currentIndex == count - 1)
                        onScrubIndex(targetIndex, isEdge)
                    }
                    .onEnded { _ in
                        withAnimation(reduceMotion ? nil : .spring(response: 0.28, dampingFraction: 0.86)) {
                            isDragging = false
                        }
                        onScrubEnd()
                    }
            )
        }
        .frame(width: trackWidth, height: 28)
        .accessibilityElement()
        .accessibilityLabel(bookDockText("快速跳转书籍"))
        .accessibilityValue(counterText)
        .accessibilityAdjustableAction { direction in
            switch direction {
            case .increment:
                onScrubIndex(min(count - 1, currentIndex + 1), currentIndex == count - 1)
                onScrubEnd()
            case .decrement:
                onScrubIndex(max(0, currentIndex - 1), currentIndex == 0)
                onScrubEnd()
            @unknown default:
                break
            }
        }
    }
}

// MARK: - Compact Adaptive Book Card

private struct GalleryBookDrawer: View {
    let book: LibraryBookItem
    let model: AppModel
    let detail: ArchiveBookDetailData?
    let isLoading: Bool
    let errorMessage: String?
    let accentColor: Color
    let ambientColor: Color
    let onOpenArchive: () -> Void
    let onShowDetail: () -> Void
    let onRetry: () -> Void
    var onMoveToShelf: ((LibraryBookItem) -> Void)? = nil
    var onUploadToServer: ((LibraryBookItem) -> Void)? = nil
    var onDelete: ((LibraryBookItem) -> Void)? = nil
    var onPurgeFromTrash: ((LibraryBookItem) -> Void)? = nil
    let onDragChanged: (_ dx: CGFloat, _ dy: CGFloat) -> Void
    let onDragEnded: (_ dx: CGFloat, _ predictedX: CGFloat, _ dy: CGFloat, _ predictedY: CGFloat) -> Void

    @Environment(\.colorScheme) private var colorScheme

    private var isFinished: Bool {
        book.readStatus == .finished
    }

    private var progressFraction: Double {
        if isFinished { return 1.0 }
        guard let progress = book.progress, progress.isFinite else { return 0 }
        return min(1, max(0, progress / 100))
    }

    private var progressLabel: String {
        if isFinished { return "100%" }
        return "\(book.progressPercent ?? 0)%"
    }

    private var relativeLastRead: String? {
        guard let lastReadAt = book.lastReadAt, lastReadAt > 0 else { return nil }
        return RelativeTimeFormatting.relativeString(fromMs: lastReadAt)
    }

    private var ownRating: Double? {
        guard let detail else { return nil }
        if let rating = detail.deviceReview?.rating, rating > 0 { return rating }
        if let rating = detail.instanceReviews.first(where: { $0.own })?.rating, rating > 0 { return rating }
        return nil
    }

    /// Optional extra facts from the single SWR archive request (unified across all book states).
    private var archiveMetaLine: String? {
        guard let detail else { return nil }
        var parts: [String] = []
        if detail.totalSeconds > 0 {
            parts.append("\(bookDockText("已读")) \(ReadingHistorySessionRow.formatDuration(detail.totalSeconds))")
        }
        if !isFinished, let remaining = detail.remainingSeconds, remaining > 0 {
            parts.append("\(bookDockText("预计剩余")) \(ReadingHistorySessionRow.formatDuration(remaining))")
        }
        if isFinished, let finishDate = detail.completions.sorted(by: { $0.completedAt > $1.completedAt }).first?.completedAt {
            parts.append("\(formatDateMillis(finishDate))\(bookDockText("读完"))")
        }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            // Subtle top grabber
            HStack {
                Spacer()
                Capsule()
                    .fill(Color.primary.opacity(0.20))
                    .frame(width: 36, height: 4)
                Spacer()
            }
            .padding(.top, 2)

            // 1. Progress header aligned with Web: percent left, relative time right, full-width bar below.
            VStack(alignment: .leading, spacing: 8) {
                HStack(alignment: .firstTextBaseline) {
                    Text(progressLabel)
                        .font(.subheadline.weight(.medium).monospacedDigit())
                        .foregroundStyle(.primary.opacity(0.85))
                    Spacer(minLength: 8)
                    if let relativeLastRead {
                        Text(relativeLastRead)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }

                GeometryReader { geo in
                    let width = max(geo.size.width, 1)
                    ZStack(alignment: .leading) {
                        Capsule()
                            .fill(Color.primary.opacity(colorScheme == .dark ? 0.14 : 0.08))
                        if progressFraction > 0 {
                            Capsule()
                                .fill(accentColor)
                                .frame(width: max(4, width * progressFraction))
                        }
                    }
                }
                .frame(height: 5)
            }

            // 2. Fixed-height optional fact row so swiping between books never causes vertical height jitter.
            ZStack(alignment: .leading) {
                if archiveMetaLine != nil || ownRating != nil {
                    HStack(spacing: 10) {
                        if let archiveMetaLine {
                            Text(archiveMetaLine)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                        Spacer(minLength: 4)
                        if let ownRating {
                            StarRatingView(rating: ownRating, starSize: 11)
                        }
                    }
                    .transition(.opacity)
                } else if isLoading && detail == nil && book.lastReadAt != nil {
                    SkeletonBlock(height: 11, cornerRadius: 4)
                        .frame(width: 140)
                        .transition(.opacity)
                } else if let errorMessage, detail == nil && book.lastReadAt != nil {
                    HStack(spacing: 8) {
                        Text(errorMessage)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                        Spacer(minLength: 4)
                        Button(bookDockText("重试"), action: onRetry)
                            .font(.caption.weight(.medium))
                    }
                    .transition(.opacity)
                }
            }
            .frame(height: 18, alignment: .leading)
            .animation(.easeInOut(duration: 0.2), value: detail != nil)

            // 3. Three non-duplicate compact actions
            HStack(spacing: 10) {
                Button(action: onShowDetail) {
                    Label(bookDockText("书籍详情"), systemImage: "info.circle")
                        .font(.subheadline.weight(.medium))
                        .frame(maxWidth: .infinity)
                        .frame(height: 44)
                        .background(Color.primary.opacity(colorScheme == .dark ? 0.12 : 0.06), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                .buttonStyle(.plain)

                Button(action: onOpenArchive) {
                    Label(bookDockText("阅读档案"), systemImage: "book.pages")
                        .font(.subheadline.weight(.medium))
                        .frame(maxWidth: .infinity)
                        .frame(height: 44)
                        .background(Color.primary.opacity(colorScheme == .dark ? 0.12 : 0.06), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                .buttonStyle(.plain)

                Menu {
                    BookContextMenuContent(
                        book: book,
                        model: model,
                        onShowDetail: { _ in onShowDetail() },
                        onMoveToShelf: onMoveToShelf,
                        onUploadToServer: onUploadToServer,
                        onDelete: onDelete,
                        onPurgeFromTrash: onPurgeFromTrash
                    )
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.subheadline.weight(.semibold))
                        .frame(width: 44, height: 44)
                        .background(Color.primary.opacity(colorScheme == .dark ? 0.12 : 0.06), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                .accessibilityLabel(bookDockText("更多操作"))
            }
            .foregroundStyle(.primary)
        }
        .padding(.horizontal, 20)
        .padding(.top, 12)
        .padding(.bottom, 18)
        .background(
            ZStack {
                RoundedRectangle(cornerRadius: 28, style: .continuous)
                    .fill(.ultraThinMaterial)
                RoundedRectangle(cornerRadius: 28, style: .continuous)
                    .fill(ambientColor.opacity(colorScheme == .dark ? 0.14 : 0.20))
            }
            .overlay {
                RoundedRectangle(cornerRadius: 28, style: .continuous)
                    .strokeBorder(Color.primary.opacity(colorScheme == .dark ? 0.10 : 0.06), lineWidth: 0.5)
            }
            .shadow(color: .black.opacity(colorScheme == .dark ? 0.36 : 0.12), radius: 24, y: 8)
        )
        .contentShape(Rectangle())
        .gesture(
            DragGesture(minimumDistance: 8)
                .onChanged { value in
                    onDragChanged(value.translation.width, value.translation.height)
                }
                .onEnded { value in
                    onDragEnded(
                        value.translation.width,
                        value.predictedEndTranslation.width,
                        value.translation.height,
                        value.predictedEndTranslation.height
                    )
                }
        )
    }

    private func formatDateMillis(_ millis: Int) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.dateFormat = "yyyy年M月d日"
        return formatter.string(from: Date(timeIntervalSince1970: Double(millis) / 1000))
    }
}

// MARK: - Taptic Engine Haptics

@MainActor
private final class GalleryHapticsController {
    private let selectionGenerator = UISelectionFeedbackGenerator()
    private let tickGenerator = UIImpactFeedbackGenerator(style: .rigid)
    private let boundaryGenerator = UIImpactFeedbackGenerator(style: .soft)
    private let snapGenerator = UIImpactFeedbackGenerator(style: .medium)
    private var lastTickAt: TimeInterval = 0

    func prepare() {
        selectionGenerator.prepare()
        tickGenerator.prepare()
        boundaryGenerator.prepare()
        snapGenerator.prepare()
    }

    func selectionChanged() {
        selectionGenerator.selectionChanged()
        selectionGenerator.prepare()
    }

    func scrubberTick() {
        let now = ProcessInfo.processInfo.systemUptime
        // Throttle fast scrubs so Taptic ticks feel like a crisp ratchet instead of a buzz.
        guard now - lastTickAt >= 0.035 else { return }
        lastTickAt = now
        tickGenerator.impactOccurred(intensity: 0.48)
        tickGenerator.prepare()
    }

    func boundaryBump() {
        let now = ProcessInfo.processInfo.systemUptime
        guard now - lastTickAt >= 0.18 else { return }
        lastTickAt = now
        boundaryGenerator.impactOccurred(intensity: 0.7)
        boundaryGenerator.prepare()
    }

    func drawerSnap() {
        snapGenerator.impactOccurred(intensity: 0.65)
        snapGenerator.prepare()
    }
}

#if DEBUG
#Preview("画廊视图（多本书）") {
    let model = AppModel.preview()
    NavigationStack {
        LibraryGalleryView(
            model: model,
            books: model.visibleBooks,
            hasFilterChips: false,
            filterChips: { AnyView(EmptyView()) }
        )
        .navigationTitle(bookDockText("书库"))
    }
}

#Preview("画廊视图（单本书）") {
    let model = AppModel.preview()
    let single = Array(model.visibleBooks.prefix(1))
    NavigationStack {
        LibraryGalleryView(
            model: model,
            books: single,
            hasFilterChips: false,
            filterChips: { AnyView(EmptyView()) }
        )
        .navigationTitle(bookDockText("书库"))
    }
}
#endif

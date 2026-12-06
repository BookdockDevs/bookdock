import Foundation

enum DeviceReadingStatistics {
    struct Book {
        let id: String
        let title: String
        let author: String?
        var membership: DeviceCatalogMembership? = nil
        let records: ReaderDeviceRecords
        var undatedSeconds = 0
        var revision: String? = nil
        var wordCount: Int? = nil
    }

    static func make(_ books: [Book], from: String?, to: String?, yearFrom: String?, today: String) -> ArchiveStatsSnapshot {
        var allDaily: [String: Int] = [:]
        var scopedDaily: [String: Int] = [:]
        var scopedWordsByDate: [String: Double] = [:]
        var scopedFinishedByDate: [String: Set<String>] = [:]
        var hourly: [Int: (seconds: Int, dates: Set<String>)] = [:]
        var categories: [[String]: (seconds: Int, count: Int)] = [:]
        var tags: [String: (seconds: Int, count: Int)] = [:]
        var byBook: [BookDockServer.ReadingBookStatItem] = []
        var allSeconds = 0, allBooks = 0, scopedSeconds = 0, finishedBooks = 0, undatedSeconds = 0
        var allWords: Double?
        var scopedWords: Double?
        var allWordCountUnknown = false
        var scopedWordCountUnknown = false
        let unbounded = from == nil && to == nil

        func includes(_ date: String) -> Bool {
            (from.map { date >= $0 } ?? true) && (to.map { date <= $0 } ?? true)
        }

        for book in books {
            var bookDaily: [String: Int] = [:]
            for time in book.records.sessions {
                let buckets = time.buckets
                for bucket in buckets {
                    allDaily[bucket.date, default: 0] += bucket.seconds
                    guard includes(bucket.date) else { continue }
                    scopedDaily[bucket.date, default: 0] += bucket.seconds
                    bookDaily[bucket.date, default: 0] += bucket.seconds
                    if let hour = bucket.hour {
                        var total = hourly[hour] ?? (0, [])
                        total.seconds += bucket.seconds
                        total.dates.insert(bucket.date)
                        hourly[hour] = total
                    }
                }
                let inRangeSeconds = buckets.filter { includes($0.date) }.reduce(0) { $0 + $1.seconds }
                if let words = knownWords(in: time, book: book) {
                    allWords = (allWords ?? 0) + words
                    let bucketSeconds = buckets.reduce(0) { $0 + $1.seconds }
                    if inRangeSeconds > 0 && bucketSeconds > 0 {
                        scopedWords = (scopedWords ?? 0) + words * Double(inRangeSeconds) / Double(bucketSeconds)
                        for bucket in buckets where includes(bucket.date) {
                            scopedWordsByDate[bucket.date, default: 0] += words * Double(bucket.seconds) / Double(bucketSeconds)
                        }
                    }
                } else {
                    allWordCountUnknown = allWordCountUnknown || time.durationSeconds > 0
                    scopedWordCountUnknown = scopedWordCountUnknown || inRangeSeconds > 0
                }
            }
            let completions = book.records.completions ?? []
            let matchingCompletions = completions.filter { completion in
                unbounded || includes(ReaderTime.dateString(completion.completedAt, in: .current))
            }
            if !matchingCompletions.isEmpty || (completions.isEmpty && book.records.status == .finished && unbounded) {
                finishedBooks += 1
            }
            for completion in completions {
                let date = ReaderTime.dateString(completion.completedAt, in: .current)
                guard includes(date) else { continue }
                scopedFinishedByDate[date, default: []].insert("device:" + book.id)
            }

            let total = book.records.sessions.reduce(book.undatedSeconds) { $0 + $1.durationSeconds }
            allSeconds += total
            if total > 0 { allBooks += 1 }
            let undated = unbounded ? book.undatedSeconds : 0
            undatedSeconds += undated
            allWordCountUnknown = allWordCountUnknown || book.undatedSeconds > 0
            scopedWordCountUnknown = scopedWordCountUnknown || undated > 0
            let seconds = bookDaily.values.reduce(undated, +)
            guard seconds > 0 else { continue }
            scopedSeconds += seconds
            byBook.append(.init(bookId: book.id, title: book.title, author: book.author, coverKey: nil,
                coverPaletteId: nil, coverPaletteKey: book.id, progress: book.records.fraction.map { $0 * 100 },
                durationSeconds: seconds, days: bookDaily.values.filter { $0 >= 60 }.count, readStatus: book.records.status, lastReadDate: bookDaily.keys.max()))
            let category = book.membership?.categoryPath ?? []
            let current = categories[category] ?? (0, 0)
            categories[category] = (current.seconds + seconds, current.count + 1)
            for tag in Set(book.membership?.tags ?? []) {
                let current = tags[tag] ?? (0, 0)
                tags[tag] = (current.seconds + seconds, current.count + 1)
            }
        }

        let allDays = allDaily.keys.filter { allDaily[$0, default: 0] >= 60 }.sorted()
        let scopedDays = scopedDaily.keys.filter { scopedDaily[$0, default: 0] >= 60 }.sorted()
        let elapsedDays = allDays.filter { $0 <= today }
        let current = elapsedDays.last.map { $0 == today || $0 == shift(today, by: -1) } ?? false
        let streak = streaks(elapsedDays)
        let weekday = dayCalendar.component(.weekday, from: dayFormatter.date(from: today) ?? .now)
        let monday = shift(today, by: -((weekday + 5) % 7))
        func sum(from first: String, through last: String) -> Int {
            allDaily.reduce(0) { $0 + ($1.key >= first && $1.key <= last ? $1.value : 0) }
        }
        func wordState(_ words: Double?, unknown: Bool) -> String {
            words == nil ? "unknown" : unknown ? "partial" : "known"
        }
        let summary = BookDockServer.ReadingSummary(totalSeconds: allSeconds, todaySeconds: allDaily[today] ?? 0,
            totalBooks: allBooks, totalDays: allDays.count, currentStreak: current ? streak.current : 0,
            longestStreak: streak.longest, weekSeconds: sum(from: monday, through: today),
            prevWeekSeconds: sum(from: shift(monday, by: -7), through: shift(monday, by: -1)),
            totalWordsRead: allWords.map { Int($0.rounded()) }, firstRecordedDate: allDaily.keys.min(),
            scope: .init(totalSeconds: scopedSeconds, totalBooks: byBook.count, totalDays: scopedDays.count,
                longestStreak: streaks(scopedDays).longest, finishedBooks: finishedBooks,
                totalWordsRead: scopedWords.map { Int($0.rounded()) },
                undatedDurationSeconds: undatedSeconds, wordState: wordState(scopedWords, unknown: scopedWordCountUnknown)),
            wordState: wordState(allWords, unknown: allWordCountUnknown),
            undatedDurationSeconds: books.reduce(0) { $0 + $1.undatedSeconds })
        return ArchiveStatsSnapshot(summary: summary,
            daily: Set(scopedDaily.keys).union(scopedFinishedByDate.keys).sorted().map {
                .init(date: $0, durationSeconds: scopedDaily[$0, default: 0],
                      totalWordsRead: scopedWordsByDate[$0], finishedBookIds: scopedFinishedByDate[$0]?.sorted() ?? [])
            },
            yearlyDaily: yearFrom.map { first in
                allDaily.keys.sorted().filter { (first...today).contains($0) }.map { .init(date: $0, durationSeconds: allDaily[$0]!) }
            } ?? [],
            hourly: hourly.keys.sorted().compactMap { hour in hourly[hour].map { .init(hour: hour, durationSeconds: $0.seconds, days: $0.dates.count) } },
            byBook: byBook.sorted { ($0.durationSeconds, $0.bookId) > ($1.durationSeconds, $1.bookId) },
            byCategory: categories.map { path, total in
                BookDockServer.ReadingCategoryStatItem(categoryPath: path.isEmpty ? nil : path, name: path.last,
                    parentName: path.count == 2 ? path[0] : nil, durationSeconds: total.seconds, bookCount: total.count)
            }.sorted { ($0.durationSeconds, $0.id) > ($1.durationSeconds, $1.id) },
            byTag: tags.map { BookDockServer.ReadingTagStatItem(name: $0.key, durationSeconds: $0.value.seconds, bookCount: $0.value.count) }
                .sorted { ($0.durationSeconds, $0.id) > ($1.durationSeconds, $1.id) })
    }

    private static var pendingEpubCounts: [String: Task<Int?, Never>] = [:]

    nonisolated private static func epubWordCountURL(_ book: DeviceBook) -> URL {
        book.activePublicationDirectory.appending(component: "epub-word-count-v1.json")
    }

    static func cacheEpubWordCount(_ book: DeviceBook) async -> Int? {
        guard book.format == "epub" else { return contentWordCount(book) }
        if let cached = contentWordCount(book) { return cached }
        let key = book.content.positionKey
        if let pending = pendingEpubCounts[key] { return await pending.value }
        let pending = Task(priority: .utility) { () -> Int? in
            let directory = book.activePublicationDirectory
            let staged = DevicePublicationImport(book: book, directory: directory,
                                                 input: directory.appending(component: "book.epub"),
                                                 wordCountOnly: true)
            guard let metadata = try? await PublicationReader.validateImport(staged, normalizeTitle: false),
                  let count = metadata.wordCount, count >= 0,
                  let current = try? DeviceLibrary.book(book.id), current.content.positionKey == key,
                  let data = try? JSONEncoder().encode(count) else { return nil }
            do {
                try data.write(to: epubWordCountURL(current), options: .atomic)
                return count
            } catch {
                return nil
            }
        }
        pendingEpubCounts[key] = pending
        defer { pendingEpubCounts.removeValue(forKey: key) }
        return await pending.value
    }

    nonisolated static func contentWordCount(_ book: DeviceBook) -> Int? {
        if book.format == "epub" {
            guard let data = try? Data(contentsOf: epubWordCountURL(book)) else { return nil }
            return try? JSONDecoder().decode(Int.self, from: data)
        }
        nonisolated struct Facts: Decodable {
            struct Chapter: Decodable { let wordCount: Int }
            let chapters: [Chapter]
        }
        guard book.format == "txt",
              let data = try? Data(contentsOf: book.activePublicationDirectory.appending(component: "txt.json")),
              let facts = try? JSONDecoder().decode(Facts.self, from: data) else { return nil }
        return facts.chapters.reduce(0) { $0 + $1.wordCount }
    }

    static func knownWords(in time: ReaderTime, book: Book) -> Double? {
        knownWords(in: time, revision: book.revision, wordCount: book.wordCount)
    }

    static func knownWords(in time: ReaderTime, revision: String?, wordCount: Int?) -> Double? {
        guard time.revisionId == revision, let count = wordCount, count > 0 else { return nil }
        guard let length = progressDelta(in: time, revision: revision) else { return nil }
        return Double(count) * length
    }

    static func wordsPerMinute(for sessions: [ReaderTime], revision: String?, wordCount: Int?) -> Double? {
        var totalWords = 0.0
        var totalSeconds = 0
        for session in sessions {
            guard session.durationSeconds > 0,
                  let words = knownWords(in: session, revision: revision, wordCount: wordCount),
                  words > 0 else { continue }
            totalWords += words
            totalSeconds += session.durationSeconds
        }
        guard totalWords > 0, totalSeconds > 0 else { return nil }
        return totalWords / Double(totalSeconds) * 60
    }

    static func progressDelta(in time: ReaderTime, revision: String?) -> Double? {
        guard time.revisionId == revision else { return nil }
        let coverage: [[Double]]
        if let captured = time.coverage {
            coverage = captured
        } else if let start = time.startFraction, let end = time.endFraction {
            coverage = [[start, end]]
        } else {
            return nil
        }
        let length = coverage.reduce(0.0) { total, range in
            guard range.count == 2, range[0] >= 0, range[1] <= 1, range[0] < range[1] else { return total }
            return total + range[1] - range[0]
        }
        return length > 0 ? min(length, 1) : nil
    }

    private static let dayCalendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(secondsFromGMT: 0)!
        return calendar
    }()

    private static let dayFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.calendar = dayCalendar
        formatter.timeZone = dayCalendar.timeZone
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter
    }()

    private static func shift(_ date: String, by days: Int) -> String {
        guard let start = dayFormatter.date(from: date),
              let changed = dayCalendar.date(byAdding: .day, value: days, to: start) else { return date }
        return dayFormatter.string(from: changed)
    }

    private static func streaks(_ dates: [String]) -> (current: Int, longest: Int) {
        var current = 0, longest = 0
        var previous: String?
        for date in dates {
            current = previous.map { shift($0, by: 1) == date } == true ? current + 1 : 1
            longest = max(longest, current)
            previous = date
        }
        return (current, longest)
    }
}

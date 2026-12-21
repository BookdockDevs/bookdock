import Foundation
import OSLog
import UIKit

enum BookDockLog {
    nonisolated static let subsystem: String = Bundle.main.bundleIdentifier ?? "local.bookdock.BookDock"

    nonisolated static let app = Logger(subsystem: subsystem, category: "App")
    nonisolated static let network = Logger(subsystem: subsystem, category: "Network")
    nonisolated static let reader = Logger(subsystem: subsystem, category: "Reader")
    nonisolated static let timer = Logger(subsystem: subsystem, category: "ReadingTimer")
    nonisolated static let speech = Logger(subsystem: subsystem, category: "Speech")
    nonisolated static let storage = Logger(subsystem: subsystem, category: "Storage")
    nonisolated static let sync = Logger(subsystem: subsystem, category: "Sync")
    nonisolated static let metadata = Logger(subsystem: subsystem, category: "Metadata")
    nonisolated static let export = Logger(subsystem: subsystem, category: "Export")

    nonisolated static func sanitize(_ text: String) -> String {
        var output = text
        let patterns: [(String, String)] = [
            (#"(?i)(Bearer\s+)[A-Za-z0-9._\-~+/=]+"#, "$1<redacted>"),
            (#"(?i)((?:authorization|cookie|set-cookie|x-api-key|api[_-]?key|token|password|secret|session)\s*[:=]\s*)([^\s,;\"'&]+)"#, "$1<redacted>"),
            (#"(?i)([?&](?:token|key|api_key|apikey|password|secret|session|code)=)([^&\s]+)"#, "$1<redacted>"),
        ]
        for (pattern, replacement) in patterns {
            if let regex = try? NSRegularExpression(pattern: pattern) {
                let range = NSRange(output.startIndex..<output.endIndex, in: output)
                output = regex.stringByReplacingMatches(in: output, range: range, withTemplate: replacement)
            }
        }
        return output
    }
}

enum DiagnosticLogExporter {
    nonisolated private static let maxEntries = 2_000

    nonisolated static func exportLogFile(header: String) async throws -> URL {
        try await Task.detached(priority: .userInitiated) {
            let timestampFormatter = DateFormatter()
            timestampFormatter.locale = Locale(identifier: "en_US_POSIX")
            timestampFormatter.dateFormat = "yyyy-MM-dd HH:mm:ss.SSS"

            var lines: [String] = []
            lines.append("=== BookDock Diagnostics ===")
            lines.append("Exported: \(timestampFormatter.string(from: Date()))")
            lines.append(BookDockLog.sanitize(header))
            lines.append("")
            lines.append("=== Recent Session Logs ===")

            do {
                let store = try OSLogStore(scope: .currentProcessIdentifier)
                let start = store.position(timeIntervalSinceLatestBoot: 0)
                let predicate = NSPredicate(format: "subsystem == %@", BookDockLog.subsystem)
                let entries = try store.getEntries(at: start, matching: predicate)
                var collected: [String] = []
                for entry in entries {
                    guard let logEntry = entry as? OSLogEntryLog else { continue }
                    let time = timestampFormatter.string(from: logEntry.date)
                    let level = levelLabel(logEntry.level)
                    let message = BookDockLog.sanitize(logEntry.composedMessage)
                    collected.append("[\(time)] [\(level)] [\(logEntry.category)] \(message)")
                }
                if collected.count > maxEntries {
                    lines.append("... (truncated \(collected.count - maxEntries) earlier entries)")
                    lines.append(contentsOf: collected.suffix(maxEntries))
                } else if collected.isEmpty {
                    lines.append("(No logs recorded in this session yet.)")
                } else {
                    lines.append(contentsOf: collected)
                }
            } catch {
                lines.append("(Unable to read OSLogStore: \(error.localizedDescription))")
            }

            let fileFormatter = DateFormatter()
            fileFormatter.locale = Locale(identifier: "en_US_POSIX")
            fileFormatter.dateFormat = "yyyyMMdd-HHmmss"
            let filename = "bookdock-diagnostics-\(fileFormatter.string(from: Date())).txt"
            let url = FileManager.default.temporaryDirectory.appendingPathComponent(filename)
            let content = lines.joined(separator: "\n") + "\n"
            try Data(content.utf8).write(to: url, options: .atomic)
            return url
        }.value
    }

    nonisolated private static func levelLabel(_ level: OSLogEntryLog.Level) -> String {
        switch level {
        case .debug: "DEBUG"
        case .info: "INFO"
        case .notice: "NOTICE"
        case .error: "ERROR"
        case .fault: "FAULT"
        default: "DEFAULT"
        }
    }
}

@MainActor
enum BackgroundTaskGuard {
    static func run<T>(name: String, operation: () async throws -> T) async rethrows -> T {
        var taskID: UIBackgroundTaskIdentifier = .invalid
        taskID = UIApplication.shared.beginBackgroundTask(withName: name) {
            BookDockLog.app.notice("Background task expired: \(name, privacy: .public)")
            if taskID != .invalid {
                UIApplication.shared.endBackgroundTask(taskID)
                taskID = .invalid
            }
        }
        defer {
            if taskID != .invalid {
                UIApplication.shared.endBackgroundTask(taskID)
                taskID = .invalid
            }
        }
        return try await operation()
    }
}

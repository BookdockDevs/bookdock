import SwiftUI

struct ChapterPickerEntry: Identifiable, Hashable {
    let index: Int
    let title: String
    let depth: Int
    let trailingLabel: String?

    var id: Int { index }

    init(index: Int, title: String, depth: Int = 0, trailingLabel: String? = nil) {
        self.index = index
        self.title = title
        self.depth = depth
        self.trailingLabel = trailingLabel
    }
}

enum ChapterPickerSelectionMode {
    case single
    case multiple
}

struct ChapterPickerList: View {
    let entries: [ChapterPickerEntry]
    let selectedIndices: Set<Int>
    let mode: ChapterPickerSelectionMode
    var isDisabled: (Int) -> Bool = { _ in false }
    var scrollToIndex: Int? = nil
    let onSelect: (Int) -> Void

    @State private var collapsedParents: Set<Int> = []

    private var hasAnyHierarchy: Bool {
        entries.contains { $0.depth > 0 }
    }

    private func hasChildren(at position: Int) -> Bool {
        guard position + 1 < entries.count else { return false }
        return entries[position + 1].depth > entries[position].depth
    }

    private var visibleEntries: [ChapterPickerEntry] {
        var result: [ChapterPickerEntry] = []
        result.reserveCapacity(entries.count)
        for position in entries.indices {
            let entry = entries[position]
            var hidden = false
            if entry.depth > 0 {
                var depth = entry.depth
                for candidate in stride(from: position - 1, through: 0, by: -1) {
                    if entries[candidate].depth < depth {
                        if collapsedParents.contains(entries[candidate].index) {
                            hidden = true
                            break
                        }
                        depth = entries[candidate].depth
                        if depth == 0 { break }
                    }
                }
            }
            if !hidden { result.append(entry) }
        }
        return result
    }

    var body: some View {
        ScrollViewReader { proxy in
            List {
                ForEach(visibleEntries) { entry in
                    let selected = selectedIndices.contains(entry.index)
                    let disabled = isDisabled(entry.index)
                    let position = entries.firstIndex(where: { $0.index == entry.index }) ?? entry.index
                    let children = hasChildren(at: position)

                    HStack(spacing: 8) {
                        if hasAnyHierarchy {
                            if children {
                                Button {
                                    if collapsedParents.contains(entry.index) {
                                        collapsedParents.remove(entry.index)
                                    } else {
                                        collapsedParents.insert(entry.index)
                                    }
                                } label: {
                                    Image(systemName: collapsedParents.contains(entry.index) ? "chevron.right" : "chevron.down")
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(.secondary)
                                        .frame(width: 24, height: 24)
                                        .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                            } else {
                                Spacer().frame(width: 24)
                            }
                        }

                        Button {
                            onSelect(entry.index)
                        } label: {
                            HStack(spacing: 8) {
                                Text(entry.title)
                                    .font(selected ? .subheadline.weight(.semibold) : .subheadline)
                                    .foregroundStyle(.primary)
                                    .lineLimit(1)
                                Spacer(minLength: 4)
                                if let trailing = entry.trailingLabel {
                                    Text(trailing)
                                        .font(.caption)
                                        .monospacedDigit()
                                        .foregroundStyle(.tertiary)
                                }
                                if selected {
                                    Image(systemName: "checkmark")
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(Color.primary)
                                }
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .disabled(disabled)
                    }
                    .opacity(disabled ? 0.38 : 1.0)
                    .padding(.leading, hasAnyHierarchy ? CGFloat(min(entry.depth, 4)) * 14 : 0)
                    .id(entry.index)
                }
            }
            .listStyle(.plain)
            .onAppear {
                if let target = scrollToIndex {
                    DispatchQueue.main.async {
                        proxy.scrollTo(target, anchor: .center)
                    }
                }
            }
        }
    }
}

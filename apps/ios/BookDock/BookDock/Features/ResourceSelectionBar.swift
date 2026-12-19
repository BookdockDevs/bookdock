import SwiftUI

struct ResourceSharingToggle: View {
    @Binding var isShared: Bool

    init(isShared: Binding<Bool>) {
        _isShared = isShared
    }

    init(availability: Binding<String>) {
        _isShared = Binding(
            get: { availability.wrappedValue == "instance" },
            set: { availability.wrappedValue = $0 ? "instance" : "user" }
        )
    }

    var body: some View {
        Toggle(bookDockText("共享给其他成员"), isOn: $isShared)
            .tint(nil as Color?)
    }
}

struct ResourceSharingSection: View {
    @Binding var isShared: Bool

    init(isShared: Binding<Bool>) {
        _isShared = isShared
    }

    init(availability: Binding<String>) {
        _isShared = Binding(
            get: { availability.wrappedValue == "instance" },
            set: { availability.wrappedValue = $0 ? "instance" : "user" }
        )
    }

    var body: some View {
        Section {
            ResourceSharingToggle(isShared: $isShared)
        } footer: {
            Text(bookDockText("开启后，当前服务器的所有成员均可使用。"))
        }
    }
}

struct ResourceSelectionBar<ID: Hashable>: View {
    @Binding var selection: Set<ID>
    let selectable: Set<ID>
    var deletable: Set<ID>? = nil
    var deleteMessage: (Set<ID>) -> String = { _ in "" }
    let export: (Set<ID>) -> Void
    let delete: (Set<ID>) -> Void
    @State private var confirming = false

    var body: some View {
        let selected = selection.intersection(selectable)
        let removable = selected.intersection(deletable ?? selectable)
        let all = !selectable.isEmpty && selected == selectable
        HStack {
            Button(all ? bookDockText("取消全选") : bookDockText("全选")) {
                selection = all ? [] : selectable
            }
            .disabled(selectable.isEmpty)
            Spacer()
            Text(String(format: bookDockText("已选 %lld 项"), selected.count))
                .font(.subheadline).foregroundStyle(.secondary)
            Spacer()
            Button { export(selected) } label: {
                Label(bookDockText("导出"), systemImage: "square.and.arrow.up")
                    .frame(minWidth: 44, minHeight: 44)
            }
            .disabled(selected.isEmpty)
            Button(role: .destructive) { confirming = true } label: {
                Label(bookDockText("删除"), systemImage: "trash")
                    .frame(minWidth: 44, minHeight: 44)
            }
            .disabled(removable.isEmpty)
            .confirmationDialog(
                String(format: bookDockText("删除所选的 %lld 项？"), removable.count),
                isPresented: $confirming, titleVisibility: .visible
            ) {
                Button(bookDockText("删除"), role: .destructive) { delete(removable) }
                Button(bookDockText("取消"), role: .cancel) {}
            } message: {
                let detail = deleteMessage(removable)
                if !detail.isEmpty { Text(detail) }
                if selected.count > removable.count {
                    Text(String(format: bookDockText("保留 %lld 项只读资源。"), selected.count - removable.count))
                }
            }
        }
        .labelStyle(.iconOnly)
        .padding(.horizontal)
        .padding(.vertical, 4)
        .background(.bar)
        .onChange(of: selectable) { _, ids in selection.formIntersection(ids) }
        .onDisappear { selection.removeAll() }
    }
}

#Preview("阅读资源 · 含只读字体的多选") {
    ResourceSelectionBar(selection: .constant(["device", "shared"]), selectable: ["device", "shared"],
                         deletable: ["device"], export: { _ in }, delete: { _ in })
}

import SwiftUI

struct LicensesView: View {
    let licenses: [(name: String, url: URL)]

    var body: some View {
        List {
            ForEach(licenses, id: \.name) { license in
                NavigationLink(license.name) {
                    LicenseDetailView(name: license.name, url: license.url)
                }
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(bookDockText("开源许可"))
        .navigationBarTitleDisplayMode(.inline)
    }
}

private struct LicenseDetailView: View {
    let name: String
    let url: URL

    private var content: String {
        (try? String(contentsOf: url, encoding: .utf8)) ?? ""
    }

    var body: some View {
        ScrollView {
            Text(content)
                .font(.caption.monospaced())
                .textSelection(.enabled)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(16)
        }
        .navigationTitle(name)
        .navigationBarTitleDisplayMode(.inline)
    }
}

#if DEBUG
#Preview("开源许可") {
    NavigationStack {
        LicensesView(licenses: AppBuildInformation(instanceVersion: nil).licenses)
    }
}
#endif

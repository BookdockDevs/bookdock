import SwiftUI

struct LaunchLoadingView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var pulsing = false

    var body: some View {
        ZStack {
            Color("LaunchBackground")
                .ignoresSafeArea()

            VStack(spacing: 18) {
                ZStack {
                    RoundedRectangle(cornerRadius: 18, style: .continuous)
                        .fill(Color(.secondarySystemGroupedBackground))
                        .frame(width: 68, height: 68)
                        .shadow(color: .black.opacity(0.06), radius: 12, y: 4)

                    Image("LaunchLogo")
                        .resizable()
                        .scaledToFit()
                        .frame(width: 36, height: 36)
                        .opacity(pulsing ? 0.55 : 1.0)
                        .scaleEffect(pulsing ? 0.96 : 1.0)
                }

                VStack(spacing: 4) {
                    Text(bookDockText("书坞"))
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                    Text(bookDockText("正在同步书库…"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
        }
        .onAppear {
            guard !reduceMotion else { return }
            withAnimation(.easeInOut(duration: 1.1).repeatForever(autoreverses: true)) {
                pulsing = true
            }
        }
    }
}

#Preview("启动等待页") {
    LaunchLoadingView()
}

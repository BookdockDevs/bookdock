import AVKit
import Combine
import SwiftUI

struct ReaderVideoPlayer: View {
    let player: AVPlayer

    @Environment(\.dismiss) private var dismiss
    @State private var waiting = true
    @State private var failed = false

    var body: some View {
        ZStack(alignment: .topTrailing) {
            Color.black.ignoresSafeArea()
            VideoPlayer(player: player)
                .ignoresSafeArea()
                .accessibilityHidden(failed)

            if waiting || failed {
                VStack {
                    Spacer()
                    if failed {
                        ContentUnavailableView {
                            Label(bookDockText("无法播放此音频或视频。"), systemImage: "exclamationmark.triangle")
                        } actions: {
                            Button(bookDockText("重试"), action: retry)
                                .buttonStyle(.borderedProminent)
                                .tint(.blue)
                        }
                    } else {
                        ProgressView(bookDockText("正在加载视频…"))
                            .padding(16)
                            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                            .allowsHitTesting(false)
                    }
                    Spacer()
                }
                .frame(maxWidth: .infinity)
            }

            Button(bookDockText("关闭"), systemImage: "xmark") { dismiss() }
                .labelStyle(.iconOnly)
                .font(.subheadline.weight(.semibold))
                .frame(width: 44, height: 44)
                .background(.regularMaterial, in: Circle())
                .padding()
        }
        .preferredColorScheme(.dark)
        .onAppear { player.play() }
        .onDisappear {
            player.pause()
            player.replaceCurrentItem(with: nil)
        }
        .onReceive(player.publisher(for: \.timeControlStatus)) { _ in updateStatus() }
        .onReceive(player.publisher(for: \.currentItem).map { item in
            item?.publisher(for: \.status).eraseToAnyPublisher() ?? Just(.unknown).eraseToAnyPublisher()
        }.switchToLatest()) { _ in updateStatus() }
    }

    private func retry() {
        guard let asset = player.currentItem?.asset else { return }
        failed = false
        waiting = true
        player.replaceCurrentItem(with: AVPlayerItem(asset: asset))
        player.play()
    }

    private func updateStatus() {
        guard let item = player.currentItem else { return }
        failed = item.status == .failed || player.status == .failed
        waiting = !failed && (item.status == .unknown || player.timeControlStatus == .waitingToPlayAtSpecifiedRate)
    }
}

#Preview("Video loading") {
    ReaderVideoPlayer(player: AVPlayer())
}

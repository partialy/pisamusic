import SwiftUI

/// 模拟定时关闭选择面板。
struct SleepTimerSheet: View {
    @Environment(PlaybackStore.self) private var playback
    @Environment(\.dismiss) private var dismiss

    private let options: [(label: String, minutes: Int?)] = [
        ("关闭定时", nil),
        ("15 分钟后", 15),
        ("30 分钟后", 30),
        ("45 分钟后", 45),
        ("60 分钟后", 60),
    ]

    var body: some View {
        NavigationStack {
            List(options, id: \.label) { option in
                let selected = playback.sleepTimerMinutes == option.minutes
                Button {
                    playback.setSleepTimer(option.minutes)
                    dismiss()
                } label: {
                    HStack {
                        Text(option.label)
                            .foregroundStyle(.white)
                        Spacer()
                        if selected {
                            PisaIcon("checkmark", size: 22)
                                .foregroundStyle(Color(red: 0.20, green: 0.83, blue: 0.60))
                                .fontWeight(.bold)
                        }
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .navigationTitle("定时关闭")
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.hidden, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
        .preferredColorScheme(.dark)
        .presentationDetents([.medium])
        .presentationDragIndicator(.visible)
        .presentationCornerRadius(34)
        .presentationBackground(.thinMaterial)
    }
}

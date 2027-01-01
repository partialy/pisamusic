import SwiftUI

/// 期望音质选择；播放引擎按音源配置取链并显示实际生效音质。
struct QualityPickerSheet: View {
    @Environment(PlaybackStore.self) private var playback
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List(AudioQualityOption.allCases) { option in
                let selected = playback.selectedQuality == option
                Button {
                    playback.selectQuality(option)
                    dismiss()
                } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(option.title)
                                .font(.body.weight(selected ? .bold : .regular))
                                .foregroundStyle(.white)
                            Text(selected && playback.effectiveQualityKey != nil ? "实际生效：\(playback.qualityBadgeText)" : option.detail)
                                .font(.caption)
                                .foregroundStyle(.white.opacity(0.62))
                        }
                        Spacer()
                        if selected {
                            PisaIcon("checkmark", size: 22)
                                .foregroundStyle(PisaTheme.brand)
                                .fontWeight(.bold)
                        }
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .navigationTitle("音质选择")
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.hidden, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

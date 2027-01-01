import SwiftUI

/// 模拟音质切换面板。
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
                            Text(option.detail)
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
        .preferredColorScheme(.dark)
        .presentationDetents([.medium])
        .presentationDragIndicator(.visible)
        .presentationCornerRadius(34)
        .presentationBackground(.thinMaterial)
    }
}

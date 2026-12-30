import SwiftUI

/// 流光封面背景实时调参面板。
struct FlowBackgroundSettingsSheet: View {
    @Environment(PlaybackStore.self) private var playback
    @Environment(\.dismiss) private var dismiss
    @State private var glowIntensity: Double = 0.65
    @State private var motionAmplitude: Double = 0.55
    @State private var speedMultiplier: Double = 1.0

    var body: some View {
        NavigationStack {
            Form {
                Section("光晕强度") {
                    sliderRow(value: $glowIntensity, range: 0.1...1.0, label: "\(Int(glowIntensity * 100))%")
                }
                Section("流动幅度") {
                    sliderRow(value: $motionAmplitude, range: 0.0...1.0, label: "\(Int(motionAmplitude * 100))%")
                }
                Section("流动速度") {
                    sliderRow(value: $speedMultiplier, range: 0.2...2.0, label: String(format: "%.1fx", speedMultiplier))
                }
                Section {
                    Button("恢复默认", role: .destructive) {
                        let def = FlowBackgroundConfig()
                        glowIntensity = def.glowIntensity
                        motionAmplitude = def.motionAmplitude
                        speedMultiplier = def.speedMultiplier
                        playback.updateFlowBackgroundConfig(def)
                    }
                }
            }
            .scrollContentBackground(.hidden)
            .navigationTitle("流光背景")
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
        .onAppear {
            glowIntensity = playback.flowBackgroundConfig.glowIntensity
            motionAmplitude = playback.flowBackgroundConfig.motionAmplitude
            speedMultiplier = playback.flowBackgroundConfig.speedMultiplier
        }
    }

    private func sliderRow(value: Binding<Double>, range: ClosedRange<Double>, label: String) -> some View {
        VStack(spacing: 8) {
            HStack {
                Spacer()
                Text(label)
                    .font(.subheadline.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
            Slider(value: value, in: range)
                .tint(PisaTheme.brand)
                .onChange(of: value.wrappedValue) { _, _ in
                    playback.updateFlowBackgroundConfig(
                        FlowBackgroundConfig(
                            glowIntensity: glowIntensity,
                            motionAmplitude: motionAmplitude,
                            speedMultiplier: speedMultiplier
                        )
                    )
                }
        }
    }
}

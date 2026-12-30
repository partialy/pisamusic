import SwiftUI

/// 倍速与升降调调节面板。
struct PlaybackTuningSheet: View {
    @Environment(PlaybackStore.self) private var playback
    @Environment(\.dismiss) private var dismiss
    @State private var speed: Double = 1.0
    @State private var pitch: Int = 0

    var body: some View {
        NavigationStack {
            Form {
                Section("播放倍速") {
                    VStack(spacing: 10) {
                        HStack {
                            Text("当前倍速")
                            Spacer()
                            Text(String(format: "%.1fx", speed))
                                .font(.headline.monospacedDigit())
                        }
                        Slider(value: $speed, in: 0.5...2.0, step: 0.1)
                            .tint(PisaTheme.brand)
                            .onChange(of: speed) { _, newValue in
                                playback.updateTuning(PlaybackTuning(speed: newValue, pitchSemitones: pitch))
                            }
                    }
                }

                Section("升降调") {
                    Stepper(value: $pitch, in: -6...6) {
                        HStack {
                            Text("音高偏移")
                            Spacer()
                            Text(pitchLabel)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .onChange(of: pitch) { _, newValue in
                        playback.updateTuning(PlaybackTuning(speed: speed, pitchSemitones: newValue))
                    }
                }

                Section {
                    Button("恢复默认", role: .destructive) {
                        speed = 1.0
                        pitch = 0
                        playback.updateTuning(PlaybackTuning())
                    }
                    .disabled(abs(speed - 1.0) < 0.01 && pitch == 0)
                }
            }
            .scrollContentBackground(.hidden)
            .navigationTitle("倍速与调音")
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
            speed = playback.tuning.speed
            pitch = playback.tuning.pitchSemitones
        }
    }

    private var pitchLabel: String {
        if pitch == 0 { return "原调" }
        return pitch > 0 ? "升 \(pitch) 半音" : "降 \(-pitch) 半音"
    }
}

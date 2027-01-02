import SwiftUI

struct CacheSettingsSections: View {
    @StoredPreference(PreferenceKeys.audioCacheEnabled) private var audioCacheEnabled
    @StoredPreference(PreferenceKeys.imageCacheMB) private var imageCacheMB
    @StoredPreference(PreferenceKeys.audioCacheMB) private var audioCacheMB
    @Environment(\.postMessage) private var postMessage
    @State private var customAudioMB = ""
    @State private var customPresented = false
    @State private var usage: [MediaCacheKind: Int64] = [:]
    @State private var dialog: PisaDialog?
    @State private var busy = false

    private var total: Int64 { usage.values.reduce(0, +) }
    private var limits: MediaCacheLimits { .init(imageMB: imageCacheMB, audioMB: audioCacheMB) }

    var body: some View {
        Group {
            Section("缓存空间") {
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        Text("缓存总量")
                        Spacer()
                        Text(format(total)).font(.headline.monospacedDigit())
                    }
                    ProgressView(value: Double(min(total, limits.total)), total: Double(limits.total)).tint(PisaTheme.brand)
                }
                ForEach(MediaCacheKind.allCases, id: \.self) { kind in
                    LabeledContent(title(kind), value: format(usage[kind, default: 0]))
                }
            }
            Section("缓存管理") {
                Toggle("音频缓存", isOn: $audioCacheEnabled)
                Picker("图片缓存上限", selection: $imageCacheMB) {
                    ForEach(MediaCacheLimits.imageChoices, id: \.self) { value in
                        Text(capacityTitle(value)).tag(value)
                    }
                }
                .pickerStyle(.menu)
                Menu {
                    ForEach(MediaCacheLimits.audioChoices, id: \.self) { value in
                        Button {
                            audioCacheMB = value
                        } label: {
                            if limits.audioMB == value { Label(capacityTitle(value), systemImage: "checkmark") }
                            else { Text(capacityTitle(value)) }
                        }
                    }
                    Button("自定义…") {
                        customAudioMB = String(limits.audioMB)
                        customPresented = true
                    }
                } label: {
                    HStack {
                        Text("音频缓存上限").foregroundStyle(.primary)
                        Spacer()
                        Text(capacityTitle(limits.audioMB)).foregroundStyle(.secondary)
                        Image(systemName: "chevron.up.chevron.down").font(.caption).foregroundStyle(.secondary)
                    }
                    .contentShape(Rectangle())
                }
                ForEach(MediaCacheKind.allCases, id: \.self) { kind in
                    Button("清理" + title(kind)) { confirm([kind]) }
                        .disabled(busy)
                }
                Button("清理全部缓存", role: .destructive) { confirm(MediaCacheKind.allCases) }
                    .disabled(busy)
            }
        }
        .task { await refresh() }
        .onChange(of: limits) { _, _ in updateLimits() }
        .onChange(of: audioCacheEnabled) { _, _ in updateLimits() }
        .pisaTextPrompt("自定义音频缓存（MB）", isPresented: $customPresented, text: $customAudioMB,
                        placeholder: "最低 1024 MB", keyboardType: .numberPad, confirmTitle: "保存") { input in
            guard let value = Int(input.trimmingCharacters(in: .whitespacesAndNewlines)),
                  (1024...MediaCacheLimits.maximumAudioMB).contains(value) else {
                postMessage(.init("请输入不低于 1024 MB 的有效容量", tone: .error))
                return
            }
            audioCacheMB = value
        }
        .pisaDialog($dialog)
    }

    private func updateLimits() {
        Task {
            await MediaCacheMaintenance.applyPreferences()
            await refresh()
        }
    }

    private func capacityTitle(_ mb: Int) -> String {
        mb >= 1024 && mb.isMultiple(of: 1024) ? "\(mb / 1024) GB" : "\(mb) MB"
    }

    private func refresh() async { usage = await MediaCacheStore.shared.usage() }

    private func confirm(_ kinds: [MediaCacheKind]) {
        dialog = PisaDialog(title: "清理缓存", message: "清理后需要重新加载对应资源。", confirmTitle: "清理", destructive: true) {
            busy = true
            Task {
                await MediaCacheMaintenance.clear(kinds)
                await refresh()
                busy = false
            }
        }
    }

    private func title(_ kind: MediaCacheKind) -> String {
        switch kind {
        case .audio: "音频缓存"
        case .images: "图片缓存"
        case .lyrics: "歌词缓存"
        }
    }

    private func format(_ count: Int64) -> String {
        ByteCountFormatter.string(fromByteCount: count, countStyle: .file)
    }
}

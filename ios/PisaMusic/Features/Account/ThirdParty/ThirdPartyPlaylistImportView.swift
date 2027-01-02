import SwiftUI

struct ThirdPartyPlaylistImportView: View {
    let library: LibraryCatalog
    let onImport: (Int) -> Void
    @Environment(ThirdPartyAccountStore.self) private var accounts
    @Environment(LibraryPlaylistStore.self) private var playlists
    @Environment(\.dismiss) private var dismiss
    @State private var selected: Set<String> = []
    @State private var filter: ThirdPartyProvider?
    @State private var search = ""
    @State private var isImporting = false
    @State private var error: PisaMessage?

    private struct Sample: Identifiable {
        let provider: ThirdPartyProvider
        let title: String
        let tracks: [TrackSummary]

        var id: String { "\(provider.rawValue)-\(title)" }
    }

    private var samples: [Sample] {
        accounts.importProviders.flatMap { provider in
            [
                Sample(provider: provider, title: "\(provider.title) · 我的收藏", tracks: library.favorites.tracks),
                Sample(provider: provider, title: "\(provider.title) · 最近播放", tracks: library.history.tracks)
            ]
        }
    }

    private var visibleSamples: [Sample] {
        samples.filter { sample in
            (filter == nil || sample.provider == filter) && (search.isEmpty || sample.title.localizedCaseInsensitiveContains(search))
        }
    }

    var body: some View {
        VStack(spacing: 10) {
            PisaModalHeader(title: "导入歌单", titleIdentifier: "accountFeature.title", backIdentifier: "accountFeature.back", onBack: dismiss.callAsFunction) {
                Button("导入 (\(selected.count))", action: importSelected)
                    .font(.subheadline.weight(.semibold))
                    .disabled(selected.isEmpty || isImporting)
                    .accessibilityIdentifier("thirdParty.import.confirm")
            }
            Text("模拟三方歌单 · 共 \(samples.count) 个")
                .font(.caption)
                .foregroundStyle(PisaTheme.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 22)
            if let error { PisaMessageText(message: error).padding(.horizontal, 22) }
            HStack {
                TextField("搜索歌单", text: $search)
                    .padding(12)
                    .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 12))
                Menu {
                    Picker("来源", selection: $filter) {
                        Text("全部").tag(Optional<ThirdPartyProvider>.none)
                        ForEach(accounts.importProviders) { source in
                            Text(source.title).tag(Optional(source))
                        }
                    }
                } label: {
                    Text(filter?.rawValue ?? "全部")
                        .font(.subheadline.weight(.semibold))
                }
            }
            .padding(.horizontal, 22)

            ScrollView {
                VStack(spacing: 4) {
                    ForEach(visibleSamples) { sample in
                        let imported = accounts.importedPlaylistIDs.contains(sample.id)
                        Button {
                            if selected.contains(sample.id) { selected.remove(sample.id) }
                            else { selected.insert(sample.id) }
                        } label: {
                            HStack(spacing: 12) {
                                MusicArtworkView(asset: "DefaultPlaylistCover", cornerRadius: 9)
                                    .frame(width: 48, height: 48)
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(sample.title).font(.subheadline.weight(.medium))
                                    Text("\(sample.tracks.count) 首")
                                        .font(.caption).foregroundStyle(PisaTheme.secondary)
                                }
                                Spacer()
                                ThirdPartySourceBadge(provider: sample.provider)
                                if imported {
                                    Text("已导入").font(.caption).foregroundStyle(PisaTheme.secondary)
                                } else {
                                    Image(systemName: selected.contains(sample.id) ? "checkmark.circle.fill" : "circle")
                                        .foregroundStyle(selected.contains(sample.id) ? PisaTheme.brand : PisaTheme.tertiary)
                                }
                            }
                            .contentShape(Rectangle())
                            .padding(.vertical, 7)
                        }
                        .buttonStyle(.plain)
                        .disabled(imported || isImporting)
                        .accessibilityIdentifier("thirdParty.import.item.\(sample.id)")
                    }
                }
                .padding(.horizontal, 22)
            }
        }
        .foregroundStyle(PisaTheme.text)
        .background(PisaTheme.canvas.ignoresSafeArea())
    }

    private func importSelected() {
        guard !isImporting else { return }
        let pending = samples.filter { selected.contains($0.id) && !accounts.importedPlaylistIDs.contains($0.id) }
        isImporting = true
        error = nil
        Task {
            defer { isImporting = false }
            var count = 0
            for sample in pending {
                do {
                    _ = try await playlists.create(title: sample.title, tracks: sample.tracks)
                    accounts.markImported(sample.id)
                    selected.remove(sample.id)
                    count += 1
                } catch {
                    self.error = .init(error.localizedDescription, tone: .error)
                    return
                }
            }
            onImport(count)
            dismiss()
        }
    }
}

import SwiftUI

struct AddTracksRequest: Identifiable {
    let id = UUID()
    let tracks: [TrackSummary]
    var excludedPlaylist: MusicCollectionReference? = nil
}

extension EnvironmentValues {
    @Entry var openAddTracks: (AddTracksRequest) -> Void = { _ in }
}

extension TrackAddResult {
    func message(target: String) -> PisaMessage {
        var parts = [added > 0 ? "已向\(target)添加 \(added) 首" : "没有新增歌曲"]
        if existing > 0 { parts.append("\(existing) 首已存在或重复") }
        if unavailable > 0 { parts.append("\(unavailable) 首不可播放") }
        return .init(parts.joined(separator: "，"), tone: added > 0 ? .success : .info)
    }
}

/// Android 添加目标流程在 iOS 上复用原生适配弹层。
struct AddTracksSheet: View {
    let request: AddTracksRequest
    @Environment(LibraryPlaylistStore.self) private var playlists
    @Environment(AccountLibraryStore.self) private var accountLibrary: AccountLibraryStore?
    @Environment(PlaybackStore.self) private var playback
    @Environment(\.dismiss) private var dismiss
    @Environment(\.postMessage) private var postMessage
    @State private var newTitle = ""
    @State private var creating = false
    @State private var creatingCloud = false
    @State private var saving = false
    @State private var error: PisaMessage?
    @State private var confirmation: PisaDialog?
    @FocusState private var titleFocused: Bool

    private var hasOnlineTracks: Bool {
        request.tracks.contains { $0.favoriteSyncKey != nil }
    }

    var body: some View {
        VStack(spacing: 0) {
            PisaModalHeader(title: creating ? (creatingCloud ? "新建云端歌单" : "新建本地歌单") : "添加到歌单", onBack: back) { EmptyView() }
            if let error { PisaMessageText(message: error).padding(.horizontal, 18).padding(.bottom, 8) }
            if creating {
                VStack(spacing: 16) {
                    TextField("歌单名称", text: $newTitle)
                        .textFieldStyle(.roundedBorder)
                        .focused($titleFocused)
                        .submitLabel(.done)
                        .onSubmit(create)
                    PisaActionButton(title: "创建并添加") { create() }
                        .disabled(saving || newTitle.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
                .padding(18)
                Spacer(minLength: 0)
            } else {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 0) {
                        if request.tracks.contains(where: { playback.canPlay($0) }) {
                            target("播放队列", subtitle: "\(playback.queue.count) 首", symbol: "list.bullet") {
                                confirm("播放队列") { finish(playback.appendToQueue(request.tracks), target: "播放队列") }
                            }
                        }
                        if let accountLibrary, accountLibrary.isActive, hasOnlineTracks {
                            sectionHeader("账号同步歌单")
                            ForEach(accountLibrary.owned.filter { $0.reference != request.excludedPlaylist }) { item in
                                Button {
                                    confirm(item.title) {
                                        save(target: "「\(item.title)」") { try await accountLibrary.appendTracks(request.tracks, to: item.reference) }
                                    }
                                } label: {
                                    targetLabel(item.title, subtitle: "\(item.trackCount) 首") {
                                        MusicArtworkView(asset: item.artwork, cornerRadius: 8, remoteURL: item.remoteArtworkURL, reference: item.artworkReference)
                                            .frame(width: 42, height: 42)
                                    }
                                }
                                .buttonStyle(.plain)
                            }
                            target("新建云端歌单", subtitle: nil, symbol: "plus") {
                                creatingCloud = true
                                creating = true
                                error = nil
                                titleFocused = true
                            }
                            sectionHeader("本机歌单")
                        }
                        if playlists.isLoading { ProgressView().padding(12) }
                        if let failure = playlists.error {
                            Button(failure + "，点击重试") { Task { await playlists.restore() } }
                                .frame(minHeight: 44)
                        }
                        ForEach(playlists.summaries.filter { $0.reference != request.excludedPlaylist }) { item in
                            Button {
                                confirm(item.title) {
                                    save(target: "「\(item.title)」") { try await playlists.append(request.tracks, to: item.reference) }
                                }
                            } label: {
                                targetLabel(item.title, subtitle: "\(item.trackCount) 首") {
                                    MusicArtworkView(asset: item.artwork, cornerRadius: 8, remoteURL: item.remoteArtworkURL, reference: item.artworkReference)
                                        .frame(width: 42, height: 42)
                                }
                            }
                            .buttonStyle(.plain)
                        }
                        target("新建本地歌单", subtitle: nil, symbol: "plus") {
                            creatingCloud = false
                            creating = true
                            error = nil
                            titleFocused = true
                        }
                    }
                    .padding(.horizontal, 18)
                }
            }
        }
        .background(PisaTheme.canvas)
        .disabled(saving)
        .interactiveDismissDisabled(saving)
        .pisaDialog($confirmation)
        .task { await playlists.restore() }
    }

    private func sectionHeader(_ title: String) -> some View {
        Text(title)
            .font(.caption.weight(.semibold))
            .foregroundStyle(PisaTheme.secondary)
            .padding(.top, 14)
            .padding(.bottom, 4)
    }

    private func target(_ title: String, subtitle: String?, symbol: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            targetLabel(title, subtitle: subtitle) {
                PisaIcon(symbol, size: 23)
                    .foregroundStyle(PisaTheme.brand)
                    .frame(width: 42, height: 42)
                    .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 8))
            }
        }
        .buttonStyle(.plain)
    }

    private func targetLabel<Artwork: View>(_ title: String, subtitle: String?, @ViewBuilder artwork: () -> Artwork) -> some View {
        HStack(spacing: 12) {
            artwork()
            VStack(alignment: .leading, spacing: 3) {
                Text(title).font(.subheadline.weight(.semibold)).foregroundStyle(PisaTheme.text)
                if let subtitle { Text(subtitle).font(.caption).foregroundStyle(PisaTheme.secondary) }
            }
            Spacer(minLength: 4)
            PisaIcon("chevron.right", size: 16).foregroundStyle(PisaTheme.tertiary)
        }
        .frame(minHeight: 56)
        .contentShape(Rectangle())
    }

    private func back() {
        if creating { creating = false; error = nil }
        else { dismiss() }
    }

    private func create() {
        let title = newTitle
        if creatingCloud, let accountLibrary {
            confirm("新云端歌单") { save(target: "新云端歌单") { try await accountLibrary.createPlaylist(title: title, tracks: request.tracks) } }
        } else {
            confirm("新歌单") { save(target: "新歌单") { try await playlists.create(title: title, tracks: request.tracks) } }
        }
    }

    private func confirm(_ target: String, action: @escaping () -> Void) {
        if request.tracks.count > 100 {
            confirmation = .init(title: "批量添加", message: "将向「\(target)」添加 \(request.tracks.count) 首歌曲。", confirmTitle: "添加", onConfirm: action)
        } else { action() }
    }

    private func save(target: String, operation: @escaping () async throws -> TrackAddResult) {
        guard !saving else { return }
        saving = true
        error = nil
        Task {
            defer { saving = false }
            do { finish(try await operation(), target: target) }
            catch { self.error = .init(error.localizedDescription, tone: .error) }
        }
    }

    private func finish(_ result: TrackAddResult, target: String) {
        dismiss()
        postMessage(result.message(target: target))
    }
}

import SwiftUI

struct CloudMusicHistoryView: View {
    let store: CloudMusicStore
    let onClose: (() -> Void)?
    @Environment(AccountSessionStore.self) private var account
    @Environment(\.postMessage) private var postMessage
    @State private var page = CatalogResource<CloudMusicPage>()
    @State private var loadedIdentity: Int?
    @State private var editing: CloudMusicTrack?
    @State private var offset: CGFloat = 0

    var body: some View {
        let identity = account.playbackIdentity
        PisaDetailScroll(maximumTrackedOffset: 88, onOffsetChange: { offset = $0 }) {
            if identity.token == nil {
                CloudMusicAccountPrompt(title: "登录后查看投稿记录")
            } else if loadedIdentity == identity.generation, let value = page.value {
                historyList(value, identity: identity)
            } else {
                CatalogLoadFeedback(title: "投稿记录", failed: loadedIdentity == identity.generation && page.failed) {
                    await load(identity, force: true)
                }
            }
        }
        .background(PisaTheme.canvas)
        .pisaDetailNavigation(title: "投稿记录", chrome: .scrolling(offset: offset), onClose: onClose)
        .task(id: identity.generation) {
            page.invalidate()
            editing = nil
            await load(identity)
        }
        .refreshable { await load(identity, force: true) }
        .sheet(item: $editing) { track in
            PisaModal(size: .form) {
                VStack(spacing: 0) {
                    PisaModalHeader(title: "编辑投稿", onBack: { editing = nil }) { EmptyView() }
                    ScrollView {
                        CloudMusicMetadataEditor(track: track, store: store, credentials: {
                            guard account.identityGeneration == identity.generation,
                                  let credentials = account.userCredentials else { throw CancellationError() }
                            return credentials
                        }) {
                            editing = nil
                            postMessage(.init("投稿已提交，等待审核", tone: .success))
                            Task { await load(identity, force: true) }
                        }
                    }
                }
                .background(PisaTheme.canvas)
            }
        }
    }

    @ViewBuilder private func historyList(_ value: CloudMusicPage, identity: PlaybackIdentity) -> some View {
        if value.items.isEmpty && value.nextOffset == nil {
            ContentUnavailableView("暂无投稿", systemImage: "icloud.and.arrow.up")
        }
        ForEach(value.items) { item in
            VStack(alignment: .leading, spacing: 7) {
                HStack(alignment: .firstTextBaseline) {
                    Text(item.title).font(.headline)
                    Spacer()
                    Text(item.statusTitle).font(.caption.weight(.semibold)).foregroundStyle(PisaTheme.brand)
                }
                if let artist = item.artist, !artist.isEmpty {
                    Text(artist).font(.subheadline).foregroundStyle(PisaTheme.secondary)
                }
                if let reason = item.statusReason, item.status == "rejected" || item.status == "disabled" {
                    Text(reason).font(.caption).foregroundStyle(PisaTheme.secondary)
                }
                if item.canEditSubmission {
                    Button(item.status == "temp" ? "继续投稿" : "编辑并提交") { editing = item }
                        .buttonStyle(.bordered)
                }
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 14))
            .padding(.horizontal, 16)
            .padding(.vertical, 4)
        }
        if let next = value.nextOffset {
            TrackListPagingFooter(page: .init(offset: next, isLoading: page.isLoading, failed: page.failed) {
                guard account.identityGeneration == identity.generation, let token = account.userCredentials?.userToken else { return }
                await page.loadNext(cursor: \.nextOffset, fetch: {
                    try await store.repository.history(token: token, offset: $0)
                }, merge: { old, new in
                    var ids = Set(old.items.map(\.id))
                    return .init(items: old.items + new.items.filter { ids.insert($0.id).inserted },
                                 total: new.total, nextOffset: new.nextOffset)
                })
            })
            .id(next)
        }
    }

    private func load(_ identity: PlaybackIdentity, force: Bool = false) async {
        guard account.identityGeneration == identity.generation, let token = account.userCredentials?.userToken else { return }
        loadedIdentity = identity.generation
        await page.load(force: force) { try await store.repository.history(token: token) }
    }
}

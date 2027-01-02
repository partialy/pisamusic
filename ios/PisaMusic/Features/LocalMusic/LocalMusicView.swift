import SwiftUI
import UIKit
import UniformTypeIdentifiers

enum LocalMusicTab: String, CaseIterable, Identifiable {
    case local = "本地"
    case cloud = "云盘"
    var id: Self { self }
}

struct LocalMusicView: View {
    let importCandidates: [TrackSummary]
    var onClose: (() -> Void)?
    @Environment(LocalMusicStore.self) private var store
    @Environment(ThirdPartyAccountStore.self) private var accounts
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dockScrollMargin) private var dockScrollMargin
    @State private var tab: LocalMusicTab
    @State private var category = LocalMusicCategory.all
    @State private var provider = ThirdPartyProvider.kg
    @State private var state = CollectionDetailState()
    @State private var scrollOffset: CGFloat = 0
    @State private var sheet: LocalMusicSheet?
    @State private var loginRequest: ThirdPartyLoginRequest?
    @State private var notice: PisaMessage?
    @State private var editOnCategoryChange = false
    @State private var fileImporterPresented = false
    @State private var importKind = LocalImportKind.songs

    init(initialTab: LocalMusicTab, importCandidates: [TrackSummary], onClose: (() -> Void)? = nil) {
        _tab = State(initialValue: initialTab)
        self.importCandidates = importCandidates
        self.onClose = onClose
    }

    private var signedIn: Bool { accounts.accounts[provider]?.validity == .valid }
    private var cloudSongs: [TrackSummary] { store.cloudTracks[provider, default: []] }
    private var animation: Animation? { reduceMotion ? nil : .easeInOut(duration: 0.23) }
    private var chrome: PisaDetailChrome { .scrolling(offset: scrollOffset) }

    var body: some View {
        VStack(spacing: 0) {
            tabStrip
                .frame(maxWidth: 680)
                .frame(maxWidth: .infinity)
                .pisaAmbientDetailHeader(chrome: chrome)
            tabContent
                .frame(maxWidth: 680)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .background(PisaTheme.canvas.ignoresSafeArea())
        .foregroundStyle(PisaTheme.text)
        .pisaDetailNavigation(title: "", chrome: chrome, onClose: onClose, headerOwnsBackdrop: true) {
            ToolbarItem(placement: .topBarLeading) {
                // iPad 无 Metal 时，原生分段器在抽屉中可能无法绘制文字，沿用系统菜单降级。
                if dynamicTypeSize.isAccessibilitySize || (UIDevice.current.userInterfaceIdiom == .pad && !GlassRenderingSupport.hasLiquidGlassGPU) {
                    Menu {
                        Picker("栏目", selection: $tab) {
                            ForEach(LocalMusicTab.allCases) { Text($0.rawValue).tag($0) }
                        }
                    } label: {
                        HStack(spacing: 5) {
                            Text(tab.rawValue).font(.subheadline.weight(.semibold))
                            PisaIcon("chevron.down", size: 14)
                        }
                        .fixedSize(horizontal: true, vertical: false)
                    }
                    .accessibilityLabel("本地音乐栏目")
                    .accessibilityValue(tab.rawValue)
                } else {
                    SectionTabs(items: LocalMusicTab.allCases, selection: $tab)
                        .frame(width: 132)
                        .fixedSize(horizontal: true, vertical: false)
                        .accessibilityIdentifier("local.primaryTabs")
                }
            }
            .sharedBackgroundVisibility(.hidden)
            ToolbarItemGroup(placement: .topBarTrailing) {
                Button { sheet = .uploadHistory } label: {
                    PisaIcon("icloud.and.arrow.up", size: 24)
                }
                .accessibilityLabel("上传队列")
                .disabled(store.isNative)
                moreMenu
            }
        }
        .task {
            if store.isNative { await store.restore(); _ = await store.scan() }
        }
        .fileImporter(isPresented: $fileImporterPresented, allowedContentTypes: importKind.types, allowsMultipleSelection: true) { result in
            switch result {
            case .success(let urls): Task { await importFiles(urls) }
            case .failure: notice = .init("无法读取选择的文件", tone: .error)
            }
        }
        .onChange(of: store.error) { _, error in
            if let error { notice = .init(error, tone: .error) }
        }
        .onChange(of: tab) { _, _ in resetList() }
        .onChange(of: category) { _, _ in
            resetList()
            if editOnCategoryChange {
                state.isSelecting = true
                editOnCategoryChange = false
            }
        }
        .onChange(of: provider) { _, _ in resetList() }
        .animation(animation, value: tab)
        .animation(animation, value: category)
        .animation(animation, value: provider)
        .pisaToast($notice, identifier: "local.notice")
        .sheet(item: $loginRequest) { request in
            PisaModal(size: .compact, phoneDetents: [.height(520), .large]) {
                ThirdPartyLoginView(request: request) {
                    notice = .init(accounts.isMock ? "模拟登录成功" : "登录成功", tone: .success)
                }
            }
        }
        .sheet(item: $sheet) { item in
            PisaModal {
                sheetContent(item)
            }
        }
    }

    @ViewBuilder
    private var tabStrip: some View {
        if tab == .local {
            LocalMusicTabStrip(items: LocalMusicCategory.allCases, selection: $category) { item in
                HStack(spacing: 3) {
                    Text(item.rawValue)
                    Text("(\(item == .all ? store.tracks.count : store.groups(for: item).count))")
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                }
            }
        } else {
            LocalMusicTabStrip(items: [.kg, .wy], selection: $provider) { item in
                TrackSourceBadge(identity: .platform(item.musicSource))
            }
        }
    }

    @ViewBuilder
    private var tabContent: some View {
        if tab == .local {
            if category == .all {
                LocalMusicSongs(songs: store.tracks, queueTitle: "本地音乐", source: .platform(.local),
                                state: $state, scrollOffset: $scrollOffset, onRemove: { store.remove($0) }) {
                    if store.isNative {
                        LocalScanControls(isScanning: store.isScanning, isEmpty: store.tracks.isEmpty,
                            onImport: { openImporter(.songs) }, onFolder: { openImporter(.folders) }, onScan: { Task { await scanSongs() } })
                    }
                }
            } else {
                LocalMusicGroups(groups: store.groups(for: category), category: category, scrollOffset: $scrollOffset)
                    .id(category)
            }
        } else if store.isNative {
            ContentUnavailableView("个人云盘待接入", systemImage: "icloud", description: Text("本地歌曲可以通过系统文件 App 导入和管理"))
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if signedIn {
            LocalMusicSongs(songs: cloudSongs, queueTitle: "\(provider.title)云盘", source: provider == .kg ? .kugouCloud : .neteaseCloud,
                            state: $state, scrollOffset: $scrollOffset,
                            onRemove: { store.remove($0, provider: provider) }) {
                LocalCloudCapacity(provider: provider, count: cloudSongs.count) {
                    sheet = .upload
                }
            }
            .id(provider)
        } else {
            cloudLogin
        }
    }

    private var moreMenu: some View {
        Menu {
            if tab == .local {
                if store.isNative {
                    Button { openImporter(.songs) } label: { Label("导入歌曲", systemImage: "music.note") }
                        .disabled(store.isScanning)
                }
                Button {
                    if store.isNative { openImporter(.folders) } else { sheet = .importFolder }
                } label: {
                    Label { Text("导入文件夹") } icon: { PisaIcon.image(for: "iphone") }
                }
                .disabled(store.isScanning)
                Button {
                    if store.isNative { Task { await scanSongs() } } else { sheet = .scan }
                } label: {
                    Label { Text("扫描歌曲") } icon: { PisaIcon.image(for: "qrcode.viewfinder") }
                }
                .disabled(store.isScanning)
            }
            Button {
                if tab == .local && category != .all {
                    editOnCategoryChange = true
                    category = .all
                } else {
                    state.finishSelection()
                    state.isSelecting = true
                }
            } label: {
                Label { Text("编辑列表") } icon: { PisaIcon.image(for: "square.and.pencil") }
            }
            .disabled((tab == .cloud && (store.isNative || !signedIn)) || store.isScanning)
        } label: {
            PisaIcon("ellipsis")
        }
        .accessibilityLabel("本地音乐更多操作")
    }

    private var cloudLogin: some View {
        let palette = TrackSourcePalette.resolve(provider.musicSource, scheme: colorScheme, onPlayer: false)
        return GeometryReader { viewport in
            ScrollView {
                VStack(spacing: 16) {
                    PisaIcon("icloud", size: 92)
                        .foregroundStyle(PisaTheme.brand.opacity(0.28))
                    Text("登录后可管理网盘")
                        .font(.headline)
                    Text("登录\(provider.title)账号，查看个人云盘歌曲")
                        .font(.subheadline)
                        .foregroundStyle(PisaTheme.secondary)
                        .multilineTextAlignment(.center)
                    Button {
                        loginRequest = ThirdPartyLoginRequest(provider: provider)
                    } label: {
                        Text("立即登录")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(palette.text)
                            .padding(.horizontal, 34)
                            .frame(minHeight: 44)
                            .background(palette.fill, in: Capsule())
                            .overlay { Capsule().strokeBorder(palette.border, lineWidth: 1) }
                    }
                    .buttonStyle(PressScaleButtonStyle())
                }
                .padding(24)
                .frame(maxWidth: .infinity, minHeight: max(0, viewport.size.height - dockScrollMargin))
            }
            .contentMargins(.bottom, dockScrollMargin, for: .scrollContent)
            .scrollBounceBehavior(.basedOnSize)
        }
    }

    @ViewBuilder
    private func sheetContent(_ item: LocalMusicSheet) -> some View {
        switch item {
        case .importFolder, .scan:
            let existing = Set(store.tracks.map(\.id))
            LocalMusicSelectionSheet(title: item == .scan ? "扫描歌曲" : "导入文件夹",
                                     subtitle: "模拟设备音乐 · 选择要添加的歌曲",
                                     tracks: importCandidates.filter { !existing.contains($0.id) },
                                     actionTitle: "添加到本地") { songs in
                store.addLocal(songs)
                notice = .init("已添加 \(songs.count) 首模拟歌曲", tone: .success)
            }
        case .upload:
            let existing = Set(cloudSongs.map(\.id))
            LocalMusicSelectionSheet(title: "上传到\(provider.title)云盘",
                                     subtitle: "从本地音乐选择歌曲 · 模拟上传",
                                     tracks: store.tracks.filter { !existing.contains($0.id) },
                                     actionTitle: "上传") { songs in
                store.upload(songs, to: provider)
                notice = .init("已模拟上传 \(songs.count) 首歌曲", tone: .success)
            }
        case .uploadHistory:
            LocalCloudUploadHistory(provider: provider, tracks: store.uploadedTracks[provider, default: []])
        }
    }

    private func openImporter(_ kind: LocalImportKind) {
        guard !store.isScanning else { return }
        importKind = kind
        fileImporterPresented = true
    }

    private func importFiles(_ urls: [URL]) async {
        guard !urls.isEmpty, let result = await store.importFiles(urls) else { return }
        category = .all
        let suffix = result.skipped > 0 ? "，跳过 \(result.skipped) 个无法读取的文件" : ""
        notice = .init("导入完成，曲库共 \(result.snapshot.records.count) 首" + suffix, tone: .success)
    }

    private func scanSongs() async {
        guard let result = await store.scan() else { return }
        let suffix = result.skipped > 0 ? "，跳过 \(result.skipped) 个无法播放的文件" : ""
        notice = .init("扫描完成，共 \(result.snapshot.records.count) 首歌曲" + suffix, tone: .success)
    }

    private func resetList() {
        state = CollectionDetailState()
        scrollOffset = 0
    }
}

private enum LocalMusicSheet: String, Identifiable {
    case importFolder, scan, upload, uploadHistory
    var id: Self { self }
}

/// Android 二级栏目样式，内容不足时可横向滚动，选中指示条平滑移动。
private struct LocalMusicTabStrip<Item: Identifiable & Hashable, Label: View>: View {
    let items: [Item]
    @Binding var selection: Item
    @ViewBuilder var label: (Item) -> Label
    @Namespace private var indicator
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        ScrollView(.horizontal) {
            HStack(spacing: 20) {
                ForEach(items) { item in
                    Button {
                        withAnimation(reduceMotion ? nil : .snappy(duration: 0.26)) { selection = item }
                    } label: {
                        VStack(spacing: 4) {
                            label(item)
                                .font(.subheadline.weight(selection == item ? .bold : .medium))
                                .foregroundStyle(selection == item ? PisaTheme.text : PisaTheme.secondary)
                                .fixedSize(horizontal: true, vertical: false)
                                .frame(minHeight: 32)
                            ZStack {
                                Color.clear.frame(width: 20, height: 3)
                                if selection == item {
                                    Capsule()
                                        .fill(LinearGradient(colors: [.cyan, PisaTheme.brand], startPoint: .leading, endPoint: .trailing))
                                        .frame(width: 20, height: 3)
                                        .matchedGeometryEffect(id: "selected", in: indicator)
                                }
                            }
                        }
                        .frame(minHeight: 44)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(selection == item ? .isSelected : [])
                }
            }
            .padding(.horizontal, 16)
        }
        .scrollIndicators(.hidden)
        .defaultScrollAnchor(.leading)
    }
}

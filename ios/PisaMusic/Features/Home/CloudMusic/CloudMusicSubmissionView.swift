import SwiftUI
import UniformTypeIdentifiers

struct CloudMusicAccountPrompt: View {
    let title: String
    @Environment(\.openAccount) private var openAccount

    var body: some View {
        ContentUnavailableView {
            Label(title, systemImage: "person.crop.circle")
        } description: {
            Text("登录后即可使用云盘投稿功能")
        } actions: {
            Button("登录 / 注册", action: openAccount).buttonStyle(.bordered)
        }
    }
}

struct CloudMusicSubmissionView: View {
    let store: CloudMusicStore
    let onClose: (() -> Void)?
    @Environment(AccountSessionStore.self) private var account
    @Environment(\.postMessage) private var postMessage
    @State private var kind: FileKind = .audio
    @State private var importerOpen = false
    @State private var audio: URL?
    @State private var cover: URL?
    @State private var lyrics: URL?
    @State private var draft: CloudMusicTrack?
    @State private var upload: Task<Void, Never>?
    @State private var offset: CGFloat = 0
    @State private var error: String?

    private enum FileKind {
        case audio, cover, lyrics
        var types: [UTType] {
            switch self {
            case .audio: LocalImportKind.songs.types
            case .cover: [.image]
            case .lyrics: [.plainText] + ["lrc", "krc", "yrc"].compactMap { UTType(filenameExtension: $0) }
            }
        }
    }

    var body: some View {
        PisaDetailScroll(maximumTrackedOffset: 88, onOffsetChange: { offset = $0 }) {
            if account.userCredentials == nil {
                CloudMusicAccountPrompt(title: "登录后投稿")
            } else if let draft {
                let identity = account.playbackIdentity
                CloudMusicMetadataEditor(track: draft, store: store, credentials: { try verifiedCredentials(identity) }) {
                    self.draft = nil
                    audio = nil
                    cover = nil
                    lyrics = nil
                    postMessage(.init("投稿已提交，等待审核", tone: .success))
                    onClose?()
                }
                .id(draft.uuid)
            } else {
                uploadForm
            }
        }
        .background(PisaTheme.canvas)
        .pisaDetailNavigation(title: "我要投稿", chrome: .scrolling(offset: offset), onClose: onClose)
        .fileImporter(isPresented: $importerOpen, allowedContentTypes: kind.types) { result in
            do {
                let url = try result.get()
                switch kind {
                case .audio: audio = url
                case .cover: cover = url
                case .lyrics: lyrics = url
                }
                error = nil
            } catch { self.error = "无法读取所选文件" }
        }
        .onChange(of: account.identityGeneration) { _, _ in
            upload?.cancel()
            draft = nil
        }
        .onDisappear { upload?.cancel() }
    }

    private var uploadForm: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("请选择你有权分享的音频。上传成功后可确认曲目信息并提交审核。")
                .font(.subheadline).foregroundStyle(PisaTheme.secondary)
            fileRow("音频", url: audio, symbol: "music.note", kind: .audio)
            fileRow("封面（可选）", url: cover, symbol: "photo", kind: .cover)
            fileRow("歌词（可选）", url: lyrics, symbol: "captions.bubble", kind: .lyrics)
            if let error { PisaMessageText(message: .init(error, tone: .error)) }
            if upload != nil {
                ProgressView("正在上传并解析音频…")
            }
            PisaActionButton(title: "上传并填写资料", symbol: "icloud.and.arrow.up", action: startUpload)
                .disabled(audio == nil || upload != nil)
        }
        .padding(18)
    }

    private func fileRow(_ title: String, url: URL?, symbol: String, kind: FileKind) -> some View {
        HStack(spacing: 6) {
            Button {
                self.kind = kind
                importerOpen = true
            } label: {
                HStack(spacing: 12) {
                    PisaIcon(symbol, size: 23).foregroundStyle(PisaTheme.brand)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(title).font(.subheadline.weight(.semibold)).foregroundStyle(PisaTheme.text)
                        Text(url?.lastPathComponent ?? "选择文件").font(.caption).foregroundStyle(PisaTheme.secondary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 0)
                }
                .padding(12)
                .frame(minHeight: 54)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            if url != nil, kind != .audio {
                Button {
                    if kind == .cover { cover = nil } else { lyrics = nil }
                } label: {
                    PisaIcon("xmark.circle.fill", size: 20).frame(width: 44, height: 44)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("移除附件")
            }
        }
        .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 14))
        .disabled(upload != nil)
    }

    private func startUpload() {
        guard let audio, upload == nil else { return }
        let files = CloudMusicSubmissionFiles(audio: audio, cover: cover, lyrics: lyrics)
        let identity = account.playbackIdentity
        error = nil
        upload = Task {
            defer { upload = nil }
            do {
                let result = try await store.repository.prepareSubmission(files) { try verifiedCredentials(identity) }
                try Task.checkCancellation()
                _ = try verifiedCredentials(identity)
                draft = result
            } catch is CancellationError {} catch {
                self.error = error is APIError || error is CloudMusicSubmissionError || error is StorageUploadError
                    ? error.localizedDescription : "无法上传所选文件"
            }
        }
    }

    private func verifiedCredentials(_ expected: PlaybackIdentity) throws -> APIRequestCredentials {
        let current = account.playbackIdentity
        guard current.userID == expected.userID, current.generation == expected.generation,
              let credentials = account.userCredentials else { throw CancellationError() }
        return credentials
    }
}

struct CloudMusicMetadataEditor: View {
    let track: CloudMusicTrack
    let store: CloudMusicStore
    let credentials: () throws -> APIRequestCredentials
    let onSuccess: () -> Void
    @Environment(AccountSessionStore.self) private var account
    @State private var metadata: CloudMusicMetadata
    @State private var saving: Task<Void, Never>?
    @State private var error: String?

    init(track: CloudMusicTrack, store: CloudMusicStore, credentials: @escaping () throws -> APIRequestCredentials,
         onSuccess: @escaping () -> Void) {
        self.track = track
        self.store = store
        self.credentials = credentials
        self.onSuccess = onSuccess
        _metadata = State(initialValue: .init(track: track))
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            field("歌名", text: $metadata.title)
            field("歌手", text: $metadata.artist)
            field("专辑", text: $metadata.album)
            field("时长（秒）", text: $metadata.durationSeconds, keyboard: .decimalPad)
            if let error { PisaMessageText(message: .init(error, tone: .error)) }
            PisaActionButton(title: saving == nil ? "提交审核" : "正在提交…", action: save)
                .disabled(saving != nil)
        }
        .padding(18)
        .onDisappear { saving?.cancel() }
    }

    private func field(_ label: String, text: Binding<String>, keyboard: UIKeyboardType = .default) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(label).font(.caption).foregroundStyle(PisaTheme.secondary)
            TextField(label, text: text)
                .textFieldStyle(.roundedBorder)
                .keyboardType(keyboard)
                .disabled(saving != nil)
        }
    }

    private func save() {
        guard saving == nil else { return }
        let value = metadata
        error = nil
        saving = Task {
            defer { saving = nil }
            do {
                try await store.repository.submit(track, metadata: value, credentials: try credentials())
                try Task.checkCancellation()
                _ = try credentials()
                Task { await store.loadOverview(identity: account.playbackIdentity, force: true) }
                onSuccess()
            } catch is CancellationError {} catch {
                self.error = error.localizedDescription
            }
        }
    }
}

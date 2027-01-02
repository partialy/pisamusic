import SwiftUI
import UIKit
import Photos

/// 通用全屏可缩放多图查看器：
/// - 支持双指缩放、双击放大/还原、多图横滑切换、单击关闭及下拉关闭；
/// - 可通过 `options.allowsSaveToPhotos` / `options.allowsShare` 按需开启保存相册与系统分享。
struct PisaImageViewer: View {
    let items: [PisaImageViewerItem]
    let options: PisaImageViewerOptions

    @Environment(\.dismiss) private var dismiss
    @State private var currentIndex: Int
    @State private var isVisible = false
    @State private var zoomResetToken = 0
    @State private var pullOffset: CGFloat = 0
    @State private var loadedImages: [Int: UIImage] = [:]
    @State private var failedIDs: Set<Int> = []
    @State private var retryTokens: [Int: Int] = [:]
    @State private var notice: PisaMessage?
    @State private var isSaving = false
    @State private var saveTask: Task<Void, Never>?
    @State private var sharePayload: SharePayload?

    private struct SharePayload: Identifiable {
        let id = UUID()
        let items: [Any]
    }

    init(items: [PisaImageViewerItem], options: PisaImageViewerOptions = .init()) {
        self.items = items
        self.options = options
        let clamped = items.isEmpty ? 0 : min(max(0, options.initialIndex), items.count - 1)
        _currentIndex = State(initialValue: clamped)
    }

    private var pullProgress: CGFloat {
        min(1, max(0, pullOffset / 280))
    }

    private var currentItem: PisaImageViewerItem? {
        guard items.indices.contains(currentIndex) else { return nil }
        return items[currentIndex]
    }

    var body: some View {
        ZStack {
            Color.black
                .opacity(1 - Double(pullProgress) * 0.65)
                .ignoresSafeArea()

            if items.isEmpty {
                VStack(spacing: 12) {
                    Image(systemName: "photo")
                        .font(.system(size: 40))
                        .foregroundStyle(.white.opacity(0.6))
                    Text("暂无可查看的图片")
                        .font(.subheadline)
                        .foregroundStyle(.white.opacity(0.8))
                }
            } else {
                TabView(selection: $currentIndex) {
                    ForEach(Array(items.enumerated()), id: \.offset) { index, item in
                        pageContent(for: item, at: index)
                            .tag(index)
                    }
                }
                .tabViewStyle(.page(indexDisplayMode: .never))
                .offset(y: pullOffset)
                .scaleEffect(1 - pullProgress * 0.14)
                .ignoresSafeArea()
            }

            VStack(spacing: 0) {
                topBar
                Spacer()
                if let caption = currentItem?.caption?.trimmingCharacters(in: .whitespacesAndNewlines),
                   !caption.isEmpty {
                    Text(caption)
                        .font(.footnote)
                        .foregroundStyle(.white.opacity(0.92))
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 20)
                        .padding(.vertical, 10)
                        .background(.black.opacity(0.45), in: RoundedRectangle(cornerRadius: 12))
                        .padding(.horizontal, 24)
                        .padding(.bottom, 24)
                        .opacity(1 - Double(pullProgress))
                }
            }
        }
        .statusBarHidden(true)
        .pisaToast($notice, identifier: "imageViewer.toast", topInset: 68)
        .sheet(item: $sharePayload) { payload in
            ActivityShareSheet(items: payload.items)
        }
        .onAppear { isVisible = true }
        .onChange(of: currentIndex) { _, next in
            zoomResetToken += 1
            loadedImages = loadedImages.filter { abs($0.key - next) <= 1 }
            failedIDs = failedIDs.filter { abs($0 - next) <= 1 }
            retryTokens = retryTokens.filter { abs($0.key - next) <= 1 }
        }
        .onDisappear {
            isVisible = false
            saveTask?.cancel()
            saveTask = nil
            loadedImages.removeAll()
        }
    }

    private var topBar: some View {
        HStack(spacing: 12) {
            Button {
                dismiss()
            } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(width: 40, height: 40)
                    .background(.white.opacity(0.16), in: Circle())
            }
            .accessibilityLabel("关闭")
            .accessibilityIdentifier("imageViewer.close")

            VStack(alignment: .leading, spacing: 1) {
                Text(options.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.white)
                    .lineLimit(1)
                if items.count > 1 {
                    Text("\(currentIndex + 1) / \(items.count)")
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.white.opacity(0.75))
                }
            }

            Spacer(minLength: 8)

            if options.allowsShare {
                Button {
                    presentShare()
                } label: {
                    Image(systemName: "square.and.arrow.up")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 40, height: 40)
                        .background(.white.opacity(0.16), in: Circle())
                }
                .disabled(currentLoaded == nil)
                .opacity(currentLoaded == nil ? 0.45 : 1)
                .accessibilityLabel("分享图片")
                .accessibilityIdentifier("imageViewer.share")
            }

            if options.allowsSaveToPhotos {
                Button {
                    guard saveTask == nil else { return }
                    saveTask = Task {
                        await saveCurrentToPhotos()
                        saveTask = nil
                    }
                } label: {
                    Group {
                        if isSaving {
                            ProgressView().tint(.white)
                        } else {
                            Image(systemName: "arrow.down.to.line")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundStyle(.white)
                        }
                    }
                    .frame(width: 40, height: 40)
                    .background(.white.opacity(0.16), in: Circle())
                }
                .disabled(currentLoaded == nil || isSaving)
                .opacity(currentLoaded == nil ? 0.45 : 1)
                .accessibilityLabel("保存到相册")
                .accessibilityIdentifier("imageViewer.save")
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .background(
            LinearGradient(
                colors: [.black.opacity(0.55), .clear],
                startPoint: .top,
                endPoint: .bottom
            )
            .ignoresSafeArea(edges: .top)
        )
        .opacity(1 - Double(pullProgress) * 1.4)
    }

    private var currentLoaded: UIImage? { loadedImages[currentIndex] }

    @ViewBuilder
    private func pageContent(for item: PisaImageViewerItem, at index: Int) -> some View {
        let retry = retryTokens[index] ?? 0
        let shouldLoad = abs(index - currentIndex) <= 1
        ZStack {
            if let loaded = loadedImages[index] {
                PisaZoomableImageView(
                    image: loaded,
                    resetToken: zoomResetToken,
                    allowsPullDown: options.dismissOnPullDown,
                    onSingleTap: options.dismissOnSingleTap ? { dismiss() } : nil,
                    onPullChanged: { offset in
                        pullOffset = offset
                    },
                    onPullEnded: { offset, velocity in
                        if offset > 110 || velocity > 600 {
                            dismiss()
                        } else {
                            withAnimation(.spring(response: 0.3, dampingFraction: 0.85)) {
                                pullOffset = 0
                            }
                        }
                    }
                )
                .ignoresSafeArea()
            } else if failedIDs.contains(index) {
                VStack(spacing: 12) {
                    Image(systemName: "photo.badge.exclamationmark")
                        .font(.system(size: 36))
                        .foregroundStyle(.white.opacity(0.7))
                    Text("图片加载失败")
                        .font(.subheadline)
                        .foregroundStyle(.white.opacity(0.85))
                    Button("重试") {
                        failedIDs.remove(index)
                        retryTokens[index] = retry + 1
                    }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 20)
                    .padding(.vertical, 8)
                    .background(.white.opacity(0.2), in: Capsule())
                }
            } else {
                ProgressView()
                    .tint(.white)
                    .scaleEffect(1.15)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .contentShape(Rectangle())
        .onTapGesture {
            if options.dismissOnSingleTap, loadedImages[index] == nil {
                dismiss()
            }
        }
        .task(id: "\(index)|\(retry)|\(shouldLoad)") {
            guard shouldLoad, loadedImages[index] == nil else { return }
            failedIDs.remove(index)
            do {
                let loaded = try await PisaViewerImageLoader.load(item.source, maxPixels: options.maxDisplayPixels)
                try Task.checkCancellation()
                guard isVisible, abs(index - currentIndex) <= 1 else { return }
                loadedImages[index] = loaded
            } catch is CancellationError {
                return
            } catch {
                if isVisible && !Task.isCancelled && abs(index - currentIndex) <= 1 { failedIDs.insert(index) }
            }
        }
    }

    private func presentShare() {
        guard let loaded = currentLoaded else { return }
        sharePayload = SharePayload(items: [loaded])
    }

    private func saveCurrentToPhotos() async {
        guard !isSaving, let item = currentItem, let loaded = currentLoaded else { return }
        isSaving = true
        defer { isSaving = false }

        let status = await PHPhotoLibrary.requestAuthorization(for: .addOnly)
        guard isVisible, !Task.isCancelled else { return }
        guard status == .authorized || status == .limited else {
            notice = .init("请先在系统设置中允许访问相册以保存图片", tone: .warning)
            return
        }

        do {
            let data: Data
            if let original = try await PisaViewerImageLoader.rawData(item.source) {
                try await ImageProcessingTask.run {
                    let source = try ImageThumbnailDecoder.validatedSource(original)
                    _ = try ImageThumbnailDecoder.thumbnail(source, size: 64)
                }
                data = original
            } else if let cg = loaded.cgImage {
                data = try await ImageProcessingTask.run {
                    guard let encoded = UIImage(cgImage: cg).jpegData(compressionQuality: 0.92) else {
                        throw APIError.imageCompression
                    }
                    return encoded
                }
            } else {
                throw APIError.imageInvalid
            }
            try Task.checkCancellation()
            guard isVisible else { return }
            try await PHPhotoLibrary.shared().performChanges {
                let request = PHAssetCreationRequest.forAsset()
                request.addResource(with: .photo, data: data, options: nil)
            }
            if !Task.isCancelled { notice = .init("已保存到相册", tone: .success) }
        } catch is CancellationError {
            return
        } catch {
            if !Task.isCancelled { notice = .init("保存到相册失败，请重试", tone: .error) }
        }
    }
}

/// 仅展示时保留降采样图；保存原图时按需重新读取有界数据。
private enum PisaViewerImageLoader {
    static func rawData(_ source: PisaImageSource) async throws -> Data? {
        switch source {
        case .asset:
            return nil
        case .data(let data):
            guard !data.isEmpty, data.count <= ImageThumbnailDecoder.maxSourceBytes else { throw APIError.imageInvalid }
            return data
        case .file(let url):
            return try await ImageProcessingTask.run { try UserImageCompression.readBoundedData(from: url) }
        case .remote(let url, let publicArtwork):
            if publicArtwork, let data = await ArtworkLoader.shared.encodedArtwork(url) {
                try Task.checkCancellation()
                return data
            }
            try Task.checkCancellation()
            return try await ImageDataLoader.shared.load(url, maxBytes: ImageThumbnailDecoder.maxSourceBytes).0
        }
    }

    static func load(_ source: PisaImageSource, maxPixels: Int) async throws -> UIImage {
        if case .asset(let name) = source {
            guard let image = UIImage(named: name) else { throw APIError.imageInvalid }
            return image
        }
        guard let data = try await rawData(source) else { throw APIError.imageInvalid }
        let image = try await ImageProcessingTask.run {
            let validated = try ImageThumbnailDecoder.validatedSource(data)
            return try ImageThumbnailDecoder.thumbnail(validated, size: min(2048, max(256, maxPixels)))
        }
        return UIImage(cgImage: image)
    }
}

private struct ActivityShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: items, applicationActivities: nil)
        if let popover = controller.popoverPresentationController {
            popover.sourceView = controller.view
            popover.sourceRect = CGRect(x: controller.view.bounds.midX, y: controller.view.bounds.midY, width: 0, height: 0)
            popover.permittedArrowDirections = []
        }
        return controller
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

extension View {
    /// 便捷挂载全屏图片查看器。
    func pisaImageViewer(_ presentation: Binding<PisaImageViewerPresentation?>) -> some View {
        fullScreenCover(item: presentation) { payload in
            PisaImageViewer(items: payload.items, options: payload.options)
        }
    }
}

#Preview("图片查看器") {
    PisaImageViewer(
        items: [
            PisaImageViewerItem(source: .asset("AccountAppIcon"), caption: "示例封面预览 1"),
            PisaImageViewerItem(source: .asset("AccountAppIcon"), caption: "示例封面预览 2")
        ],
        options: .init(title: "查看图片", allowsSaveToPhotos: true, allowsShare: true)
    )
}
